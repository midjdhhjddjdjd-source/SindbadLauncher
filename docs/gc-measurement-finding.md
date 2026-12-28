# GC flags: not measurable on the emulator rig, closed with the numbers

Status: closed 2026-12-28. The arm was built, the rig could not resolve it, and the reason is below
rather than in a commit message.

## The question

Whether a different collector helps on a 3 GB phone. The candidate was `-XX:+UseSerialGC` (fewer GC
threads competing with the render thread, longer full pauses as the live set grows), with
`-XX:MaxGCPauseMillis=20` on G1 as the second arm if pauses ate the gain.

## What the rig can resolve

Six launches with **no GC flag at all**, same rig (SDL harness, `mode=version`, API 30,
`mojosdl_source=release`), same version (1.21.1), same renderer (opengles3), each on a fresh install.
Stats over the **same 40 s window from the first frame**, because the recorder's whole-run window is an
artefact of when the capture ends:

| run | frames | avg fps | p99 frame ms | 1% low fps |
| --- | --- | --- | --- | --- |
| 52186843151 | 1989 | 49.73 | 47.42 | 5.15 |
| 52186848733 | 2016 | 50.40 | 41.80 | 6.19 |
| 52186854331 | 2067 | 51.68 | 41.61 | 6.28 |
| 52186859821 | 2151 | 53.78 | 39.06 | 7.37 |
| 52184799646 | 2050 | 51.28 | 49.81 | 4.92 |
| 52184801701 | 2070 | 51.75 | 35.71 | 3.77 |

Mean 51.44 fps, spread **4.05 fps peak to peak** (sd about 1.4), p99 from 35.7 to 49.8 ms. The
per-second series shows why: every run has a world-load dip in its first ten seconds (0 to 30 fps) and
the shape of that dip differs run to run, which is where most of the spread comes from.

A GC change on this hardware would plausibly be worth 1 to 3 fps. That is inside the rig's own spread,
so a single run per arm cannot attribute a difference to the flag, and averaging two runs per arm
(sd 1.4, n=2) still cannot separate 2 fps from noise. The earlier "2 fps noise floor" was two runs on
unmatched windows and was too optimistic; six matched runs put it at roughly 4 fps peak to peak.

## What was built and left in place

`gc-arm-rig` carries a debug-only arm: the launcher reads `gc-arm` from the app's cache and adds
exactly one flag (`serial` -> `-XX:+UseSerialGC`, `g1-pause20` -> `-XX:MaxGCPauseMillis=20`) plus
`-Xlog:gc*:file=<cache>/gc.log` in the same launch, and the harness takes the arm as a workflow input.
It is worth keeping: the same switch measures a GC change on real hardware, where the noise is not an
emulator's.

Two harness traps cost runs and are worth knowing before anyone repeats this:

- `run-as` cannot write the app's private cache dir on this image (SELinux denies it, absolute path or
  not), and `adb shell` cannot write `/sdcard/Android/data/<pkg>/` either. The arm file has to be
  written by the app itself, from an intent extra, not pushed from the host.
- 26.4.1 goes down the SDL path and dies in `libSDL3.so` with "Failed, there is no JavaVM" on this rig
  base. 1.21.1 is the version that renders, and it is also the version every number above was taken on.

## What the finding is, and what it is not

This is not "GC does not help". It is: **this rig cannot tell whether it helps.** A 4 fps spread
between identical runs is larger than the effect being chased, so any difference measured here would
be as likely to come from the world-load dip as from the collector. Those are different statements and
only the second one is supported by the numbers above.

## A constraint that will trip the next person

`perf-rig`, `gc-arm-rig` and the other measurement branches are an **unrelated history** to `main`:
`git merge main` there fails with "refusing to merge unrelated histories". So a rig branch can never take
main on top, and any code that has to be exercised on the rig has to be carried onto a main-based branch
(either copied, or the harness pieces copied the other way). Trying the obvious thing - merging main
into the rig branch - costs an attempt and a run before it fails.

