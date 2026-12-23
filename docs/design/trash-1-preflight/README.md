# TRASH-1 #1188 pre-build frames

See [`../TRASH1_PREFLIGHT.md`](../TRASH1_PREFLIGHT.md) for the state table, the answers to design preflight B1-B6 and the design choices.

Rebuild: `python3 make_frames.py frames && NODE_PATH=$(npm root -g) node render.js frames ../../../app/src/main/res/font`, then quantize the PNGs to 256 colours with Floyd-Steinberg dither (as the ORG-LIVE frames). Photos are Lorem Picsum stock (Unsplash licence): `p<id>.jpg` is Picsum id `<id>`; the other files are copies from `../org-live/photos`.
