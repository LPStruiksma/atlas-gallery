"""Join one six-image cold attempt's Perfetto trace to its phase-five winner."""
import json
import re
import sys
import traceback
from decimal import Decimal
from pathlib import Path
from statistics import median


def one(rows, label):
    if len(rows) != 1:
        raise ValueError(f"expected one {label}, got {rows}")
    return rows[0]


def correlate(record):
    lines = record.splitlines()
    path = one([line for line in lines if line.startswith('path_trace ')], 'winning path')
    if ' matched ' not in path or ' entry_status=matched ' not in path:
        raise ValueError(path)
    fields = dict(pair.split('=', 1) for pair in path.split() if '=' in pair)
    pid = int(fields['pid'])
    origin = int(fields['origin_ms']) * 1_000_000
    nodes = [dict(pair.split('=') for pair in line.split())
             for line in lines if line.startswith('event=path ')]
    owner = fields['inputs_node']
    points = {}
    for stage in ('inputs', 'settled', 'effect'):
        node = one([n for n in nodes if n['stage'] == stage and
                    (n['node'] if stage == 'inputs' else n['parent']) == owner], stage)
        for key in ('pid', 'origin_ms', 'catalogue', 'ticket'):
            if node[key] != fields['inputs_ticket' if key == 'ticket' else key]:
                raise ValueError(f"{key} mismatch: {node} vs {path}")
        if stage == 'effect' and node['node'] != fields['effect_node']:
            raise ValueError(f"wrong effect: {node} vs {path}")
        message = ' '.join(f'{k}={v}' for k, v in node.items())
        log = one([line for line in lines if line.endswith('ATLAS_PERF_A1: ' + message)],
                  f'threadtime {message}')
        if not re.search(rf'\s{pid}\s+{pid}\s+I\s+ATLAS_PERF_A1:', log):
            raise ValueError(f"not main thread: {log}")
        points[stage] = node
    start = origin + int(points['settled']['elapsed_ns'])
    end = origin + int(points['effect']['elapsed_ns'])
    if end <= start or end-start != int(fields['entry_gap_settled_to_effect_ns']):
        raise ValueError(f"interval mismatch: {points} vs {path}")
    return pid, origin, start, end, points


def extract(file, pid):
    from perfetto.trace_processor import TraceProcessor

    with TraceProcessor(trace=file) as tp:
        def rows(sql):
            return [vars(row) for row in tp.query(sql)]

        threads = rows(f"""SELECT p.pid, p.name, t.tid, t.utid, p.upid,
                           p.start_ts, p.end_ts FROM thread t JOIN process p USING(upid)
                           WHERE p.pid={pid} AND t.tid={pid}""")
        ids = ','.join(str(t['utid']) for t in threads) or 'NULL'
        return dict(
            threads=threads, bounds=rows('SELECT * FROM trace_bounds'),
            clocks=rows('SELECT * FROM clock_snapshot WHERE clock_id=6'),
            loss=rows("""SELECT * FROM stats WHERE value!=0 AND
                         (severity='data_loss' OR name IN ('ftrace_cpu_overrun_delta',
                          'ftrace_cpu_commit_overrun_delta', 'traced_buf_chunks_overwritten'))"""),
            diagnostics=rows("SELECT * FROM stats WHERE severity='error' AND value!=0"),
            states=rows(f"""SELECT utid, ts, dur, state, ucpu, blocked_function
                            FROM thread_state WHERE utid IN ({ids}) ORDER BY ts"""),
            slices=rows(f"""SELECT t.utid, s.id, s.ts, s.dur, s.name, s.depth, s.parent_id
                            FROM slice s JOIN thread_track t ON s.track_id=t.id
                            WHERE t.utid IN ({ids}) ORDER BY s.ts"""))


def partition(trace, thread, start, end):
    # Split at every edge. Count a union per name, never sum parent and child.
    cuts = {start, end}
    clipped = {'states': [], 'slices': []}
    for kind in clipped:
        for row in trace[kind]:
            if row['utid'] != thread['utid']:
                raise ValueError(f"foreign thread: {row}")
            a, b = max(row['ts'], start), min(row['ts'] + row['dur'], end)
            if a < b:
                cuts.update((a, b))
                clipped[kind].append(dict(row, start_ns=a, end_ns=b))
    states = dict.fromkeys(('running', 'runnable', 'sleeping', 'blocked', 'unknown'), 0)
    labels = {'Running': 'running', 'R': 'runnable', 'R+': 'runnable',
              'S': 'sleeping', 'D': 'blocked', 'DK': 'blocked'}
    names = {}
    covered = overlap = unnamed_running = 0
    cuts = sorted(cuts)
    for a, b in zip(cuts, cuts[1:]):
        dt = b-a
        active = [r['state'] for r in clipped['states'] if r['start_ns'] <= a < r['end_ns']]
        state = labels.get(active[0], 'unknown') if len(active) == 1 else 'unknown'
        states[state] += dt
        stack = [r['name'] for r in clipped['slices'] if r['start_ns'] <= a < r['end_ns'] and r['name']]
        if stack:
            covered += dt
        elif state == 'running':
            unnamed_running += dt
        if len(stack) > 1:
            overlap += dt
        for name in set(stack):
            span = names.setdefault(name, dict(elapsed_ns=0, running_ns=0, alone_ns=0))
            span['elapsed_ns'] += dt
            if state == 'running':
                span['running_ns'] += dt
            if len(stack) == 1:
                span['alone_ns'] += dt
    return dict(scheduler_ns=states, names=names, named_ns=covered, overlap_ns=overlap,
                uncovered_ns=end-start-covered, unnamed_running_ns=unnamed_running, **clipped)


