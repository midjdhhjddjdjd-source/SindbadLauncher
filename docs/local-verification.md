# Checking the pure-logic layer without Android or Gradle

The sandbox that writes this code has JVM 11 and no Android SDK, so `./gradlew` cannot run. That is
not the same as "nothing can be checked". The classes that hold the rules - the mrpack reader,
rules, installer, the folder transfer, the transfer coordinator and the co-op invite and session -
depend on nothing but the JDK and `kotlinx-serialization`. They compile and their tests run in about
thirty seconds.

This is not a substitute for a real build. It does not touch Android, Compose, resources, or the
project's own Kotlin version. It does catch the class of mistake that otherwise waits for CI: a wrong
type, a missing branch, a test that asserts something the code never promised.

## What it takes

A Kotlin compiler and five jars, all from public sources:

```
curl -fsSL -o kotlin.zip https://github.com/JetBrains/kotlin/releases/download/v2.1.20/kotlin-compiler-2.1.20.zip
unzip -q kotlin.zip
# into lib/:
#   kotlin-serialization-compiler-plugin-2.1.20.jar
#   kotlinx-serialization-core-jvm-1.7.3.jar
#   kotlinx-serialization-json-jvm-1.7.3.jar
#   junit-4.13.2.jar
#   hamcrest-core-1.3.jar
```

## Compile the rules

```
kotlinc -Xplugin=lib/kotlin-serialization-compiler-plugin-2.1.20.jar \
  -cp "$(ls lib/*.jar | tr '\n' ':')" -d out \
  main/java/.../game/coop/CoopInvite.kt \
  main/java/.../game/coop/CoopSession.kt \
  main/java/.../transfer/mrpack/MrPackManifest.kt \
  main/java/.../transfer/mrpack/MrPackRules.kt \
  main/java/.../transfer/mrpack/MrPackReader.kt \
  main/java/.../transfer/mrpack/MrPackInstaller.kt \
  main/java/.../transfer/instance/InstanceFolderTransfer.kt \
  main/java/.../transfer/TransferCoordinator.kt
```

## Compile and run the tests

Same again with the test files into `testout`, then:

```
java -cp "out:testout:$KOTLINC/lib/kotlin-stdlib.jar:$(ls lib/*.jar | tr '\n' ':')" \
  org.junit.runner.JUnitCore \
  com.movtery.zalithlauncher.game.coop.CoopInviteTest \
  com.movtery.zalithlauncher.game.coop.CoopSessionTest \
  com.movtery.zalithlauncher.transfer.mrpack.MrPackRulesTest \
  com.movtery.zalithlauncher.transfer.mrpack.MrPackReaderTest \
  com.movtery.zalithlauncher.transfer.mrpack.MrPackInstallerTest \
  com.movtery.zalithlauncher.transfer.instance.InstanceFolderTransferTest \
  com.movtery.zalithlauncher.transfer.TransferCoordinatorTest
```

`kotlin-stdlib.jar` on the runtime classpath is not optional: without it every test fails with
`NoClassDefFoundError: kotlin/jvm/internal/Intrinsics`, which looks like a broken test and is only a
missing jar.

## What it found the first time it ran

Sixty-one tests, one failure, and the failure was mine: `MrPackReaderTest` compared a sorted list
against an expected list that was not sorted, so it was asserting the order in which the zip happened
to be written. Fixed to compare like with like. Everything else passed, including the installer's
staging and hash checks and the co-op session rules.

## What it cannot tell you

- Whether the Android and Compose code compiles. Nothing here touches it.
- Whether the project builds with its own Kotlin version (2.4.21 here against 2.1.20 in this check).
- Whether anything works on a phone. That is still the last step, and still needs Moza's itel A70.
