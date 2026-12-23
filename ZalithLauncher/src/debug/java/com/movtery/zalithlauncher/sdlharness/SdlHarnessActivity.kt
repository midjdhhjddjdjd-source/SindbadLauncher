/*
 * Sindbad Launcher - debug-only SDL harness entry. Not part of release builds.
 */

package com.movtery.zalithlauncher.sdlharness

import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import com.movtery.zalithlauncher.ui.activities.runJar
import com.movtery.zalithlauncher.utils.device.Architecture
import java.io.File

/**
 * 把 harness 的 jar 放进缓存，然后交给启动器自己的 JVM 启动路径去跑。
 * VMActivity 负责把 Surface 交给 SDL，所以这里不自己造窗口。
 */
class SdlHarnessActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching {
            val jar = File(cacheDir, "sdl-harness.jar")
            assets.open("sdl-harness.jar").use { input ->
                jar.outputStream().use { output -> input.copyTo(output) }
            }
            val components = File(filesDir, "components")
            val abi = Architecture.archAsStringAndroid(Architecture.getDeviceArchitecture())
            val natives = File(components, "lwjgl/3.4.3/natives/$abi").absolutePath
            val args = "-Dorg.lwjgl.sdl.libname=${applicationInfo.nativeLibraryDir}/libSDL3.so " +
                "-Djava.library.path=$natives"
            Log.i(TAG, "[SDLHARNESS] jar=${jar.absolutePath} bytes=${jar.length()} args=$args")
            runJar(this, jar, null, args)
        }.onFailure {
            Log.e(TAG, "[SDLHARNESS] RESULT FAIL launcher: ${it.message}", it)
        }
        finish()
    }

    companion object {
        private const val TAG = "SDLHARNESS"
    }
}
