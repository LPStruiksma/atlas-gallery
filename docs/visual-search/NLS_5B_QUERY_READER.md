# NLS-5B query reader research

Refs #1311. This attempt stopped before acquisition because the host cannot
reach either permitted public model source. The exact preflight record is in
[`preflight.json`](results/nls5/query_reader/preflight.json). No checkpoint,
export, runtime, or new dependency was acquired, so their licences and hashes
could not be verified and neither Qwen3 nor SmolLM3 is admitted. The reader,
prompts, parser, and retrieval experiment are therefore **unmeasured**.

The host itself was adequate (Python 3.12.13, 3 x86-64 CPUs, 17 GiB RAM, 28 GiB
free disk), and the six frozen NLS-5A result files match the committed SHA-256
digests reproduced in the preflight record. Those inputs retain #1310's
independent #1367 reproduction, but they do not substitute for a reader run.

Consequently there are no parser-fidelity, P@10, R@50, nDCG@10,
hard-negative, paired-delta, uncertainty, reader-only, reader-plus-crop,
candidate-recall, latency, size, licence, or S24+ cost results to report. No
prompts were frozen, no generated facets were accepted, and no verdict is
made. A later run must restart at licence/hash verification before download,
then preserve negation and fall back to the deterministic EN/NL rules on an
invalid reader output as specified by #1311.
