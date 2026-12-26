/*
 * Zalith Launcher 2
 * Copyright (C) 2025-2026 MovTery <movtery228@qq.com> and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/gpl-3.0.txt>.
 */

package com.movtery.zalithlauncher.game.sdl

import android.app.Activity
import android.content.Context
import android.hardware.input.InputManager
import android.view.InputDevice
import android.view.Surface
import android.view.ViewGroup
import androidx.annotation.Keep
import androidx.annotation.MainThread
import com.movtery.zalithlauncher.setting.ControlSettings
import com.movtery.zalithlauncher.ui.control.gamepad.isGamepadDevice
import com.movtery.zalithlauncher.utils.logging.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.libsdl.app.HIDDeviceManager
import org.libsdl.app.SDL
import org.libsdl.app.SDLActivity
import org.libsdl.app.SDLControllerManager
import org.libsdl.app.SDLSurface
import org.lwjgl.glfw.CallbackBridge
import java.lang.ref.WeakReference

/**
 * Owns the SDL integration state shared by the launcher and game JVM.
 */
@Keep
object SdlBridge {
    private const val TAG = "SdlBridge"

    private val _enabled = MutableStateFlow(false)
    val enabled = _enabled.asStateFlow()

    private val _composeFocus = MutableStateFlow(0)
    val composeFocus = _composeFocus.asStateFlow()

    private var activityRef: WeakReference<Activity>? = null
    private var layoutRef: WeakReference<ViewGroup>? = null
    private var currentSurface: Surface? = null


    /** 当前注册 Surface 的来源 */
    private var currentSource: Any? = null

    /** 每次注册新 Surface 递增，供生命周期观测 */
    private var surfaceGeneration = 0L
    private var jniReady = false
    private var sdlInitialized = false

    /** HID 管理器进程级只创建一次，其广播接收器在退出游戏后仍需存活以持续感知插拔 */
    @Volatile
    private var hidAcquired = false

    @Volatile
    private var inputListenerRegistered = false

    @JvmStatic
    @Synchronized
    fun setupJNI(): Boolean {
        if (jniReady) {
            return true
        }
        // 诊断：确认这段代码跑在哪个 JVM 里，以及它到底看得见哪些 -D 属性
        Logger.info(
            TAG,
            "setupJNI in vm=${System.getProperty("java.vm.name")} home=${System.getProperty("java.home")} " +
                "libname=${System.getProperty("org.lwjgl.sdl.libname")} injectVm=${System.getProperty("sindbad.inject.vm")}"
        )
        if (injectIntoGameSdl()) {
            jniReady = true
            return true
        }
        loadSdlLibrary()
        SDL.setupJNI()
        jniReady = true

        acquireHIDDeviceManager()

        // JNI 就绪后立即同步一次设备列表：
        // SDL 的 Android 后端初始化扫描受 3 秒节流且跨 SDL_Quit 不重置，
        // 可能错过已连接的手柄或残留上一局的失效设备；
        // 此处的差异会直接转为热插拔事件，保证 Controlify 初始发现可用
        val devicesSynced = SDLControllerManager.pollInputDevicesSafely("jni-setup")
        Logger.info(TAG, "Input devices synced after SDL JNI setup: $devicesSynced")
        return true
    }

    private val INJECT_KEYS = arrayOf(
        "sindbad.inject.vm",
        "sindbad.inject.clazz",
        "sindbad.inject.activity",
        "sindbad.inject.window"
    )

    private var injectTried = false

