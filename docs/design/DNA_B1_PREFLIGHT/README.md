# DNA-B1: clear all exact duplicates in one go

Drawings for [#1198](https://github.com/LPStruiksma/atlas-gallery/issues/1198), before anything is built. They replace the first set, which the [design check of 9 December](https://github.com/LPStruiksma/atlas-gallery/issues/1198#issuecomment-7569416903) refused. Stock photos and invented files; no app code, no Android run.

![Exact copies, the review, one group open, between two questions of Android, and done. Light above, dark below.](overview.webp)

## The way through it

| Step | Taps | Back |
|---|---|---|
| [Exact copies](frames/populated-tall-light-100-top.webp) gets one line and one button under its headline: how many extra copies, how large, **Clear all duplicates**. The rest of the page stays as it is on `main`. | 1 | Clean up |
| [The review](frames/review-tall-light-100-top.webp) is one page with every group once. The photo in front is the one that stays; a tap [opens the group](frames/expanded-tall-light-100-top.webp). The total and both buttons never leave the screen. | 1 on **Move to Trash** | Exact copies, nothing changed |
| [Checking](frames/checking-tall-light-100-top.webp): Atlas reads the files again. | 0 | The same as Cancel |
| Android asks. That window is Android's own and is not drawn. Above 200 files it asks again, and [in between](frames/between-tall-light-100-top.webp) Atlas checks what is left. | 1 each time | No to Android |
| [The outcome](frames/complete-tall-light-100-top.webp). **Done** goes to Exact copies with fresh counts, at the same place in the list where that group still exists, else at the nearest one ([48 left](frames/returned-tall-light-100-top.webp), [nothing left](frames/all-protected-tall-light-100-top.webp)). | 1 | The same as Done |

248 files take two taps in Atlas, two in Android, and Done.

## Choices

- **One row per group.** 248 files are 125 rows, not 248. Slivers of the same photo behind the front one say that there are more.
- **The same tile as on Exact copies.** The corner leaves a copy out, the name keeps that one instead. So a tile behaves the same on both pages. [One left out](frames/left-out-tall-light-100-strip.webp), [all left out](frames/all-left-out-tall-light-100-top.webp) (then Move to Trash is off). The goal lead put this in scope, [with its limits](https://github.com/LPStruiksma/atlas-gallery/issues/1198#issuecomment-8299270710).
- **Three marks in the corner, each with its word under the name.** Going: the lapis sphere with its white ring. Kept: a white bookmark on black. Protected: a white shield on black. Only the sphere, or its empty ring, can be tapped.
- **Another keeper frees nobody.** [Here](frames/changed-keeper-tall-light-100-strip.webp) the third copy is kept. Both favourites stay protected, so 38 go instead of 39.
- **The total says files and size, never space won.** Files in Trash still take room.
- **Every outcome leads with what is true now:** "200 of 248 in Trash", then what did not move and why, each with its photos.
- **Words that are on `main` stay**, with one exception: a group without anything to gain now reads "up to 0 KB to free"; the drawing says "nothing to clear".

## For the build

- Review, progress and outcome are one `AtlasToolPage` without the slab, with a pinned bar. Header line: `atlasHeadlineSecondaryStyle` in ink, then `AtlasToolPrimary`. Group row: `atlasToolNameStyle` and `bodyMedium`. Tiles: `Copy` and `Photos` of `PhotoDnaReviewScreen.kt`, with the two new marks in the review only. Progress: `AtlasLoadingArc` at 48 dp with the `rule` colour as track.
- Group rows are lazy. A large group is a sideways `LazyRow`, as now.
- **"So far"** follows `moreCopies`: in the header and as one line in the review. **"Selected access only"** is the line of Clean up. Similar photos never gets the button.
- **Android 10** cannot move to Trash: no button; the line reads "Moving to Trash needs Android 11 or newer."
- **Protected** covers favourites, copies the user kept, people and protected folders. Groups in which nothing can go are not in the list; the last line of the review [counts them](frames/review-tall-light-100-end.webp).
- **After Move to Trash nothing can be changed.** A new copy found later waits for the next time. Leaving the page, a restart or an answer that belongs to another round stops it; files already in Trash stay there.
- **One question for Android** says nothing about asking; two say "Android will ask twice."; more say "Android will ask 3 times."
- **Uncertain** counts only files whose place could not be read back. Files seen in Pictures count as not moved. Open Trash goes to Trash; Back returns to this outcome.

Why it stopped, in words for each `StopCause`. `{name}` is the file; its photo is shown where it can still be read. The raw cause and URI go to the log unchanged.

| Cause | Line |
|---|---|
| `KEEPER_MISSING` | {name} is a copy to keep, and it is gone. Atlas stopped. |
| `KEEPER_CHANGED` | {name} is a copy to keep, and it changed after you looked at it. Atlas stopped. |
| `MEMBER_MISSING` | {name} is gone. Atlas stopped. |
| `REVISION_CHANGED`, `SIZE_CHANGED`, `DIGEST_CHANGED` | {name} changed after you looked at it. Atlas stopped. |
| `COPY_PROTECTED` | {name} is protected now. Atlas stopped. |
| `SCOPE_CHANGED` | Your photos or Atlas's access to them changed. Atlas stopped. |
| `DUPLICATE_LIVE_URI`, `INVALID_CONFIRMATION` | Atlas could not match the files with your review. Atlas stopped. |
| A file that cannot be read | {name} could not be read. Atlas stopped. |

**TalkBack.** Header: one heading "248 extra copies, 1.1 GB", then the button. Review: back, heading, the lines, then one stop per group ("39 copies go to Trash. Keeps 20261201_112451.jpg. 1 protected copy stays. Collapsed"), then the total, Cancel, Move to Trash. In an open group each corner is a checkbox ("Select 20261201_112451(1).jpg, selected") and each name a button ("Keep …"); kept and protected corners are read as a state, not as a control. The total is a polite live region. The checking line is read when it starts, not for every file. An outcome's headline is read by itself once. The slivers and the photo strips are decoration.

## The refused points, one by one

| Was | Now |
|---|---|
| 3. Drawn mountains, outcomes as text on an empty page | Stock photos on every state that has files. Outcomes show photos of what moved and of what did not. |
| 3. Fixture names such as "Copy B01" | File names as a phone writes them. |
| 4. Request sizes and scroll instructions | Gone. "Android will ask twice." is what is left. |
| 5. A check badge instead of the sphere; kept and protected only in words | The sphere with its 2 dp white ring, and a mark for each of the other two. |
| 5. 248 rows | One row per group, which opens. |
| 6. Dark and 200% only here and there | All 21 states in light and dark, at 100% and 200%, upright and on its side. |
| 6. The title changed to "Trash" without a way there | The same page to the end; the table above says where Done goes. |
| 8. System font | The two Funnel fonts of the app. |
| 8. 200% as twice every size | The table of Android 14 ([source](https://cs.android.com/android/platform/superproject/main/+/main:frameworks/base/core/java/android/content/res/FontScaleConverterFactory.java)): 14 becomes 26, 15 becomes 27, 32 becomes 38.9. |

## The files behind the numbers

The [generator](generate.js) makes the files, follows the rules of `CurationReviewPlan` and `PhotoDnaBulkPlan.freeze`, and counts every number from them; the [manifest](manifest.json) has the sums.

- 126 groups. One of 41 copies with two favourites: 1 kept, 1 more protected, 39 go. 85 groups of three: 170 go. 39 groups of two: 39 go. One group of two favourites: nothing goes, so the review lists 125.
- 39 + 170 + 39 = 248 files, 1,095,331,000 bytes, shown as 1.1 GB. Rounds of 200 and 48.
- The check reads 374 files: all 376 less the 2 of the group that stays as it is.
- After a stop at 200, 46 groups are left: 44 with the 48 files, and the 2 that are protected.
- In the uncertain state 30 of the last 48 are seen in Trash, so 230, and 18 are not.

## Sources

- [Editorial](../EDITORIAL.md) and [One Atlas](../ONE_ATLAS.md), and `PhotoDnaReviewScreen.kt`, `AtlasToolPage.kt` and `AtlasTokens.kt` at `dab0167c` for sizes, colours and words. The corner marks for kept and protected are new.
- Photos: the Lorem Picsum stock that is already [in this repository](../one14-fold-frames/README.md), [Unsplash licence](https://unsplash.com/license).
- S24+ at 450 dpi: 384 × 832 dp. 36 dp for the status bar, 24 dp kept free for the gesture line.

## Checking it

`NODE_PATH=$(npm root -g) node docs/design/DNA_B1_PREFLIGHT/generate.js` needs Playwright with Chromium and takes about a minute. It stops when a text is cut off, a target is under 48 dp, a button stands in the gesture area, a font or photo is missing, or words of a progress or outcome page appear whole in no frame.

These are drawings: they show no real Android text layout, touch, TalkBack, consent or Trash. The build owes those on the emulator.

## Frame index

### Portrait, 1080 × 2340

| State | Light | Dark | Light, 200% | Dark, 200% | What it shows |
|---|---|---|---|---|---|
| populated | [top](frames/populated-tall-light-100-top.webp) | [top](frames/populated-tall-dark-100-top.webp) | [top](frames/populated-tall-light-200-top.webp) | [top](frames/populated-tall-dark-200-top.webp) | Exact copies with the new action. Back to Clean up. |
| single | [top](frames/single-tall-light-100-top.webp) | [top](frames/single-tall-dark-100-top.webp) | [top](frames/single-tall-light-200-top.webp) | [top](frames/single-tall-dark-200-top.webp) | One group. No group count, as on main. |
| partial | [top](frames/partial-tall-light-100-top.webp) | [top](frames/partial-tall-dark-100-top.webp) | [top](frames/partial-tall-light-200-top.webp) | [top](frames/partial-tall-dark-200-top.webp) | Files wait for another look, so every count says so far. |
| limited | [top](frames/limited-tall-light-100-top.webp) | [top](frames/limited-tall-dark-100-top.webp) | [top](frames/limited-tall-light-200-top.webp) | [top](frames/limited-tall-dark-200-top.webp) | Atlas sees only the photos somebody chose. Same words as on Clean up. |
| empty | [top](frames/empty-tall-light-100-top.webp) | [top](frames/empty-tall-dark-100-top.webp) | [top](frames/empty-tall-light-200-top.webp) | [top](frames/empty-tall-dark-200-top.webp) | No copies at all. The line that is on main. |
| all-protected | [top](frames/all-protected-tall-light-100-top.webp) | [top](frames/all-protected-tall-dark-100-top.webp) | [top](frames/all-protected-tall-light-200-top.webp) | [top](frames/all-protected-tall-dark-200-top.webp) | Copies, but none that may go. No button. Also where Done leads after everything moved. |
| review | [top](frames/review-tall-light-100-top.webp) [end](frames/review-tall-light-100-end.webp) | [top](frames/review-tall-dark-100-top.webp) [end](frames/review-tall-dark-100-end.webp) | [top](frames/review-tall-light-200-top.webp) [end](frames/review-tall-light-200-end.webp) | [top](frames/review-tall-dark-200-top.webp) [end](frames/review-tall-dark-200-end.webp) | Every group once. The total and both buttons stay in view. |
| review-partial | [top](frames/review-partial-tall-light-100-top.webp) | [top](frames/review-partial-tall-dark-100-top.webp) | [top](frames/review-partial-tall-light-200-top.webp) | [top](frames/review-partial-tall-dark-200-top.webp) | The same review while files are still waiting. |
| expanded | [top](frames/expanded-tall-light-100-top.webp) [strip](frames/expanded-tall-light-100-strip.webp) | [top](frames/expanded-tall-dark-100-top.webp) [strip](frames/expanded-tall-dark-100-strip.webp) | [top](frames/expanded-tall-light-200-top.webp) [open](frames/expanded-tall-light-200-open.webp) [strip](frames/expanded-tall-light-200-strip.webp) | [top](frames/expanded-tall-dark-200-top.webp) [open](frames/expanded-tall-dark-200-open.webp) [strip](frames/expanded-tall-dark-200-strip.webp) | The large group open: kept, protected, selected. The strip moves sideways. |
| changed-keeper | [top](frames/changed-keeper-tall-light-100-top.webp) [strip](frames/changed-keeper-tall-light-100-strip.webp) | [top](frames/changed-keeper-tall-dark-100-top.webp) [strip](frames/changed-keeper-tall-dark-100-strip.webp) | [top](frames/changed-keeper-tall-light-200-top.webp) [open](frames/changed-keeper-tall-light-200-open.webp) [strip](frames/changed-keeper-tall-light-200-strip.webp) | [top](frames/changed-keeper-tall-dark-200-top.webp) [open](frames/changed-keeper-tall-dark-200-open.webp) [strip](frames/changed-keeper-tall-dark-200-strip.webp) | Another copy is kept. Both favourites stay protected, so 247 files go. |
| left-out | [top](frames/left-out-tall-light-100-top.webp) [strip](frames/left-out-tall-light-100-strip.webp) | [top](frames/left-out-tall-dark-100-top.webp) [strip](frames/left-out-tall-dark-100-strip.webp) | [top](frames/left-out-tall-light-200-top.webp) [open](frames/left-out-tall-light-200-open.webp) [strip](frames/left-out-tall-light-200-strip.webp) | [top](frames/left-out-tall-dark-200-top.webp) [open](frames/left-out-tall-dark-200-open.webp) [strip](frames/left-out-tall-dark-200-strip.webp) | One sphere tapped off. 247 files go. |
| all-left-out | [top](frames/all-left-out-tall-light-100-top.webp) [strip](frames/all-left-out-tall-light-100-strip.webp) | [top](frames/all-left-out-tall-dark-100-top.webp) [strip](frames/all-left-out-tall-dark-100-strip.webp) | [top](frames/all-left-out-tall-light-200-top.webp) [open](frames/all-left-out-tall-light-200-open.webp) [strip](frames/all-left-out-tall-light-200-strip.webp) | [top](frames/all-left-out-tall-dark-200-top.webp) [open](frames/all-left-out-tall-dark-200-open.webp) [strip](frames/all-left-out-tall-dark-200-strip.webp) | Nothing chosen: Move to Trash is off. |
| checking | [top](frames/checking-tall-light-100-top.webp) | [top](frames/checking-tall-dark-100-top.webp) | [top](frames/checking-tall-light-200-top.webp) | [top](frames/checking-tall-dark-200-top.webp) | Before the first question of Android. Back is Cancel. |
| between | [top](frames/between-tall-light-100-top.webp) | [top](frames/between-tall-dark-100-top.webp) | [top](frames/between-tall-light-200-top.webp) | [top](frames/between-tall-dark-200-top.webp) | The first 200 are seen in Trash. Back is Stop. |
| cancelled-first | [top](frames/cancelled-first-tall-light-100-top.webp) | [top](frames/cancelled-first-tall-dark-100-top.webp) | [top](frames/cancelled-first-tall-light-200-top.webp) | [top](frames/cancelled-first-tall-dark-200-top.webp) | No to the first question. Done to Exact copies, same place. |
| cancelled-second | [top](frames/cancelled-second-tall-light-100-top.webp) | [top](frames/cancelled-second-tall-dark-100-top.webp) | [top](frames/cancelled-second-tall-light-200-top.webp) | [top](frames/cancelled-second-tall-dark-200-top.webp) | No to the second question. What moved stays moved. |
| check-failed-first | [top](frames/check-failed-first-tall-light-100-top.webp) | [top](frames/check-failed-first-tall-dark-100-top.webp) | [top](frames/check-failed-first-tall-light-200-top.webp) | [top](frames/check-failed-first-tall-dark-200-top.webp) | A file changed before the first question. |
| check-failed-later | [top](frames/check-failed-later-tall-light-100-top.webp) | [top](frames/check-failed-later-tall-dark-100-top.webp) | [top](frames/check-failed-later-tall-light-200-top.webp) [end](frames/check-failed-later-tall-light-200-end.webp) | [top](frames/check-failed-later-tall-dark-200-top.webp) [end](frames/check-failed-later-tall-dark-200-end.webp) | The second check fails. The photo that changed is shown. |
| unknown | [top](frames/unknown-tall-light-100-top.webp) | [top](frames/unknown-tall-dark-100-top.webp) | [top](frames/unknown-tall-light-200-top.webp) | [top](frames/unknown-tall-dark-200-top.webp) | Trash was read back: 230 seen, 18 not. Atlas asks nothing more. |
| complete | [top](frames/complete-tall-light-100-top.webp) | [top](frames/complete-tall-dark-100-top.webp) | [top](frames/complete-tall-light-200-top.webp) | [top](frames/complete-tall-dark-200-top.webp) | All seen in Trash. Done to the page without extra copies. |
| returned | [top](frames/returned-tall-light-100-top.webp) | [top](frames/returned-tall-dark-100-top.webp) | [top](frames/returned-tall-light-200-top.webp) | [top](frames/returned-tall-dark-200-top.webp) | Exact copies after Done on a stop: the 48 files that are left. |

### Landscape, 2340 × 1080

| State | Light | Dark | Light, 200% | Dark, 200% | What it shows |
|---|---|---|---|---|---|
| populated | [top](frames/populated-wide-light-100-top.webp) | [top](frames/populated-wide-dark-100-top.webp) | [top](frames/populated-wide-light-200-top.webp) | [top](frames/populated-wide-dark-200-top.webp) | Exact copies with the new action. Back to Clean up. |
| single | [top](frames/single-wide-light-100-top.webp) | [top](frames/single-wide-dark-100-top.webp) | [top](frames/single-wide-light-200-top.webp) | [top](frames/single-wide-dark-200-top.webp) | One group. No group count, as on main. |
| partial | [top](frames/partial-wide-light-100-top.webp) | [top](frames/partial-wide-dark-100-top.webp) | [top](frames/partial-wide-light-200-top.webp) | [top](frames/partial-wide-dark-200-top.webp) | Files wait for another look, so every count says so far. |
| limited | [top](frames/limited-wide-light-100-top.webp) | [top](frames/limited-wide-dark-100-top.webp) | [top](frames/limited-wide-light-200-top.webp) [action](frames/limited-wide-light-200-action.webp) | [top](frames/limited-wide-dark-200-top.webp) [action](frames/limited-wide-dark-200-action.webp) | Atlas sees only the photos somebody chose. Same words as on Clean up. |
| empty | [top](frames/empty-wide-light-100-top.webp) | [top](frames/empty-wide-dark-100-top.webp) | [top](frames/empty-wide-light-200-top.webp) | [top](frames/empty-wide-dark-200-top.webp) | No copies at all. The line that is on main. |
| all-protected | [top](frames/all-protected-wide-light-100-top.webp) | [top](frames/all-protected-wide-dark-100-top.webp) | [top](frames/all-protected-wide-light-200-top.webp) | [top](frames/all-protected-wide-dark-200-top.webp) | Copies, but none that may go. No button. Also where Done leads after everything moved. |
| review | [top](frames/review-wide-light-100-top.webp) [end](frames/review-wide-light-100-end.webp) | [top](frames/review-wide-dark-100-top.webp) [end](frames/review-wide-dark-100-end.webp) | [top](frames/review-wide-light-200-top.webp) [end](frames/review-wide-light-200-end.webp) | [top](frames/review-wide-dark-200-top.webp) [end](frames/review-wide-dark-200-end.webp) | Every group once. The total and both buttons stay in view. |
| review-partial | [top](frames/review-partial-wide-light-100-top.webp) | [top](frames/review-partial-wide-dark-100-top.webp) | [top](frames/review-partial-wide-light-200-top.webp) | [top](frames/review-partial-wide-dark-200-top.webp) | The same review while files are still waiting. |
| expanded | [top](frames/expanded-wide-light-100-top.webp) [open](frames/expanded-wide-light-100-open.webp) [strip](frames/expanded-wide-light-100-strip.webp) | [top](frames/expanded-wide-dark-100-top.webp) [open](frames/expanded-wide-dark-100-open.webp) [strip](frames/expanded-wide-dark-100-strip.webp) | [top](frames/expanded-wide-light-200-top.webp) [open](frames/expanded-wide-light-200-open.webp) [names](frames/expanded-wide-light-200-names.webp) [strip](frames/expanded-wide-light-200-strip.webp) [strip-names](frames/expanded-wide-light-200-strip-names.webp) | [top](frames/expanded-wide-dark-200-top.webp) [open](frames/expanded-wide-dark-200-open.webp) [names](frames/expanded-wide-dark-200-names.webp) [strip](frames/expanded-wide-dark-200-strip.webp) [strip-names](frames/expanded-wide-dark-200-strip-names.webp) | The large group open: kept, protected, selected. The strip moves sideways. |
| changed-keeper | [top](frames/changed-keeper-wide-light-100-top.webp) [open](frames/changed-keeper-wide-light-100-open.webp) [strip](frames/changed-keeper-wide-light-100-strip.webp) | [top](frames/changed-keeper-wide-dark-100-top.webp) [open](frames/changed-keeper-wide-dark-100-open.webp) [strip](frames/changed-keeper-wide-dark-100-strip.webp) | [top](frames/changed-keeper-wide-light-200-top.webp) [open](frames/changed-keeper-wide-light-200-open.webp) [names](frames/changed-keeper-wide-light-200-names.webp) [strip](frames/changed-keeper-wide-light-200-strip.webp) [strip-names](frames/changed-keeper-wide-light-200-strip-names.webp) | [top](frames/changed-keeper-wide-dark-200-top.webp) [open](frames/changed-keeper-wide-dark-200-open.webp) [names](frames/changed-keeper-wide-dark-200-names.webp) [strip](frames/changed-keeper-wide-dark-200-strip.webp) [strip-names](frames/changed-keeper-wide-dark-200-strip-names.webp) | Another copy is kept. Both favourites stay protected, so 247 files go. |
| left-out | [top](frames/left-out-wide-light-100-top.webp) [open](frames/left-out-wide-light-100-open.webp) [strip](frames/left-out-wide-light-100-strip.webp) | [top](frames/left-out-wide-dark-100-top.webp) [open](frames/left-out-wide-dark-100-open.webp) [strip](frames/left-out-wide-dark-100-strip.webp) | [top](frames/left-out-wide-light-200-top.webp) [open](frames/left-out-wide-light-200-open.webp) [names](frames/left-out-wide-light-200-names.webp) [strip](frames/left-out-wide-light-200-strip.webp) [strip-names](frames/left-out-wide-light-200-strip-names.webp) | [top](frames/left-out-wide-dark-200-top.webp) [open](frames/left-out-wide-dark-200-open.webp) [names](frames/left-out-wide-dark-200-names.webp) [strip](frames/left-out-wide-dark-200-strip.webp) [strip-names](frames/left-out-wide-dark-200-strip-names.webp) | One sphere tapped off. 247 files go. |
| all-left-out | [top](frames/all-left-out-wide-light-100-top.webp) [open](frames/all-left-out-wide-light-100-open.webp) [strip](frames/all-left-out-wide-light-100-strip.webp) | [top](frames/all-left-out-wide-dark-100-top.webp) [open](frames/all-left-out-wide-dark-100-open.webp) [strip](frames/all-left-out-wide-dark-100-strip.webp) | [top](frames/all-left-out-wide-light-200-top.webp) [open](frames/all-left-out-wide-light-200-open.webp) [names](frames/all-left-out-wide-light-200-names.webp) [strip](frames/all-left-out-wide-light-200-strip.webp) [strip-names](frames/all-left-out-wide-light-200-strip-names.webp) | [top](frames/all-left-out-wide-dark-200-top.webp) [open](frames/all-left-out-wide-dark-200-open.webp) [names](frames/all-left-out-wide-dark-200-names.webp) [strip](frames/all-left-out-wide-dark-200-strip.webp) [strip-names](frames/all-left-out-wide-dark-200-strip-names.webp) | Nothing chosen: Move to Trash is off. |
| checking | [top](frames/checking-wide-light-100-top.webp) [end](frames/checking-wide-light-100-end.webp) | [top](frames/checking-wide-dark-100-top.webp) [end](frames/checking-wide-dark-100-end.webp) | [top](frames/checking-wide-light-200-top.webp) [end](frames/checking-wide-light-200-end.webp) | [top](frames/checking-wide-dark-200-top.webp) [end](frames/checking-wide-dark-200-end.webp) | Before the first question of Android. Back is Cancel. |
| between | [top](frames/between-wide-light-100-top.webp) | [top](frames/between-wide-dark-100-top.webp) | [top](frames/between-wide-light-200-top.webp) | [top](frames/between-wide-dark-200-top.webp) | The first 200 are seen in Trash. Back is Stop. |
| cancelled-first | [top](frames/cancelled-first-wide-light-100-top.webp) | [top](frames/cancelled-first-wide-dark-100-top.webp) | [top](frames/cancelled-first-wide-light-200-top.webp) [end](frames/cancelled-first-wide-light-200-end.webp) | [top](frames/cancelled-first-wide-dark-200-top.webp) [end](frames/cancelled-first-wide-dark-200-end.webp) | No to the first question. Done to Exact copies, same place. |
| cancelled-second | [top](frames/cancelled-second-wide-light-100-top.webp) [mid1](frames/cancelled-second-wide-light-100-mid1.webp) | [top](frames/cancelled-second-wide-dark-100-top.webp) [mid1](frames/cancelled-second-wide-dark-100-mid1.webp) | [top](frames/cancelled-second-wide-light-200-top.webp) [mid1](frames/cancelled-second-wide-light-200-mid1.webp) [end](frames/cancelled-second-wide-light-200-end.webp) | [top](frames/cancelled-second-wide-dark-200-top.webp) [mid1](frames/cancelled-second-wide-dark-200-mid1.webp) [end](frames/cancelled-second-wide-dark-200-end.webp) | No to the second question. What moved stays moved. |
| check-failed-first | [top](frames/check-failed-first-wide-light-100-top.webp) | [top](frames/check-failed-first-wide-dark-100-top.webp) | [top](frames/check-failed-first-wide-light-200-top.webp) [end](frames/check-failed-first-wide-light-200-end.webp) | [top](frames/check-failed-first-wide-dark-200-top.webp) [end](frames/check-failed-first-wide-dark-200-end.webp) | A file changed before the first question. |
| check-failed-later | [top](frames/check-failed-later-wide-light-100-top.webp) [mid1](frames/check-failed-later-wide-light-100-mid1.webp) [end](frames/check-failed-later-wide-light-100-end.webp) | [top](frames/check-failed-later-wide-dark-100-top.webp) [mid1](frames/check-failed-later-wide-dark-100-mid1.webp) [end](frames/check-failed-later-wide-dark-100-end.webp) | [top](frames/check-failed-later-wide-light-200-top.webp) [mid1](frames/check-failed-later-wide-light-200-mid1.webp) [end](frames/check-failed-later-wide-light-200-end.webp) | [top](frames/check-failed-later-wide-dark-200-top.webp) [mid1](frames/check-failed-later-wide-dark-200-mid1.webp) [end](frames/check-failed-later-wide-dark-200-end.webp) | The second check fails. The photo that changed is shown. |
| unknown | [top](frames/unknown-wide-light-100-top.webp) [mid1](frames/unknown-wide-light-100-mid1.webp) | [top](frames/unknown-wide-dark-100-top.webp) [mid1](frames/unknown-wide-dark-100-mid1.webp) | [top](frames/unknown-wide-light-200-top.webp) [mid1](frames/unknown-wide-light-200-mid1.webp) [end](frames/unknown-wide-light-200-end.webp) | [top](frames/unknown-wide-dark-200-top.webp) [mid1](frames/unknown-wide-dark-200-mid1.webp) [end](frames/unknown-wide-dark-200-end.webp) | Trash was read back: 230 seen, 18 not. Atlas asks nothing more. |
| complete | [top](frames/complete-wide-light-100-top.webp) | [top](frames/complete-wide-dark-100-top.webp) | [top](frames/complete-wide-light-200-top.webp) [end](frames/complete-wide-light-200-end.webp) | [top](frames/complete-wide-dark-200-top.webp) [end](frames/complete-wide-dark-200-end.webp) | All seen in Trash. Done to the page without extra copies. |
| returned | [top](frames/returned-wide-light-100-top.webp) | [top](frames/returned-wide-dark-100-top.webp) | [top](frames/returned-wide-light-200-top.webp) | [top](frames/returned-wide-dark-200-top.webp) | Exact copies after Done on a stop: the 48 files that are left. |
