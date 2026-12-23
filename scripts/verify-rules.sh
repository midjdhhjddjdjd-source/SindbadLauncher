#!/usr/bin/env bash
# 在没有 Android SDK、没有 Gradle 的机器上，编译并运行"规则层"的测试。
#
# 规则层指的是不依赖 Android 的那些类：整合包的读取、校验、安装，目录导入导出，
# 以及联机邀请和会话状态。它们只依赖 JDK 和 kotlinx-serialization，所以一个
# kotlinc 加几个 jar 就能真的编译、真的跑测试。
#
# 这不是构建的替代品：它不碰 Android、Compose、资源和项目自己的 Kotlin 版本。
# 它只是把"等 CI"变成"现在就知道类型对不对、测试过不过"。
#
# 用法：
#   scripts/verify-rules.sh            第一次会下载工具链到 .verify-tools/
#   scripts/verify-rules.sh --offline  只用已经下载好的工具链

set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TOOLS="${VERIFY_TOOLS_DIR:-$ROOT/.verify-tools}"
KOTLIN_VERSION="${KOTLIN_VERSION:-2.1.20}"
SER_VERSION="${SER_VERSION:-1.7.3}"

mkdir -p "$TOOLS/lib"

need_kotlinc=0
if [ ! -x "$TOOLS/kotlinc/bin/kotlinc" ]; then
  need_kotlinc=1
fi

if [ "${1:-}" != "--offline" ]; then
  if [ "$need_kotlinc" = "1" ]; then
    echo "downloading kotlin $KOTLIN_VERSION"
    curl -fsSL -o "$TOOLS/kotlin.zip" \
      "https://github.com/JetBrains/kotlin/releases/download/v${KOTLIN_VERSION}/kotlin-compiler-${KOTLIN_VERSION}.zip"
    unzip -q -o "$TOOLS/kotlin.zip" -d "$TOOLS"
    rm -f "$TOOLS/kotlin.zip"
  fi

  fetch() {
    local url="$1"
    local name
    name="$(basename "$url")"
    if [ ! -f "$TOOLS/lib/$name" ]; then
      echo "downloading $name"
      curl -fsSL -o "$TOOLS/lib/$name" "$url"
    fi
  }

  M=https://repo1.maven.org/maven2
  fetch "$M/org/jetbrains/kotlin/kotlin-serialization-compiler-plugin/${KOTLIN_VERSION}/kotlin-serialization-compiler-plugin-${KOTLIN_VERSION}.jar"
  fetch "$M/org/jetbrains/kotlinx/kotlinx-serialization-core-jvm/${SER_VERSION}/kotlinx-serialization-core-jvm-${SER_VERSION}.jar"
  fetch "$M/org/jetbrains/kotlinx/kotlinx-serialization-json-jvm/${SER_VERSION}/kotlinx-serialization-json-jvm-${SER_VERSION}.jar"
  fetch "$M/junit/junit/4.13.2/junit-4.13.2.jar"
  fetch "$M/org/hamcrest/hamcrest-core/1.3/hamcrest-core-1.3.jar"
fi

if [ ! -x "$TOOLS/kotlinc/bin/kotlinc" ]; then
  echo "no kotlinc in $TOOLS - run without --offline once" >&2
  exit 1
fi

SRC="$ROOT/ZalithLauncher/src"
LIBS="$(ls "$TOOLS"/lib/*.jar | tr '\n' ':')"
PLUGIN="$TOOLS/lib/kotlin-serialization-compiler-plugin-${KOTLIN_VERSION}.jar"

RULES=(
  "$SRC/main/java/com/movtery/zalithlauncher/game/coop/CoopInvite.kt"
  "$SRC/main/java/com/movtery/zalithlauncher/game/coop/CoopSession.kt"
  "$SRC/main/java/com/movtery/zalithlauncher/game/coop/CoopCompatibility.kt"
  "$SRC/main/java/com/movtery/zalithlauncher/game/coop/CoopMods.kt"
  "$SRC/main/java/com/movtery/zalithlauncher/transfer/mrpack/MrPackManifest.kt"
  "$SRC/main/java/com/movtery/zalithlauncher/transfer/mrpack/MrPackRules.kt"
  "$SRC/main/java/com/movtery/zalithlauncher/transfer/mrpack/MrPackReader.kt"
  "$SRC/main/java/com/movtery/zalithlauncher/transfer/mrpack/MrPackInstaller.kt"
  "$SRC/main/java/com/movtery/zalithlauncher/transfer/instance/InstanceFolderTransfer.kt"
  "$SRC/main/java/com/movtery/zalithlauncher/transfer/TransferCoordinator.kt"
  "$SRC/main/java/com/movtery/zalithlauncher/importer/SharedContentPlan.kt"
  "$SRC/main/java/com/movtery/zalithlauncher/importer/MigrationPreview.kt"
  "$SRC/main/java/com/movtery/zalithlauncher/importer/StagedCopy.kt"
  "$SRC/main/java/com/movtery/zalithlauncher/importer/ImportSummary.kt"
  "$SRC/main/java/com/movtery/zalithlauncher/utils/platform/LowMemoryAdvice.kt"
  "$SRC/main/java/com/movtery/zalithlauncher/upgrade/SindbadRelease.kt"
)

