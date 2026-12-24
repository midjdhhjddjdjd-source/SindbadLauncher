#!/usr/bin/env bash
# Vulkan 镜像探测：只回答一个问题，这一版镜像报告的 Vulkan 版本是多少。
# Minecraft 26.4 的 Vulkan 后端无条件按 1.2 建实例，低于 1.2 直接被拒。
set -uo pipefail

OUT="${1:-vulkan-probe.txt}"
{
  echo "=== vulkan image probe"
  adb shell getprop | grep -i vulkan || echo "(no vulkan system property)"
  adb shell pm list features | grep -i vulkan || echo "(no vulkan feature reported)"
  adb shell 'ls -l /vendor/lib64/hw/vulkan.* 2>/dev/null' || echo "(no vulkan hal)"
  adb shell 'cat /vendor/etc/vulkan/icd.d/*.json 2>/dev/null' || true
} > "$OUT" 2>&1


# Android 自带的 Vulkan 转储：有它就能一次拿到扩展和特性，不用自己写客户端
echo "=== cmd gpu vkjson"
adb shell cmd gpu vkjson > vkjson.txt 2>&1 || echo "(cmd gpu vkjson not available)"
wc -c vkjson.txt
for ext in VK_KHR_synchronization2 VK_EXT_vertex_attribute_divisor VK_KHR_swapchain; do
  if grep -q "$ext" vkjson.txt 2>/dev/null; then echo "RESULT extension $ext present"; else echo "RESULT extension $ext absent-or-unknown"; fi
done
for feat in multiDrawIndirect drawIndirectFirstInstance samplerAnisotropy shaderDrawParameters timelineSemaphore hostQueryReset synchronization2 vertexAttributeInstanceRateDivisor; do
  if grep -q "$feat" vkjson.txt 2>/dev/null; then echo "RESULT feature $feat present"; else echo "RESULT feature $feat absent-or-unknown"; fi
done

cat "$OUT"

# 把版本号解成人能读的形式，省得每次都要手算
RAW=$(grep -o 'android.hardware.vulkan.version=[0-9]*' "$OUT" | head -1 | cut -d= -f2)
if [ -n "${RAW:-}" ]; then
  MAJOR=$(( RAW >> 22 ))
  MINOR=$(( (RAW >> 12) & 0x3FF ))
  PATCH=$(( RAW & 0xFFF ))
  echo "RESULT vulkan_version=$MAJOR.$MINOR.$PATCH raw=$RAW"
else
  echo "RESULT no android.hardware.vulkan.version reported"
fi
