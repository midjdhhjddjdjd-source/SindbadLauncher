-dontwarn org.slf4j.impl.StaticLoggerBinder
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn java.lang.management.**
-dontwarn io.ktor.util.debug.**

-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Room
-keepclassmembers class * {
    @androidx.room.* <fields>;
    @androidx.room.* <methods>;
}

# SDL
-keep class org.libsdl.app.** { *; }
# SDL 桥：这四个 native 方法对应 input_bridge_v3.c 里的
# Java_com_movtery_zalithlauncher_game_sdl_SdlBridge_*。类上已经有 @Keep，今天靠的是 AGP 的
# 默认规则；SDL 还没进过正式版，第一个带它的版本不该只靠默认规则兜底，所以这里显式写一条。
-keep class com.movtery.zalithlauncher.game.sdl.SdlBridge { *; }

# Launcher
-keep class org.lwjgl.glfw.CallbackBridge {
    *;
}
-keep class com.oracle.dalvik.VMLauncher {
    *;
}

#
## Hilt
#-keep class dagger.hilt.** { *; }
#-keep class javax.inject.** { *; }
#-keep class * extends dagger.hilt.android.internal.managers.ViewComponentManager$FragmentContextWrapper { *; }
#-keepclasseswithmembers class * {
#    @dagger.hilt.* <methods>;
#}

# Prevent R8 from over-optimizing constructors (causes StackOverflow with Hilt + proguard-android-optimize.txt)
-keepclassmembers,allowobfuscation class * {
    @dagger.hilt.internal.GeneratedEntryPoint <init>(...);
}
-keep,allowobfuscation @dagger.hilt.android.AndroidEntryPoint class *


-keep class com.movtery.zalithlauncher.bridge.** { *; }
-keep class com.movtery.zalithlauncher.utils.device.VulkanChecker {
    *;
}
-keep class com.movtery.zalithlauncher.utils.device.VulkanCapabilities {
    *;
}
-keep interface com.movtery.zalithlauncher.utils.device.VulkanLogCallback {
    *;
}
-keep class com.movtery.zalithlauncher.game.input.CriticalNativeTest {
    *;
}
# Parcelable.Creator must stay a nested class: the Android 13 typed getParcelable(key, Class)
# checks creator.getClass().getEnclosingClass(), which is null once R8 merges the creators
# (b/232589966). R8 only keeps a class's InnerClasses attribute when both it and its outer class
# are pinned.
-keep,allowobfuscation,allowshrinking class * implements android.os.Parcelable$Creator
-keep,allowobfuscation,allowshrinking class * implements android.os.Parcelable

# Libraries
-keep class com.github.steveice10.opennbt.** { *; }

# SoraEditor language-textmate
-keep class org.jcodings.** { *; }

# JNI: 本地方法名与 Java_... 符号一一对应，混淆会让 libfmhash 找不到入口
-keep class com.movtery.zalithlauncher.utils.file.NativeFmHash { *; }
# 同一个库里还有 NativeSha256.hash（rust/fmhash/src/lib.rs 的
# Java_com_movtery_zalithlauncher_utils_file_NativeSha256_hash）。少了这条，R8 会把类改名，
# JNI 找不到符号，调用方 runCatching 兜住后悄悄退回 Kotlin 实现：不报错，只是变慢。
-keep class com.movtery.zalithlauncher.utils.file.NativeSha256 { *; }

