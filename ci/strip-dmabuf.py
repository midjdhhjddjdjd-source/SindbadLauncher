#!/usr/bin/env python3
"""把二进制里的 VK_EXT_external_memory_dma_buf 扩展名改掉一个字符。

gfxstream 在 headless 下遇到这个扩展会 abort，另一个项目在生产里就是这么做
"no-dma_buf 副本" 的：长度不变，只改最后一个字符，扩展名不再匹配，其余字节不动。
"""
import sys

path = sys.argv[1]
old = b"VK_EXT_external_memory_dma_buf"
new = b"VK_EXT_external_memory_dma_buX"

data = open(path, "rb").read()
count = data.count(old)
print(f"dma_buf extension name occurrences: {count}")
if count == 0:
    print("nothing to patch; leaving the library untouched")
    sys.exit(0)
open(path, "wb").write(data.replace(old, new))
print("patched")
