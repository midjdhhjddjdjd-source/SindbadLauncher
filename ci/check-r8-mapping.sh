#!/usr/bin/env bash
#
# Fails when the release build's R8 mapping shows a name the launcher resolves by
# string is no longer kept.
#
# Three bugs of this class have shipped: 10.3.1 (four engine methods R8 had stripped
# since 9.0), NativeSha256 (kept by nothing, silently falling back to Kotlin), and
# Terracotta (rules that existed in a file the app's build never reads). A keep rule
# can be missing, or present and naming the wrong class; only the mapping says which
# names actually survived the build. So this checks the artifact, not the rules.
#
# The expected list below is written out by hand on purpose. Adding a class that is
# looked up by name - a new `external fun`, a new FindClass, a new loadClass - is a
# deliberate act, and it should cost one line here. Do not derive this list from
# proguard-rules.pro: a rule that names the wrong class would then derive the wrong
# expectation and pass.
#
# Usage: ci/check-r8-mapping.sh [path/to/mapping.txt]
#
set -euo pipefail

mapping="${1:-ZalithLauncher/build/outputs/mapping/release/mapping.txt}"

if [ ! -f "$mapping" ]; then
    echo "check-r8-mapping: no mapping file at $mapping" >&2
    echo "check-r8-mapping: the release build must produce one; if minification was turned off, this check is pointless and should be removed deliberately, not skipped." >&2
    exit 1
fi

# class|member,member,...
#
# - the class must map to itself (a renamed class breaks every JNI symbol and every
#   string lookup that spells its name);
# - each member must still appear under that name in the class's mapping block
#   (a kept class with a renamed native method breaks JNI just the same).
#
# Members are only listed where the native side or a string lookup names them.
EXPECTED=$(cat <<'LIST'
org.lwjgl.glfw.CallbackBridge|accessAndroidClipboard,onGrabStateChanged,onCursorShapeChanged,onGraphicOutput,onDirectInputEnable,notifyLauncher
com.oracle.dalvik.VMLauncher|launchJVM
com.movtery.zalithlauncher.bridge.ZLBridge|initializeGameExitHook,setupExitMethod,setLdLibraryPath,dlopen,setupBridgeWindow,releaseBridgeWindow,moveWindow,renderAWTScreenFrame,sendInputData,clipboardReceived,chdir,getJavaVMPointer,jObjectToString
com.movtery.zalithlauncher.bridge.LoggerBridge|start,append,setListener
com.movtery.zalithlauncher.bridge.LoggerBridge$EventLogListener|onEventLogged
com.movtery.zalithlauncher.bridge.ZLNativeInvoker|openLink,querySystemClipboard,putClipboardData,jvmExit
com.movtery.zalithlauncher.bridge.FliteTts|init,speak,cancel
com.movtery.zalithlauncher.game.input.CriticalNativeTest|testCriticalNative,invokeTest
com.movtery.zalithlauncher.game.sdl.SdlBridge|initializeControllerSubsystems,isSdlRenderActive,setNativeTextInputActive,isNativeTextInputActive
com.movtery.zalithlauncher.utils.device.VulkanChecker|nativeCheckVulkan,nativeSetLogCallback
com.movtery.zalithlauncher.utils.device.VulkanCapabilities|
com.movtery.zalithlauncher.utils.device.VulkanLogCallback|log
com.movtery.zalithlauncher.utils.file.NativeFmHash|compute
com.movtery.zalithlauncher.utils.file.NativeSha256|hash
com.movtery.petlib.PetLibNative|nativeCreate,nativeDestroy,nativeRender,nativeGlRender,nativeHitTest
org.libsdl.app.SDLActivity|nativeSetupJNI,onNativeSurfaceCreated,nativeRunMain
org.libsdl.app.HIDDeviceManager|HIDDeviceRegisterCallback,HIDDeviceConnected
net.burningtnt.terracotta.TerracottaAndroidAPI|start0,getState0,setWaiting0,setScanning0,setGuesting0,verifyRoomCode0,getMetadata0,prepareExportLogs0,finishExportLogs0,panic0,onVpnServiceStateChanged
net.burningtnt.terracotta.TerracottaAndroidAPI$Metadata|
net.burningtnt.terracotta.TerracottaAndroidAPI$VpnServiceCallback|onStartVpnService
net.burningtnt.terracotta.TerracottaAndroidAPI$VpnServiceRequest|startVpnService,reject
com.movtery.zalithlauncher.filemanager.events.FileManagerEventService|
com.movtery.zalithlauncher.ZLApplication|
LIST
)

failures=0
checked=0
members_checked=0
blocks_without_members=0

fail() {
    echo "check-r8-mapping: $*" >&2
    failures=$((failures + 1))
}

while IFS='|' read -r class members; do
    [ -n "$class" ] || continue
    checked=$((checked + 1))

    line=$(grep -F -- "$class -> " "$mapping" | head -n 1 || true)
    if [ -z "$line" ]; then
        fail "$class is not in the mapping at all (removed, or renamed into something unrecognisable)"
        continue
    fi

    mapped=${line##*-> }
    mapped=${mapped%:}   # the class line ends with ':'
    if [ "$mapped" != "$class" ]; then
        fail "$class was renamed to $mapped"
        continue
    fi

    # Member lines of this class: the mapping block runs until the next unindented line.
    block=$(awk -v head="$line" '
        $0 == head { inside = 1; next }
        inside && /^[^ \t]/ { inside = 0 }
        inside { print }
    ' "$mapping")

    if [ -z "$block" ]; then
        blocks_without_members=$((blocks_without_members + 1))
    fi

    [ -n "$members" ] || continue
    IFS=',' read -r -a wanted <<< "$members"
    for member in "${wanted[@]}"; do
        members_checked=$((members_checked + 1))
        if ! printf '%s\n' "$block" | grep -Eq -- "-> ${member}$"; then
            fail "$class.$member is gone or renamed"
        fi
    done
done <<< "$EXPECTED"

# If R8 ever stops printing unchanged members, every member check above passes
# vacuously and this script becomes decoration. Say so instead of passing.
if [ "$blocks_without_members" -gt 0 ]; then
    fail "$blocks_without_members kept class block(s) carried no member lines, so their member checks proved nothing; the mapping format this script parses has changed"
fi

if [ "$failures" -ne 0 ]; then
    echo "check-r8-mapping: $failures problem(s) across $checked classes ($members_checked member names checked) in $mapping" >&2
    echo "check-r8-mapping: each one is a name the launcher resolves by string that the release build no longer keeps." >&2
    exit 1
fi

echo "check-r8-mapping: $checked classes and $members_checked member names kept, in $mapping"
