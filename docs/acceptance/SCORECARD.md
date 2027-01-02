# The scorecard: every success criterion, measured

`criteria.json` lists the success criteria of the Atlas goals, one per line. `scripts/acceptance_scorecard.py`
answers each of them from what machines already record, so nobody has to ask Lukas how it is going.

```bash
python3 scripts/acceptance_scorecard.py --usage ../atlas-usage/usage
```

It needs a working `gh` and a checkout of the private repository `atlas-usage` (the daily upload of the
phone, see [USAGE_EXPORT.md](../perf/USAGE_EXPORT.md)). Without `--usage` the phone's lines say NOT MEASURED.
`--goal 97` prints one goal, `--json` prints data, `--runs 5` sets how many merged pull requests it reads.
This repository is public: post results, never the uploaded files.

## Reading it

| Word | Meaning |
|---|---|
| PASS, FAIL | There is a measurement, and it is or is not within the limit in `criteria.json`. |
| NOT MEASURED | There is none, or it is too old. The line says why. It is not a fail, and never a pass. |
| LUKAS | No machine can judge it. Keep this list short. |

- A journey line shows the newest run first and the runs before it after that. On a miss it names the step and
  the reason. Shards stay green when a journey misses a step, so the lines count and the colour does not.
- Pushes to main skip the emulator. The newest head with a full run stands in for main, and the first lines
  say whether its files were the same and how far main has moved since.
- The emulator uses invented photos and a debug build. The phone lines are the real library and the release.
- A pass here does not accept a milestone. What counts as acceptance is the Evaluator line of the goal, and
  that is Lukas's.

## Adding a criterion

Add a line to `criteria.json` when a goal gets a success criterion. Take the limit from the goal and write
the text so that somebody who does not know the code understands it. `measure.kind` is one of:

| Kind | Reads |
|---|---|
| `journey` | the `journey: <id> passed N/M` line of an emulator journey ([daily-journey.md](daily-journey.md)) |
| `phone-journey` | the same line in the newest speed test of the phone |
| `usage` | a timing of normal use on the phone: `action` and `field` |
| `speed` | a line of the newest speed test: `step` and `field` |
| `coverage` | how much of the library is indexed for scene search |
| `crash-free` | the days since the last crash on the phone |
| `issues` | the number of open issues with `labels` |
| `table` | the rows of a table in `docs/` that hold `pass` in `column` |
| `ci` | the emulator runs of the last merged pull requests |
| `record` | a number somebody measured by hand on a date; it expires after `days` |
| `none` | nothing yet; `reason` says what is missing |
| `lukas` | only he can judge it |

Limits are `below`, `max` or `min`. Prefer a kind that measures by itself over a `record`, and a `none` with
an honest reason over a number that stands for something else.

## Other products

The parts that are not about Atlas are the list, the four words and the rule that a missing measurement is
never a pass. Another product needs its own `criteria.json` and a reader for what its machines record.
