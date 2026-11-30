# NLS-5A — shared retrieval baseline and person clothing crops

Status: blocked host checkpoint (2026-11-30); all NLS-5A retrieval and crop metrics are **UNMEASURED**. This is not a completion claim.

Scope and acceptance: [#1310](https://github.com/LPStruiksma/atlas-gallery/issues/1310). Prior host acquisition failure: [record](https://github.com/LPStruiksma/atlas-gallery/issues/1310#issuecomment-7273392274). The baseline must be pinned and independently reproducible; historical NLS-0 results cannot substitute for a new run or NLS-2A scoring. See [NLS-2A contract](NLS_2A_RERANK_CONTRACT.md).

Before acquisition, establish host capacity and lawful pinned public sources. If unavailable, record the exact blocker and keep all new metrics unmeasured. No personal media, raw images, model weights, paid compute or protected workflow changes.

## Seat preflight

The requested parent was present exactly: `git rev-parse HEAD` returned `14ccb0152e07cdc992a4d4349a4d5cc0759bfcc8` before any work. The host otherwise has enough capacity to attempt the study: `python3 --version` returned `Python 3.12.13`; `nproc` returned `3`; `free -h` reported 17 GiB RAM total, 16 GiB available and no swap; and `df -h . /tmp` reported 28 GiB free. The existing Python environment has none of `numpy`, `torch`, `transformers`, `sentence_transformers`, `PIL`, `cv2`, `datasets`, `huggingface_hub`, `scipy` or `sklearn` importable.

Acquisition is blocked by the seat's outbound proxy, not by DNS. `getent ahostsv4 github.com raw.githubusercontent.com huggingface.co` returned addresses, but HTTPS requests to both GitHub and Hugging Face failed before reaching the origin with `curl: (56) CONNECT tunnel failed, response 403`; `git ls-remote https://github.com/LPStruiksma/autodev.git HEAD` failed with the same proxy response. Direct requests for live autodev instructions and the GitHub API copy of #1310 returned HTTP 403. Consequently this seat could not read the live rulebook and full acceptance/Touches list, install the absent dependencies, or acquire and hash the pinned lawful model and public dataset sources. No credentials, alternate mirrors, private data, personal media, weights, paid service or cloud inference were used.

This is a hard stop for measurement. In particular, no NLS-0 replay, new >=30-query outfit/action slice, plain-int8 cosine baseline, exact NLS-2A scoring-parity run, person-crop comparison, coverage or recall-ceiling calculation, language/kind breakdown, uncertainty estimate, or runtime/cost measurement was performed. Historical figures in [NLS-0](NLS_0_TEXT_FEASIBILITY.md) remain prior evidence only and are not copied forward as NLS-5A results.

## Reproduce the blocker

```text
python3 --version
python3 -c "from importlib.util import find_spec; print({n: bool(find_spec(n)) for n in ('numpy','torch','transformers','sentence_transformers','PIL','cv2','datasets','huggingface_hub','scipy','sklearn')})"
getent ahostsv4 github.com raw.githubusercontent.com huggingface.co
curl --fail --location --max-time 20 https://raw.githubusercontent.com/LPStruiksma/autodev/main/AGENTS.md
curl --fail --location --max-time 20 https://api.github.com/repos/LPStruiksma/atlas-gallery/issues/1310
curl --fail --location --max-time 20 https://huggingface.co
git ls-remote https://github.com/LPStruiksma/autodev.git HEAD
```

Resume only on a seat that can read live `main` and #1310 and reach the issue-pinned lawful sources. That seat must freeze source revisions, licences and SHA-256 hashes before acquisition, then publish the exact commands and artifact hashes with the requested paired metrics. Until that succeeds, every new NLS-5A metric remains **UNMEASURED**.
