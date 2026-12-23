#!/usr/bin/env bash
# 从一个完整仓库里生成"瘦"源码树：只有源码和构建脚本，不含 vendored 二进制。
#
# 为什么要瘦：完整仓库 919 MB，其中约 550 MB 是 JRE 运行时、预编译 .so、.aar 和
# LWJGL jar。一个从公开项目 fork 过来、又整批推上去的大仓库，正好是托管方的
# 反滥用规则盯上的形状。源码本身只有 26 MB。
#
# 二进制不进仓库，但仍然要能构建：它们的 sha256 记在 binaries.sha256 里，
# 由 scripts/fetch-binaries.sh 按清单下载并逐个校验。
#
# 用法：
#   scripts/make-lean-tree.sh /path/to/empty-dir [git-ref]
#
# 生成的目录里会包含 binaries.sha256 和两个脚本，所以它自己就能重新长出二进制。

set -euo pipefail

DEST="${1:-}"
REF="${2:-HEAD}"

if [ -z "$DEST" ]; then
  echo "usage: $0 <destination-dir> [git-ref]" >&2
  exit 2
fi

if [ -e "$DEST" ] && [ -n "$(ls -A "$DEST" 2>/dev/null || true)" ]; then
  echo "refusing to write into a non-empty directory: $DEST" >&2
  exit 1
fi

mkdir -p "$DEST"

# 要排除的路径不手写：直接从 binaries.sha256 读。
# 手写列表和清单一定会走偏——今天第一次跑就漏了 29 个文件，
# 树里既有二进制、清单里又写着"缺"，两边都不对。
if [ ! -f binaries.sha256 ]; then
  echo "missing binaries.sha256 - it defines what is not source" >&2
  exit 1
fi

EXCLUDES=()
while read -r _sha path; do
  [ -z "${path:-}" ] && continue
  EXCLUDES+=(":(exclude)${path}")
done < binaries.sha256

if [ "${#EXCLUDES[@]}" -eq 0 ]; then
  echo "binaries.sha256 is empty - refusing to guess what to exclude" >&2
  exit 1
fi

echo "writing the lean tree of $REF into $DEST"
git archive --format=tar "$REF" -- . "${EXCLUDES[@]}" | tar -x -C "$DEST"

# 二进制清单和取回脚本要跟着树走，否则拿到树的人不知道缺了什么
if [ -f binaries.sha256 ]; then
  cp binaries.sha256 "$DEST/binaries.sha256"
fi
mkdir -p "$DEST/scripts"
cp scripts/fetch-binaries.sh "$DEST/scripts/fetch-binaries.sh"
chmod +x "$DEST/scripts/fetch-binaries.sh"

SIZE=$(du -sh "$DEST" | cut -f1)
FILES=$(find "$DEST" -type f | wc -l)
echo "lean tree ready: $DEST ($SIZE, $FILES files)"
echo "run scripts/fetch-binaries.sh <base-url> there before building"
