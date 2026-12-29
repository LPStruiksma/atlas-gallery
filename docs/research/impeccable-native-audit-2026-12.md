# Impeccable native audit: one sandboxed run (Goal #2840 U9)

Date: 2026-12-22. Actor: claude/dev. Upstream: [pbakaus/impeccable](https://github.com/pbakaus/impeccable) (Apache 2.0).

## Result in one line

The native audit cannot run without a model. It is a markdown prompt that the host agent's model follows; the engine binary has no `audit` command. The sandbox has no network, so no model is reachable. Per the unit's Done clause this is a valid result: stop, no findings produced.

## Pins

- Upstream commit (shallow clone of default branch, 2026-12-22): `ead8f29c4552166f21581ad24afa924d1aadb3af`
- Engine version: `0.1.51` (`ENGINE_VERSION`), asset `impeccable-linux-x64`, sha256 `0354725e3ddf16801514decb27d0a21d41c2451b524608065f07689cfa57c3d8`. It matches `skill/scripts/engine-checksums.txt` at the pinned commit.
- Engine download: tag `engine-v0.1.51` at `https://github.com/pbakaus/impeccable/releases/download/engine-v0.1.51/impeccable-linux-x64` (the URL the launcher builds at `skill/scripts/impeccable:688`).
- Atlas copy: `git archive` of `5b2e4569503954ae0988707ed5bf3fee20540b7c` (main at the time), bind-mounted read-only.

Pinned upstream files used (at the SHA above):
- [`skill/reference/audit.native.md`](https://github.com/pbakaus/impeccable/blob/ead8f29c4552166f21581ad24afa924d1aadb3af/skill/reference/audit.native.md)
- [`skill/reference/android.md`](https://github.com/pbakaus/impeccable/blob/ead8f29c4552166f21581ad24afa924d1aadb3af/skill/reference/android.md)
- [`skill/SKILL.src.md`](https://github.com/pbakaus/impeccable/blob/ead8f29c4552166f21581ad24afa924d1aadb3af/skill/SKILL.src.md) (setup step 1: run `impeccable context`)
- [`skill/scripts/impeccable`](https://github.com/pbakaus/impeccable/blob/ead8f29c4552166f21581ad24afa924d1aadb3af/skill/scripts/impeccable) (launcher)
- [`skill/scripts/engine-checksums.txt`](https://github.com/pbakaus/impeccable/blob/ead8f29c4552166f21581ad24afa924d1aadb3af/skill/scripts/engine-checksums.txt)
- [`README.md`](https://github.com/pbakaus/impeccable/blob/ead8f29c4552166f21581ad24afa924d1aadb3af/README.md) (native apps, hooks and telemetry paragraphs)

## Diagnosis: how the native audit starts

1. The audit is `skill/reference/audit.native.md`. It tells the reading model to audit Compose/SwiftUI/etc. source across five dimensions (accessibility, performance, theming, platform conformance, adaptivity), score each 0-4, and write a P0-P3 report. It says "no browser tooling or `impeccable detect` applies".
2. The engine only supplies setup and storage. `impeccable --help` lists: detect, ignores, help, install, link, update, check, telemetry, logout, context, whoami, status. `impeccable audit` answers `Unknown command: "audit"` (exit 1). The only audit-related engine verb, `audit-storage write`, saves a report the model already wrote.
3. So the "run" is: an agent with a model loads the skill, runs `impeccable context`, reads `android.md` and `audit.native.md`, reads Compose source, and writes the report. Every finding is model output. The hooks are not needed to start it (they are web-only edit hooks); the model is.
4. Native mode also needs `## Platform` set to `android` in a `PRODUCT.md`. Atlas has none. `context` on the read-only copy returned `NO_PRODUCT_MD` and `hasVisualImplementation:false`. Writing a PRODUCT.md would be an install-like change to the audited tree and is outside this unit.
5. The sandbox is network-off by design (the unit requires it). It has no GitHub token, no SSH key, no home folder and no model endpoint. A model call from inside is impossible. Running the prompt with the seat's own model outside the sandbox would be this seat's audit, not the tool's, and would not test the tool, so it was not done.

## Sandbox

Isolation: `bwrap --unshare-all` (new user, pid, net, ipc, uts, cgroup namespaces), run as the unprivileged `autodev` user on the host. There was no Docker or Podman. `bwrap` was verified to have no network: `curl https://api.github.com` from inside returned nothing, while it returns HTTP 200 outside. Mounts: `/usr` read-only, the skill folder read-only, the engine binary read-only, the Atlas copy read-only at `/work`, empty tmpfs for `/tmp` and `/home/sbx`. No other host path was visible. Environment cleared with `env -i`, then only `PATH`, `HOME`, `DO_NOT_TRACK=1`, `IMPECCABLE_NO_UPDATE_CHECK=1`, `IMPECCABLE_BIN`, `IMPECCABLE_SKILL_DIR`. The download of the skill source and engine happened outside, before the sandbox runs, with network on. All three traces cover network calls and `execve`. The `context` trace also covers `openat`.

Commands (outside, with network):

```
git clone --depth 1 https://github.com/pbakaus/impeccable src      # HEAD = ead8f29c...
curl -fsSL -o bin/0.1.51/impeccable https://github.com/pbakaus/impeccable/releases/download/engine-v0.1.51/impeccable-linux-x64
sha256sum bin/0.1.51/impeccable                                      # matches engine-checksums.txt
git archive 5b2e4569503954ae0988707ed5bf3fee20540b7c | tar -x -C atlas-ro
```

Sandbox replay from the run directory. The original logs show four environment entries at `bwrap` startup for `context` and one each for `--help` and `audit`. They record counts only. This replay starts all three with just `PATH` and sets the same sandbox variables explicitly. All three original launcher calls show seven entries.

```bash
trace_run() {
 env -i PATH=/usr/bin:/bin strace -f -qq -e "trace=$1" -o "out/strace-$2.log" \
 bwrap --unshare-all --die-with-parent --ro-bind /usr /usr --symlink usr/bin /bin \
 --symlink usr/lib /lib --symlink usr/lib64 /lib64 --proc /proc --dev /dev --tmpfs /tmp --tmpfs /home/sbx \
 --ro-bind "$PWD/src/skill" /skill --ro-bind "$PWD/bin/0.1.51/impeccable" /engine/impeccable --ro-bind "$PWD/atlas-ro" /work --chdir /work \
 --setenv HOME /home/sbx --setenv DO_NOT_TRACK 1 --setenv IMPECCABLE_NO_UPDATE_CHECK 1 \
 --setenv IMPECCABLE_BIN /engine/impeccable --setenv IMPECCABLE_SKILL_DIR /skill /skill/scripts/impeccable "$3"
}
trace_run network,execve,openat ctx context >out/context.stdout 2>out/context.stderr
trace_run network,execve help --help >out/help.stdout 2>out/help.stderr
trace_run network,execve aud audit >out/audit-verb.stdout 2>out/audit-verb.stderr
```

## What the tool downloaded and tried to contact

- Downloaded (outside the sandbox, by this seat, not by the tool): one 30,162,336-byte engine binary, from the GitHub release URL above (redirect to `release-assets.githubusercontent.com`). With `IMPECCABLE_BIN` set the launcher never downloads. Nothing else was fetched; nothing was written under `~/.impeccable`.
- Contacted from inside the sandbox: nothing. The three strace logs contain zero `connect()` calls. The only sockets are an `AF_UNIX` datagram socket and an `AF_NETLINK` route socket, which `bwrap` opens for its own loopback setup. The engine's only child process was `git -c core.fsmonitor=false -C /work config --get remote.origin.url` (the archive has no `.git`, so it printed nothing).
- Caveat: the checks ran with the update check and telemetry switched off by environment variable and with no network. They show the engine's `context`, `--help` and unknown-verb paths make no connection attempts here. They do not show what an agent run would contact (README: catalog fetch for new designs, anonymous telemetry unless off, daily update check).

## Full findings

None. No audit was produced. The raw outputs of the three sandbox runs are in the appendix.

## Comparison with the 2026-12-09 audits (#1643-#1653)

The [December design diagnosis as summarized in Goal #2840](https://github.com/LPStruiksma/autodev/issues/2840) found that seats had access to design skills but did not use them. This run stopped before a model could apply the checklist, so it cannot show whether selecting the skill improves review.

The ease-of-use units covered concrete interactions such as [pinch resizing across grids](https://github.com/LPStruiksma/atlas-gallery/issues/1643), [feedback and Undo on person pages](https://github.com/LPStruiksma/atlas-gallery/issues/1649) and [opening folders and copying details](https://github.com/LPStruiksma/atlas-gallery/issues/1653). The prompt asks about gesture performance and 48 dp targets. Those checks alone cannot establish whether these actions are available. With no report, there are no findings to classify as already known, new and correct, or wrong for Compose. Atlas coverage remains unmeasured.

## Appendix: raw output

The three command outputs and traces follow in full. The other stream for each command was empty. `<run-dir>` replaces the host path prefix in each `bwrap` line. The ellipses are from `strace`.

### `impeccable context` (stdout, exit 0)

```
NO_PRODUCT_MD: No PRODUCT.md or visual authority found. For `init`, `teach`, `shape`, or any new build or redesign, complete reference/init.md with the user (or label explicit-brief assumptions if no answer mechanism exists) to write PRODUCT.md first (product truth only; never DESIGN.md), then use reference/new-work.md to establish the world and surface. Scoped fixes against existing code may proceed and suggest `/impeccable init`.

---

RESOLVED_CONTEXT: {"projectRoot":"/work","hasVisualImplementation":false}

---

MANUAL_DETECTOR_REQUIRED: No automatic Impeccable design hook is active this session. Once changed web UI edits finish (never during concept selection), run `/skill/scripts/impeccable detect --json --changed` once (without git, pass changed files instead of `--changed`).
```

### `impeccable --help` (stdout, exit 0)

```
Impeccable: the bar for what you ship when you build with AI agents.

Usage: impeccable <command> [options]

Commands:
  detect [file-or-dir-or-url...]   Scan for UI anti-patterns and design quality issues
  ignores                          Manage detector ignore rules, files, and values
  help                             List all available skills and commands
  install                          Install impeccable skills into your project or global harness
  link                             Symlink skills from a local checkout or submodule
  update                           Update skills to the latest version
  check                            Check if skill updates are available
  telemetry off|on|status|ask      Turn the roll API's anonymous usage data off or on, show it, or print the question for an agent
  logout                           Sign out on this machine
  context                          Read project context and task-focused taste
  whoami                           Show the signed-in account
  status                           Show what Impeccable is connected to for you, and the one next step

Options:
  --help       Show this help message
  --version    Show version number

Compatibility:
  impeccable skills <command>       Legacy namespace; still supported.
```

### `impeccable audit` (stderr, exit 1)

```
Unknown command: "audit"

To see a list of supported commands, run:
  impeccable --help
```

### `strace-ctx.log` (`context`)

```
2464183 execve("/usr/bin/bwrap", ["bwrap", "--unshare-all", "--die-with-parent", "--ro-bind", "/usr", "/usr", "--symlink", "usr/bin", "/bin", "--symlink", "usr/lib", "/lib", "--symlink", "usr/lib64", "/lib64", "--proc", "/proc", "--dev", "/dev", "--tmpfs", "/tmp", "--tmpfs", "/home/sbx", "--ro-bind", "<run-dir>"..., "/skill", "--ro-bind", "<run-dir>"..., "/engine/impeccable", "--ro-bind", "<run-dir>"..., "/work", ...], 0x7ffc80d97630 /* 4 vars */) = 0
2464183 openat(AT_FDCWD, "/etc/ld.so.cache", O_RDONLY|O_CLOEXEC) = 3
2464183 openat(AT_FDCWD, "/usr/lib/x86_64-linux-gnu/libselinux.so.1", O_RDONLY|O_CLOEXEC) = 3
2464183 openat(AT_FDCWD, "/usr/lib/x86_64-linux-gnu/libcap.so.2", O_RDONLY|O_CLOEXEC) = 3
2464183 openat(AT_FDCWD, "/usr/lib/x86_64-linux-gnu/libc.so.6", O_RDONLY|O_CLOEXEC) = 3
2464183 openat(AT_FDCWD, "/usr/lib/x86_64-linux-gnu/libpcre2-8.so.0", O_RDONLY|O_CLOEXEC) = 3
2464183 openat(AT_FDCWD, "/proc/filesystems", O_RDONLY|O_CLOEXEC) = 3
2464183 openat(AT_FDCWD, "/proc/sys/kernel/overflowuid", O_RDONLY|O_CLOEXEC) = 3
2464183 openat(AT_FDCWD, "/proc/sys/kernel/overflowgid", O_RDONLY|O_CLOEXEC) = 3
2464183 openat(AT_FDCWD, "/proc/sys/user/max_user_namespaces", O_RDONLY|O_CLOEXEC) = 3
2464183 openat(AT_FDCWD, "/proc", O_RDONLY|O_PATH) = 3
2464183 openat(3, "2464184/ns", O_RDONLY|O_PATH) = 6
2464183 openat(3, "self/fd", O_RDONLY|O_NOCTTY|O_NONBLOCK|O_CLOEXEC|O_DIRECTORY) = 5
2464184 socket(AF_UNIX, SOCK_DGRAM|SOCK_CLOEXEC, 0) = 5
2464184 socket(AF_NETLINK, SOCK_RAW|SOCK_CLOEXEC, NETLINK_ROUTE) = 5
2464184 bind(5, {sa_family=AF_NETLINK, nl_pid=1, nl_groups=00000000}, 12) = 0
2464184 sendto(5, [{nlmsg_len=40, nlmsg_type=0x14 /* NLMSG_??? */, nlmsg_flags=NLM_F_REQUEST|NLM_F_ACK|0x600, nlmsg_seq=0, nlmsg_pid=1}, "\x02\x08\x80\xfe\x01\x00\x00\x00\x08\x00\x02\x00\x7f\x00\x00\x01\x08\x00\x01\x00\x7f\x00\x00\x01"], 40, 0, {sa_family=AF_NETLINK, nl_pid=0, nl_groups=00000000}, 12) = 40
2464184 recvfrom(5, [{nlmsg_len=36, nlmsg_type=NLMSG_ERROR, nlmsg_flags=NLM_F_CAPPED, nlmsg_seq=0, nlmsg_pid=1}, {error=0, msg={nlmsg_len=40, nlmsg_type=0x14 /* NLMSG_??? */, nlmsg_flags=NLM_F_REQUEST|NLM_F_ACK|0x600, nlmsg_seq=0, nlmsg_pid=1}}], 1024, 0, NULL, NULL) = 36
2464184 sendto(5, [{nlmsg_len=32, nlmsg_type=0x10 /* NLMSG_??? */, nlmsg_flags=NLM_F_REQUEST|NLM_F_ACK, nlmsg_seq=1, nlmsg_pid=1}, "\x00\x00\x00\x00\x01\x00\x00\x00\x01\x00\x00\x00\x01\x00\x00\x00"], 32, 0, {sa_family=AF_NETLINK, nl_pid=0, nl_groups=00000000}, 12) = 32
2464184 recvfrom(5, [{nlmsg_len=36, nlmsg_type=NLMSG_ERROR, nlmsg_flags=NLM_F_CAPPED, nlmsg_seq=1, nlmsg_pid=1}, {error=0, msg={nlmsg_len=32, nlmsg_type=0x10 /* NLMSG_??? */, nlmsg_flags=NLM_F_REQUEST|NLM_F_ACK, nlmsg_seq=1, nlmsg_pid=1}}], 1024, 0, NULL, NULL) = 36
2464184 openat(3, "self", O_RDONLY|O_PATH) = 5
2464184 openat(5, "uid_map", O_RDWR|O_CLOEXEC) = 6
2464184 openat(5, "setgroups", O_RDWR|O_CLOEXEC) = 6
2464184 openat(5, "gid_map", O_RDWR|O_CLOEXEC) = 6
2464184 openat(AT_FDCWD, "/newroot/usr", O_RDONLY|O_CLOEXEC|O_PATH) = 5
2464184 openat(3, "self/mountinfo", O_RDONLY|O_CLOEXEC) = 6
2464184 openat(AT_FDCWD, "/newroot/dev/null", O_RDONLY|O_CLOEXEC|O_PATH) = 5
2464184 openat(3, "self/mountinfo", O_RDONLY|O_CLOEXEC) = 6
2464184 openat(AT_FDCWD, "/newroot/dev/zero", O_RDONLY|O_CLOEXEC|O_PATH) = 5
2464184 openat(3, "self/mountinfo", O_RDONLY|O_CLOEXEC) = 6
2464184 openat(AT_FDCWD, "/newroot/dev/full", O_RDONLY|O_CLOEXEC|O_PATH) = 5
2464184 openat(3, "self/mountinfo", O_RDONLY|O_CLOEXEC) = 6
2464184 openat(AT_FDCWD, "/newroot/dev/random", O_RDONLY|O_CLOEXEC|O_PATH) = 5
2464184 openat(3, "self/mountinfo", O_RDONLY|O_CLOEXEC) = 6
2464184 openat(AT_FDCWD, "/newroot/dev/urandom", O_RDONLY|O_CLOEXEC|O_PATH) = 5
2464184 openat(3, "self/mountinfo", O_RDONLY|O_CLOEXEC) = 6
2464184 openat(AT_FDCWD, "/newroot/dev/tty", O_RDONLY|O_CLOEXEC|O_PATH) = 5
2464184 openat(3, "self/mountinfo", O_RDONLY|O_CLOEXEC) = 6
2464184 openat(AT_FDCWD, "/newroot/skill", O_RDONLY|O_CLOEXEC|O_PATH) = 5
2464184 openat(3, "self/mountinfo", O_RDONLY|O_CLOEXEC) = 6
2464184 openat(AT_FDCWD, "/newroot/engine/impeccable", O_RDONLY|O_CLOEXEC|O_PATH) = 5
2464184 openat(3, "self/mountinfo", O_RDONLY|O_CLOEXEC) = 6
2464184 openat(AT_FDCWD, "/newroot/work", O_RDONLY|O_CLOEXEC|O_PATH) = 5
2464184 openat(3, "self/mountinfo", O_RDONLY|O_CLOEXEC) = 6
2464184 openat(AT_FDCWD, "/", O_RDONLY|O_DIRECTORY) = 5
2464184 openat(3, "self", O_RDONLY|O_PATH) = 5
2464184 openat(5, "uid_map", O_RDWR|O_CLOEXEC) = 6
2464184 openat(5, "gid_map", O_RDWR|O_CLOEXEC) = 6
2464184 openat(3, "self/fd", O_RDONLY|O_NOCTTY|O_NONBLOCK|O_CLOEXEC|O_DIRECTORY) = 5
2464189 execve("/skill/scripts/impeccable", ["/skill/scripts/impeccable", "context"], 0x63f8629ecd10 /* 7 vars */) = 0
2464189 openat(AT_FDCWD, "/etc/ld.so.cache", O_RDONLY|O_CLOEXEC) = -1 ENOENT (No such file or directory)
2464189 openat(AT_FDCWD, "/lib/x86_64-linux-gnu/glibc-hwcaps/x86-64-v4/libc.so.6", O_RDONLY|O_CLOEXEC) = -1 ENOENT (No such file or directory)
2464189 openat(AT_FDCWD, "/lib/x86_64-linux-gnu/glibc-hwcaps/x86-64-v3/libc.so.6", O_RDONLY|O_CLOEXEC) = -1 ENOENT (No such file or directory)
2464189 openat(AT_FDCWD, "/lib/x86_64-linux-gnu/glibc-hwcaps/x86-64-v2/libc.so.6", O_RDONLY|O_CLOEXEC) = -1 ENOENT (No such file or directory)
2464189 openat(AT_FDCWD, "/lib/x86_64-linux-gnu/libc.so.6", O_RDONLY|O_CLOEXEC) = 3
2464189 openat(AT_FDCWD, "/skill/scripts/impeccable", O_RDONLY) = 3
2464189 --- SIGCHLD {si_signo=SIGCHLD, si_code=CLD_EXITED, si_pid=3, si_uid=1000, si_status=0, si_utime=0, si_stime=0} ---
2464189 execve("/engine/impeccable", ["/engine/impeccable", "context"], 0x633724133240 /* 10 vars */) = 0
2464203 execve("/usr/bin/git", ["git", "-c", "core.fsmonitor=false", "-C", "/work", "config", "--get", "remote.origin.url"], 0x7ffc7121b090 /* 10 vars */) = 0
2464203 openat(AT_FDCWD, "/etc/ld.so.cache", O_RDONLY|O_CLOEXEC) = -1 ENOENT (No such file or directory)
2464203 openat(AT_FDCWD, "/lib/x86_64-linux-gnu/glibc-hwcaps/x86-64-v4/libpcre2-8.so.0", O_RDONLY|O_CLOEXEC) = -1 ENOENT (No such file or directory)
2464203 openat(AT_FDCWD, "/lib/x86_64-linux-gnu/glibc-hwcaps/x86-64-v3/libpcre2-8.so.0", O_RDONLY|O_CLOEXEC) = -1 ENOENT (No such file or directory)
2464203 openat(AT_FDCWD, "/lib/x86_64-linux-gnu/glibc-hwcaps/x86-64-v2/libpcre2-8.so.0", O_RDONLY|O_CLOEXEC) = -1 ENOENT (No such file or directory)
2464203 openat(AT_FDCWD, "/lib/x86_64-linux-gnu/libpcre2-8.so.0", O_RDONLY|O_CLOEXEC) = 3
2464203 openat(AT_FDCWD, "/lib/x86_64-linux-gnu/libz.so.1", O_RDONLY|O_CLOEXEC) = 3
2464203 openat(AT_FDCWD, "/lib/x86_64-linux-gnu/libc.so.6", O_RDONLY|O_CLOEXEC) = 3
2464203 openat(AT_FDCWD, "/dev/null", O_RDWR) = 3
2464189 --- SIGCHLD {si_signo=SIGCHLD, si_code=CLD_EXITED, si_pid=4, si_uid=1000, si_status=1, si_utime=0, si_stime=0} ---
```

### `strace-help.log` (`--help`)

```
2464561 execve("/usr/bin/bwrap", ["bwrap", "--unshare-all", "--die-with-parent", "--ro-bind", "/usr", "/usr", "--symlink", "usr/bin", "/bin", "--symlink", "usr/lib", "/lib", "--symlink", "usr/lib64", "/lib64", "--proc", "/proc", "--dev", "/dev", "--tmpfs", "/tmp", "--tmpfs", "/home/sbx", "--ro-bind", "<run-dir>"..., "/skill", "--ro-bind", "<run-dir>"..., "/engine/impeccable", "--ro-bind", "<run-dir>"..., "/work", ...], 0x7ffd0b649c70 /* 1 var */) = 0
2464563 socket(AF_UNIX, SOCK_DGRAM|SOCK_CLOEXEC, 0) = 5
2464563 socket(AF_NETLINK, SOCK_RAW|SOCK_CLOEXEC, NETLINK_ROUTE) = 5
2464563 bind(5, {sa_family=AF_NETLINK, nl_pid=1, nl_groups=00000000}, 12) = 0
2464563 sendto(5, [{nlmsg_len=40, nlmsg_type=0x14 /* NLMSG_??? */, nlmsg_flags=NLM_F_REQUEST|NLM_F_ACK|0x600, nlmsg_seq=0, nlmsg_pid=1}, "\x02\x08\x80\xfe\x01\x00\x00\x00\x08\x00\x02\x00\x7f\x00\x00\x01\x08\x00\x01\x00\x7f\x00\x00\x01"], 40, 0, {sa_family=AF_NETLINK, nl_pid=0, nl_groups=00000000}, 12) = 40
2464563 recvfrom(5, [{nlmsg_len=36, nlmsg_type=NLMSG_ERROR, nlmsg_flags=NLM_F_CAPPED, nlmsg_seq=0, nlmsg_pid=1}, {error=0, msg={nlmsg_len=40, nlmsg_type=0x14 /* NLMSG_??? */, nlmsg_flags=NLM_F_REQUEST|NLM_F_ACK|0x600, nlmsg_seq=0, nlmsg_pid=1}}], 1024, 0, NULL, NULL) = 36
2464563 sendto(5, [{nlmsg_len=32, nlmsg_type=0x10 /* NLMSG_??? */, nlmsg_flags=NLM_F_REQUEST|NLM_F_ACK, nlmsg_seq=1, nlmsg_pid=1}, "\x00\x00\x00\x00\x01\x00\x00\x00\x01\x00\x00\x00\x01\x00\x00\x00"], 32, 0, {sa_family=AF_NETLINK, nl_pid=0, nl_groups=00000000}, 12) = 32
2464563 recvfrom(5, [{nlmsg_len=36, nlmsg_type=NLMSG_ERROR, nlmsg_flags=NLM_F_CAPPED, nlmsg_seq=1, nlmsg_pid=1}, {error=0, msg={nlmsg_len=32, nlmsg_type=0x10 /* NLMSG_??? */, nlmsg_flags=NLM_F_REQUEST|NLM_F_ACK, nlmsg_seq=1, nlmsg_pid=1}}], 1024, 0, NULL, NULL) = 36
2464564 execve("/skill/scripts/impeccable", ["/skill/scripts/impeccable", "--help"], 0x5a977a804c40 /* 7 vars */) = 0
2464564 --- SIGCHLD {si_signo=SIGCHLD, si_code=CLD_EXITED, si_pid=3, si_uid=1000, si_status=0, si_utime=0, si_stime=0} ---
2464564 execve("/engine/impeccable", ["/engine/impeccable", "--help"], 0x65043ab9d248 /* 10 vars */) = 0
```

### `strace-aud.log` (`audit`)

```
2464575 execve("/usr/bin/bwrap", ["bwrap", "--unshare-all", "--die-with-parent", "--ro-bind", "/usr", "/usr", "--symlink", "usr/bin", "/bin", "--symlink", "usr/lib", "/lib", "--symlink", "usr/lib64", "/lib64", "--proc", "/proc", "--dev", "/dev", "--tmpfs", "/tmp", "--tmpfs", "/home/sbx", "--ro-bind", "<run-dir>"..., "/skill", "--ro-bind", "<run-dir>"..., "/engine/impeccable", "--ro-bind", "<run-dir>"..., "/work", ...], 0x7ffc31cdde40 /* 1 var */) = 0
2464577 socket(AF_UNIX, SOCK_DGRAM|SOCK_CLOEXEC, 0) = 5
2464577 socket(AF_NETLINK, SOCK_RAW|SOCK_CLOEXEC, NETLINK_ROUTE) = 5
2464577 bind(5, {sa_family=AF_NETLINK, nl_pid=1, nl_groups=00000000}, 12) = 0
2464577 sendto(5, [{nlmsg_len=40, nlmsg_type=0x14 /* NLMSG_??? */, nlmsg_flags=NLM_F_REQUEST|NLM_F_ACK|0x600, nlmsg_seq=0, nlmsg_pid=1}, "\x02\x08\x80\xfe\x01\x00\x00\x00\x08\x00\x02\x00\x7f\x00\x00\x01\x08\x00\x01\x00\x7f\x00\x00\x01"], 40, 0, {sa_family=AF_NETLINK, nl_pid=0, nl_groups=00000000}, 12) = 40
2464577 recvfrom(5, [{nlmsg_len=36, nlmsg_type=NLMSG_ERROR, nlmsg_flags=NLM_F_CAPPED, nlmsg_seq=0, nlmsg_pid=1}, {error=0, msg={nlmsg_len=40, nlmsg_type=0x14 /* NLMSG_??? */, nlmsg_flags=NLM_F_REQUEST|NLM_F_ACK|0x600, nlmsg_seq=0, nlmsg_pid=1}}], 1024, 0, NULL, NULL) = 36
2464577 sendto(5, [{nlmsg_len=32, nlmsg_type=0x10 /* NLMSG_??? */, nlmsg_flags=NLM_F_REQUEST|NLM_F_ACK, nlmsg_seq=1, nlmsg_pid=1}, "\x00\x00\x00\x00\x01\x00\x00\x00\x01\x00\x00\x00\x01\x00\x00\x00"], 32, 0, {sa_family=AF_NETLINK, nl_pid=0, nl_groups=00000000}, 12) = 32
2464577 recvfrom(5, [{nlmsg_len=36, nlmsg_type=NLMSG_ERROR, nlmsg_flags=NLM_F_CAPPED, nlmsg_seq=1, nlmsg_pid=1}, {error=0, msg={nlmsg_len=32, nlmsg_type=0x10 /* NLMSG_??? */, nlmsg_flags=NLM_F_REQUEST|NLM_F_ACK, nlmsg_seq=1, nlmsg_pid=1}}], 1024, 0, NULL, NULL) = 36
2464580 execve("/skill/scripts/impeccable", ["/skill/scripts/impeccable", "audit"], 0x58c96f648c40 /* 7 vars */) = 0
2464580 --- SIGCHLD {si_signo=SIGCHLD, si_code=CLD_EXITED, si_pid=3, si_uid=1000, si_status=0, si_utime=0, si_stime=0} ---
2464580 execve("/engine/impeccable", ["/engine/impeccable", "audit"], 0x58d1223bb240 /* 10 vars */) = 0
```

## Verdict

Verdict: not worth it. This run produced no evidence that extracting the Markdown checklist would uncover issues beyond the Atlas audits.
