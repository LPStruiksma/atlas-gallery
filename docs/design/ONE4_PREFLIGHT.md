# ONE-4A · Settings and Help and diagnostics

**Find a setting by subject, predict the tap and return to the same place.** Start with [Settings](one4-preflight/settings.md#library), scroll to About and open [Help and diagnostics](one4-preflight/help.md#help). The two sequences show the whole list at each size.

Pre-build evidence for [#2404](https://github.com/LPStruiksma/atlas-gallery/issues/2404), answering the [blocking review](https://github.com/LPStruiksma/atlas-gallery/issues/1213#issuecomment-8065028449) against [#1213, Design brief revision 2](https://github.com/LPStruiksma/atlas-gallery/issues/1213), issue updated 2026-12-26 16:16:58 UTC. The SHA-256 of the UTF-8 brief from its revision heading through the Preflight paragraph, LF with outer whitespace stripped, is `4b089e74a768dfa3505fafb408adc9759ad78477a553412e858666c6d52338f8`. Source inventory at [9a25597](https://github.com/LPStruiksma/atlas-gallery/tree/9a2559795f76f66bd71893b6644b87d384a8dce5/app/src/main/java/nl/atlas/gallery) includes `AtlasSettingsScreen`, `UsageSharingRows`, `MainActivity` and `featuredesign/AtlasGalleryDesign`.

**Independent Review owns the verdict on #1213.** Bind the [frame index](#frame-index) and [coverage matrix](#coverage-matrix) at the evidence commit in the PR and parent handoff. These synthetic design renders cannot establish runtime behaviour, exact-head CI or design approval.

## Frame index

Each linked plate puts light on the left, dark on the right and notes outside both. Open either image for the full lossless WebP. In a frame ID, 1 means 100%, 2 means 200% and letters advance down the same list. Offsets measure dp scrolled from the resting page, including the headline. A partial row at a viewport edge continues on scroll.

| Sequence | What to inspect |
|---|---|
| [Settings](one4-preflight/settings.md) | Library 1a–c and 2a–d, limited access, long values, Undo and Theme |
| [Permission returns and file confirmations](one4-preflight/returns.md) | No access, Android grant, older Android, switches reversed, Save and Restore |
| [People and search](one4-preflight/scanning.md) | Automatic and manual scan, indexing and recovery |
| [Help and diagnostics](one4-preflight/help.md) | Help 1a–b and 2a–c, usage, daily upload and keyboard |
| [Traces](one4-preflight/traces.md) | Capture through sharing, including failure |
| [Diagnostics](one4-preflight/diagnostics.md) | Report, crash, People counts, missing details and import |
| [Speed](one4-preflight/speed.md) | Metrics, Action details, test lifecycle and Copy result |
| [Settings destinations](one4-preflight/destinations.md) | Names, Gestures, services, Swap person and release history |

## Navigation and reach

- **Collections → header gear → Settings → About → Help and diagnostics → Speed.** The [gear decision](https://github.com/LPStruiksma/atlas-gallery/issues/1213#issuecomment-7262603354) defines the intended route. ONE-5 owns the working gear and removal of older entries. An existing entry returns to its actual caller.
- **Return journey.** At 200%, open Help from library 2d (+1714), then Speed from help 2a. Back restores help 2a. Scroll to help 2c (+1240), open People numbers, then Back to 2c and Back again to library 2d. At 100%, repeat from library 1c (+928). Restore the focused row and its displacement, even after permission refresh. Retain the stack on recreation. Back from a service editor goes through the services list.
- **S24+ portrait design fixture.** 1080 × 2340 px at the suite's 450 dpi gives 384 × 832 dp. Simulated status and cutout occupy y0–36, gesture navigation y808–832 or three buttons y784–832. The 56 dp bar keeps Back at x4–52, y40–88. The headline leaves on scroll. A slim title stays in the bar. No bottom slab on these drill-down pages. Insets are design allowances, to be measured with Android WindowInsets on the implementation.
- **One hand.** A row responds across x20–364, including the near edge for either thumb. Minimum height 56 dp. The right switch track is 46 × 26 inside that single target. In [library 1c/2d](one4-preflight/settings.md#library) Help ends at y784. In [Theme](one4-preflight/settings.md#theme) choices occupy the lower sheet, each at least 56 dp. Use system edge Back or three-button Back from below. The visible arrow is the equivalent at the top. Long crash, report and confirmation actions scroll into view above navigation.
- **Input.** [Upload key](one4-preflight/help.md#key) folds the headline and reserves y504–808 for the illustrated keyboard. At 200% the field, protection message, Save and Cancel all fit above it. Keyboard Back hides the IME first. Done dismisses input without committing. Page Back discards the draft. Password semantics, masked entry, no saved plaintext in state, logs or previews. All masks, diagnostics, releases, names and counts are fictitious.
- **Type.** Funnel Display 700, 52/54 sp with −0.045 em tracking for both main titles, 32/36 for child pages and sheet. Revision 2 specifies Display for section headings, here 600 at 18/24. Funnel Sans 15/22 labels and 14/20 secondary copy. The 200% design models nonlinear scaling with 60/64, 40/45, 30/38, 28/36 and 26/34 dp respectively. These are layout samples, not fixed sizes for Compose. Preserve native font scaling. Long codes wrap without changing copied text.

## Coverage matrix

**Page** has a chevron, including system destinations. **Switch** merges the entire row into one switch-role node with its label, checked state, availability and status. No second thumb click or summary focus target. **Choice** shows its value and a downward cue. **Action** uses lapis text when available. Disabled commands have no click. Status and read-only content have no action. Announce group titles as headings in reading order. Restore focus after sheet dismissal, picker return and Back.

### Settings

| Group and source → visible label | Kind and outcome | Evidence |
|---|---|---|
| Library · Photo access | Page to Android photo settings. Read the resulting grant, including partial and refused access. | [All](one4-preflight/settings.md#library), [selected](one4-preflight/settings.md#access), [none](one4-preflight/returns.md#grant) |
| Library insights → Storage | Page to existing folder, type and year insights. | [Library 1a/2a](one4-preflight/settings.md#library) |
| Hidden albums and people | Page to existing Hidden. | [Library 1a/2a](one4-preflight/settings.md#library) |
| Delete and move without asking each time | Switch to Android media management on Android 12+ with permission declared. Never flip optimistically. Refresh on return and retain the platform error. | [Off](one4-preflight/settings.md#library), [on](one4-preflight/returns.md#grant), [absent](one4-preflight/returns.md#legacy), [failure](one4-preflight/settings.md#access) |
| People and search · Face scanning → Group faces into people | Switch to opt in, pause or resume when permitted. User pause clears the active indication while retaining saved work. A system hold preserves the requested state. | [Off](one4-preflight/scanning.md#off), [restoring](one4-preflight/scanning.md#restore), [running](one4-preflight/scanning.md#manual), [paused](one4-preflight/scanning.md#paused), [charger](one4-preflight/scanning.md#charging), [permission](one4-preflight/scanning.md#denied), [finished](one4-preflight/scanning.md#ready) |
| Visual search index → Search by what is in a photo | Switch retains its own opt-in, grouping prerequisite, local storage notice and progress. Preserve skipped counts and underlying failure text. Delete visual index is an action only when off and deletable. | [Prerequisite](one4-preflight/scanning.md#off), [storage and delete](one4-preflight/scanning.md#index), [building](one4-preflight/scanning.md#manual), [ready](one4-preflight/scanning.md#ready), [failure](one4-preflight/scanning.md#failed) |
| Scan now | Action for a manual run on battery. Stop requests cancellation once. Android notification denial leaves the job visible. No access disables start. | [Waiting](one4-preflight/scanning.md#charging), [progress, Stop and notifications off](one4-preflight/scanning.md#manual), [stopping](one4-preflight/scanning.md#stopping), [blocked](one4-preflight/scanning.md#denied) |
| Export names and Import names → Back up names | Page. Save to a file → existing confirmation → Choose file. Restore from a file → picker → reviewed counts and checksum → Import. Keep cancellation, result counts and failures. | [Actions](one4-preflight/destinations.md#backup), [Save](one4-preflight/returns.md#save), [Restore](one4-preflight/returns.md#restore) |
| Viewing · Theme status → Theme | Choice. Same as phone is default on upgrade and fresh install. Light and Dark override immediately and persist across restart. Re-resolve system changes in automatic mode. Match navigation contrast and icons to Atlas, preserving viewer bars. | [Default and gesture bar](one4-preflight/settings.md#theme), [both opposite phone themes, three buttons](one4-preflight/settings.md#override) |
| Show dates in Pictures / Play videos automatically | Two switches. Dates shares View's preference. Autoplay retains its stored value on open and swipe. | [Library 1b/2c](one4-preflight/settings.md#library), [both reversed](one4-preflight/returns.md#viewing) |
| Gestures | Page to the existing gesture catalogue and Show tips again. | [Viewing](one4-preflight/returns.md#viewing), [catalogue](one4-preflight/destinations.md#gestures) |
| Editing · AI Edit → AI edit services | Page directly into AiEditSettingsPage. Preserve Add service, custom setup, default, privacy, pricing and internal Back. No second service editor. | [No service](one4-preflight/destinations.md#unconfigured), [long row](one4-preflight/settings.md#service), [configured](one4-preflight/destinations.md#configured) |
| Swap person | Page with existing installer state. Download, Cancel and Try again use that worker. | [Start](one4-preflight/destinations.md#swap), [active](one4-preflight/destinations.md#downloading), [retry](one4-preflight/destinations.md#retry), [ready](one4-preflight/destinations.md#installed) |
| Search · Save search history → Save recent searches | Switch. Turning off stops saving and clears every scope with Undo. | [On](one4-preflight/settings.md#library), [off](one4-preflight/returns.md#history) |
| Clear search history → Clear recent searches | Action clears all scopes without disabling future saves. One message offers Undo. | [Clear](one4-preflight/settings.md#undo) |
| About · Version and What's new → What's new | Page. Installed version and available date share one summary. Retain full release history and debug fallback. | [Dated row](one4-preflight/settings.md#library), [history](one4-preflight/destinations.md#notes), [version only](one4-preflight/settings.md#service), [no notes](one4-preflight/destinations.md#debug) |
| Help and diagnostics | Page to the following list. Advanced options and its Show/Hide control disappear. | [About](one4-preflight/settings.md#library) → [Help](one4-preflight/help.md#help) |

### Help and diagnostics

| Source → visible label | Kind and outcome | Evidence |
|---|---|---|
| Diagnostics and Export diagnostics → Report a problem | Page. Diagnostic status retains the existing status route. Prepare an aggregate on entry. Retry on failure. Copy complete text or Share text file via Android. | [Entry](one4-preflight/help.md#help), [preparing](one4-preflight/diagnostics.md#preparing), [failed](one4-preflight/diagnostics.md#report-error), [ready](one4-preflight/diagnostics.md#report) |
| Last crash | Page. Empty has no actions. Scroll raw text through the last cause. Copy and Share act on the whole record, including long tokens. | [Empty](one4-preflight/diagnostics.md#no-crash), [long record and end](one4-preflight/diagnostics.md#crash) |
| Performance → Speed | Page. Keep the complete PerformanceReport, including sample counts, grid breakdown, Swap person metrics, Action details and unavailable rows. Samples in the plate illustrate the layout. | [Metrics and Action details](one4-preflight/speed.md#speed) |
| Run speed test | Action when supported. Keep instructions, foreground worker, progress and notification note. Stop disables during cancellation. Retain the complete reason on failure, last-run time and Copy result. | [Start](one4-preflight/speed.md#speed), [running and notifications off](one4-preflight/speed.md#running), [stopping](one4-preflight/speed.md#speed-stop), [failed](one4-preflight/speed.md#speed-error), [completed](one4-preflight/speed.md#result) |
| Record usage for tuning → Record usage | Switch when the recorder exists. Same daily counts explanation. No export or clear without samples. | [Off and empty](one4-preflight/help.md#empty), [on with samples](one4-preflight/help.md#help) |
| Export usage and Clear usage | Actions. Prepare the usage file and invoke Android sharing, or clear recorded samples. Preserve the empty race message “Nothing recorded yet” and failure feedback. | [Available](one4-preflight/help.md#help), [unavailable](one4-preflight/help.md#empty), [export failure](one4-preflight/help.md#export), [cleared](one4-preflight/help.md#cleared) |
| Upload usage daily | Switch. On also starts recording. If no key, open protected entry before enabling. Cancel leaves upload off. Off stops uploads. When enabled show key state and worker result. | [Off](one4-preflight/help.md#empty), [waiting](one4-preflight/help.md#waiting), [last success](one4-preflight/help.md#help), [failure](one4-preflight/help.md#upload) |
| Upload key | Page. Save encrypts on device. Remove saved key leaves the enabled worker waiting for a replacement. Preserve failure details without disclosing input. | [New with keyboard](one4-preflight/help.md#key), [replace or remove](one4-preflight/help.md#replace), [save failure](one4-preflight/help.md#key-error), [removed](one4-preflight/help.md#removed) |
| Record a trace, Stop and Share trace | Actions. Record Atlas only. Stop finishes early. Block duplicate starts while saving. Share the completed file through the chooser. | [Idle](one4-preflight/help.md#help), [recording](one4-preflight/traces.md#recording), [finishing](one4-preflight/traces.md#finishing), [unsupported](one4-preflight/traces.md#unsupported), [failed](one4-preflight/traces.md#trace-error), [ready](one4-preflight/traces.md#share), [share failure](one4-preflight/traces.md#share-error) |
| People numbers | Page. Show existing counts and Copy the aggregate line only when populated. | [Loading](one4-preflight/diagnostics.md#loading), [empty](one4-preflight/diagnostics.md#none), [populated](one4-preflight/diagnostics.md#numbers) |
| Photo details → Missing photo details | Page only with missing fields or ignored photo rows. Preserve provenance, counts, percentages, effects and skipped note. | [Present](one4-preflight/help.md#help), [absent](one4-preflight/help.md#empty), [details](one4-preflight/diagnostics.md#missing) |
| Import from Monochrome Studio and Link Monochrome Studio export | One page, two actions. Preserve separate picker modes, review and existing confirmation paths. | [Both file actions](one4-preflight/diagnostics.md#studio) |
| How People works | Read-only existing explanation at the foot of Help. No expander. | [Help 1b/2c](one4-preflight/help.md#help) |

## Editorial self-assessment · cell K

The [conformance row](CONFORMANCE.md#places-and-pages) is Settings, Help and diagnostics, What's new. [Owner intent](../OWNER_INTENT.md), [One Atlas §§2.6, 3, 5 and 6](ONE_ATLAS.md), [Editorial](EDITORIAL.md#craft-bar-review-cell-k) and [Samsung parity §5, PROMPT-1](../product/SAMSUNG_PARITY_SPEC.md#5-selection-menus-settings-pr-5) inform this proposal. Samsung supplies capability coverage. The shared Atlas header, sheet, confirm and one message lane supply navigation and feedback.

| Cell | Observation from the plates |
|---|---|
| K1 · Realism | Bundled Funnel variable fonts on paper and black, with simulated OS chrome. No artwork, credentials, personal media or markup on the screen. |
| K2 · Captions | No photo subject or caption applies. The large-library scan keeps 312,605 as its denominator. Separate diagnostic fixtures illustrate distinct outcomes. |
| K3 · Hierarchy | One headline, then subject headings and rows, then quieter values. The list is the subject. Removed Advanced, inline expanders, standalone Version and repeated card borders. |
| K4 · Copy | No decorative subtitles. Preserve the required usage explanation, charging and permission states, worker instructions and read-only Help. |
| K5 · Accent | Ink on ground, 20 dp margins and 1 dp rules. Lapis identifies active tracks, current choice, progress and immediate commands. Related file commands use text with equal emphasis. No competing filled calls to action. |
| K6 · Premium test | The large, tightly tracked two-line Help title and aligned rules give the two lists a common rhythm. The strongest risk is density at 200% in Usage. The long explanation wraps above the separate key page and the lower controls remain reachable by scrolling. Review should compare help 2a–c with library 2a–d at phone width. |

**Build checks still owed.** Retest actual font curves, cutout, navigation and keyboard insets, TalkBack order and announcements, thumb reach, dark and light bar contrast, permission returns, saved preferences, relaunch and scroll restoration on the implementation head. Existing external destinations such as Android permission screens, pickers, Storage and Hidden are represented by their entry and outcome. No replacement design for those screens is proposed. The frames show proposed copy and sample data. Existing diagnostic payloads and catalogue contents must remain complete.
