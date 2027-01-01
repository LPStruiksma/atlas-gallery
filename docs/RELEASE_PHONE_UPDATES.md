# ATLAS phone updates signed by GitHub (G402 U17, #497)

**Owner decision, 2026-11-09 14:42Z:** "GitHub signs, one tap on phone". The permanent ATLAS key goes once into GitHub's locked secret storage; after that every merged ATLAS change on `main` becomes a signed release that the S24+ installs as an update. This replaces the earlier "key never in GitHub" stance by Lukas's explicit choice. The Mac stays as the fallback, as described [below](#fallback-on-the-mac-without-github-signing). It still names its build `0.3.<build>` from the legacy tags; its versionCode stays above them, but it is an emergency path and does not follow the semantic versions.

## How it works

`.github/workflows/release-signed.yml` runs on **every push to `main`** that changes `app/**`, `build.gradle.kts`, `settings.gradle.kts`, `gradle/**` or the workflow itself. It has no PR, manual, tag or schedule trigger, and `scripts/audit_stable_signing_workflow.py` (run by `signing-safety.yml`) fails if one is added.

1. **build** (no secret, no environment, read-only token): checks out the pushed `main` commit, picks the version, runs `gradle :app:assembleRelease` with no signing configuration (Gradle checks every downloaded library first, see [Dependency verification](#dependency-verification)), `zipalign`s the unsigned APK and hands it to the next job with a checksum.
   - `versionName` is a **semantic version** (`MAJOR.MINOR.PATCH`) picked by `scripts/atlas_release.py` from the `changelog.d/` fragments merged since the newest `vX.Y.Z` tag: any `feature` raises MINOR, otherwise PATCH; `major` is reserved for Lukas's call. The first one is **0.4.0**, above every legacy `0.3.<build>` release. Rules and fragment format: [`changelog.d/README.md`](../changelog.d/README.md).
   - `versionCode` stays a **build number**: UTC `yyMMddHH` × 10 + minute ÷ 6 of the merge commit, chained to be at least one above the previous release (and above legacy `v0.3.261120028`), so it only ever goes up. It is recomputed from tags and commit times; nothing is stored. The stamp is written in the runner's working copy only, never committed.
   - Release notes (shown by Obtainium before an update) = the fragments grouped as New / Improved / Fixed / Under the hood, plus "Other merged changes" for merged PR titles without a fragment, then build number, commit and signer.
   - The same fragments become `app/src/main/assets/atlas_changelog.json` (all semantic releases, newest first, internal entries left out) for the in-app changelog.
2. **sign** (environment `release`, the only job with `contents: write`): never checks out or runs repository code and uses the runner's own Android SDK (no third-party action). It decodes the keystore into a private temp folder (`umask 077`), signs with `apksigner` (passwords only through its environment), and deletes the keystore at once and again in an `always()` step. It then refuses the APK unless:
   - exactly one signer, equal to `5f15596090e3cfa339c2fd73a2039a23ecca9d02ae4e3506e22dabe976ce170b` (the M1 key);
   - package `nl.atlas.gallery`, the expected versionCode/versionName, aligned, not debuggable.
3. Publishes GitHub release `vX.Y.Z` (title "Atlas X.Y.Z") with `ATLAS-X.Y.Z.apk` and `SHA256SUMS`. Releases up to 2026-11-20 used `v0.3.<build>`.

All actions are pinned by full commit SHA. If the secrets are missing the sign job fails with a pointer to this page and publishes nothing.

## Lukas: one-time setup on the Mac (about 3 minutes)

1. In Terminal, copy the key as text (nothing is printed):
   ~~~bash
   base64 -i ~/ATLAS-signing/atlas-permanent.p12 | pbcopy
   ~~~
2. Open <https://github.com/LPStruiksma/atlas-gallery/settings/environments/new>, name it `release`, press **Configure environment**.
3. Under **Deployment branches and tags** choose **Selected branches and tags** → **Add deployment branch or tag rule** → `main`.
4. **Add environment secret**: name `ATLAS_RELEASE_KEYSTORE_B64`, value: paste (Cmd+V).
5. **Add environment secret**: name `ATLAS_RELEASE_KEY_PASSWORD`, value: the key's password (the one you type in the Mac pastes).
6. Clear the clipboard: `pbcopy < /dev/null`.

Keep the USB backup of the key; GitHub secrets cannot be read back.

## Lukas: phone updater (S24+, once)

`atlas-gallery` is a public repository (since 2026-11-13), so Obtainium needs **no GitHub token**.

1. Install **Obtainium** from <https://github.com/ImranR98/Obtainium/releases> (the `app-arm64-v8a-release.apk`) or F-Droid.
2. **Add app** → URL `https://github.com/LPStruiksma/atlas-gallery` → **Add**. It finds the newest release and offers `ATLAS-<version>.apk`.
3. Tap **Install**. Android shows "Update". Because the signer is the same permanent key, ATLAS keeps its data.

Historical: before the move, Obtainium pointed at the private `atlas-native` repository and needed a read-only token. That entry and token can be removed.

After that, Obtainium checks in the background and notifies you when a new ATLAS release exists; one tap installs it.

## When something goes wrong

- Sign job says secrets are missing → redo the Mac setup, then re-run the failed workflow run from the Actions tab.
- "signer … is not the ATLAS key" → the secret holds another keystore; nothing was published. Redo step 1–4 with `~/ATLAS-signing/atlas-permanent.p12`.
- No release after a merge → the merge did not touch app or build files (by design), or the run is still going.
- **"Dependency verification failed"** in the build job → nothing was signed or published. Gradle got a file that is not in `gradle/verification-metadata.xml`, or one with another digest. Gradle names the file. Follow [When a build stops on it](#when-a-build-stops-on-it).
- GitHub cannot sign at all → [Fallback on the Mac](#fallback-on-the-mac-without-github-signing).

## Dependency verification

Since #1240 every library, plugin and build tool that Gradle downloads must match a SHA-256 digest in [`gradle/verification-metadata.xml`](../gradle/verification-metadata.xml). That file is in Git. Gradle applies it by itself to every build: on a PR, on `main`, in the signed release, on the Mac and in a cloud seat. A file that is missing from the list or has another digest stops the build before its code is used.

- `verify-metadata` is `true`, so the descriptors (`.pom`, `.module`) are checked too. `verify-signatures` is `false`, so no build asks a key server. Both stay that way.
- The list has no trusted groups and no ignored files, and one digest per file with the one exception below. Never add anything by hand to get a build through, and never use `--dependency-verification=off` or `lenient`.
- **The exception: plugin pointers.** A file `<plugin id>.gradle.plugin-<version>.pom` only names the library that holds the plugin. The Gradle Plugin Portal writes its own text for some of them, and Gradle takes that text when Maven Central refuses a request (HTTP 429). That stopped the [first release run with this check](https://github.com/LPStruiksma/atlas-gallery/actions/runs/53119030270/job/164509234278). So a pointer may have the Portal's digest as `also-trust`. The refresh script adds it, and only when both texts name the same one library and nothing else. That library has its own single digest.
- An ordinary build never changes the list.
- The repositories behind it are Google Maven, Maven Central and the Gradle Plugin Portal. CI and cloud seats may download from a mirror, because the digest decides, not the address.
- Not covered: what Gradle does not download as a dependency. That is Gradle itself (pinned by digest in `release-signed.yml` and `owner_mac_release.sh`), the JDK, the Android SDK, GitHub Actions, and the Android jars Robolectric fetches for unit tests.

### Changing a dependency

Do this in the same PR as the new version number, on Linux or a Mac with Gradle 8.13 and the Android SDK (a cloud seat gets the SDK from `scripts/dev/seat-android-setup.sh`):

~~~bash
bash scripts/refresh_dependency_verification.sh --report /tmp/dependency-changes.tsv
git diff gradle/verification-metadata.xml
~~~

The script compares a fresh list with the one committed at `HEAD`, which is the trusted one:

- **The same file with the same digest** is kept.
- **The same file with another digest, or with a second one,** stops the script, and nothing is written. A published version never changes its bytes. Find out why before anything else, also when the repository itself now serves the new bytes. If you cannot explain it, leave the dependency alone and report it on the PR.
- **A new file**, which every new version is, is looked up at its own repository: the published SHA-256, or the bytes when none is published. A mirror or the Gradle cache does not count. A file the repository does not have, or has with another digest, stops the script.
- **A plugin pointer** that the Plugin Portal words differently gets the Portal's digest next to its own, as described above. A Portal text that names another library, or holds anything more, stops the script.
- **A file that is no longer requested** is kept and listed. You may delete its lines by hand once no branch uses that version.

Then review before you commit:

1. Each new line belongs to the dependency you changed, or to something it brings along.
2. No existing digest changed: `git diff gradle/verification-metadata.xml | grep '^-.*<sha256'` prints nothing, unless you deleted old versions yourself.
3. `verify-metadata` is still `true` and `verify-signatures` still `false`.

Put the script's summary in the PR. `test/additive-regressions/dependency-verification-1240.mjs` checks the settings and the digests in CI.

### When a build stops on it

Gradle's message names the file. The digests are in its report, `build/reports/dependency-verification/…/dependency-verification-report.html`. CI does not keep that report, so build the same commit yourself (`gradle :app:assembleRelease`) to read it.

- **"Expected a sha256 checksum of … but was …"**: the file is listed and is different. The message in the log says "This can indicate that a dependency has been compromised". Do **not** refresh. First rule out a broken download: delete that one file and build again.
  ~~~bash
  find "${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1" -name '<file name>' -delete
  ~~~
  If it stays different, treat it as a replaced library. Keep the release stopped, and report the file, both digests and the repository it came from.
- **The checksum is missing** (the log says "If the artifacts are trustworthy, you will need to update the gradle/verification-metadata.xml file"): a dependency changed without a refresh, or a task needs a file that no listed task needed. Run the script above on a branch from the failing commit and open a PR. Its merge builds the next release by itself.
- **`:app:generateBaselineProfile`** is started by hand and needs an emulator. It has not run with this list yet, so the tools it loads on the device are not proven. If it stops, the log has the same message and the answer is the same.

## Fallback on the Mac, without GitHub signing

This replaces the release paste in [P0_SIGNING_AND_FRESH_START.md](P0_SIGNING_AND_FRESH_START.md), which still clones the frozen `atlas-native` archive. What `scripts/owner_mac_release.sh` checks and does is described there and has not changed. It needs the key and tools from the first Mac setup. Put the full 40-character commit SHA from `main` in the first line:

~~~bash
COMMIT=<full commit SHA from main>
REPO=~/ATLAS-M1/atlas-gallery
[ -d "$REPO/.git" ] || git clone -q https://github.com/LPStruiksma/atlas-gallery.git "$REPO"
git -C "$REPO" fetch -q origin && git -C "$REPO" checkout -q --detach "$COMMIT" && bash "$REPO/scripts/owner_mac_release.sh" "$COMMIT"
~~~

The list holds the macOS build of AAPT2 (`aapt2-…-osx.jar`), the one build tool that differs per system. Its digest was checked at Google Maven. **The release build has not run on a Mac with this list**, neither on Apple Silicon nor on Intel. If it stops on dependency verification:

1. Read which file it names, in the log the script points to. If that file is listed with **another** digest, stop here and follow [When a build stops on it](#when-a-build-stops-on-it).
2. If its digest is **missing**, refresh on that Mac, on a branch from the same commit:
   ~~~bash
   cd ~/ATLAS-M1/atlas-gallery && git switch -c mac-dependency-verification "$COMMIT"
   export JAVA_HOME="$HOME/ATLAS-M1/tools/jdk-17.0.13+11/Contents/Home" ANDROID_HOME="$HOME/ATLAS-M1/android-sdk"
   export PATH="$JAVA_HOME/bin:$HOME/ATLAS-M1/tools/gradle-8.13/bin:$PATH"
   bash scripts/refresh_dependency_verification.sh --report ~/ATLAS-M1/dependency-changes.tsv
   git diff gradle/verification-metadata.xml
   ~~~
   The script checks each new digest at its repository. Review the diff as described under [Changing a dependency](#changing-a-dependency).
3. Commit it. `owner_mac_release.sh` builds from a Git archive of the commit you name and **throws away everything that is not committed**, so a refreshed file in the working folder alone changes nothing:
   ~~~bash
   git add gradle/verification-metadata.xml && git commit -m "Dependency verification: files the Mac build needs"
   COMMIT="$(git rev-parse HEAD)"
   ~~~
4. Build again from this clone, which holds the new commit, with its new full SHA:
   ~~~bash
   bash ~/ATLAS-M1/atlas-gallery/scripts/owner_mac_release.sh "$COMMIT" ~/ATLAS-M1/atlas-gallery
   ~~~
5. Push the branch and open a PR, so that `main` has the same list.