def analyze(record, trace):
    try:
        pid, origin, start, end, points = correlate(record)
        thread = one(trace['threads'], 'main thread')
        if (thread['pid'], thread['tid'], thread['name']) != (pid, pid, 'nl.atlas.gallery'):
            raise ValueError(f"wrong process/main thread for {pid}: {thread}")
        bounds = one(trace['bounds'], 'trace bounds')
        if (not bounds['start_ts'] <= origin <= start < end <= bounds['end_ts']
                or (thread.get('start_ts') or 0) > start or (thread.get('end_ts') or end) < end):
            raise ValueError(f"outside capture/lifetime: {bounds} {thread} {points}")
        if not trace['clocks'] or any(c['ts'] != c['clock_value'] for c in trace['clocks']):
            raise ValueError(f"unverified BOOTTIME mapping: {trace['clocks']}")
        if 'prelaunch_ns' in trace and not bounds['start_ts'] - 10_000_000 <= trace['prelaunch_ns'] <= origin:
            raise ValueError(f"attempt clock mismatch: {bounds} prelaunch={trace['prelaunch_ns']} origin={origin}")
        if trace['loss']:
            raise ValueError(f"trace loss, affected interval unknown: {trace['loss']}")
        return dict(status='matched', pid=pid, thread=thread, points=points,
                    start_ns=start, end_ns=end, elapsed_ns=end-start,
                    loss=trace['loss'], diagnostics=trace.get('diagnostics', []),
                    unavailable=[k for k in ('states', 'slices') if not trace[k]],
                    clock='BOOTTIME offset 0 ns at snapshots. origin_ms cancels exactly. '
                          'Clock read, probe and kernel event timing uncertainty unmeasured.',
                    **partition(trace, thread, start, end))
    except (ValueError, KeyError) as error:
        return dict(status='unknown', reason=str(error))


def summarize(files):
    reports = [json.loads(Path(f+'.json').read_text()) for f in files]
    if len(reports) != 5 or len({r['pid'] for r in reports if r['status']=='matched'}) != 5:
        print('main thread summary unknown: need five distinct matched PIDs', files)
        return
    def stats(values):
        return dict(median_ns=median(values), min_ns=min(values), max_ns=max(values))
    for key in ('elapsed_ns', 'named_ns', 'overlap_ns', 'uncovered_ns', 'unnamed_running_ns'):
        print('main thread', key, stats([r[key] for r in reports]))
    for key in reports[0]['scheduler_ns']:
        print('scheduler', key, stats([r['scheduler_ns'][key] for r in reports]))
    for name in sorted(set().union(*(r['names'] for r in reports))):
        spans = [r['names'][name] for r in reports if name in r['names']]
        print('inclusive slice', repr(name), 'unknown', 5-len(spans),
              {k: stats([s[k] for s in spans]) for k in spans[0]})
    print('Traced launches only. Scheduler residency and overlapping names do not prove '
          'cause or dispatch latency. Probe overhead unknown without a paired control.')


def main(prefix):
    try:
        status = Path(prefix+'.status').read_text().strip()
        if status != 'ok':
            raise ValueError(status)
        record = Path(sys.argv[2]).read_text()
        pid, *_ = correlate(record)
        attempt = int(prefix.rsplit('-', 1)[1])
        if (Path(sys.argv[2]).name != f'pictures-startup-phase-{attempt}-pid{pid}.txt'
                or not re.search(rf'^attempt={attempt} .*fixture_rows=6$', record, re.M)):
            raise ValueError(f"attempt mismatch: {prefix} vs {sys.argv[2]} pid={pid}")
        trace = extract(prefix+'.pftrace', pid)
        # /proc/uptime is BOOTTIME truncated to centiseconds. This independent
        # launch bracket checks attempt identity, never shifts either edge.
        uptime = Path(prefix+'.uptime').read_text().split()[0]
        trace['prelaunch_ns'] = int(Decimal(uptime)*1_000_000_000)
        Path(prefix+'.records.json').write_text(json.dumps(trace, indent=2))
        report = analyze(record, trace)
    except Exception as error:
        traceback.print_exc()
        report = dict(status='unknown', reason=str(error))
    Path(prefix+'.json').write_text(json.dumps(report, indent=2))
    print('main thread', prefix, {k:v for k,v in report.items()
                                  if k not in ('names','slices','states','points')})


if __name__ == '__main__':
    if sys.argv[1] == '--summary':
        summarize(sys.argv[2:])
    else:
        main(sys.argv[1])