TESTS=(
  "$SRC/test/java/com/movtery/zalithlauncher/game/coop/CoopInviteTest.kt"
  "$SRC/test/java/com/movtery/zalithlauncher/game/coop/CoopCompatibilityTest.kt"
  "$SRC/test/java/com/movtery/zalithlauncher/game/coop/CoopModsTest.kt"
  "$SRC/test/java/com/movtery/zalithlauncher/transfer/mrpack/MrPackRulesTest.kt"
  "$SRC/test/java/com/movtery/zalithlauncher/transfer/mrpack/MrPackReaderTest.kt"
  "$SRC/test/java/com/movtery/zalithlauncher/transfer/mrpack/MrPackInstallerTest.kt"
  "$SRC/test/java/com/movtery/zalithlauncher/transfer/instance/InstanceFolderTransferTest.kt"
  "$SRC/test/java/com/movtery/zalithlauncher/transfer/TransferCoordinatorTest.kt"
  "$SRC/test/java/com/movtery/zalithlauncher/importer/SharedContentPlanTest.kt"
  "$SRC/test/java/com/movtery/zalithlauncher/importer/MigrationPreviewTest.kt"
  "$SRC/test/java/com/movtery/zalithlauncher/importer/StagedCopyTest.kt"
  "$SRC/test/java/com/movtery/zalithlauncher/importer/ImportSummaryTest.kt"
  "$SRC/test/java/com/movtery/zalithlauncher/utils/platform/LowMemoryAdviceTest.kt"
  "$SRC/test/java/com/movtery/zalithlauncher/upgrade/SindbadReleaseTest.kt"
)

rm -rf "$TOOLS/out" "$TOOLS/testout"
mkdir -p "$TOOLS/out" "$TOOLS/testout"

echo "compiling the rules layer"
"$TOOLS/kotlinc/bin/kotlinc" -nowarn -Xplugin="$PLUGIN" -cp "$LIBS" -d "$TOOLS/out" "${RULES[@]}"

echo "compiling the tests"
"$TOOLS/kotlinc/bin/kotlinc" -nowarn -Xplugin="$PLUGIN" -cp "${LIBS}$TOOLS/out" -d "$TOOLS/testout" "${TESTS[@]}"

echo "running the tests"
java -cp "$TOOLS/out:$TOOLS/testout:$TOOLS/kotlinc/lib/kotlin-stdlib.jar:$LIBS" \
  org.junit.runner.JUnitCore \
  com.movtery.zalithlauncher.game.coop.CoopInviteTest \
  com.movtery.zalithlauncher.game.coop.CoopCompatibilityTest \
  com.movtery.zalithlauncher.game.coop.CoopModsTest \
  com.movtery.zalithlauncher.game.coop.CoopSessionTest \
  com.movtery.zalithlauncher.transfer.mrpack.MrPackRulesTest \
  com.movtery.zalithlauncher.transfer.mrpack.MrPackReaderTest \
  com.movtery.zalithlauncher.transfer.mrpack.MrPackInstallerTest \
  com.movtery.zalithlauncher.transfer.instance.InstanceFolderTransferTest \
  com.movtery.zalithlauncher.transfer.TransferCoordinatorTest \
  com.movtery.zalithlauncher.importer.SharedContentPlanTest \
  com.movtery.zalithlauncher.importer.MigrationPreviewTest \
  com.movtery.zalithlauncher.importer.StagedCopyTest \
  com.movtery.zalithlauncher.importer.ImportSummaryTest \
  com.movtery.zalithlauncher.utils.platform.LowMemoryAdviceTest \
  com.movtery.zalithlauncher.upgrade.SindbadReleaseTest
