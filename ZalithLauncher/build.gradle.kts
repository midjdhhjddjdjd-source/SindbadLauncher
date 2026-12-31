import com.android.build.api.variant.FilterConfiguration.FilterType.ABI
import com.android.build.api.variant.impl.VariantOutputImpl
import com.android.build.gradle.tasks.MergeSourceSetFolders
import groovy.json.JsonOutput
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.security.MessageDigest
import java.util.*
import java.util.zip.ZipFile

/**
 * 把 ELF 里的一个字符串（这里用 SONAME）原地改短，用 NUL 补齐。
 * 长度不能变长：字符串表大小和所有偏移都保持不变，所以这样改是安全的。
 */
/**
 * 只有 LWJGL 3.4 及以后的版本带 org.lwjgl.util.spvc 这个模块，也只有它会去 dlopen
 * "spirv-cross"（也就是 libspirv-cross.so）。3.3.3 里根本没有这个类，那份库放进去
 * 只是让离线包每个 ABI 多背一份重复文件，所以按版本决定要不要放。
 */
fun lwjglNeedsSpirvCross(dirName: String): Boolean {
    val parts = dirName.split(".")
    if (parts.size < 2) return false
    val major = parts[0].toIntOrNull() ?: return false
    val minor = parts[1].toIntOrNull() ?: return false
    return major > 3 || (major == 3 && minor >= 4)
}

fun rewriteElfString(input: ByteArray, oldName: String, newName: String): ByteArray {
    require(newName.length <= oldName.length) { "the new name must not be longer than the old one" }
    val needle = oldName.toByteArray(Charsets.US_ASCII)
    val replacement = newName.toByteArray(Charsets.US_ASCII)
    var i = 0
    while (i <= input.size - needle.size) {
        var match = true
        for (j in needle.indices) {
            if (input[i + j] != needle[j]) {
                match = false
                break
            }
        }
        if (match) {
            for (j in replacement.indices) input[i + j] = replacement[j]
            for (j in replacement.size until needle.size) input[i + j] = 0
            i += needle.size
        } else {
            i++
        }
    }
    return input
}


plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt)
    id("com.google.devtools.ksp")
    id("kotlinx-serialization")
    id("kotlin-parcelize")
    id("com.movtery.buildkeys")
}

val zalithPackageName = "com.movtery.zalithlauncher"
// 重新发布用的应用 ID，和上游官方包名不同，可以和官方版共存
// 5.0 起使用新的包名，和 4.0（com.sindbad.launcher）并排安装，互不覆盖存档。
// 4.0 的包名和签名保持原样；这里换包名正是为了不依赖旧签名。
val sindbadApplicationId = "com.sindbad.launcher.app"
val launcherAPPName = project.findProperty("launcher_app_name") as? String ?: error("The \"launcher_app_name\" property is not set in gradle.properties.")
val launcherName = project.findProperty("launcher_name") as? String ?: error("The \"launcher_name\" property is not set in gradle.properties.")
val launcherShortName = project.findProperty("launcher_short_name") as? String ?: error("The \"launcher_short_name\" property is not set in gradle.properties.")
val launcherUrl = project.findProperty("url_home") as? String ?: error("The \"url_home\" property is not set in gradle.properties.")

val launcherVersionCode = (project.findProperty("launcher_version_code") as? String)?.toIntOrNull() ?: error("The \"launcher_version_code\" property is not set as an integer in gradle.properties.")
val launcherVersionName = project.findProperty("launcher_version_name") as? String ?: error("The \"launcher_version_name\" property is not set in gradle.properties.")

// 运行时打包方式：bundled 把四个 Java 运行时打进 APK（离线可用），
// download 不打包、第一次启动时按需下载，APK 小 98 MB 左右。
val runtimeMode = (project.findProperty("runtime_mode") as? String) ?: "bundled"
val bundledRuntimes = runtimeMode != "download"

val defaultOAuthClientID = project.findProperty("oauth_client_id") as? String
val defaultStorePassword = project.findProperty("default_store_password") as? String ?: error("The \"default_store_password\" property is not set in gradle.properties.")
val defaultKeyPassword = project.findProperty("default_key_password") as? String ?: error("The \"default_key_password\" property is not set in gradle.properties.")
val defaultCurseForgeApiKey = project.findProperty("curseforge_api_key") as? String

val projectArch: String = System.getProperty("arch", "all")

