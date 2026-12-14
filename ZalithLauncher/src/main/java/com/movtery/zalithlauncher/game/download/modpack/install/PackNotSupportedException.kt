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
package com.movtery.zalithlauncher.game.download.modpack.install

/**
 * 整合包不受支持，无法导入时，抛出这个异常
 * @param reason 不受支持的原因
 */
class PackNotSupportedException(
    val reason: UnsupportedPackReason
) : RuntimeException(
    reason.reasonText
)

/**
 * 导致启动器判断整合包不受支持的原因
 */
enum class UnsupportedPackReason(
    val reasonText: String
) {
    /**
     * 压缩包损坏或解压失败
     */
    CorruptedArchive("The archive is corrupted or failed to extract."),

    /**
     * 不支持的整合包格式
     */
    UnsupportedFormat("The modpack format is not supported."),

    /**
     * 清单里有指向实例目录之外的路径。
     * 这不是格式问题，是有人写了一个会往外写文件的包，所以整包拒绝。
     */
    UnsafePath("The modpack tries to write outside the instance folder."),

    /**
     * 清单点了一个我们装不上的加载器（或者一个根本不是加载器的依赖）。
     * 装下去的结果是一个缺了加载器的实例，启动就崩，还不如在这里说清楚。
     */
    UnsupportedLoader("The modpack needs a mod loader this launcher cannot install."),

    /**
     * 清单没说自己要哪个 Minecraft 版本。
     */
    MissingGameVersion("The modpack does not say which Minecraft version it needs."),

    /**
     * 清单的格式版本不是我们认识的那个。
     * 未来版本可能换了字段含义，按当前规则读下去只会装出一个奇怪的实例。
     */
    UnsupportedFormatVersion("This modpack uses a format version this launcher does not understand."),

    /**
     * 这不是 Minecraft 的整合包。
     */
    NotMinecraft("This modpack is not for Minecraft."),

    /**
     * 清单里一个 https 下载地址都没有。
     * 明文 http 拉一个要装进游戏的 jar，等于把内容交给路上任何人改。
     */
    NoDownloadUrl("The modpack lists no secure download address for its files.")
}