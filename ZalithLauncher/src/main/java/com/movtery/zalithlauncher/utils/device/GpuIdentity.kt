/*
 * Sindbad Launcher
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

package com.movtery.zalithlauncher.utils.device

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import com.movtery.zalithlauncher.utils.logging.Logger

private const val TAG = "GpuIdentity"

/**
 * 显卡家族，用来给渲染器挑默认值
 */
enum class GpuFamily {
    ADRENO,
    MALI,
    POWERVR,
    XCLIPSE,
    OTHER,
    /** 探测失败，不知道是什么显卡 */
    UNKNOWN
}

/**
 * 设备的显卡信息，EGL 探测一次后缓存。
 * @param vendor GL_VENDOR 字符串，探测失败为 null
 * @param renderer GL_RENDERER 字符串，探测失败为 null
 * @param family 归到哪个家族
 */
data class GpuIdentity(
    val vendor: String?,
    val renderer: String?,
    val family: GpuFamily
) {
    /** 给用户看的显卡名字 */
    fun displayName(): String? = renderer?.trim()?.takeIf { it.isNotEmpty() }
        ?: vendor?.trim()?.takeIf { it.isNotEmpty() }

    companion object {
        @Volatile
        private var cached: GpuIdentity? = null

        fun get(): GpuIdentity = cached ?: synchronized(this) {
            cached ?: probe().also { cached = it }
        }

        fun familyOf(vendor: String?, renderer: String?): GpuFamily {
            val v = vendor?.lowercase().orEmpty()
            val r = renderer?.lowercase().orEmpty()
            if (v.isEmpty() && r.isEmpty()) return GpuFamily.UNKNOWN
            return when {
                r.contains("adreno") || v.contains("qualcomm") -> GpuFamily.ADRENO
                r.contains("mali") || v.contains("arm") -> GpuFamily.MALI
                r.contains("powervr") || v.contains("imagination") -> GpuFamily.POWERVR
                r.contains("xclipse") || v.contains("samsung") -> GpuFamily.XCLIPSE
                else -> GpuFamily.OTHER
            }
        }

        /**
         * 建一个临时 EGL 上下文读显卡字符串，读完立刻销毁。
         * 拿不到就返回 [GpuFamily.UNKNOWN]，调用方按保守的默认值处理。
         */
        private fun probe(): GpuIdentity {
            val eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (eglDisplay == EGL14.EGL_NO_DISPLAY) {
                Logger.warning(TAG, "Failed to get EGL display")
                return GpuIdentity(null, null, GpuFamily.UNKNOWN)
            }
            if (!EGL14.eglInitialize(eglDisplay, null, 0, null, 0)) {
                Logger.warning(TAG, "Failed to initialize EGL")
                return GpuIdentity(null, null, GpuFamily.UNKNOWN)
            }
            try {
                val configs = arrayOfNulls<EGLConfig>(1)
                val numConfigs = IntArray(1)
                val chosen = EGL14.eglChooseConfig(
                    eglDisplay,
                    intArrayOf(
                        EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                        EGL14.EGL_NONE
                    ),
                    0, configs, 0, 1, numConfigs, 0
                ) && numConfigs[0] > 0
                if (!chosen) {
                    Logger.warning(TAG, "Failed to choose an EGL config")
                    return GpuIdentity(null, null, GpuFamily.UNKNOWN)
                }

                val context = EGL14.eglCreateContext(
                    eglDisplay,
                    configs[0]!!,
                    EGL14.EGL_NO_CONTEXT,
                    intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
                    0
                )
                if (context == EGL14.EGL_NO_CONTEXT) {
                    Logger.warning(TAG, "Failed to create EGL context")
                    return GpuIdentity(null, null, GpuFamily.UNKNOWN)
                }

                val madeCurrent = EGL14.eglMakeCurrent(
                    eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, context
                )
                if (!madeCurrent) {
                    EGL14.eglDestroyContext(eglDisplay, context)
                    Logger.warning(TAG, "Failed to make EGL context current")
                    return GpuIdentity(null, null, GpuFamily.UNKNOWN)
                }

                val vendor = GLES20.glGetString(GLES20.GL_VENDOR)
                val renderer = GLES20.glGetString(GLES20.GL_RENDERER)

                EGL14.eglMakeCurrent(
                    eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT
                )
                EGL14.eglDestroyContext(eglDisplay, context)

                val family = familyOf(vendor, renderer)
                Logger.info(TAG, "GPU: vendor=$vendor renderer=$renderer family=$family")
                return GpuIdentity(vendor, renderer, family)
            } catch (e: Exception) {
                Logger.warning(TAG, "Failed to read the GPU strings", e)
                return GpuIdentity(null, null, GpuFamily.UNKNOWN)
            } finally {
                EGL14.eglTerminate(eglDisplay)
            }
        }
    }
}
