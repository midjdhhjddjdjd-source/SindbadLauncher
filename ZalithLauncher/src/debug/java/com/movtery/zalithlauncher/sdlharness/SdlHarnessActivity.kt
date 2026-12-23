/*
 * Sindbad Launcher - debug-only SDL harness entry. Not part of release builds.
 *
 * 这一版故意不碰启动器的 JVM 启动路径：直接用 ProcessBuilder 起 java，
 * 让 SDL 的成败只取决于 SDL 本身。
 */

package com.movtery.zalithlauncher.sdlharness

import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.movtery.zalithlauncher.components.jre.Jre
import com.movtery.zalithlauncher.components.jre.UnpackJreTask
import com.movtery.zalithlauncher.game.multirt.RuntimesManager
import com.movtery.zalithlauncher.utils.device.Architecture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class SdlHarnessActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            runCatching {
                val jar = File(cacheDir, "sdl-harness.jar")
                assets.open("sdl-harness.jar").use { input ->
                    jar.outputStream().use { output -> input.copyTo(output) }
                }

                withContext(Dispatchers.IO) {
                    if (RuntimesManager.getExactJreName(8) == null) {
                        Log.i(TAG, "[SDLHARNESS] no Java 8 runtime yet, unpacking it")
                        UnpackJreTask(this@SdlHarnessActivity, Jre.JRE_8).run()
                        RuntimesManager.forceReload(Jre.JRE_8.jreName)
                    }
                }

                val home = RuntimesManager.getRuntimeHome(Jre.JRE_8.jreName)
                val java = File(home, "bin/java")
                val abi = Architecture.archAsStringAndroid(Architecture.getDeviceArchitecture())
                val natives = File(filesDir, "components/lwjgl/3.4.3/natives/$abi")
                val lwjglJars = File(filesDir, "components/lwjgl/3.4.3")
                    .listFiles { f -> f.isFile && f.name.endsWith(".jar") }
                    ?.joinToString(File.pathSeparator) { it.absolutePath }
                    .orEmpty()

                val classpath = listOf(jar.absolutePath, lwjglJars)
                    .filter { it.isNotEmpty() }
                    .joinToString(File.pathSeparator)
                val sdlLib = File(applicationInfo.nativeLibraryDir, "libSDL3.so")

                val command = listOf(
                    java.absolutePath,
                    "-cp", classpath,
                    "-Dorg.lwjgl.sdl.libname=${sdlLib.absolutePath}",
                    "-Djava.library.path=${natives.absolutePath}",
                    "-Dorg.lwjgl.util.Debug=true",
                    "com.sindbad.sdlharness.SdlHarness"
                )
                Log.i(TAG, "[SDLHARNESS] java=${java.absolutePath} exists=${java.isFile}")
                Log.i(TAG, "[SDLHARNESS] cmd=" + command.joinToString(" "))

                val libPath = listOf(
                    File(home, "lib"), File(home, "lib/server"), File(home, "lib/amd64"),
                    File(home, "lib/amd64/server"), File(home, "lib/aarch64"), File(home, "lib/aarch64/server"),
                    natives
                ).filter { it.isDirectory }.joinToString(":") { it.absolutePath }

                withContext(Dispatchers.IO) {
                    val process = ProcessBuilder(command)
                        .redirectErrorStream(true)
                        .also { it.environment()["LD_LIBRARY_PATH"] = libPath }
                        .start()
                    process.inputStream.bufferedReader().forEachLine { line ->
                        Log.i(TAG, "[SDLHARNESS] > $line")
                    }
                    val code = process.waitFor()
                    Log.i(TAG, "[SDLHARNESS] exit=$code")
                }
            }.onFailure {
                Log.e(TAG, "[SDLHARNESS] RESULT FAIL launcher: ${it.message}", it)
            }
            finish()
        }
    }

    companion object {
        private const val TAG = "SDLHARNESS"
    }
}