    /**
     * 游戏 JVM 里这份 libSDL3 由 LWJGL dlopen 打开，没有 JNI_OnLoad，也就没有 JavaVM、
     * activity 类和窗口；它的 JNI 前缀是 git_mojo_sdl，org.libsdl.app 的类永远绑不上。
     * 启动器侧已经把四个指针作为 -Dsindbad.inject.* 传进来，这里按补丁导出的两个入口注入。
     */
    private fun injectIntoGameSdl(): Boolean {
        if (injectTried) return false
        injectTried = true
        val values = injectValues()
        val vm = values[0]
        val clazz = values[1]
        val activity = values[2]
        val window = values[3]
        Logger.info(TAG, "inject values vm=$vm class=$clazz activity=$activity window=$window")
        if (vm == 0L || clazz == 0L) {
            return false
        }
        val fnJni = sdlFunctionAddress("SDL_Android_InjectJNI")
        val fnWin = sdlFunctionAddress("SDL_Android_InjectWindow")
        if (fnJni == 0L) {
            Logger.warning(TAG, "this libSDL3 does not export SDL_Android_InjectJNI, falling back to the Java host path")
            return false
        }
        val jniRc = runCatching { SdlPointers.nativeInjectJni(fnJni, vm, clazz, activity) }
            .getOrElse {
                Logger.warning(TAG, "nativeInjectJni failed", it)
                -1
            }
        val winRc = if (fnWin != 0L && window != 0L) {
            runCatching { SdlPointers.nativeInjectWindow(fnWin, window) }.getOrElse { -1 }
        } else {
            -1
        }
        Logger.info(TAG, "injected into the game JVM's libSDL3: jni=$jniRc window=$winRc")
        return jniRc == 0
    }

    /**
     * 四个指针：先看 -D 属性，读不到再读启动器写在缓存目录里的文件。
     * 游戏 JVM 的缓存目录按 -Dorg.lwjgl.sdl.libname 里的包名推出来（同一个应用、同一个 UID）。
     */
    private fun injectValues(): LongArray {
        val fromProps = LongArray(4) { i ->
            System.getProperty(INJECT_KEYS[i])?.toLongOrNull() ?: 0L
        }
        if (fromProps[0] != 0L && fromProps[1] != 0L) {
            return fromProps
        }
        val file = injectFile() ?: return fromProps
        return try {
            val map = HashMap<String, Long>()
            file.readLines().forEach { line ->
                val idx = line.indexOf('=')
                if (idx > 0) {
                    line.substring(idx + 1).trim().toLongOrNull()?.let { map[line.substring(0, idx).trim()] = it }
                }
            }
            Logger.info(TAG, "inject values read from ${file.absolutePath}")
            LongArray(4) { i -> map[INJECT_KEYS[i].substringAfterLast('.')] ?: fromProps[i] }
        } catch (t: Throwable) {
            Logger.warning(TAG, "could not read ${file.absolutePath}", t)
            fromProps
        }
    }

    private fun injectFile(): java.io.File? {
        val libName = System.getProperty("org.lwjgl.sdl.libname") ?: return null
        val marker = "/lib/"
        val cut = libName.indexOf(marker)
        if (cut <= 0) return null
        val segment = libName.substring(0, cut).substringAfterLast('/')
        // 包名后面跟的是 "-<签名哈希>"，哈希里可能还有 '-'，所以只能按第一个 '-' 切
        val pkg = segment.substringBefore('-')
        Logger.info(TAG, "inject file lookup: libname=$libName package=$pkg")
        if (pkg.isEmpty()) return null
        for (root in arrayOf("/data/user/0", "/data/data")) {
            val file = java.io.File("$root/$pkg/cache/${SdlPointers.FILE_NAME}")
            Logger.info(TAG, "inject file candidate ${file.absolutePath} exists=${file.isFile}")
            if (file.isFile) return file
        }
        return null
    }

    /**
     * 按名字取游戏 JVM 这份 libSDL3 里的符号地址。用反射而不是直接引用 org.lwjgl.sdl.SDL：
     * 合并后的 LWJGL jar 是资源，不在 app 模块的编译类路径上，直接写会在编译期报错。
     */
    private fun sdlFunctionAddress(name: String): Long {
        return try {
            val sdl = Class.forName("org.lwjgl.sdl.SDL")
            val library = sdl.getMethod("getLibrary").invoke(null)
            val lookup = library.javaClass.getMethod("getFunctionAddress", CharSequence::class.java)
            lookup.invoke(library, name) as Long
        } catch (t: Throwable) {
            Logger.warning(TAG, "could not look up $name in the game JVM's libSDL3", t)
            0L
        }
    }

