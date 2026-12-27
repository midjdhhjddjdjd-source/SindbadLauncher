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

All of them are optional: the build degrades instead of failing, and none of them can block a release.
There is no token for the agreement text any more - it is the repository's own `NOTICE.md` (see below).

| Secret | Used for | If missing |
| --- | --- | --- |
| `KEY_PASSWORD` | signing key password | release variant is signed with the bundled debug keystore and the build logs a warning |
| `STORE_PASSWORD` | keystore password | same |
| `OAUTH_CLIENT_ID` | Microsoft sign-in | the account flow has no client id |
| `CURSEFORGE_API_KEY` | mod search | CurseForge search returns nothing |

## The agreement text

There is no separate legal-documents repository and no token. The build copies the repository's own
`NOTICE.md` into the APK at `assets/notice/NOTICE.md` (`syncNoticeAsset` in
`ZalithLauncher/build.gradle.kts`), and the welcome screen shows it as the unofficial-modification
notice. The accepted version is derived from the notice's own hash, so the screen only comes back
when the text actually changes.

Two consequences for a new host: nothing to configure, and nothing that can fail at release time.
A release whose APKs are missing that asset is a defect in the build, not a missing secret, and the
unit tests cover the copy rather than a network fetch.

## Steps, in order

1. Create the repository on the new host, private, and push all three branches from the local
   clone or from the bundle: `4.0-foundation` (the 5.0 work), `main` (mirror), `release-dual-apk`.
2. Confirm the push carried the binaries: `git ls-tree -r --name-only HEAD | grep -c jniLibs`
   should be non-zero, and the clone should be roughly 900 MB. A 5 MB clone is missing them.
3. Turn on Actions (or the equivalent CI) for the repository, and enable the two workflows:
   `Build CI` on push to `4.0-foundation` and `release-dual-apk`, `Fork Release` on release.
4. Add the secrets above. All of them degrade rather than block: a release can be built and published
   on a host with none of them set. There used to be a fifth, a token for the agreement text; it is
   gone along with the separate repository, see "The agreement text" above.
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
- **Fails with a missing `assets/notice/NOTICE.md`**: the `syncNoticeAsset` copy did not run, which
  means `NOTICE.md` is missing from the tree rather than a secret being unset.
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
- Every APK carrying `assets/notice/NOTICE.md`, which the build now copies from the tree, so this
  needs nothing reachable from outside.
- Ten assets attached, and at least the arm64 light and offline APKs downloaded anonymously and
  hash-checked, with `versionName` read out of the APK manifest. That is how the 4.0.0 release was
  verified, and the release page has since become unreachable to strangers, so the check is worth
  repeating on the new host before any link is handed out.

## What is still unverified in the code being moved

Everything after `7f62eea44` was written without a compiler: the arm64 CI loop, `MrPackInstaller`,
`MrPackWriter` and `InstanceFolderTransfer`, with 21 tests between them. They are committed locally
and in the bundle, and none of them has run. The first green build on a new host is the first
evidence any of it compiles.

## A lean repository, and what it costs

The 919 MB repository is mostly vendored binaries and arrived as a fork of a public project. Bulk
fork plus bulk push is the shape hosting abuse filters act on, so the next home should be small.

Measured at the tip, not estimated:

| Path | Size | Input or output |
| --- | --- | --- |
| `ZalithLauncher/src/main/jniLibs` | 218 MB | input: prebuilt `.so`, no build recipe in this repository |
| `ZalithLauncher/src/main/assets/runtimes` | 151 MB | input for the bundled APK |
| `ZalithLauncher/libs` (`*.aar`) | 111 MB | input: prebuilt, consumed by `fileTree("libs")` |
| `Terracotta/src/main/jniLibs` | 31 MB | input: prebuilt `.so` |
| `LWJGL/*/libs` | 24 MB | input: vendored jars; this tree patches LWJGL, so not a plain Maven substitution |
| `ZalithLauncher/src/main/assets/app_runtime` | 22 MB | generated: `LWJGL/3.3.3` and `LWJGL/3.4.1` set their jar `destinationDirectory` to this path. Evidence only, not proven by a build; see below |

Lean tree with all of the above excluded: **26 MB**. Full working tree: 579 MB. `.git`: 967 MB.

### Cloning options as they stand today

- `git clone --depth 1`: complete, buildable working tree, 579 MB, `.git` 370 MB. The cheapest
  handoff that still builds.
- `git clone --filter=blob:none`: the checkout still fetches every blob, so the transfer is the same
  and only `.git` is smaller. Not a route to a small repository.
- Full history (919 MB bundle): needed only for archaeology, not for building.

### The `app_runtime` directory, and why it stays in git for now