fun getKeyFromLocal(envKey: String, fileName: String? = null, default: String? = null): String {
    val key = System.getenv(envKey)
    return key ?: fileName?.let {
        val file = File(rootDir, fileName)
        if (file.canRead() && file.isFile) file.readText() else null
    } ?: default ?: run {
        logger.warn("BUILD: $envKey not set; related features may throw exceptions.")
        ""
    }
}

fun File.sha1Hex(): String {
    val digest = MessageDigest.getInstance("SHA-1")
    inputStream().use { stream ->
        val buffer = ByteArray(8192)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

fun writeAssetManifest(assetsDir: File, componentPath: String) {
    val componentDir = File(assetsDir, componentPath)
    require(componentDir.isDirectory) { "Missing component assets: $componentDir" }
    val files = componentDir.walkTopDown()
        .filter { it.isFile }
        .map { it.relativeTo(componentDir) }
        .filter { it.invariantSeparatorsPath != "version" && it.invariantSeparatorsPath != "manifest.json" }
        .sortedBy { it.invariantSeparatorsPath }
        .map { relativePath ->
            val path = relativePath.invariantSeparatorsPath
            val file = File(componentDir, path)
            linkedMapOf(
                "path" to path,
                "size" to file.length(),
                "sha1" to file.sha1Hex()
            )
        }
        .toList()
    require(files.isNotEmpty()) { "Component assets are empty: $componentDir" }

    val manifest = linkedMapOf(
        "formatVersion" to 1,
        "component" to componentPath,
        "algorithm" to "SHA-1",
        "files" to files
    )
    File(componentDir, "manifest.json").writeText(
        JsonOutput.prettyPrint(JsonOutput.toJson(manifest)) + "\n"
    )
}

fun writeComponentAssetManifests(assetsDir: File) {
    val componentPaths = mutableListOf(
        "components/auth_libs",
        "components/caciocavallo",
        "components/caciocavallo17",
        "components/launcher",
        "runtimes/jna"
    )
    val lwjglRoot = File(assetsDir, "app_runtime/lwjgl")
    require(lwjglRoot.isDirectory) { "Missing LWJGL assets: $lwjglRoot" }
    lwjglRoot.listFiles()
        ?.filter { it.isDirectory }
        ?.sortedBy { it.name }
        ?.forEach { componentPaths += "app_runtime/lwjgl/${it.name}" }
    componentPaths.forEach {
        writeAssetManifest(assetsDir, it)
    }
}


// 协议文本不再从仓库外注入。仓库里的 NOTICE.md 就是这个启动器的“非官方修改版本”声明，
// 也就是用户第一次打开时该看到并同意的那份文件：构建时把它放进 APK 的 assets，
// 一个来源、跟着代码一起评审，不需要 token，也不需要依赖一个我们读不到的私有仓库。
val syncNoticeAsset by tasks.registering(Copy::class) {
    from(rootProject.file("NOTICE.md"))
    into(layout.buildDirectory.dir("legalAssets/notice"))
}

tasks.named("preBuild") { dependsOn(syncNoticeAsset) }

// Release 没有私有签名密钥就不构建：宁可失败，也不退回到公开的调试密钥。
val releaseSigningReady = System.getenv("SINDBAD_KEYSTORE_FILE")?.let { File(it).isFile } == true &&
    !System.getenv("STORE_PASSWORD").isNullOrEmpty() && !System.getenv("KEY_PASSWORD").isNullOrEmpty()
tasks.configureEach {
    if (name.endsWith("Release") && (name.startsWith("assemble") || name.startsWith("bundle") || name.startsWith("package"))) {
        doFirst {
            if (!releaseSigningReady) {
                throw GradleException("Release signing key is not available (SINDBAD_KEYSTORE_FILE, STORE_PASSWORD, KEY_PASSWORD). Refusing to sign with a fallback key.")
            }
        }
    }
}

androidComponents {
    onVariants { variant ->
        // assets/notice/NOTICE.md 由 syncNoticeAsset 生成到 build/legalAssets
        variant.sources.assets?.addStaticSourceDirectory(
            layout.buildDirectory.dir("legalAssets").get().asFile.absolutePath
        )
    }
}

android {
    namespace = zalithPackageName
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    signingConfigs {
        create("releaseBuild") {
            // Release 只用 Sindbad 自己的私有密钥，没有回退。
            // 密钥文件不进仓库：CI 从 SINDBAD_KEYSTORE_B64 解出到 SINDBAD_KEYSTORE_FILE。
            // 缺任何一项，release 任务会直接失败（见下方 requireReleaseSigning），
            // 绝不会改用仓库里的调试密钥或上游密钥签名。
            val ksFile = System.getenv("SINDBAD_KEYSTORE_FILE")?.let { File(it) }
            val storePasswordValue = System.getenv("STORE_PASSWORD").orEmpty()
            val keyPasswordValue = System.getenv("KEY_PASSWORD").orEmpty()
            if (ksFile != null && ksFile.isFile && storePasswordValue.isNotEmpty() && keyPasswordValue.isNotEmpty()) {
                storeFile = ksFile
                storeType = "pkcs12"
                storePassword = storePasswordValue
                keyAlias = "sindbad_release"
                keyPassword = keyPasswordValue
            }
        }
        create("debugBuild") {
            storeFile = file("zalith_launcher_debug.jks")
            storePassword = defaultStorePassword
            keyAlias = "movtery_zalith_debug"
            keyPassword = defaultKeyPassword
        }
    }

    defaultConfig {
        applicationId = sindbadApplicationId
        minSdk = 26
        targetSdk = 34
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = launcherVersionCode
        versionName = launcherVersionName
        manifestPlaceholders["launcher_name"] = launcherAPPName
        buildConfigField("boolean", "BUNDLED_RUNTIMES", bundledRuntimes.toString())
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("releaseBuild")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            signingConfig = signingConfigs.getByName("debugBuild")
        }
    }

    lint {
        checkReleaseBuilds = false
    }

    splits {
        val arch = projectArch.takeIf { it != "all" } ?: return@splits
        abi {
            isEnable = true
            reset()
            when (arch) {
                "arm" -> include("armeabi-v7a")
                "arm64" -> include("arm64-v8a")
                "x86" -> include("x86")
                "x86_64" -> include("x86_64")
            }
        }
    }

    ndkVersion = "25.2.9519653"

    externalNativeBuild {
        ndkBuild {
            path = file("src/main/jni/Android.mk")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            pickFirsts += listOf("**/libbytehook.so")
        }
    }

    compileOptions {
        // sora-editor language-textmate
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
        prefab = true
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            //让 android.util.Log 等框架方法在本地单测中返回默认值而非抛出异常
            isReturnDefaultValues = true
        }
    }
}

androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            if (output is VariantOutputImpl) {
                val variantName = variant.name.replaceFirstChar { it.uppercaseChar() }
                afterEvaluate {
                    val task = tasks.named("merge${variantName}Assets").get() as MergeSourceSetFolders
                    task.inputs.property("lwjglArch", projectArch)
                    task.doLast {
                        val assetsDir = task.outputDir.get().asFile
                        val tag = "JREAssetsCleanup"
                        logger.lifecycle("[$tag] arch: $projectArch")
                        val jreList = listOf("jre-8", "jre-17", "jre-21", "jre-25")
                        jreList.forEach { jreVersion ->
                            val runtimeDir = File("$assetsDir/runtimes/$jreVersion")
                            logger.lifecycle("[$tag] runtimeDir: ${runtimeDir.absolutePath}")
                            runtimeDir.listFiles()?.forEach {
                                if (projectArch != "all" && it.name != "version" && !it.name.contains("universal") && it.name != "bin-$projectArch.tar.xz") {
                                    logger.lifecycle("[$tag] delete: $it : ${it.delete()}")
                                }
                            }
                        }

                        if (projectArch != "all") {
                            val abi = when (projectArch) {
                                "arm" -> "armeabi-v7a"
                                "arm64" -> "arm64-v8a"
                                "x86" -> "x86"
                                "x86_64" -> "x86_64"
                                else -> error("Unknown project architecture: $projectArch")
                            }
                            val lwjglVersions = file("libs").listFiles { f ->
                                f.name.matches(Regex("lwjgl-\\d+\\.\\d+\\.\\d+-natives-release\\.aar"))
                            }?.map {
                                Regex("lwjgl-(\\d+\\.\\d+\\.\\d+)-natives-release\\.aar").find(it.name)!!.groupValues[1]
                            } ?: emptyList()

                            lwjglVersions.forEach { version ->
                                val nativesDir =
                                    File(assetsDir, "app_runtime/lwjgl/$version/natives")
                                if (nativesDir.isDirectory) {
                                    nativesDir.listFiles()?.forEach { dir ->
                                        if (dir.isDirectory && dir.name != abi) {
                                            logger.lifecycle("Removing non-target-arch natives: $dir")
                                            dir.deleteRecursively()
                                        }
                                    }
                                }
                            }

                            File(assetsDir, "runtimes/jna").listFiles()?.forEach { versionDir ->
                                val nativesDir = File(versionDir, "natives")
                                if (nativesDir.isDirectory) {
                                    nativesDir.listFiles()?.forEach { dir ->
                                        if (dir.isDirectory && dir.name != abi) {
                                            logger.lifecycle("Removing non-target-arch JNA natives: $dir")
                                            dir.deleteRecursively()
                                        }
                                    }
                                }
                            }
                        }
                        // LWJGL 的 natives 目录里也带了一份 libSDL3.so，和 lib/ 里那份字节相同。
                        // 加载改用 lib/ 那份（见 Launcher 的 org.lwjgl.sdl.libname），这里把重复的删掉。
                        File(assetsDir, "app_runtime/lwjgl").listFiles()?.forEach { lwjglDir ->
                            File(lwjglDir, "natives").listFiles()?.forEach { abiDir ->
                                val duplicateSdl = File(abiDir, "libSDL3.so")
                                if (duplicateSdl.isFile) {
                                    logger.lifecycle("[$tag] dropping duplicate libSDL3.so: ${duplicateSdl.absolutePath}")
                                    duplicateSdl.delete()
                                }
                            }
                        }
                        // LWJGL 的 spvc 模块按名字 "spirv-cross" 加载库，也就是 libspirv-cross.so。
                        // 我们只装了 libspirv-cross-c-shared.so，LWJGL 永远不会去找这个名字，
                        // 于是 org.lwjgl.util.spvc.Spvc 一被用到就 "Failed to locate library"。
                        // 从我们自己的 spirv-cross AAR 取同 ABI 的那份，改名并把 SONAME 一起改成
                        // libspirv-cross.so，保证 dlopen 的名字和库自己的 soname 是同一个。
                        val spirvCrossAar = File(projectDir, "libs/spirv-cross-natives.aar")
                        if (spirvCrossAar.isFile) {
                            File(assetsDir, "app_runtime/lwjgl").listFiles()?.forEach lwjglDirLoop@{ lwjglDir ->
                                if (!lwjglNeedsSpirvCross(lwjglDir.name)) {
                                    logger.lifecycle("[$tag] no spvc module in LWJGL ${lwjglDir.name}, leaving its natives dir alone")
                                    return@lwjglDirLoop
                                }
                                File(lwjglDir, "natives").listFiles()?.forEach nativesDirLoop@{ abiDir ->
                                    if (!abiDir.isDirectory) return@nativesDirLoop
                                    val target = File(abiDir, "libspirv-cross.so")
                                    if (target.isFile) return@nativesDirLoop
                                    val entry = "jni/${abiDir.name}/libspirv-cross-c-shared.so"
                                    val bytes: ByteArray? = runCatching {
                                        ZipFile(spirvCrossAar).use { zip ->
                                            val ze = zip.getEntry(entry)
                                            if (ze == null) null else zip.getInputStream(ze).use { it.readBytes() }
                                        }
                                    }.getOrNull()
                                    if (bytes == null) {
                                        logger.lifecycle("[$tag] no spirv-cross for ${abiDir.name} in the AAR")
                                        return@nativesDirLoop
                                    }
                                    val patched = rewriteElfString(
                                        bytes,
                                        "libspirv-cross-c-shared.so",
                                        "libspirv-cross.so"
                                    )
                                    target.writeBytes(patched)
                                    logger.lifecycle("[$tag] added ${target.absolutePath} (soname libspirv-cross.so)")
                                }
                            }
                        }

                        if (!bundledRuntimes) {
                            //轻量版不带 LWJGL 3.3.3：它按需下载，清单在 assets/lwjgl-packs.txt
                            val lwjgl333 = File(assetsDir, "app_runtime/lwjgl/3.3.3")
                            if (lwjgl333.exists()) {
                                logger.lifecycle("[$tag] dropping on-demand LWJGL 3.3.3 assets: ${lwjgl333.absolutePath}")
                                lwjgl333.deleteRecursively()
                            }
                            //下载模式：只留 version 文件，tar.xz 全部不进 APK
                            File("$assetsDir/runtimes").listFiles()?.forEach { runtimeDir ->
                                runtimeDir.listFiles()?.forEach { file ->
                                    if (file.isFile && file.name.endsWith(".tar.xz")) {
                                        logger.lifecycle("[$tag] dropping bundled runtime file: ${file.name}")
                                        file.delete()
                                    }
                                }
                            }
                        }
                        writeComponentAssetManifests(assetsDir)
                    }
                }

                (output.getFilter(ABI)?.identifier ?: "all").let { abi ->
                    // 文件名最后直接标出打包方式，下载的人不用看发布说明也能分清
                    val runtimeSuffix = if (bundledRuntimes) "-offline" else "-light"
                    val baseName = "$launcherName-${if (variant.buildType == "release") launcherVersionName else "Debug-$launcherVersionName"}"
                    output.outputFileName =
                        if (abi == "all") "$baseName$runtimeSuffix.apk" else "$baseName-$abi$runtimeSuffix.apk"
                }
            }
        }
    }
}


kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        optIn.addAll(
            "androidx.compose.material3.ExperimentalMaterial3Api",
        )
    }
}

buildKeys {
    string("OAUTH_CLIENT_ID", getKeyFromLocal("OAUTH_CLIENT_ID", ".oauth_client_id.txt", defaultOAuthClientID), true)
    string("LAUNCHER_NAME", launcherAPPName, true)
    string("LAUNCHER_IDENTIFIER", launcherName, true)
    string("LAUNCHER_SHORT_NAME", launcherShortName, true)
    string("URL_HOME", launcherUrl, true)
    string("CURSEFORGE_API", getKeyFromLocal("CURSEFORGE_API_KEY", ".curseforge_api.txt", defaultCurseForgeApiKey), true)
    string("BUILD_ARCH", projectArch)
}

// ---- Rust 模组指纹库（rust/fmhash）----
// 与 PetLib 模块同一套做法：cargo-ndk 交叉编译出 cdylib，产物目录注册成 jniLibs 源。
val fmhashJniLibs = layout.buildDirectory.dir("fmhash-jniLibs")

val cargoBuildFmHash = tasks.register("cargoBuildFmHash") {
    group = "build"
    description = "Cross-compiles the fmhash Rust library (cdylib) for the target ABIs via cargo-ndk."
    val crateDir = rootProject.file("rust/fmhash")
    inputs.dir(File(crateDir, "src"))
    inputs.file(File(crateDir, "Cargo.toml"))
    outputs.dir(fmhashJniLibs)
    doLast {
        fun tool(command: String, args: List<String>): String? = try {
            val process = ProcessBuilder(listOf(command) + args)
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader().readText()
            process.waitFor()
            if (process.exitValue() == 0) output.trim() else null
        } catch (_: java.io.IOException) {
            null
        }

        if (tool("cargo", listOf("--version")) == null) {
            throw GradleException("Rust toolchain is required to build fmhash. Install it from https://rustup.rs and retry.")
        }
        if (tool("cargo", listOf("ndk", "--version")) == null) {
            throw GradleException("cargo-ndk is required to build fmhash. Install it with: cargo install cargo-ndk")
        }

        val targets = when (projectArch) {
            "all" -> listOf(
                "aarch64-linux-android",
                "armv7-linux-androideabi",
                "i686-linux-android",
                "x86_64-linux-android"
            )
            "arm" -> listOf("armv7-linux-androideabi")
            "arm64" -> listOf("aarch64-linux-android")
            "x86" -> listOf("i686-linux-android")
            "x86_64" -> listOf("x86_64-linux-android")
            else -> listOf("aarch64-linux-android")
        }

        val installedTargets = tool("rustup", listOf("target", "list", "--installed")) ?: ""
        val missing = targets.filter { triple -> !installedTargets.contains(triple) }
        if (missing.isNotEmpty()) {
            throw GradleException("Missing Rust Android targets for fmhash. Install them with: rustup target add ${missing.joinToString(" ")}")
        }

        val outDir = fmhashJniLibs.get().asFile.apply { mkdirs() }
        val command = listOf(
            "cargo", "ndk",
            "--platform", "26",
            "--output-dir", outDir.absolutePath,
        ) + targets.flatMap { listOf("--target", it) } +
            listOf("build", "--release", "--manifest-path", File(crateDir, "Cargo.toml").absolutePath)
        val process = ProcessBuilder(command)
            .directory(crateDir)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        val exit = process.waitFor()
        println(output)
        if (exit != 0) {
            throw GradleException("cargo-ndk build failed with exit code $exit.\n$output")
        }
    }
}