    /**
     * 启动器侧：把游戏 JVM 需要的四个指针变成 -D 参数。拿不到就返回空列表。
     */
    @JvmStatic
    fun sdlPointerArguments(): List<String> {
        val activity = activityRef?.get() ?: return emptyList()
        return SdlPointers.arguments(activity, currentSurface)
    }

    private var sdlLibraryLoaded = false

    /**
     * 通过 JVM 把这份 libSDL3 载入一次，让 ART 调用它的 JNI_OnLoad。
     *
     * 游戏 JVM 里 LWJGL 是用 dlopen 打开 libSDL3 的（-Dorg.lwjgl.sdl.libname 指到 APK 的
     * lib/x86_64/libSDL3.so），dlopen 不会调用 JNI_OnLoad，于是这份 SDL 既没有 JavaVM，
     * 也没有把 nativeSetupJNI 之类的 JNI 方法注册给 org.libsdl.app 的类；
     * 结果就是 setupJNI 抛 "No implementation found"，随后 SDL_Init 在 native 里
     * 以 SIGSEGV 结束（26.4.1 上实测：libSDL3.so+0x1fa539）。
     * System.load 走 ART 的 LoadNativeLibrary，它会显式 dlsym 并调用 JNI_OnLoad，
     * 即使同一路径已经被 dlopen 过也一样，所以这里先载一次就够了。
     */
    private fun loadSdlLibrary() {
        if (sdlLibraryLoaded) return
        sdlLibraryLoaded = true
        val explicit = System.getProperty("org.lwjgl.sdl.libname")
        try {
            if (!explicit.isNullOrEmpty()) {
                System.load(explicit)
                Logger.info(TAG, "libSDL3 loaded through the JVM: $explicit")
            } else {
                System.loadLibrary("SDL3")
                Logger.info(TAG, "libSDL3 loaded through the JVM: libSDL3.so")
            }
        } catch (t: Throwable) {
            Logger.warning(TAG, "libSDL3 JVM load failed; SDL JNI natives may stay unregistered", t)
        }
    }

    /**
     * 创建 SDL 的 HID 设备管理器（USB/蓝牙插拔广播、hidapi 通道）。
     * 标准流程由 SDLActivity.onCreate 创建，本项目不走该流程，须在 JNI 就绪后手动创建；
     * Controlify 会强制启用 HIDAPI，缺少它时 hid_init 将静默失效
     */
    private fun acquireHIDDeviceManager() {
        if (hidAcquired) return
        // native 未启用 HIDAPI 时，Java HID 回调没有对应的 native 实现
        if (!SDLActivity.nativeIsHIDAPIEnabled()) return
        val context = SDL.getContext() ?: return
        hidAcquired = true // 只尝试一次，失败也不重试，避免反复注册广播
        try {
            HIDDeviceManager.acquire(context)
            Logger.info(TAG, "HIDDeviceManager acquired, USB/BT hotplug monitoring enabled")
        } catch (t: Throwable) {
            // 创建失败不影响 SDL 其余功能，仅失去 hidapi 与 USB/蓝牙插拔通知
            Logger.warning(TAG, "HIDDeviceManager acquire failed", t)
        }
    }

    /** 注册系统输入设备监听，手柄插拔时主动同步 SDL 设备列表 */
    private fun registerInputDeviceListener(context: Context) {
        if (inputListenerRegistered) return
        val inputManager = context.getSystemService(InputManager::class.java) ?: return
        inputListenerRegistered = true

        val listener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) {
                syncInputDevices("added", deviceId)
            }

