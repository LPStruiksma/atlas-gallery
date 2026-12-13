# atlas-gallery #1652 VIDEO-AUTO renders (evidence only)

Source head: 69736a3fdaf5306f54c9d9e602078037d7c829c5 (PR branch claude/project-thread-sh2zzc).
`jvm/`: Roborazzi renders of the real AtlasSettingsScreen, 1080x2340, light + dark,
from `VideoAutoplaySettingsJvmScreenshotTest` (100 % text, 200 % text, switch OFF).
Emulator journey renders (viewer-video-autoplay-1652-*.png) come from the PR's exact-head CI artifacts.
Never merge this branch.

Still exact for head d7a151fb78f8dc05dd70219a413a320eef71e9a6: that commit changes only GalleryViewer.kt and tests, not AtlasSettingsScreen.kt or ViewerVideoAutoplay.kt (git diff 69736a3..d7a151f -- those files is empty).

`emulator/`: exact-head renders from PR head c3048bb5ed99453ab51f1c24bceb5f2c966895c2, build-apk run 49109476818 (all shards green), artifact ATLAS-android-UI-evidence: viewer playing on open, playing after a swipe, paused with the switch OFF.