android {
    sourceSets["main"].jniLibs.srcDir(fmhashJniLibs.get().asFile.apply { mkdirs() })
}

// 瘦仓库里不含 vendored 二进制：JRE 运行时、预编译 .so、.aar 和 LWJGL jar 都在
// binaries.sha256 里，由 scripts/fetch-binaries.sh 取回并校验。缺了就直接让构建失败，
// 并且说清楚缺多少、怎么补——一个悄悄少了 .so 的构建，报出来的错会指向别处。
val vendoredBinariesManifest = rootProject.file("binaries.sha256")
val verifyVendoredBinaries = tasks.register("verifyVendoredBinaries") {
    group = "verification"
    description = "Fails when the vendored binaries listed in binaries.sha256 are not in the tree."
    onlyIf { vendoredBinariesManifest.isFile }
    doLast {
        val missing = vendoredBinariesManifest.readLines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { line -> line.split(Regex("\\s+"), limit = 2).getOrNull(1) }
            .filter { path -> !rootProject.file(path).isFile }
        if (missing.isNotEmpty()) {
            throw GradleException(
                "Missing ${missing.size} vendored binaries this tree expects (binaries.sha256).\n" +
                    "Run scripts/fetch-binaries.sh <base-url> to fetch and verify them.\n" +
                    "First missing: " + missing.take(5).joinToString(", ")
            )
        }
    }
}