            override fun onInputDeviceRemoved(deviceId: Int) {
                syncInputDevices("removed", deviceId)
            }

            override fun onInputDeviceChanged(deviceId: Int) {
                syncInputDevices("changed", deviceId)
            }
        }
        inputManager.registerInputDeviceListener(listener, null)
    }

    /** 设备变化同步：移除事件查不到设备信息，须无条件同步；新增设备先过滤掉非手柄类 */
    private fun syncInputDevices(action: String, deviceId: Int) {
        // SDL 原生未加载时无法同步，仅靠游戏启动时 setupJNI 的枚举兜底
        if (!sdlEnabled) return
        val device = InputDevice.getDevice(deviceId)
        if (device != null && !device.isGamepadDevice()) return

        Logger.info(TAG, "Input device $action: ${device?.descriptor ?: deviceId}")
        if (action == "removed") {
            SDLControllerManager.removeInputDeviceSafely(action, deviceId)
        } else {
            SDLControllerManager.pollInputDevicesSafely(action)
        }
    }

    /**
     * 手柄诊断信息：当前走哪条输入路径、SDL 是否已启用、系统里能看到哪些手柄。
     *
     * 两条路都存在：游戏要了 SDL 集成时走 SDL（模组能看见手柄），否则走 GLFW 映射。
     * 手机上没法自己试手柄，所以把这两件事摆到设置里，出问题时报一句就能定位。
     */
    @JvmStatic
    fun diagnostics(context: Context): List<String> {
        val lines = mutableListOf<String>()
        val path = when {
            sdlEnabled && sdlInitialized -> "SDL (visible to mods)"
            sdlInitialized -> "SDL requested, not active"
            else -> "GLFW mapping (game did not request SDL)"
        }
        lines.add("Input path: $path")
        lines.add("SDL: enabled=$sdlEnabled initialized=$sdlInitialized hid=${if (hidAcquired) "yes" else "no"}")

        val gamepads: List<InputDevice> = runCatching<List<InputDevice>> {
            val inputManager = context.getSystemService(InputManager::class.java)
            val ids = inputManager?.inputDeviceIds?.toList() ?: emptyList()
            ids.mapNotNull { InputDevice.getDevice(it) }.filter { it.isGamepadDevice() }
        }.getOrElse { emptyList() }

        if (gamepads.isEmpty()) {
            lines.add("Controllers: none detected")
        } else {
            lines.add("Controllers: ${gamepads.size}")
            gamepads.forEach { device ->
                lines.add("  ${device.name} (${device.descriptor})")
            }
        }
        return lines
    }

    @JvmStatic
    @Synchronized
    fun markSdlInitialized(): Boolean {
        if (sdlInitialized) return false
        sdlInitialized = true
        return true
    }

    @JvmStatic
    @Synchronized
    fun clearSdlInitialized() {
        sdlInitialized = false
    }

    @JvmStatic
    @Volatile
    var sdlEnabled: Boolean = false
        set(value) {
            field = value
            _enabled.value = value
        }

    /**
     * SDL 请求唤起输入法时，启动器侧是否响应
     */
    @JvmStatic
    fun getSdlImeAutoShowEnabled(): Boolean = ControlSettings.sdlAutoShowIme.flow.value

    @JvmStatic
    @MainThread
    fun prepareSurface(activity: Activity, surface: Surface, layout: ViewGroup?, source: Any? = null) {
        activityRef = WeakReference(activity)
        layoutRef = WeakReference(layout)
        currentSurface = surface
        currentSource = source
        surfaceGeneration++

        registerInputDeviceListener(activity)

        if (SDLActivity.getSDLSurface() == null) {
            SDL.initialize()
            SDL.setContext(activity)
            SDLActivity.externalInitialize(SDLSurface(activity), layout, surface)
        } else {
            SDLSurface.setNativeSurface(surface)
        }
    }

    @JvmStatic
    @MainThread
    fun registerSurface(activity: Activity, surface: Surface, layout: ViewGroup?) {
        activityRef = WeakReference(activity)
        layoutRef = WeakReference(layout)
        currentSurface = surface
    }

    @JvmStatic
    fun requestComposeFocus() {
        _composeFocus.update { it + 1 }
    }

    @JvmStatic
    @MainThread
    fun beginSurfaceDestroy(source: Any?, surface: Surface?): Boolean {
        return source != null && currentSource === source && surface != null && currentSurface === surface
    }

    @JvmStatic
    @MainThread
    fun unregisterSurface(surface: Surface?) {
        if (surface != null && currentSurface === surface) {
            currentSurface = null
            currentSource = null
        }
    }

    @JvmStatic
    @MainThread
    @Synchronized
    fun reset() {
        currentSurface = null
        currentSource = null
        surfaceGeneration = 0L
        activityRef = null
        layoutRef = null
        jniReady = false
        sdlInitialized = false
        sdlEnabled = false
        CallbackBridge.clearSdlBridgeState()
        SDLSurface.clearNativeSurface()
        SDL.initialize()
    }

    @JvmStatic
    external fun initializeControllerSubsystems()

    /**
     * 游戏是否运行在 SDL 渲染路径（SDL 窗口已创建，MC 26.3+）
     * 仅手柄子系统使用 SDL 时（如 MC 26.2 挂 Controlify）返回 false，
     * 此时游戏输入仍走 GLFW 桥，启动器不应把键盘切换委托给 SDL 输入通道
     */
    @JvmStatic
    external fun isSdlRenderActive(): Boolean

    /**
     * 激活/关闭 native 侧 SDL 文本输入通道
     * 游戏侧通道被模组（自绘输入界面）关闭时，启动器显式唤起输入法需代为激活，
     * 否则输入法提交的文本会在 native 层被丢弃
     */
    @JvmStatic
    external fun setNativeTextInputActive(active: Boolean): Boolean

    /**
     * native 侧 SDL 文本输入通道当前是否激活（SDL_TextInputActive）
     * Java 侧激活镜像经 showTextInput JNI 回调同步，该回调受 SDL_ENABLE_SCREEN_KEYBOARD hint
     * 支配（MC 运行中会把它设回 0）而可能缺失，判定须以 native 真实状态为准
     */
    @JvmStatic
    external fun isNativeTextInputActive(): Boolean

    /**
     * SDL 渲染路径的指针输入：把一次鼠标移动塞进 SDL 的事件队列。
     * 注入的窗口没有 SDLActivity 那一层 Java，触摸事件只能从这里进游戏。
     * @param buttonState SDL 的按钮掩码（左键 1、中键 2、右键 4）
     */
    @JvmStatic
    external fun nativePushMouseMotion(x: Float, y: Float, buttonState: Int)

    /**
     * SDL 渲染路径的鼠标按键，坐标是同一个窗口坐标系
     */
    @JvmStatic
    external fun nativePushMouseButton(button: Int, pressed: Boolean, x: Float, y: Float, buttonState: Int)

    /** 指针输入是否可用：SDL 渲染路径已经起来并且原生层就绪 */
    fun canSendSdlPointerInput(): Boolean = jniReady && sdlEnabled && isSdlRenderActive()

    /** 移动指针；不可用时返回 false，调用方继续走 GLFW 桥 */
    fun sendPointerMotion(x: Float, y: Float, buttonState: Int): Boolean {
        if (!canSendSdlPointerInput()) return false
        return runCatching { nativePushMouseMotion(x, y, buttonState) }.isSuccess
    }

    /** 按下或抬起指针按键；不可用时返回 false */
    fun sendPointerButton(button: Int, pressed: Boolean, x: Float, y: Float, buttonState: Int): Boolean {
        if (!canSendSdlPointerInput()) return false
        return runCatching { nativePushMouseButton(button, pressed, x, y, buttonState) }.isSuccess
    }
}