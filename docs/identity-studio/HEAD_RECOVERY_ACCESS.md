# IDS-12J — current compute-access evidence (2026-11-30)

Unit [#1272](https://github.com/LPStruiksma/atlas-gallery/issues/1272), goal [#467](https://github.com/LPStruiksma/atlas-gallery/issues/467). Seat `chatgpt/dev pull-f3a692af`, [claim](https://github.com/LPStruiksma/atlas-gallery/issues/1272#issuecomment-7268106824). This is an access-only companion to the [IDS-12I feasibility dossier](HEAD_RECOVERY_FEASIBILITY.md#observable-resume-criteria), not an amendment to its experiment, verdict or rubric.

## Disposition: INSUFFICIENT

A current ChatGPT seat CPU sandbox is accessible and executes Python without invoking a paid compute service. Incremental external spend for this probe: zero; no chargeable API, new account, quota change, download or Actions inference invoked. This demonstrates access for the current seat only, not a contractual free-compute entitlement or reservation for a future run.

- CPU: affinity allows five logical CPUs, cgroup quota equals four CPUs. Python 3.13.5 executed arithmetic. This is not a runtime benchmark.
- RAM: effective cgroup ceiling 4 GiB (4,294,967,296 bytes), current usage 596,570,112 bytes, approximately 3.44 GiB of cgroup headroom at the snapshot. Host MemAvailable is not the container limit. Swap free is zero. This is far below the dossier's measured adapter-free ~8.9 GB RSS and historical IDS-12F ~10.6 GB RSS. Do not attempt the pilot here.
- Disk: ~29.83 GiB free on the filesystem backing both checked paths; these readings are not additive. Capacity for a complete retained artifact set and all work products is unproven; no writes or reservation made.
- Python module discovery (no ML imports): stable_diffusion_cpp and onnxruntime not found; cv2 and numpy discoverable, not verified usable or pinned.
- The six required model/evaluator filenames checked were not present in the named direct or models/ locations; the six pilot fixture PNG names were not present at the checked fixture locations. The retained original fence/baseline files, complete permitted model/cache set and their paths are not evidenced; no exact location for them is established in this seat. No access to the prior Claude host is established. This was an explicitly bounded existence probe, not an exhaustive filesystem search or hash/permission verification; no private media or unknown credentials inspected. The [historical run PR](https://github.com/LPStruiksma/atlas-gallery/pull/1126) explicitly says weights, raw fixtures and outputs were not committed. The [cohort manifest](../../tools/identity_bench/head/cohort.json) records hashes, not accessible bytes.
- Execution window: only this bounded probe succeeded; no sustained three-hour session, quota, persistence, or future reservation evidenced. The dossier's proposed 114-minute generation estimate and three-hour cap are historical/planned, not measured here.

The resource/access prerequisite is **not satisfied**. Stop here. No pilot, inference, model download, model execution, BFS rerun, fixture regeneration, private media, account or budget request. This is not evidence that no other seat could have access, nor is it an admission or feature/device verdict. Strategy must separately assess all other dossier prerequisites, including verified artifact provenance, original fixtures/fences/baselines, blinded judge qualification and safeguards; full-head remains unavailable. No automatic pilot handoff.

## Reproducible bounded probe and complete safe output

Executed in the current seat's local container with `python -c` and the following source on the date above. Known filenames were taken from [probe.py](../../tools/identity_bench/head/probe.py) and the frozen cohort. Candidate directories are explicit hypotheses only, not discovered historical paths. The probe did not enumerate any directories or read any artifact contents.

```python
import sys,os,shutil,pathlib,importlib.util
print('Python',sys.version.split()[0], 'arithmetic', 6*7)
print('CPU affinity count',len(os.sched_getaffinity(0)))
for f in ['/sys/fs/cgroup/cpu.max','/sys/fs/cgroup/memory.max','/sys/fs/cgroup/memory.current','/sys/fs/cgroup/memory.swap.max']:
 p=pathlib.Path(f); print(f,p.read_text().strip() if p.is_file() else 'not present')
for line in pathlib.Path('/proc/meminfo').read_text().splitlines():
 if line.startswith(('MemTotal:','MemAvailable:','SwapFree:')): print(line)
for root in ['/tmp','/mnt/data']:
 d=shutil.disk_usage(root); print(root,'disk total/free bytes',d.total,d.free)
for mod in ['stable_diffusion_cpp','onnxruntime','cv2','numpy']:
 print('module spec',mod,importlib.util.find_spec(mod) is not None)
roots=['/tmp','/mnt/data','/tmp/ids12f','/mnt/data/ids12f','/tmp/identity_bench','/mnt/data/identity_bench']
models=['klein-Q4_0.gguf','qwen3-4b-Q4_K_M.gguf','flux2_vae.safetensors','judge/yunet.onnx','judge/sface.onnx','judge/faceparse.onnx']
fixtures=[f'fixtures/{i}.png' for i in ['tgt_1','tgt_3','tgt_7','tgt_2','ref_a','ref_c']]
for root in roots:
 p=pathlib.Path(root); print('root exists',root,p.is_dir()); print('direct model matches',[n for n in models if (p/n).is_file()]); print('models/ matches',[n for n in models if (p/'models'/n).is_file()]); print('fixture matches',[n for n in fixtures if (p/n).is_file()]); print('work/ fixture matches',[n for n in fixtures if (p/'work'/n).is_file()])
print('No directory enumeration, file-content reads of artifacts, imports of ML modules or inference performed.')
```

```text
Python 3.13.5 arithmetic 42
CPU affinity count 5
/sys/fs/cgroup/cpu.max 400000 100000
/sys/fs/cgroup/memory.max 4294967296
/sys/fs/cgroup/memory.current 596570112
/sys/fs/cgroup/memory.swap.max max
MemTotal:        6090668 kB
MemAvailable:    4854484 kB
SwapFree:              0 kB
/tmp disk total/free bytes 33770192896 32029962240
/mnt/data disk total/free bytes 33770192896 32029962240
module spec stable_diffusion_cpp False
module spec onnxruntime False
module spec cv2 True
module spec numpy True
root exists /tmp True
direct model matches []
models/ matches []
fixture matches []
work/ fixture matches []
root exists /mnt/data True
direct model matches []
models/ matches []
fixture matches []
work/ fixture matches []
root exists /tmp/ids12f False
direct model matches []
models/ matches []
fixture matches []
work/ fixture matches []
root exists /mnt/data/ids12f False
direct model matches []
models/ matches []
fixture matches []
work/ fixture matches []
root exists /tmp/identity_bench False
direct model matches []
models/ matches []
fixture matches []
work/ fixture matches []
root exists /mnt/data/identity_bench False
direct model matches []
models/ matches []
fixture matches []
work/ fixture matches []
No directory enumeration, file-content reads of artifacts, imports of ML modules or inference performed.
```

Independent Review and applicable exact-head hosted CI are required for publication of this note. No local repository test suite or model run was performed. After merge, check this note on main (publication only), then return goal #467 to Strategy.
