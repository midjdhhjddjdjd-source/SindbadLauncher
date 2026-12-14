# Moving the repository to a new host

Written while the account is restricted, so that the first push to a new host is a build and
not a debugging session. Nothing here has been executed on a new host; it is the list of what
the existing workflows expect, taken from the workflows and the build scripts themselves.

## What the build needs, exactly

Read from `.github/workflows/build.yml`, `settings.gradle.kts` and the module build scripts.

| Thing | Value | Where it is required |
| --- | --- | --- |
| JDK | 21 (temurin) | every job; the Gradle wrapper is 9.5.0 and refuses anything older than 17 |
| Android SDK | platform **37**, build tools that match | `compileSdk = 37` in `ZalithLauncher`, `Terracotta`, `LayerController`, `ColorPicker`, `InputMap` |
| Android NDK | `27.0.12077973` | installed by the workflow if the runner image lacks it; `ANDROID_NDK_HOME` is exported |
| Rust | stable, targets `aarch64-linux-android`, `armv7-linux-androideabi`, `i686-linux-android`, `x86_64-linux-android` | the fmhash and PetLib native builds |
| cargo-ndk | 4.1.2, downloaded as a release tarball from `bbqsrc/cargo-ndk` | both build paths |
| Gradle | wrapper 9.5.0, checked in | nothing else |
| Submodules | none (`submodules: recursive` is harmless but there is no `.gitmodules`) | checkout |
| Repositories | `google()`, `mavenCentral()`, `gradlePluginPortal()`, `jitpack.io`; mirrors `maven.aliyun.com` and `repo.huaweicloud.com` as fallbacks | `settings.gradle.kts` |

Vendored binaries the build reads straight out of the tree: `ZalithLauncher/src/main/assets/runtimes/`
(JRE 17, 21, 25 archives), `ZalithLauncher/src/main/jniLibs/`, `Terracotta/src/main/jniLibs/`,
`ZalithLauncher/libs/*.aar`, `LWJGL/*/libs`. These are why the repository is 919 MB. A clone
missing them compiles nothing, so the new host must receive the **full** history or a working
tree that includes them; the 5.7 MB source snapshot is not enough to build.

## Secrets the workflows read

All optional in the sense that the build degrades instead of failing, except the legal-docs one.

| Secret | Used for | If missing |
| --- | --- | --- |
| `KEY_PASSWORD` | signing key password | release variant is signed with the bundled debug keystore and the build logs a warning |
| `STORE_PASSWORD` | keystore password | same |
| `OAUTH_CLIENT_ID` | Microsoft sign-in | the account flow has no client id |
| `CURSEFORGE_API_KEY` | mod search | CurseForge search returns nothing |
| `LEGAL_DOCS_TOKEN` | fetching `ZalithLauncher/legal-docs` at the pinned ref | **the build throws** `LEGAL_DOCS_TOKEN is required to fetch legal docs.` |

The legal documents are fetched from a **separate repository**, `ZalithLauncher/legal-docs`
(overridable with `-Plegal_docs_repo=`), pinned by `-Plegal_docs_ref=`, and verified against
`ZalithLauncher/legal-docs.sha256` in the release workflow. On a new host either that repository
must be reachable with the token, or the build must be given `-Plegal_docs_local_dir=` pointing at
a local copy. This is the single most likely reason a first release build fails for a reason that
has nothing to do with our code.

## Steps, in order

1. Create the repository on the new host, private, and push all three branches from the local
   clone or from the bundle: `4.0-foundation` (the 5.0 work), `main` (mirror), `release-dual-apk`.
2. Confirm the push carried the binaries: `git ls-tree -r --name-only HEAD | grep -c jniLibs`
   should be non-zero, and the clone should be roughly 900 MB. A 5 MB clone is missing them.
3. Turn on Actions (or the equivalent CI) for the repository, and enable the two workflows:
   `Build CI` on push to `4.0-foundation` and `release-dual-apk`, `Fork Release` on release.
4. Add the five secrets above. `LEGAL_DOCS_TOKEN` and the legal-docs repository are the two that
   block a release; the rest degrade.
5. Check the runner image has JDK 21, Android platform 37 and NDK 27.0.12077973 available. If the
   image does not ship platform 37, the workflow's `sdkmanager` step only installs the NDK, so the
   platform has to be installed explicitly or the image swapped. **This is the second most likely
   first-build failure.**
6. Run `Build CI` once by hand (`workflow_dispatch`) before pushing anything new, and expect the
   first run to be slow: the Gradle home cache and the Rust target cache are cold, and the
   dependency download dominates.
7. Only then push the 5.0 commits, and read the first result as a toolchain check, not a code
   check.

## Telling an infrastructure failure from a code failure

The distinction matters because both show up as a red build and only one of them is ours.

- **Fails in under a minute, before any Kotlin compiles, with a plugin or dependency resolution
  error** naming a repository: network or mirror problem, not our code. Retry once; the workflow
  already stops the Gradle daemon and retries three times with a 60 second pause.
- **Fails with `LEGAL_DOCS_TOKEN is required`**: secret or legal-docs repository missing.
- **Fails with `Failed to find target with hash string 'android-37'`** or an `sdkmanager` licence
  error: SDK platform missing on the runner.
- **Fails with `cargo ndk` not found, or a missing Rust target**: the Rust setup step did not run
  or the target list was trimmed.
- **Fails inside `:ZalithLauncher:compileDebugKotlin` or later, with a file and a line**: that is
  our code, and it is the first real signal we will have had since 7f62eea44.

## What "green" has to mean before the release is cut again

- `tests=… failures=0 errors=0` in the unit-test step, printed by the summary script. The current
  known-good baseline was 315 tests, 0 failures, 0 errors, 30 skipped, with four tests quarantined
  and annotated: `VersionCompareTest`, `ContentManagerTest`, `FileTest.testCalculateFileSha1`,
  `MurmurHash2IncrementalTest.testTwoWay`.
- The five-architecture matrix and the ten-file release only on a tag or a manual dispatch.
- The release workflow's legal-document check passing for every APK, which needs the legal-docs
  repository reachable.
- Ten assets attached, and at least the arm64 light and offline APKs downloaded anonymously and
  hash-checked, with `versionName` read out of the APK manifest. That is how the 4.0.0 release was
  verified, and the release page has since become unreachable to strangers, so the check is worth
  repeating on the new host before any link is handed out.

## What is still unverified in the code being moved

Everything after `7f62eea44` was written without a compiler: the arm64 CI loop, `MrPackInstaller`,
`MrPackWriter` and `InstanceFolderTransfer`, with 21 tests between them. They are committed locally
and in the bundle, and none of them has run. The first green build on a new host is the first
evidence any of it compiles.
