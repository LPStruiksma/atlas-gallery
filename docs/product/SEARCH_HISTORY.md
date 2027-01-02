# Search history (FIND-3a, #182)

ATLAS remembers recent searches on the phone, because the owner asked for it ("also I'd love a search history and autocomplete option if possible", Lukas, 2026-11-15).

## What is stored

- The words of a submitted search, and the opaque keys of people picked as chips. Nothing else: no photos, thumbnails, face or image data, URIs, album ids or result lists.
- One list per search area: `global` (the Search tab), `photos`, `albums`, `album`, `people`, `person` and `stories`. Areas are never split per album or per person.
- Up to 50 entries per area. The newest 10 show as "Recent searches" pills. Searching the same thing again moves it to the front (one entry per query, ignoring case).
- Labels are built when shown, from the current People names. A pill for a person who no longer has a name, or is not visible under the current photo access, is hidden.

## While you type (#2400)

- In a page's own search, in its header and in the bar above the keyboard, at most two earlier searches of the same area stand above the other rows: the newest that have a word beginning with each word you typed. All 50 kept entries count, not only the 10 pills.
- The search that is already in the field is not offered, and on a page that looks for described scenes none are once the Search key took the words: the photos get the room until you type on.
- A tap does what a tap on its pill does: the words go into the field, the search runs and becomes the newest.
- An entry with a person who no longer has a name gives no row, and with the history off or cleared there are none.
- "No pictures match" does not show while one is offered.

## While you type in the Search tab (#182)

- The rows, in this order: at most two earlier searches of the Search tab, the people, places and albums, at most two months or years with their number of photos, and at most one beginning of a file name.
- An earlier search is also found by the names of the people and places in it. A tap does what its pill does, people and places included. None are offered beside a person, group or place you picked, because an earlier search brings its own.
- Months and file names come from the photos the Search tab may show. They are read once per library change, after the first letter, off the main thread; they are kept in memory only.
- A month or year becomes the date filter, and its photos come into view: the earlier searches do not stand between, as long as a date is chosen. A file name goes into the field. No month shows beside a chosen date, or when the Date suggestion says the same. The number of photos is that of the whole library, so it does not show beside another filter.

## Where

- One app-private file, `filesDir/search-history-v1.txt`, written atomically off the main thread. The manifest sets `allowBackup="false"`, so it is not backed up or copied off the phone.
- Search history is never logged, never put in the usage log (#173), diagnostics, saved-state Bundles or analytics, and never sent anywhere.
- An unreadable or damaged file counts as empty and is rewritten on the next save.

## What is never stored

- The rows under a page's own search (albums, people, months, years and file names, #2364) are read from the photos that page shows, each time you type there. They are kept in memory only, and gone when you leave the page.
- Tapping one saves nothing by itself; only a submitted search is remembered.

## When it is cleared

- Settings → Search → "Save search history" off: stops saving and clears every area.
- Settings → Search → "Clear search history": clears every area.
- "Clear" next to "Recent searches": clears that area only.
- The ✕ on a pill removes that one entry.
- Each of these offers Undo for about 4 seconds. Undo restores the switch and the entries in their old order. If the app is killed before Undo, the cleared state stays.
- Photo access reduced (full to partial, or any to none): every area is cleared, including when the change happened while ATLAS was closed. More access, or a new grant publication at the same level, keeps the history.
