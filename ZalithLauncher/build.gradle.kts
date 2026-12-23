import com.android.build.api.variant.FilterConfiguration.FilterType.ABI
import com.android.build.api.variant.impl.VariantOutputImpl
import com.android.build.gradle.tasks.MergeSourceSetFolders
import groovy.json.JsonOutput
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.*
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.jar.Manifest
import java.util.zip.ZipFile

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

fun File.sha256Hex(): String {
    val digest = MessageDigest.getInstance("SHA-256")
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


val legalDocsRepo = project.findProperty("legal_docs_repo") as? String ?: "ZalithLauncher/legal-docs"
val legalDocsRef = (project.findProperty("legal_docs_ref") as? String)?.takeIf { it.isNotBlank() }
val legalDocsToken = System.getenv("LEGAL_DOCS_TOKEN")?.takeIf { it.isNotBlank() }
val legalDocsLocalDir = (project.findProperty("legal_docs_local_dir") as? String)?.takeIf { it.isNotBlank() }
val legalDocsManifest = file("legal-docs.sha256")

fun downloadLegalDoc(url: URL, target: File, token: String) {
    val connection = url.openConnection() as HttpURLConnection
    connection.requestMethod = "GET"
    connection.connectTimeout = 15000
    connection.readTimeout = 30000
    connection.setRequestProperty("Authorization", "Bearer $token")
    connection.setRequestProperty("User-Agent", "ZalithLauncher2-legal-docs-fetch")
    if (connection.responseCode !in 200..299) {
        throw GradleException("Legal doc download failed (HTTP ${connection.responseCode}): $url")
    }
    connection.inputStream.use { input ->
        target.outputStream().use { output -> input.copyTo(output) }
    }
}

val fetchLegalDocs by tasks.registering {
    group = "build"
    description = "Injects the proprietary legal documents into the APK assets."
    doLast {
        // localDir 相对路径以仓库根目录解析
        val localRoot = legalDocsLocalDir?.let { dir -> File(dir).takeIf(File::isAbsolute) ?: rootProject.file(dir) }
        val ref = legalDocsRef
        val token = legalDocsToken
        val outputDir = layout.buildDirectory.dir("legalAssets/legal").get().asFile

        // 远端来源需要同时具备固定 commit 与密钥；两者缺一则按无协议构建处理
        if (localRoot == null && (ref == null || token == null)) {
            outputDir.deleteRecursively()
            logger.warn("BUILD: legal docs source not configured; APK will not bundle the legal documents.")
            return@doLast
        }

        require(legalDocsManifest.isFile) { "Missing legal docs manifest: $legalDocsManifest" }
        outputDir.deleteRecursively()

        legalDocsManifest.readLines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .forEach { line ->
                val fields = line.split(Regex("\\s+"), limit = 2)
                val expectedSha256 = fields.getOrNull(0) ?: error("Invalid legal docs manifest line: $line")
                val path = fields.getOrNull(1) ?: error("Invalid legal docs manifest line: $line")

                val target = File(outputDir, path)
                target.parentFile.mkdirs()
                val localDoc = localRoot?.let { root -> File(root, path) }
                if (localDoc != null) {
                    require(localDoc.isFile) { "Legal doc not found in local dir: $localDoc" }
                    localDoc.copyTo(target, overwrite = true)
                } else {
                    // 走到此处必然处于远端下载路径，ref 与 token 已在入口判空
                    val remoteToken = token ?: throw GradleException("LEGAL_DOCS_TOKEN is required to fetch legal docs.")
                    val remoteRef = ref ?: throw GradleException("legal_docs_ref is required to fetch legal docs.")
                    downloadLegalDoc(
                        URL("https://raw.githubusercontent.com/$legalDocsRepo/$remoteRef/$path"),
                        target,
                        remoteToken
                    )
                }

                val actualSha256 = target.sha256Hex()
                if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
                    throw GradleException(
                        "Legal doc checksum mismatch: $path (expected $expectedSha256, actual $actualSha256)"
                    )
                }
            }
    }
}

