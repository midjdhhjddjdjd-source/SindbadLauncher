/*
 * Sindbad Launcher - debug only. Shared launcher-side preparation for the SDL probes:
 * unpack what the game JVM needs, then start it in this process through the launcher's
 * own JVM path, with whatever extra system properties the caller wants.
 */
package com.movtery.zalithlauncher.sdlharness

import android.app.Activity
import android.util.Log
import com.movtery.zalithlauncher.components.Components
import com.movtery.zalithlauncher.components.UnpackComponentsTask
import com.movtery.zalithlauncher.components.jre.Jre
import com.movtery.zalithlauncher.components.jre.UnpackJreTask
import com.movtery.zalithlauncher.game.launch.JvmLaunchInfo
import com.movtery.zalithlauncher.game.launch.JvmLauncher
import com.movtery.zalithlauncher.game.multirt.RuntimesManager
import com.movtery.zalithlauncher.game.renderer.Renderers
import com.movtery.zalithlauncher.notification.NotificationChannelData
import com.movtery.zalithlauncher.notification.NotificationManager
import com.movtery.zalithlauncher.setting.RendererSettings
import com.movtery.zalithlauncher.utils.device.Architecture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

object HarnessLaunch {
    private const val TAG = "SDLHARNESS"

    /**
     * @param extraProps extra -D properties to append to the JVM arguments
     * @param onJvmDone called after the JVM returns (or the launch failed)
     */
    fun start(activity: Activity, extraProps: String = "", onJvmDone: (() -> Unit)? = null) {
        MainScope().launch {
            runCatching {
                val jar = File(activity.cacheDir, "sdl-harness.jar")
                activity.assets.open("sdl-harness.jar").use { input ->
                    jar.outputStream().use { output -> input.copyTo(output) }
                }

                withContext(Dispatchers.IO) {
                    if (RuntimesManager.getExactJreName(8) == null) {
                        Log.i(TAG, "[SDLHARNESS] no Java 8 runtime yet, unpacking it")
                        UnpackJreTask(activity, Jre.JRE_8).run()
                        RuntimesManager.forceReload(Jre.JRE_8.jreName)
                    }
                }
                Log.i(TAG, "[SDLHARNESS] java8=${RuntimesManager.getExactJreName(8)}")

                withContext(Dispatchers.IO) {
                    runCatching {
                        UnpackComponentsTask(activity, Components.CACIOCAVALLO).run()
                    }.onFailure { Log.w(TAG, "[SDLHARNESS] cacio unpack failed: ${it.message}") }
                }
                withContext(Dispatchers.IO) {
                    runCatching {
                        UnpackComponentsTask(activity, Components.LWJGL343).run()
                    }.onFailure { Log.w(TAG, "[SDLHARNESS] lwjgl 3.4.3 unpack failed: ${it.message}") }
                }

                val components = File(activity.filesDir, "components")
                val abi = Architecture.archAsStringAndroid(Architecture.getDeviceArchitecture())
                val natives = File(components, "lwjgl/3.4.3/natives/$abi").absolutePath
                val nativeDirs = "${activity.applicationInfo.nativeLibraryDir}:$natives"

                NotificationManager.createNotificationChannel(activity, NotificationChannelData.GAME_SERVICE_CHANNEL)

                RendererSettings.renderer.save("opengles3")
                runCatching {
                    Renderers.init()
                    Renderers.setCurrentRenderer(Renderers.getRenderers().first().getUniqueIdentifier())
                    Log.i(TAG, "[SDLHARNESS] renderer=${Renderers.getCurrentRenderer().getUniqueIdentifier()}")
                }.onFailure { Log.w(TAG, "[SDLHARNESS] renderer setup failed: ${it.message}") }

                val args = "-Dsindbad.pojavexec=${activity.applicationInfo.nativeLibraryDir}/libpojavexec.so " +
                    "-Dorg.lwjgl.sdl.libname=${activity.applicationInfo.nativeLibraryDir}/libSDL3.so " +
                    "-Djava.library.path=$nativeDirs -Dorg.lwjgl.librarypath=$nativeDirs" +
                    (if (extraProps.isBlank()) "" else " $extraProps")
                Log.i(TAG, "[SDLHARNESS] jar=${jar.absolutePath} bytes=${jar.length()} args=$args")

                val launcher = JvmLauncher(
                    context = activity,
                    jvmLaunchInfo = JvmLaunchInfo(jvmArgs = "$args -jar ${jar.absolutePath}", jreName = null, useUserJvm = false),
                    onExit = { code, signal ->
                        Log.i(TAG, "[SDLHARNESS] jvm exit code=$code signal=$signal")
                        dumpLogs(activity)
                    },
                    openPath = { }
                )
                val exitCode = launcher.launch(androidx.compose.ui.unit.IntSize(1280, 720))
                Log.i(TAG, "[SDLHARNESS] jvm returned $exitCode")
                dumpLogs(activity)
            }.onFailure {
                Log.e(TAG, "[SDLHARNESS] RESULT FAIL launcher: ${it.message}", it)
            }
            onJvmDone?.invoke()
        }
    }

    /** JLI 的报错走 stderr，jre_launcher.c 把它重定向到了 $TMPDIR/jli.log。 */
    fun dumpLogs(activity: Activity) {
        runCatching {
            val jli = File(activity.cacheDir, "jli.log")
            Log.i(TAG, "[SDLHARNESS] jli.log exists=${jli.isFile} bytes=${jli.length()}")
            if (jli.isFile) jli.readLines().takeLast(80).forEach { line -> Log.i(TAG, "[SDLHARNESS] JLI| $line") }
            val root = activity.getExternalFilesDir(null) ?: return
            val logs = File(root, "logs").takeIf { it.isDirectory } ?: root
            val files = logs.listFiles()?.sortedByDescending { it.lastModified() }?.take(2) ?: emptyList()
            Log.i(TAG, "[SDLHARNESS] log files: " + files.joinToString { "${it.name}:${it.length()}" })
            files.forEach { file ->
                Log.i(TAG, "[SDLHARNESS] log ${file.absolutePath} (${file.length()} bytes)")
                file.readLines().takeLast(200).forEach { line -> Log.i(TAG, "[SDLHARNESS] | $line") }
            }
        }.onFailure { Log.w(TAG, "[SDLHARNESS] could not read the logs: ${it.message}") }
    }
}