The build scripts do write it: `LWJGL/3.3.3/build.gradle.kts:55` and `LWJGL/3.4.1/build.gradle.kts:52`
both set the merged-modules jar `destinationDirectory` to
`ZalithLauncher/src/main/assets/app_runtime/lwjgl/<version>`, and the directory holds nothing but
those jars, 9 MB for 3.3.3 and 13 MB for 3.4.1, with no natives in it. So it is a build output that
was committed back into the source tree.

That is evidence, not proof: nobody has run the build with the directory removed and watched it come
back, and no compiler here can settle it. **It stays in git** until a host build demonstrates that
it regenerates. Removing it is worth 22 MB and not worth a build that fails on a missing jar.

### What taking the binaries out of git costs

- **JRE runtimes: the easy one.** Already published as release assets by `jre_bundles.yml` under the
  `jre-runtimes` tag, and already downloaded at runtime by the light build through `UrlManager`.
  Fetching them at build time for the bundled APK reuses a path that is already in production.
- **`.aar`s and `.so` files: the expensive one.** Prebuilt, with no recipe in this repository and no
  download path today. To remove them from git they must be published as their own release with a
  sha256 manifest and fetched by the build: roughly 350-400 MB per cold build.
- That is one more network dependency in a build that already loses jobs to plugin-resolution
  flakes. Mitigate with a sha256 check, a retry, and a CI cache keyed on the manifest hash. On a
  good runner it is a minute or two; on a bad one it is a retried job.
- The offline build must fail loudly if the runtime fetch fails. Quietly producing a light APK and
  labelling it offline is worse than a red build.
- Every fetched artifact carries a **pinned checksum in the repository**, and the build verifies it
  before using the file. A successful download is not evidence of the right bytes; the reason to move
  these files out of git is that we stop trusting whatever arrives, so the fetch step has to prove it.

### Order of operations

1. Land the code on the new host in whatever shape it takes. The bundle is the only complete copy;
   delete nothing from it until the new home has both the tree and the binaries.
2. Make the new repository lean by starting it with a single commit of the 26 MB tree, not by
   rewriting history. The full history stays in the bundle, so nothing is lost.
3. Publish the binaries as their own release with checksums, add the fetch task, then build.

## A second host as a mirror

The remote is a value, not a fact about the project: nothing in the build or the app knows the
repository URL except `UrlManager.kt`, which is where the runtime download base lives.

To add a mirror once credentials exist:

```
git remote add mirror <mirror-url>
git push mirror work:refs/heads/4.0-foundation main:refs/heads/main release-dual-apk:refs/heads/release-dual-apk
```

and to keep both current after a commit, push both remotes in the same breath rather than "later":

```
git push origin work:refs/heads/4.0-foundation && git push mirror work:refs/heads/4.0-foundation
```

Two rules that make the mirror worth having: it is written to on the same day as the primary, and
the bundle in `/downloads` is refreshed on the same day too. A mirror that lags by a day is not a
backup, it is a second thing to check.

If the mirror becomes the primary, the only code change is the base URL in `UrlManager.kt`
(`URL_JRE_BUNDLES` and the fallback list below it), plus the repository URL in `docs` and `README`.
Nothing else in the source names a host.

## Release artifacts that do not live in the repository

A release attached to a repository dies with the repository. The rule that follows: the APK is
published somewhere the launcher can be re-pointed at, and the repository release is a convenience
copy.

What can be done without an account in Moza's name: the built APKs and the bundle are handed to the
person who will hold them (already the case for the bundle and the source snapshot), and if a public
download host is acceptable, an upload there gives a link that survives the account. That last one is
his decision, not a default: anyone with the link can download the file, and some hosts cannot delete
it afterwards. It should be a deliberate choice, made once, with that said out loud.

### The scripts that make it real

- `scripts/make-lean-tree.sh <dest> [ref]` writes a source-only tree. It does not carry its own list
  of what to exclude: it reads `binaries.sha256`, so the tree and the manifest cannot drift apart.
  The first version of this script had a hand-written exclude list and left 29 binary files in the
  tree while the manifest still called them missing, which is exactly the failure this avoids.
- `binaries.sha256` is the manifest: 136 files, 530 MB, one line of `sha256  path` each.
- `scripts/fetch-binaries.sh <base-url>` downloads each missing file and verifies it, and
  `--check` verifies without downloading. A wrong hash is a hard failure: the script exits non-zero
  and says "do not build on this tree". Tested against a local file:// source: fetch, check, tamper
  (exit 1, mismatch named), and repair all behave.

Measured today: the lean tree is **50 MB**, not 26 MB, because `assets/app_runtime` (22 MB) stays in
git until a build proves it regenerates. 26 MB is what it becomes once that is proven.