tasks.named("preBuild") { dependsOn(fetchLegalDocs) }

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
        // 协议文件由 fetchLegalDocs 注入 build/legalAssets（fork/无密钥构建时该目录为空）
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
        // Horizon 引擎库只有 arm64 有；其它 ABI 的构建不能注册依赖它的 provider
        manifestPlaceholders["horizonProviderEnabled"] =
            (projectArch == "all" || projectArch == "arm64").toString()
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
            pickFirsts += listOf("**/libbytehook.so", "**/libSDL3.so", "**/libmojoexec.so")
        }
    }

    // -Pprobe=true 时把 SDL 宿主换成 MojoSDL 的 org.libsdl.app（见 sdl-harness 工作流）。
    // 不设这个属性时行为与原来完全一致。
    if ((findProperty("probe") as String?)?.toBoolean() == true) {
        sourceSets.getByName("debug").java.srcDir("src/probe")
        // ProbeActivity 是 Kotlin，AGP 的 java.srcDir 不保证把 .kt 交给 Kotlin 编译，两个都加上
        sourceSets.getByName("debug").kotlin.srcDir("src/probe")
        // 只排除 main 源集里的这三个文件（探针在 src/probe 提供同名类），
        // 按绝对路径匹配，避免把 src/probe 里的替换版一起排掉。
        tasks.withType<org.gradle.api.tasks.compile.JavaCompile>().configureEach {
            exclude { el ->
                val p = el.file.absolutePath.replace('\\', '/')
                p.contains("/src/main/java/org/libsdl/app/") ||
                    p.endsWith("/src/main/java/org/lwjgl/glfw/CallbackBridge.java") ||
                    p.endsWith("/src/main/java/com/movtery/zalithlauncher/ui/control/input/TouchCharInput.java")
            }
        }
        tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
            exclude { el ->
                el.file.absolutePath.replace('\\', '/').contains("/src/main/java/org/libsdl/app/")
            }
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

// ---- Horizon-Android 引擎（MIT，实验性第二引擎）----
// 从上游固定版本的 APK 里取出 arm64 原生库和引擎资源，产物目录注册成 jniLibs / assets 源。
// 只在实验分支上启用：Java 启动路径完全不受影响。
val horizonEngineDir = layout.buildDirectory.dir("horizon-engine")
val horizonEngineApkUrl =
    "https://github.com/midjdhhjddjdjd-source/SindbadLauncher/releases/download/horizon-engine-v1.0.2-48.0.11/Horizon-Android-v1.0.2-48.0.11-arm64-v8a.apk"
val horizonEngineApkSha256 = "5be13e3787c802b7fc7b4e0c6208ca79cba2028253d1db7d722f3b031d5aee65"

val fetchHorizonEngine = tasks.register("fetchHorizonEngine") {
    group = "build"
    description = "Downloads the pinned Horizon-Android (MIT) arm64 APK and extracts its engine library and data."
    //引擎只有 arm64 库，其它架构的构建不需要下载这 39 MB
    onlyIf { projectArch == "all" || projectArch == "arm64" }
    outputs.dir(horizonEngineDir)
    doLast {
        val dir = horizonEngineDir.get().asFile.apply { mkdirs() }
        val jniDir = File(dir, "jniLibs/arm64-v8a").apply { mkdirs() }
        val assetDir = File(dir, "assets/horizon").apply { mkdirs() }
        val apk = File(dir, "horizon-arm64-v1.0.2.apk")
        if (!apk.isFile || apk.length() == 0L) {
            val part = File(dir, "horizon-arm64-v1.0.2.apk.part")
            println("Downloading $horizonEngineApkUrl")
            URI(horizonEngineApkUrl).toURL().openStream().use { input ->
                part.outputStream().use { output -> input.copyTo(output) }
            }
            if (!part.renameTo(apk)) throw GradleException("Could not move the downloaded Horizon APK")
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(apk.readBytes()).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        if (digest != horizonEngineApkSha256) {
            apk.delete()
            throw GradleException("Horizon APK checksum mismatch: expected $horizonEngineApkSha256, got $digest")
        }
        ZipFile(apk).use { zip ->
            fun extract(name: String, target: File) {
                val entry = zip.getEntry(name)
                    ?: throw GradleException("$name is missing from the Horizon APK")
                zip.getInputStream(entry).use { input -> target.outputStream().use { input.copyTo(it) } }
            }
            extract("lib/arm64-v8a/libhorizon_android.so", File(jniDir, "libhorizon_android.so"))
            extract("assets/engine-data.zip", File(assetDir, "engine-data.zip"))
        }
    }
}

android {
    sourceSets["main"].jniLibs.srcDir(horizonEngineDir.get().dir("jniLibs").asFile.apply { mkdirs() })
    sourceSets["main"].assets.srcDir(horizonEngineDir.get().dir("assets").asFile.apply { mkdirs() })
}

tasks.named("preBuild") {
    dependsOn(fetchHorizonEngine)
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

// --- SDL harness (debug only) -------------------------------------------------
// 把 harness 的 Java 类和它要用的 LWJGL jar 打成一个可执行 jar，只进 debug 构建。
// 发布构建不含这个任务产物，也不会引用它。
val sdlHarnessOutDir = layout.buildDirectory.dir("sdl-harness/assets")

val sdlHarnessJar = tasks.register("sdlHarnessJar") {
    group = "build"
    description = "Builds the debug-only SDL harness jar (harness/src plus the LWJGL jars it needs)."
    val harnessSources = rootProject.file("harness/src")
    val lwjglLibs = rootProject.file("LWJGL/3.4.3/libs/3.4.3")
    val outputDir = sdlHarnessOutDir.get().asFile
    val outputJar = File(outputDir, "sdl-harness.jar")
    inputs.dir(harnessSources)
    inputs.files(fileTree(lwjglLibs) { include("*.jar") })
    outputs.file(outputJar)
    doLast {
        outputDir.mkdirs()
        val classesDir = File(outputDir.parentFile, "classes").apply { deleteRecursively(); mkdirs() }
        val classpath = (lwjglLibs.listFiles { file -> file.name.endsWith(".jar") } ?: emptyArray())
            .joinToString(File.pathSeparator) { it.absolutePath }
        val sources = harnessSources.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".java") }
            .map { it.absolutePath }
            .toList()
        if (sources.isEmpty()) throw GradleException("No harness sources under $harnessSources")
        val javac = File(System.getProperty("java.home"), "bin/javac").absolutePath
        val process = ProcessBuilder(listOf(javac, "--release", "8", "-classpath", classpath, "-d", classesDir.absolutePath) + sources)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        if (process.waitFor() != 0) throw GradleException("SDL harness javac failed:\n$output")

        outputJar.delete()
        val manifest = Manifest().apply {
            mainAttributes.putValue("Manifest-Version", "1.0")
            mainAttributes.putValue("Main-Class", "com.sindbad.sdlharness.SdlHarness")
        }
        JarOutputStream(outputJar.outputStream(), manifest).use { jar ->
            fun put(name: String, bytes: java.io.InputStream) {
                jar.putNextEntry(JarEntry(name))
                bytes.use { it.copyTo(jar) }
                jar.closeEntry()
            }
            classesDir.walkTopDown().filter { it.isFile }.forEach { file ->
                put(file.relativeTo(classesDir).invariantSeparatorsPath, file.inputStream())
            }
            (lwjglLibs.listFiles { file -> file.name in setOf("lwjgl.jar", "lwjgl-sdl.jar") } ?: emptyArray())
                .forEach { lwjglJar ->
                    ZipFile(lwjglJar).use { zip ->
                        zip.entries().asSequence()
                            .filter { !it.isDirectory && !it.name.startsWith("META-INF/") && it.name != "module-info.class" }
                            .forEach { entry -> put(entry.name, zip.getInputStream(entry)) }
                    }
                }
        }
        logger.lifecycle("SDL harness jar: ${outputJar.absolutePath} (${outputJar.length()} bytes)")
    }
}

android.sourceSets.getByName("debug").assets.srcDir(File(layout.buildDirectory.get().asFile, "sdl-harness/assets"))
tasks.matching { it.name == "preDebugBuild" }.configureEach { dependsOn(sdlHarnessJar) }
