#!/usr/bin/env bash
# 把不进仓库的那些二进制按清单取回来，并逐个校验。
#
# 清单 binaries.sha256 每行是 "<sha256>  <path>"，路径相对仓库根目录。
# 下载成功不算数：只有 sha256 对得上才算拿到，任何一个对不上就整批失败，
# 因为一个悄悄换了内容的 .so 比一个下载失败的 .so 难查得多。
#
# 用法：
#   scripts/fetch-binaries.sh <base-url>         下载并校验
#   scripts/fetch-binaries.sh --check            只校验本地已有的文件
#
# 构建里用它，离线时先跑一次把文件放进缓存，之后就能一直用缓存。

set -euo pipefail

MANIFEST="${BINARIES_MANIFEST:-binaries.sha256}"
MODE="${1:-}"

if [ ! -f "$MANIFEST" ]; then
  echo "missing $MANIFEST - this tree cannot know which binaries it needs" >&2
  exit 1
fi

if [ -z "$MODE" ]; then
  echo "usage: $0 <base-url> | --check" >&2
  exit 2
fi

missing=0
mismatched=0
downloaded=0

# 只看不记账：下载前后各判一次，不能让探测把计数弄脏
file_matches() {
  local expected="$1"
  local path="$2"
  [ -f "$path" ] || return 1
  local actual
  actual=$(sha256sum "$path" | awk '{print $1}')
  [ "$actual" = "$expected" ]
}

if [ "$MODE" = "--check" ]; then
  while read -r expected path; do
    [ -z "${expected:-}" ] && continue
    if [ ! -f "$path" ]; then
      echo "MISSING  $path" >&2
      missing=$((missing + 1))
    elif ! file_matches "$expected" "$path"; then
      echo "MISMATCH $path" >&2
      mismatched=$((mismatched + 1))
    fi
  done < "$MANIFEST"

  if [ "$missing" -gt 0 ] || [ "$mismatched" -gt 0 ]; then
    echo "binaries check failed: $missing missing, $mismatched mismatched" >&2
    exit 1
  fi
  echo "binaries check passed"
  exit 0
fi

BASE="${MODE%/}"

while read -r expected path; do
  [ -z "${expected:-}" ] && continue

  if file_matches "$expected" "$path"; then
    echo "OK       $path"
    continue
  fi

  echo "fetching $path"
  mkdir -p "$(dirname "$path")"
  if ! curl -fsSL --retry 3 --retry-delay 5 -o "$path.part" "$BASE/$path"; then
    echo "DOWNLOAD FAILED $path" >&2
    rm -f "$path.part"
    mismatched=$((mismatched + 1))
    continue
  fi
  mv "$path.part" "$path"
  downloaded=$((downloaded + 1))

  if ! file_matches "$expected" "$path"; then
    echo "MISMATCH after download: $path" >&2
    echo "  expected $expected" >&2
    echo "  actual   $(sha256sum "$path" | awk '{print $1}')" >&2
    mismatched=$((mismatched + 1))
  fi
done < "$MANIFEST"

if [ "$missing" -gt 0 ] || [ "$mismatched" -gt 0 ]; then
  echo "binaries fetch failed: $missing missing, $mismatched failed - do not build on this tree" >&2
  exit 1
fi

echo "all binaries present and verified ($downloaded fetched)"