Two related traps, both paid for: a rig branch needs the whole of `ci/`, not the files that look
relevant, because the build job runs `ci/mojosdl-probe-host.sh` before any Kotlin compiles; and the
harness debug activities depend on rig-only surfaces (`SdlBridge.nativePushMouseMotion`,
`Launcher.harnessSkipLwjglLibraryPath`), which a main-based branch has to declare or drop.

## What the rig cannot do, even with the harness on top of main

Two limits found while trying to exercise behaviour on it, both structural rather than bugs:

- **It cannot test the LTW FATAL preflight.** The harness build job compiles `libltw.so` into its own
  APK, so the library is always present and the preflight correctly reports `PREFLIGHT-OK
  renderer=opengles3_ltw`. The absence that path exists for cannot be produced on this rig without a
  build that skips the LTW step.
- **Its asset downloads fail wholesale.** In the behaviour run the launcher logged
  `BatchDownloader/WARNING Completed-count mismatch: requests=0 finished=3955 failures=all` and then
  recorded the launch as a crash: zero requests issued, every file counted as failed. Any game launch
  on the rig therefore crashes unless the files are pre-seeded. The zero is worth noting separately
  from the failures - a network problem produces failed requests, not absent ones - and it is the shape
  a missing or unreadable asset index would take on a real first launch.

## The harness itself is now a finding

On 2026-12-28 the harness cost more runs than the code did. A main-based tree carrying the harness
needed four fixes before it would build at all:

1. `ci/mojosdl-probe-host.sh` was missing, and the build job runs it before any Kotlin compiles (exit 127).
2. A conflict marker was committed in `SplashActivity.kt` - the resolution step, not the code.
3. With `mojosdl_libs=stock` the staging step still copied `org.libsdl` into `src/debug`, and main
   already carries `org/libsdl`: duplicate class, ten times.
4. The rig's `Launcher`/`SdlBridge` surface (`harnessSkipLwjglLibraryPath`,
   `nativePushMouseMotion`) exists only on the unrelated rig history, so a main-based branch has to
   declare or drop it.

And its results have to be read carefully rather than trusted:

- It cannot produce the absence the LTW FATAL check exists for, because it compiles `libltw.so` in.
- Its game launches crash unless the files are pre-seeded, and the one warning that looks like the
  cause (`failures=all`) actually means "nothing needed downloading".
- Its screenshots are evidence of what is on screen, not of what a check did: the notice and rotation
  screenshots were both the welcome screen because nothing tapped "Get Started".

A fifth shape, found on the last attempt of the night: on a **main-based** tree the MojoSDL staging step
and main's own ndk-build both produce `lib/x86_64/libmojoexec.so`, and `mergeDebugNativeLibs` refuses
with "2 files found with path 'lib/x86_64/libmojoexec.so'". The rig history does not have that
collision; a main-based tree does. The combination that has not yet been tried is `mode=version` with
`mojosdl_libs=stock` on the commit that skips the staging step for stock - that is the next experiment,
and it is a build question before it is a crash question.

So: a green harness run is not evidence that a behaviour works. It is evidence that a build installed
and reached whatever screen the script photographed. Read the picture, and read the log line that
proves the flag was actually applied.

## What would settle it

A real device, or an emulator run long enough that the load dip is a small part of the window, with
n >= 5 per arm and the same world. The arm switch stays in the tree (`gc-arm-rig`) precisely so that
question can be answered later on a phone without rebuilding it. Until then the launcher's GC stays at
the JVM default: we did not ship a GC flag on a coin flip.

One lesson worth keeping with the numbers. Three attempts at planting the arm file failed at the same
boundary - the host shell cannot write where the app reads (`run-as` is denied by SELinux on the
private cache dir, and `adb shell` is denied on the app's external data dir). Each attempt looked like
it had worked, and only reading the flag back proved it had not. The same shape of mistake appeared
twice more tonight: an `-Xlog` option that the VM rejected silently, and a probe built around a java
binary the launcher never executes. Check what the code does, not what it looks like it does.
