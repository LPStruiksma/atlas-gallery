# Parity matrix dispatch marker (#24)

Dispatch-only branch. A `workflow_dispatch` with `ref: main` fails the
"distinct baseline and candidate" guard in build-apk.yml (candidate == main),
so this branch adds one docs-only commit on top of main so the emulator
matrix can run on main's app code. Not for merge.
