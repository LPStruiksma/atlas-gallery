# ATLAS Stories / Memories · Lane S (3 November 2026)

**State:** standalone read-only implementation, **not integrated or installed**. Native code is original. The Samsung Gallery 15.9.00.45 static parity research inventories ~96 classes in module.story, plus create/rename/pin, recap/slideshow, hide rules and video/BGM commands. The parity research did not behavior-test these features. The superseding Samsung-parity product program explicitly brings Stories into scope.

## Implemented

- Offline On this day (3+ accessible moments from previous years), previous calendar month recap (4+), recent favorites (4+), with deterministic bounded per-day selection; favorites are preferred as covers when present.
- Version-and-grant-scoped read-only story deck: a revoked or replaced catalog never authorizes stale UI. Inputs are an authorized host-created projection; no independent MediaStore scan.
- Optional per-date and per-URI exclusions and disable-auto-suggestions policy; user-created manual collections remain accessible by explicit choice, but any hidden/trashed or no-longer-authorized item is excluded.
- Manual story definitions resolve user order against the current catalog, and report missing items. Definitions are supplied, **not persisted** in this slice.
- Original Compose Stories card grid, empty and partial-availability states, and full-screen photo slideshow with Back, pause, previous/next, and open-in-gallery. Video entries open the existing gallery player explicitly; there is no fake video playback or music.
- Synthetic JUnit-style test cases include 150,000 fictional media, date and leap-year edges, grant revocation, hidden/trashed exclusions, deterministic output, manual ordering, cancellation and suggestion opt-outs.

- **A person through the years** (YEARS-1, #586): `YearsStoryPlanner` picks a named person's best photos of each year, `YearsFaceAlignment` lays every photo so that the face stays in one place, and `YearsPlayer` draws them for the player above. `YearsStoryHost.kt` in the host package reads the faces and joins the card to the deck; nothing is stored. An age shows only from a birth date the owner typed, which stays on the phone.
- **Level eyes in it** (#2344): a photo is turned by at most 30 degrees so that the eyes are level, and laid so that they are at one height; always with the whole frame covered, and only when the face stays whole in it. Without eyes, or with eyes that cannot be right (a profile), a photo lies as it did before, by the middle of its face. The eyes are in the face index next to the box they belong to, and go with it. The scan that finds a face sees only a part of the tilt of a small one, so `PeopleStoryEyes.kt` in the host package looks once more, from nearby, at just the photos that a Story shows: in the background run that finds faces, one photo in each batch, after all faces are found.
- **More kinds and one order** (STORY-1, #2531): `StoryLibrary` is what every source reads, a `StorySource` offers cards with a `StoryRank`, `LibraryStories.kt` holds the sources for dates and positions, and `arrangeStories` puts everything in order. The rules, and how to add a source, are in [docs/product/STORIES.md](../../../../../../../../docs/product/STORIES.md).
- **The same table, every year** (TABLE-1, #2413): `TableYearsPlanner` finds a gathering that comes back around one date, with three named people or more in three years or more, and `TableYearsPage` draws it: years down, people across, everybody always in one column. `TableYearsHost.kt` in the host package hands the planner the photos on screen of the named people, joins the cards to the deck and says what of the open page may still be seen. It works only while Stories is open, runs no model, stores nothing and gives the occasion no name.

## Lane I/D/X integration contract

Lane I maps the existing immutable, authorized MediaRecord inventory to StoryMedia (content URI, effective capture instant, video, verified favorite and explicit privacy exclusions) off main thread. Pass a nonempty grant epoch and a catalogue revision that **both change whenever their relevant state changes**; treat planStories as cancellable work, never recompute it on every Compose recomposition. Pass the current grant and revision separately to AtlasStoriesScreen; do not simply reuse the deck's tokens as live state. Revalidate authorization before onOpenMedia (viewer route). No new permissions, network, file writes, MediaStore mutations or V4 face reads are needed.

Lane D/I decide navigation/tab placement, album selection handoff and final visual acceptance. Lane X owns persistent manual stories and preference migrations; Lane U/P own any reviewed-person input for later people-themed recaps. This code does not edit other lanes' files.

## Remaining gaps / evidence limits

No end-to-end installed navigation, user-facing create/rename/reorder, cover chooser, permanent hide rules, story-video export, collage, BGM licensing, cloud, Samsung proprietary hooks, S24+ screenshots, Android Compose build or emulator UI test yet. After host integration, compare navigation, animations, covers, swipe/Back, grid density and performance against Samsung Gallery using **synthetic media**. Samsung parity research descriptions are a behavioral research aid, not source to copy.
