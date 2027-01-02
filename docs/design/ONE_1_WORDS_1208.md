# ONE-1: one name for each thing (#1208)

Every text on a screen of Atlas that changed in the wording pass: the file, its lines on `main` at [`8c286cf71`](https://github.com/LPStruiksma/atlas-gallery/tree/8c286cf71), what it said and what it says now. Words only: no layout, navigation, action, test tag or stored value changed.

- Issue: [#1208](https://github.com/LPStruiksma/atlas-gallery/issues/1208). Vocabulary: [`ONE_ATLAS.md`](ONE_ATLAS.md) section 3 and 5. Copy brief: [comment 7322667681](https://github.com/LPStruiksma/atlas-gallery/issues/1208#issuecomment-7322667681). Design PASS for the copy: [comment 7323271329](https://github.com/LPStruiksma/atlas-gallery/issues/1208#issuecomment-7323271329).
- How it was made: every string literal of `app/src/main/java/nl/atlas/gallery` was read (5,253 literals in Kotlin; the app has no `strings.xml`). People, Settings, Clean up, Search and Collections were rebuilt after the copy table of 2026-12-01, and most of that table was already done there; this is what was left.

## The rules that were applied

| Was | Is now |
|---|---|
| ATLAS, on a screen | Atlas |
| Discover faces, Face scanning, Scan now, Preparing or Stopping face scan | Group faces into people (the setting and the button), Find faces now (the run on battery), Finding faces, Getting ready, Stopping |
| Unknown faces | New faces |
| Unnamed group, Unnamed person | No name (the newest People lists already say so) |
| Needs splitting | Mixed-up groups |
| Visual search index, Library status as the place to turn it on | Search by what is in a photo, in Settings |
| Library status, the page under Report a problem | Diagnostic status, the name of the row that opens it |
| Photo DNA, Duplicates | Exact copies, Similar photos |
| Declutter; staged | Keep or delete, one by one; set aside |
| Android Trash, trashed | Trash, deleted |
| AI Edit, provider | Edit with AI, service |
| Storage root, Root, Root album | Not in a folder; a folder that lies in no other one is still in the Top-level folder |
| Favorite, canceled | Favourite, cancelled |
| Retry | Try again |
| Back to gallery, Gallery controls | Back, Controls |
| this device | this phone, or left out where it says nothing |
| a middle dot between two facts | a comma, a full stop or brackets |
| "Nothing was changed", "your photos are unchanged" after a refusal or a cancel | what happened and the next step, once |

## What stays, and why

| Text | Why |
|---|---|
| `ATLAS AI Edit` and `ATLAS AI identity edit` in `AiEditXmp.kt` and `AiEditSaver.kt` | Written into the files of saved photos. Other programs and older versions of Atlas read this exact value. |
| `ATLAS-SEARCH-HISTORY 1`, `ATLAS-NATIVE-PEOPLE-NAMES`, `ATLASLUT1`, route names, log tags, test tags, `"photo-dna"` and `"current Photo DNA grant"` in the key of a saved review | Stored formats and keys. Changing them would lose what is stored. |
| The diagnostics report, the last crash, the speed test and the numbers on the People numbers page, their middle dots included | Reports that are read and compared between versions, by people and by scripts. |
| Reasons behind a refusal ("The visual search index is empty", "MediaStore returned no cursor …") | The raw reason, shown under the plain sentence. It is never replaced by a general one. |
| "item" and "items" in a count of a selection or of Trash | The count holds photos and videos together. |
| Search whole library, Look after your library, Library in Settings | Named so in `ONE_ATLAS.md` section 2 and 3. |
| Photos & videos in the count under Pictures | Not a retired word, and the line is as short as it can be. |
| Name first group, Name second group in Same person? | The two buttons stand on one page and have to differ. |
| Unnamed item in Details | A file without a file name, not a person. |
| Samsung Gallery, Google Gemini, ComfyUI, fal.ai, RunPod | Names of other products. |
| AI edit services in Settings | The approved name of that row ([ONE4_PREFLIGHT](ONE4_PREFLIGHT.md)). |

## Removed, because nothing showed it

`discoveryHeadline`, `discoveryExplanation`, `peopleStatusLine`, `peopleProgressLine`, `AlbumStrip` and the warnings `EXPORT_WARNING` and `IMPORT_WARNING` had no caller in the app. The tests of the four People lines now test `peopleScanLine`, the line that People and Settings show.

## Every change

### `AlbumPages.kt`

| Line | Before | After |
|---|---|---|
| 84 | Declutter | Keep or delete, one by one |
| 87 | Items go to Trash | Its photos and videos go to Trash |

### `AtlasSettingsHelp.kt`

| Line | Before | After |
|---|---|---|
| 107 | Retry | Try again |

### `AtlasSettingsScreen.kt`

| Line | Before | After |
|---|---|---|
| 101 | ATLAS diagnostics unavailable | Atlas diagnostics unavailable |
| 267 | Delete visual index | Delete stored search data |
| 276 | Scan now | Find faces now |
| 279 | Stopping face scan | Stopping |
| 280 | Preparing face scan | Getting ready |
| 287 | Notifications are off. Allow notifications so face scanning can stay active in the background. | Notifications are off. Allow them so Atlas can keep finding faces in the background. |

### `CleanUpSources.kt`

| Line | Before | After |
|---|---|---|
| 89 | Pictures · ${source.title} | Pictures, ${source.title} |

### `DeclutterCompare.kt`

| Line | Before | After |
|---|---|---|
| 110 | Suggested: photo ${number(hint.uri)} · ${hint.reason} | Suggested: photo ${number(hint.uri)}, ${hint.reason} |
| 112 | No suggestion (${hint.reason}) · tap the photos you want to keep | No suggestion (${hint.reason}). Tap the photos you want to keep. |
| 152 | Next · ${state.flipIndex + 1} of ${state.uris.size} | Next, ${state.flipIndex + 1} of ${state.uris.size} |
| 171 | Keeps ${state.selected.size} · sets aside $asideCount for your review. | Keeps ${state.selected.size}, sets aside $asideCount for your review. |

### `DeclutterFilingFlow.kt`

| Line | Before | After |
|---|---|---|
| 178 | Move canceled · your photo is unchanged | Move cancelled. Your photo is still in the same folder. |
| 200 | Photo access changed · nothing was filed | Photo access changed. Nothing was moved or copied. |
| 204 | Filing needs Android 11 or newer · nothing was filed | Moving and copying need Android 11 or newer. |

### `DeclutterScreen.kt`

| Line | Before | After |
|---|---|---|
| 63 | (nothing) / N were moved to Trash before this | the same line, as a full sentence after the reason |
| 599 | Back to Gallery | Back |
| 627 | Searches your staged files. None yet. | Searches what you set aside. Nothing yet. |
| 628 | Searches your 1 staged file. | Searches the 1 file you set aside. |
| 629 | Searches your $pendingCount staged files. | Searches the $pendingCount files you set aside. |
| 637 | Show staged files | Show what you set aside |
| 709 | No staged files yet | Nothing set aside yet |
| 710 | No matching staged files | Nothing you set aside matches |
| 715 | Swipe left on a photo to stage it. | Swipe left on a photo to set it aside. |
| 810 | ${pendingCount} staged for review | ${pendingCount} set aside for review |
| 816, 952 | Review staged (${pendingCount}) | Review set aside (${pendingCount}) |

### `GalleryViewer.kt`

| Line | Before | After |
|---|---|---|
| 439 | Frame saved · ${result.width} | Frame saved, ${result.width} |
| 1573 | AI Edit | Edit with AI |
| 2090 | Back to gallery | Back |
| 2442, 2992 | Gallery controls visible | Controls shown |
| 2442, 2992 | Gallery controls hidden | Controls hidden |
| 2444, 2993 | Hide gallery controls | Hide controls |
| 2445, 2994 | Show gallery controls | Show controls |
| 4719, 4721 | Android rename consent was canceled | You cancelled when Android asked. |
| 4720 | Rename canceled | Rename cancelled |

### `MainActivity.kt`

| Line | Before | After |
|---|---|---|
| 3329 | Moved selected items to Android Trash | Moved to Trash |
| 3332 | Trash canceled · your photos are unchanged | Deletion cancelled |
| 4469, 4702, 4841, 4872, 6414 | Selection changed · select again | The selection changed. Select again |
| 4504, 4551 | Photo location access enabled for future copies | Copies now keep their location |
| 4505 | Location access not granted · future copies may omit location | Without this permission copies can lose their location |
| 4586 | Moved selected copies to Android Trash | Moved to Trash |
| 4590 | Trash canceled · your photos are unchanged | Deletion cancelled |
| 4605, 4646 | Your library changed. Review again; nothing was trashed. | Your photos changed. Review them again. |
| 4611, 5258 | Android Trash requires Android 11 or newer | Trash needs Android 11 or newer |
| 4641 | Selected files changed or became inaccessible. Nothing was trashed. | These files changed or can't be opened any more. Review them again. |
| 4664 | Couldn't verify selected files. Nothing was trashed. | Couldn't check these files, so they were not deleted. |
| 4687, 4700, 4845 | Photo access changed · select again | Photo access changed. Select again |
| 4726 | Selection changed · select again to share | The selection changed. Select again to share |
| 4812 | Selected files changed. Select again; nothing was hidden. unhidden. | These files changed. Select them again to hide them. unhide them. |
| 5065 | Moved selected items to Trash | Moved to Trash |
| 5192 | Retry | Try again |
| 5264 | Cannot prepare a bounded, valid MediaStore Trash request | Atlas can't move these files to Trash |
| 5292 | Selected files changed or became inaccessible. Start this review again; ${declutterRounds.soFar("nothing was trashed")}. | These files changed or can't be opened any more. Start this review again${declutterRounds.before}. |
| 5313 | Couldn't verify selected files. Nothing was trashed . | Couldn't check these files, so they were not deleted . |
| 5387, 5447, 5487 | Back to gallery | Back |
| 5438, 5485 | The selected photo is not currently accessible. | This photo can't be opened right now. |
| 6420 | AI Edit | Edit with AI |
| 7192 | Library status | Diagnostic status |
| 7750 | Pictures · ${monthHeader.label} | Pictures, ${monthHeader.label} |
| 8023 | Photo DNA | Exact copies and similar photos |
| 8465 | Review these results with Declutter | Keep or delete, one by one |
| 8618, 8709 | Unnamed group | No name |
| 8641 | Matching your reviewed People to accessible photos… | Finding photos of the people you named… |
| 8747 | No verified portrait | No photo of this person |
| 8857 | ${visible.size} linked photos and videos | ${visible.size} photos and videos |
| 9259 | On-device library | On this phone |
| 9260 | $total accessible media · $people imported people profiles | $total photos and videos, $people imported people |
| 9261 | Refreshing the gallery index… | Looking for new photos… |

### `NeedsSplittingScreen.kt`

| Line | Before | After |
|---|---|---|
| 127 | Hidden · Needs splitting | Hidden mixed-up groups |
| 127 | Needs splitting | Mixed-up groups |
| 145 | Retry | Try again |
| 150 | No hidden groups need splitting | No hidden mixed-up groups |
| 151 | No groups need splitting | No mixed-up groups |
| 166 | Unnamed group | No name |

### `PeopleNumbersPage.kt`

| Line | Before | After |
|---|---|---|
| 53 | ATLAS People numbers | Atlas People numbers |

### `PeopleSearchShortcuts.kt`

| Line | Before | After |
|---|---|---|
| 75 | People · reviewed labels | People |

### `PersonFaceCoverChooser.kt`

| Line | Before | After |
|---|---|---|
| 117 | $personName · choose one face | $personName, choose one face |

### `PersonPageFeedback.kt`

| Line | Before | After |
|---|---|---|
| 143 | People is still loading. Nothing was changed. Try again in a moment. | People is still loading. Try again in a moment. |
| 144 | People was updating. Nothing was changed. Try again. | People was updating. Try again. |
| 145 | Photo access changed. Nothing was changed. | Photo access changed. This was not saved. |
| 146 | Your roles and associations could not be read. Nothing was changed. | Your roles and associations could not be read. This was not saved. |
| 147 | This was changed in the meantime. Nothing was saved. Close it and try again. | This was changed in the meantime. Close it and try again. |
| 148, 150 | Couldn't save this change. Nothing was changed. | Couldn't save this change. Try again. |
| 149 | This change no longer fits these faces. Nothing was changed. | This change no longer fits these faces. It was not saved. |
| 151 | Couldn't save this change ($code). Nothing was changed. | Couldn't save this change ($code). Try again. |
| 157 | Can't undo: People changed since. Nothing was changed. | Can't undo: People changed since. |
| 158 | Can't undo: photo access changed. Nothing was changed. | Can't undo: photo access changed. |
| 159 | Can't undo while People is loading. Nothing was changed. | Can't undo while People is loading. Try again in a moment. |
| 161 | Couldn't undo. Nothing was changed. | Couldn't undo. Try again. |
| 162 | Couldn't undo ($code). Nothing was changed. | Couldn't undo ($code). Try again. |

### `PersonPageScreen.kt`

| Line | Before | After |
|---|---|---|
| 728, 883 | Retry | Try again |
| 944 | Needs splitting ($needsSplittingCount) | Mixed-up groups ($needsSplittingCount) |

### `PhotoDetailsPresentation.kt`

| Line | Before | After |
|---|---|---|
| 72 | ATLAS cannot use | Atlas cannot use |
| 74, 76 | ATLAS uses a less | Atlas uses a less |
| 78 | ATLAS cannot rely | Atlas cannot rely |
| 90 | They remain in your gallery. | They stay in Pictures. |

### `PhotoDnaHost.kt`

| Line | Before | After |
|---|---|---|
| 989 | Your library changed. Review again; nothing was trashed. | Your photos changed. Review them again. |
| 991 | This group is no longer current. Nothing was trashed. | This group has changed. Review it again. |
| 1008 | These files changed or are no longer identical. Nothing was trashed. | These files changed or are no longer identical. Review them again. |
| 1011 | The kept copy is unavailable. Nothing was trashed. | The copy to keep is gone. Nothing was deleted. |
| 1035 | These files changed. Keep was not saved. | These files changed. Your choice was not saved. |
| 1037 | This group is no longer current. Keep was not saved. | This group has changed. Your choice was not saved. |
| 1056, 1058 | Couldn't save Keep. Nothing was changed. | Couldn't save your choice. Try again. |

### `PhotoEditorHandoff.kt`

| Line | Before | After |
|---|---|---|
| 34 | Selected ATLAS photo | Selected Atlas photo |

### `PhotosHeader.kt`

| Line | Before | After |
|---|---|---|
| 20 | Ordering library… | Sorting your photos… |

### `ReportClipboard.kt`

| Line | Before | After |
|---|---|---|
| 18 | ATLAS ${name.lowercase()} | Atlas ${name.lowercase()} |

### `SamePersonFaces.kt`

| Line | Before | After |
|---|---|---|
| 210 | Unnamed person | No name |
| 210 | Unnamed group | No name |

### `SamePersonQueueScreen.kt`

| Line | Before | After |
|---|---|---|
| 658, 695, 1162 | Unnamed group | No name |
| 1148 | Unnamed person | No name |

### `SearchInsideResults.kt`

| Line | Before | After |
|---|---|---|
| 116 | Your photos need to be scanned again | Atlas needs to find the faces again |
| 139 | Your photos need to be scanned again | Atlas needs a fresh look at your photos |

### `ViewerDetailsFacts.kt`

| Line | Before | After |
|---|---|---|
| 21 | Root | Not in a folder |

### `ViewerExtendedFacts.kt`

| Line | Before | After |
|---|---|---|
| 63 | · $it mm equiv. | ($it mm equiv.) |

### `ViewerImageActionHandoff.kt`

| Line | Before | After |
|---|---|---|
| 193 | Selected ATLAS photo | Selected Atlas photo |

### `ViewerMoreMenu.kt`

| Line | Before | After |
|---|---|---|
| 89 | Nothing was changed. | An app that sets wallpaper has to be installed and turned on first. |
| 92 | The format is not supported or the photo is no longer available. Nothing was changed. | The format is not supported or the photo is no longer available. |

### `ViewerPrintHandoff.kt`

| Line | Before | After |
|---|---|---|
| 93 | ATLAS photo | Atlas photo |
| 116 | ATLAS photo.pdf | Atlas photo.pdf |

### `ViewerShareHandoff.kt`

| Line | Before | After |
|---|---|---|
| 35 | Selected ATLAS media | Selected Atlas photos and videos |
| 53 | Shared ATLAS photo | Shared Atlas photo |

### `ViewerShareLocationSheet.kt`

| Line | Before | After |
|---|---|---|
| 555 | Retry | Try again |

### `featurealbums/AlbumCatalog.kt`

| Line | Before | After |
|---|---|---|
| 304, 344 | Storage root | Not in a folder |
| 305 | · | , |
| 348 | $parent · ${ | $parent, ${ |

### `featurealbums/AtlasAlbumCoverChooser.kt`

| Line | Before | After |
|---|---|---|
| 117 | Your choice stays until your library changes or Atlas closes. | Your choice stays until your photos change or Atlas closes. |

### `featurealbums/AtlasAlbumsScreen.kt`

| Line | Before | After |
|---|---|---|
| 210 | Parts joined with ` · ` | Parts joined with `, ` |
| 353 | Number of items | Number of photos |
| 515 | Library status | Open settings |

### `featurealbums/MediaTypeCollections.kt`

| Line | Before | After |
|---|---|---|
| 250 | Retry | Try again |

### `featurecollections/LivingAlbumsUi.kt`

| Line | Before | After |
|---|---|---|
| 186 | Living album · fills itself from your search | Living album, fills itself from your search |
| 337 | Person · | Person, |
| 343 | Folder · | Folder, |
| 386 | People · A to Z | People, A to Z |
| 386 | People · most photos | People, most photos first |
| 423 | Folders · most photos | Folders, most photos first |
| 639, 646 | Retry | Try again |
| 669 | Parts joined with ` · ` | Parts joined with `, ` |

### `featurecollections/LivingRule.kt`

| Line | Before | After |
|---|---|---|
| 397 | Parts joined with ` · ` | Parts joined with `, ` |

### `featurecollections/UnsortedCollection.kt`

| Line | Before | After |
|---|---|---|
| 182 | Retry | Try again |

### `featurecreate/CreateScreens.kt`

| Line | Before | After |
|---|---|---|
| 275, 276 | Retry | Try again |

### `featurecuration/CleanupCopy.kt`

| Line | Before | After |
|---|---|---|
| 48 | Photo DNA | Exact copies and similar photos |
| 49 | Find duplicate photos. You choose what goes. | Find copies and look-alikes. You choose what goes. |
| 53 | Atlas needs access to your photos to find duplicates. Nothing was changed. | Atlas needs access to your photos to find copies. |
| 54 | Looking for duplicates… | Looking for copies… |
| 57 | Couldn't finish checking duplicates | Couldn't finish checking for copies |
| 59 | Couldn't finish checking duplicates. Nothing was changed. Try again. | Couldn't finish checking for copies. Try again. |
| 60 | Retry | Try again |
| 65 | · $deferred more next time | , $deferred more next time |
| 69 | Duplicates · group groups | Exact copies, group groups |
| 90 | Similar photos · | Similar photos, |
| 104, 106 | Clear all duplicates | Clear all extra copies |

### `featuredesign/CollectionsLanding.kt`

| Line | Before | After |
|---|---|---|
| 246, 293 | Retry | Try again |

### `featureface/ManualFaceScanGuard.kt`

| Line | Before | After |
|---|---|---|
| 13 | ATLAS is in the background | Atlas is in the background |

### `featuregrid/AtlasTimelineGallery.kt`

| Line | Before | After |
|---|---|---|
| 1495 | Review ${slot.label} with Declutter | Keep or delete, one by one: ${slot.label} |

### `featuregrid/DayLede.kt`

| Line | Before | After |
|---|---|---|
| 56 | Parts joined with ` · ` | Parts joined with `, ` |

### `featureinsights/LibraryInsightsScreen.kt`

| Line | Before | After |
|---|---|---|
| 89 | Checking your library | Checking your photos |
| 101 | Updating library | Updating |

### `featuremedia/GalleryScanErrorMessage.kt`

| Line | Before | After |
|---|---|---|
| 15 | ATLAS ran low | Atlas ran low |
| 17 | Gallery contents changed or became unavailable. Try refreshing. | Your photos changed or became unavailable. Try refreshing. |
| 19 | Couldn't read the gallery. Try refreshing. | Couldn't read your photos. Try refreshing. |

### `featureorganization/AlbumTransferPlan.kt`

| Line | Before | After |
|---|---|---|
| 287 | Parts joined with ` · ` | Parts joined with `. ` |

### `featureorganization/BatchRoundCoordinator.kt`

| Line | Before | After |
|---|---|---|
| 676 | Parts joined with ` · ` | Parts joined with `, ` |
| 708 | Trash canceled · your photos are unchanged | Deletion cancelled |
| 709 | Move canceled · your photos are unchanged | Move cancelled |
| 710 | Copy canceled · nothing was copied | Copy cancelled |
| 711 | Favourites canceled · your photos are unchanged | Favourites not changed |
| 713 | Selected files changed or became inaccessible. Select again; | These files changed or can't be opened any more. Select again; |
| 715 | nothing was trashed. | nothing was deleted. |

### `featureorganization/BatchSelectionPolicy.kt`

| Line | Before | After |
|---|---|---|
| 39 | Library changed · select again | Your photos changed. Select again |

### `featureorganization/FolderRenameFlow.kt`

| Line | Before | After |
|---|---|---|
| 118 | Folder changed · nothing was renamed. Try again | The folder changed. Try again |
| 145 | Retry | Try again |

### `featureorganization/FolderRenameRunner.kt`

| Line | Before | After |
|---|---|---|
| 262 | Rename canceled · your folder is unchanged | Rename cancelled |
| 264 | Folder changed · nothing was renamed. Try again | The folder changed. Try again |
| 275 | Parts joined with ` · ` | Parts joined with `, ` |

### `featureorganization/FolderTrashFlow.kt`

| Line | Before | After |
|---|---|---|
| 133 | The folder changed · nothing was deleted | The folder changed. Nothing was deleted |

### `featureorganization/FolderTrashRunner.kt`

| Line | Before | After |
|---|---|---|
| 72 | Nothing was moved to Trash. Your folder is unchanged | Nothing was moved to Trash |
| 73 | Delete canceled · your folder is unchanged | Deletion cancelled |

### `featureorganization/MediaLocationDialogs.kt`

| Line | Before | After |
|---|---|---|
| 16, 38 | Let ATLAS read | Let Atlas read |

### `featureorganization/MediaStoreBatchRounds.kt`

| Line | Before | After |
|---|---|---|
| 714 | Couldn't verify selected files. Nothing was trashed. | Couldn't check these files, so they were not deleted. |

### `featureorganization/SelectionResultSnackbar.kt`

| Line | Before | After |
|---|---|---|
| 223 | Retry location access | Allow location access |

### `featurepeopleui/PeopleHomeScreen.kt`

| Line | Before | After |
|---|---|---|
| 203, 729, 773 | Discover faces | Group faces into people |
| 617 | Media count | Number of photos |
| 786 | Stopping face scan | Stopping |
| 787 | Preparing face scan | Getting ready |
| 842 | Notifications are off. Allow notifications so face scanning can stay active in the background. | Notifications are off. Allow them so Atlas can keep finding faces in the background. |
| 937 | No verified portrait | No photo of this person |

### `featurepeopleui/UnknownFacesReviewScreen.kt`

| Line | Before | After |
|---|---|---|
| 438 | Undo last People review change | Undo last change |
| 475 | No more unknown faces on this page. | No more new faces on this page. |
| 508 | More unknown faces | More new faces |
| 1339 | Return selected face to Unknown | Return selected face to New faces |

### `featurepersistence/PeopleSafBackupIO.kt`

| Line | Before | After |
|---|---|---|
| 73 | Reopen the gallery to back up memories | Reopen Atlas to back up memories |
| 82 | Your chosen document provider may sync the unencrypted file to a cloud. Choose local storage for an offline copy. | The file is not encrypted, and the app you save it to may copy it to a cloud. Choose this phone to keep it offline. |

### `featuresearch/LocalSearchControls.kt`

| Line | Before | After |
|---|---|---|
| 721 | Media date · unknown dates are excluded when filtered | Photos and videos with unknown dates are left out when you filter by date. |
| 749 | Date · ${ | Date, ${ |
| 778 | Clear filters · keep search words | Clear filters (keep search words) |
| 787 | Selected albums · any | Selected albums, any of them |
| 811 | Root | Not in a folder |
| 822 | People · any selected | People, any of them |
| 823 | People together · all selected | People together, all of them |
| 902 | This filter is no longer verified for your current photo access or media revisions. Results remain restricted until you remove it. | Your photos or Atlas's access to them changed, so this filter can no longer be checked. It stays on until you remove it. |

### `featuresearch/LocalSearchSuggestions.kt`

| Line | Before | After |
|---|---|---|
| 195, 250 | Reviewed person | Person |
| 196, 251 | Root album | Not in a folder |
| 197, 252 | · $it | , $it |

### `featuresearch/ScopedFacetSearch.kt`

| Line | Before | After |
|---|---|---|
| 416 | Storage root | Not in a folder |
| 437 | Parts joined with ` · ` | Parts joined with `, ` |
| 604 | $kind · ${suggestion.subtitle} | $kind, ${suggestion.subtitle} |
| 643 | ${place.folder()} · ${place.storage()} | ${place.folder()}, ${place.storage()} |

### `featuresearch/SearchPeople.kt`

| Line | Before | After |
|---|---|---|
| 31 | $label · ${members.size} | $label (${members.size}) |

### `featuresearch/SearchPlaces.kt`

| Line | Before | After |
|---|---|---|
| 37, 38, 39 | Parts joined with ` · ` | Parts joined with `, ` |

### `featuresearch/SearchPlaceUi.kt`

| Line | Before | After |
|---|---|---|
| 66 | ${place.detail} · ${placeCount(place)} | ${place.detail}, ${placeCount(place)} |

### `featurestories/AtlasStoriesScreen.kt`

| Line | Before | After |
|---|---|---|
| 572 | Back to gallery | Back |
| 1068 | Retry video | Try again |

### `featurestories/StoryChoices.kt`

| Line | Before | After |
|---|---|---|
| 53 | Favorites | Favourites |

### `featurestories/StoryPlanner.kt`

| Line | Before | After |
|---|---|---|
| 222 | Favorite moments | Favourite moments |
| 223 | Favorites captured in the last 120 days | Favourites from the last 120 days |

### `featurestories/TripRoute.kt`

| Line | Before | After |
|---|---|---|
| 223 |  |  |
| 230 | Day ${day.number} · ${ | Day ${day.number}, ${ |

### `featurestories/TripRouteScreen.kt`

| Line | Before | After |
|---|---|---|
| 692 | $counts · No location | $counts, no location |

### `featuretrash/TrashScreen.kt`

| Line | Before | After |
|---|---|---|
| 403 | Retry | Try again |
| 467 | No trashed photos or videos are visible to Atlas. | No photos or videos in Trash that Atlas can show. |

### `featureaiedit/engine/AiEditStateCopy.kt`

| Line | Before | After |
|---|---|---|
| 46 | ATLAS can no longer check | Atlas can no longer check |
| 80 | ATLAS doesn't know | Atlas doesn't know |
| 90 | AI Edit sends the photo | Edit with AI sends the photo |
| 92, 93 |  |  |
| 95 | optional mask or reference images are sent to the provider you choose. | optional mask or reference images are sent to the service you choose. |
| 96 | Your gallery is never scanned | Your photos are never scanned |
| 97 | The remote provider may retain | The service may retain |

### `featureaiedit/network/EditJobRunner.kt`

| Line | Before | After |
|---|---|---|
| 237 | AI image edits | Edit with AI |
| 241 | ATLAS AI Edit | Edit with AI |
| 242 | Processing your selected image | Editing your photo |

### `featureaiedit/settings/AiEditSettingsPanel.kt`

| Line | Before | After |
|---|---|---|
| 289 | AI Edit needs a service | Edit with AI needs a service |
| 739 | update ATLAS | update Atlas |

### `featureaiedit/settings/ProviderRegistry.kt`

| Line | Before | After |
|---|---|---|
| 167 | ATLAS-compatible | Atlas-compatible |

### `featureaiedit/ui/AiEditCompareViewer.kt`

| Line | Before | After |
|---|---|---|
| 389 | Retry | Try again |

### `featureaiedit/ui/AiEditScreen.kt`

| Line | Before | After |
|---|---|---|
| 374 | AI Edit | Edit with AI |
| 569 | Check your gallery before | Check Pictures before |
| 674 | stored on this device | stored on this phone |

### `featureaiedit/ui/AiEditStateMachine.kt`

| Line | Before | After |
|---|---|---|
| 270 | Choose Retry to start | Choose Try again to start |

### `featureface/work/ManualPeopleScanWorker.kt`

| Line | Before | After |
|---|---|---|
| 46, 57 | Preparing face scan | Getting ready |
| 56 | Stopping face scan | Stopping |
| 116 | Face scanning | Finding faces |
| 217 | Waiting for safe scan conditions | Waiting for the phone to be ready |
| 221 | Waiting for current photo access | Waiting for photo access |

### `featureidentity/ui/CandidateStudioScreen.kt`

| Line | Before | After |
|---|---|---|
| 362 | Check your gallery before | Check Pictures before |

### `featureidentity/ui/ReferencePhotosSheet.kt`

| Line | Before | After |
|---|---|---|
| 308 | Root | On device |

### `featurepeople/splitpreview/SplitPreviewScreen.kt`

| Line | Before | After |
|---|---|---|
| 187 | Retry | Try again |

### `featuresearch/face/FaceSearchResultsScreen.kt`

| Line | Before | After |
|---|---|---|
| 231 | People scans new and edited photos on this device first. Try again once it has, | People looks for faces in new and edited photos first. Try again once it has, |
| 235 | The on-device face models load with the next People scan. Try again shortly. | Try again in a moment. |
| 237, 431 | No photo was changed. Try again. | Try again. |
| 239, 420 | No faces are indexed yet. | Atlas has not found faces yet. |
| 239 | Turn on face discovery in People. | Turn on Group faces into people. |
| 419 | Searching your photos on this device… | Searching your photos… |
| 421 | Turn on face discovery in People. ATLAS scans your photos on this device only, then you can | Turn on Group faces into people. Atlas looks at your photos on this phone only, then you can |
| 424 | Your photos need to be scanned again. | Atlas needs to find the faces again. |
| 424 | Go to People to check face discovery, then search again. | Check People to see if Atlas has finished finding faces, then search again. |
| 427 | Nothing was kept. Search again once photo access and face discovery are on. | Search again once photo access and Group faces into people are on. |
| 428 | Search unavailable, try again. | Not enough memory for this search. |
| 429 | This device ran out of memory preparing face search. No photo was changed. | Close some apps and try again. |
| 433 | Only photos People has scanned are searched. | Only photos in which Atlas has looked for faces are searched. |

### `featuresearch/face/QueryFacePickerScreen.kt`

| Line | Before | After |
|---|---|---|
| 79 | Face scanning is busy. | Atlas is still finding faces. |
| 83 | Unable to read faces from this photo. | Couldn't look for faces in this photo. |
| 85 | Finding faces on this device… | Finding faces… |

### `featuresearch/scene/SceneSearchPanel.kt`

| Line | Before | After |
|---|---|---|
| 118 | Turn on Visual search in Library status. Atlas looks at your photos on this phone only. | Turn on Search by what is in a photo in Settings. Atlas looks at your photos on this phone only. |
| 119, 133 | Open Library status | Open settings |
| 131 | Visual search needs a fresh look at your photos | Atlas needs a fresh look at your photos |
| 132 | This version of Atlas reads photos differently. Rebuild the index in Library status. | This version of Atlas reads photos differently. Turn Search by what is in a photo off and on in Settings. |
| 139 | Your library changed while searching | Your photos changed while searching |

### `featuresearch/visual/FindSimilarRoute.kt`

| Line | Before | After |
|---|---|---|
| 254 | Turn on the Visual search index in Settings. ATLAS compares your photos on this device only. | Turn on Search by what is in a photo in Settings. Atlas compares your photos on this phone only. |
| 257 | Try again once the Visual search index in Settings has finished. | Try again once Search by what is in a photo in Settings is up to date. |
| 260 | ATLAS couldn't read it on this device. No photo was changed. | Atlas couldn't read it. Choose another photo. |
| 261 | No photo was changed. Try again. | Try again. |

### `featurevisual/search/VisualSearchResultsScreen.kt`

| Line | Before | After |
|---|---|---|
| 131 | Comparing photos on this device… | Comparing photos… |
| 134 | Try again once indexing has finished. | Try again once Search by what is in a photo in Settings is up to date. |
| 136 | Similar-photo search is being rebuilt for an updated model. | Atlas is looking at your photos again for this version. |

### `featureaiedit/provider/selfhost/AtlasProtocolProvider.kt`

| Line | Before | After |
|---|---|---|
| 28 | Custom ATLAS server | Custom Atlas server |

### `featureeditor/tools/ai/AiToolHost.kt`

| Line | Before | After |
|---|---|---|
| 28 | AI Edit | Edit with AI |

### `featureeditor/ui/panels/DecoratePanel.kt`

| Line | Before | After |
|---|---|---|
| 314 | Text · | Text, |
| 315 | Emoji · | Emoji, |
| 824 | } · layer selected | }, layer selected |
| 947 | ${DecorateEdits.name(selected)} · ${position} | ${DecorateEdits.name(selected)}, ${position} |

## Added after the first run on the test phone

`PeopleDiscoveryHost.kt` and `PersonPageRoute.kt` waited for two other pull requests, and the renders showed that Back up names still spoke of exporting and importing "People names" and "reviews". These lines are those of `main` at [`c801e96b4`](https://github.com/LPStruiksma/atlas-gallery/tree/c801e96b4). Where a sentence became plainer, the reason it came from is written to the log next to it.

### `PeopleDiscoveryHost.kt`

| Line | Before | After |
|---|---|---|
| 1426 | Waiting for current photo access | Waiting for access to your photos |
| 1474, 2505 | The on-device face model could not be loaded. No photo was changed. | Atlas couldn't load what it needs to find faces. |
| 1767 | The visual index could not get a consistent list of your photos. | Your photos kept changing while Atlas looked at them. |
| 1772 | full). Turn it on again to retry. No photo was changed. | full). Turn it off and on to try again. |
| 1768, 1772 | Turn it on again to retry. No photo was changed. | Turn it off and on to try again. |
| 1771 | The visual index could not be saved on this phone (storage may be | Atlas couldn't save what it saw in your photos (the storage may be |
| 1778 | The visual index encountered an error. Turn it off and on to retry. | Something went wrong while Atlas looked at your photos. Turn it off and on to try again. |
| 1847 | The on-device visual search model could not be loaded. No photo was changed. | Atlas couldn't load what it needs to look at your photos. Turn it off and on to try again. |
| 1852 | The on-device visual search model does not match its index. No photo was changed. | Atlas needs a fresh look at your photos. Turn it off and on to start. |
| 2321 | The private face index could not be prepared. No photo was changed. | Atlas couldn't open the faces it found earlier. |
| 2328 | The private face index could not be written. No photo was changed. | Atlas couldn't save the faces it found. The storage may be full. |
| 4071 | Detected face ${i + 1} | Face ${i + 1} |
| 4072 | Found on this device. Not a named person. | Has no name yet. |
| 4467, 4468 | so ATLAS can't | so Atlas can't |

### `PersonPageRoute.kt`

| Line | Before | After |
|---|---|---|
| 824 | Library status is in Settings. Close this photo to get there. | You find this in Settings. Close this photo to get there. |
| 987, 1421 | Unnamed group | No name |

### `MainActivity.kt`

| Line | Before | After |
|---|---|---|
| 3358 | Exported ${it.names} People names and ${it.reviewDecisions} reviews | Saved ${names} names and ${answers} answers |
| 3361 | Couldn’t export People names | Couldn’t save the names |
| 3377 | That file is not a People names backup | That file isn’t a backup of names |
| 3378 | Couldn’t open the People names backup | Couldn’t open that file |
| 3387 | Export People names? | Save names to a file? |
| 3405 | Import People names? | Restore names from this file? |
| 3429 | Names import: ${it.applied} applied, ${it.skipped} skipped | ${it.applied} restored, ${it.skipped} left out |
| 3432 | Couldn’t import People names | Couldn’t restore the names |
| 3436 | Text("Import") | Text("Restore") |
| 3408 | ${selected.second.names} names and ${selected.second.reviewDecisions} review decisions. | ${namesAndAnswers(…)}. |

### `featurepersistence/PeopleSafBackupIO.kt`

| Line | Before | After |
|---|---|---|
| 80 | This file contains private People names, birth dates, relationships, groups, review keys and photo memories, | This file holds private names, birth dates, relationships, groups, your answers about faces, and memories of photos |
| 81 | including text, file names and folder hints. It contains no photos or face vectors. | with their text, file names and folders. It holds no photos and nothing a face can be recognised by. |
| 85 | Import adds groups and saved memories. It keeps existing relationships and memories. | Restoring adds groups and memories, and keeps the relationships and memories you have. |
| 86 | It applies names, birth dates, hidden and ignored flags and review | People that Atlas found again on this phone get their name, birth date and your answers back, |
| 87 | decisions for existing local People keys. Matching names may be updated. Unknown | and are hidden or ignored again. The names they have now may change. What belongs to nobody here, |
| 88 | keys and conflicting decisions are skipped; photos stay untouched. | or goes against an answer you gave, is left out. Your photos do not change. |