tasks.named("preBuild") {
    dependsOn(cargoBuildFmHash)
    dependsOn(verifyVendoredBinaries)
}


// 单元测试结果直接打到 CI 日志里，方便确认对拍测试真的跑了
tasks.withType<Test>().configureEach {
    testLogging {
        events("passed", "failed", "skipped")
    }
}

dependencies {
    //Discord 状态：纯 Kotlin，通过手机上的 Discord 应用通信，MIT 许可，版本钉死到具体提交
    implementation("com.github.Nightdavisao:antisocialcord-kt:72297fce13")
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.nav3)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    debugImplementation(libs.androidx.ui.tooling)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.constraintlayout.compose)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.webkit)
    implementation(libs.documentfile)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.coil.svg)
    implementation(libs.coil.network.ktor3)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.material)
    implementation(libs.material.color.utilities)
    implementation(libs.materialKolor)
    implementation(libs.reorderable)
    implementation(libs.richtext.commonmark)
    implementation(libs.richtext.ui)
    implementation(libs.richtext.ui.material3)
    implementation(platform(libs.editor.bom))
    implementation(libs.editor)
    implementation(libs.editor.language.textmate)
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    //Project
    implementation(project(":LayerController"))
    implementation(project(":ColorPicker"))
    implementation(project(":CardGrid"))
    implementation(project(":Terracotta"))
    implementation(project(":InputMap"))
    implementation(project(":Guide"))
    implementation(project(":PetLib"))
    //NoteWeaver
    implementation(libs.noteweaver.core)
    implementation(libs.noteweaver.android)
    implementation(libs.noteweaver.provider.minecraft)
    //Utils
    implementation(libs.bytehook)
    implementation(libs.gson)
    implementation(libs.jetbrains.annotations)
    implementation(libs.commons.io)
    implementation(libs.commons.codec)
    implementation(libs.commons.compress)
    implementation(libs.xz)
    implementation(libs.zip4j)
    implementation(libs.okio)
    implementation(libs.okhttp)
    implementation(libs.ktor.http)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.minidns.hla)
    implementation(libs.toml4j)
    implementation(libs.maven.artifact)
    implementation(libs.mmkv)
    implementation(libs.fishnet)
    implementation(libs.process.phoenix)
    implementation(libs.lunarcalendar)
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.jar", "*.aar"))))
    //Safe
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.sqlcipher.android)
    ksp(libs.androidx.room.compiler)
    //Support
    implementation(libs.proxy.client.android)
    //Hilt
    implementation(libs.dagger.hilt.android)
    ksp(libs.dagger.hilt.android.compiler)
    implementation(libs.androidx.hilt.navigation.compose)
    //Test
    testImplementation(libs.junit)
    testImplementation(libs.mockwebserver3)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
}
