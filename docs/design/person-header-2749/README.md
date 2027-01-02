# A person's page: a press counts while the photos come in (#2749)

Nothing looks different. The header was drawn by one part of the page while the photos were read and by another one
afterwards, and the name by one layout without its count and by another one with it. A finger that was down in that
moment lost what it was on. Now there is one header and one name from the first frame on.

![Every state, light and dark](states.webp)

Synthetic names, licensed stock photos, 1080 × 2340, from `PersonPageTopJvmTest`. The 26 pictures of that test are the
same, pixel for pixel, before and after the change.

| State | Count | Name | Back, search, ⋮ | Under the header | Held by |
|---|---|---|---|---|---|
| Reading the photos | none yet | opens Edit name or Add name | work | the loading circle | `PersonPageHeaderJvmTest` |
| The photos come while a finger is down | comes beside or under the name | the press still counts | the press still counts once | the circle goes, the grid comes | `PersonPageHeaderJvmTest`, six tests that fail without the change |
| The finger is taken away instead | | nothing opens | nothing opens | | `aPressThatIsTakenAwayDoesNothing` |
| Read | beside the name when both fit on the line | opens | work | the grid | `PersonPageTopJvmTest` |
| Read, a long name or large letters | under the name | opens | work | the grid | `PersonPageTopJvmTest` |
| Read, there are none | 0 photos | opens | work | "No photos yet", only now | `aPersonWithoutPhotosSaysSoOnlyAfterTheyAreRead` |
| Photos in their own shapes, read again | none yet | the press still counts | work | the loading circle, then the rows | `aPressWhileThePhotosInTheirOwnShapesAreReadAgainIsKeptToo` |
