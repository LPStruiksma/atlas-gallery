# Which faces a small sample shows

Issue [#170](https://github.com/LPStruiksma/atlas-gallery/issues/170). Code: `featurepeople/showcase/RepresentativeFaces.kt` (the choice, pure) and `PeopleShownFaces.kt` (reads, memory, Compose).

Where a group of faces is shown by a few of them, the few are chosen instead of taken in the order of their ids (random numbers, so any face, blurred ones and strangers included). It changes what is drawn and nothing else: grouping, questions, answers and names never read it, and nothing is stored.

## The choice

1. **Clear.** The quality score of [FACE_QUALITY_V2](FACE_QUALITY_V2.md), as for the covers of named people. A photo goes before an equally good video frame; a face below the size floor and a face without a score go last.
2. **Typical.** How near the face is to the middle of the group, by the face model. The middle is taken twice, the second time without the quarter furthest away, and that quarter is only used when nothing else is left. A sharp stranger in the group therefore does not stand for it.
3. **Different.** Each next face loses points for looking like one already chosen, and more for being from the same moment (within ten minutes, or the same video).

The same faces give the same answer. Hidden photos and faces marked "not a face" come last; People home never shows a face from a hidden photo.

## Cost

One group costs at most 2,000 rows without vectors and 96 vectors (about 50 KB), whatever its size, off the main thread. The answers are kept in memory as ids, for the last 128 groups. The clearest-first order of a whole group reads rows only.

Nothing is drawn until the choice is there, so no face is replaced by a better one on screen. A group keeps its face while that face is in it.

## Where

| Place | Faces |
|---|---|
| Same person? | both sides, the next question ahead of time, and its name dialog |
| Same person?, a side opened with "+N" or a tap on a face | every face of that side, the clearest of each moment first, hidden photos last; only the pictures in view are read |
| New faces | a group's header, its Faces page (clearest of each moment first), the "Add these faces" dialog |
| People home, Needs splitting, a group's page, the question on a person's page | the one face of an unnamed group |
| Same person?, picking an existing name | that person's own cover |

Named people keep the cover of `BestShotSelector`, or the one the owner chose.
