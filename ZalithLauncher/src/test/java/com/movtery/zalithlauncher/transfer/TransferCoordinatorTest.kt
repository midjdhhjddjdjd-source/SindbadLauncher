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

package com.movtery.zalithlauncher.transfer

import com.movtery.zalithlauncher.transfer.mrpack.MrPackInstaller
import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 界面背后的那一层：名字不许撞、格式按扩展名认、失败要给得出一句能翻译的话。
 */
class TransferCoordinatorTest {

    private fun versionsHome(): File {
        val dir = File.createTempFile("versions-home-", "")
        dir.delete()
        dir.mkdirs()
        dir.deleteOnExit()
        return dir
    }

    private fun zipOf(name: String, entries: Map<String, String>): File {
        val file = File.createTempFile(name.removeSuffix(".zip") + "-", ".zip")
        file.deleteOnExit()
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (path, content) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return file
    }

    @Test
    fun aFreeNameIsUsedAsIs() {
        val home = versionsHome()
        assertEquals("My World", TransferCoordinator.uniqueName("My World", home))
    }

    @Test
    fun aTakenNameGetsTheNextNumber() {
        val home = versionsHome()
        File(home, "1.21.4").mkdirs()
        File(home, "1.21.4 (2)").mkdirs()
        assertEquals("1.21.4 (3)", TransferCoordinator.uniqueName("1.21.4", home))
    }

    @Test
    fun aNameWithSeparatorsCannotEscapeTheVersionsFolder() {
        val home = versionsHome()
        val name = TransferCoordinator.uniqueName("../evil", home)
        assertEquals(".._evil", name)
        assertTrue(File(home, name).parentFile == home)
    }

    @Test
    fun aBlankNameStillProducesAnInstanceName() {
        val home = versionsHome()
        assertEquals("instance", TransferCoordinator.uniqueName("   ", home))
    }

    @Test
    fun aFolderZipIsRecognisedAndImported() {
        val home = versionsHome()
        val pack = zipOf("MyPack.zip", mapOf("mods/a.jar" to "a", "options.txt" to "b"))
        val result = TransferCoordinator.importFrom(pack, home, MrPackInstaller.Source { _, _ -> false })
        assertTrue(result is TransferCoordinator.Outcome.Imported)
        val imported = result as TransferCoordinator.Outcome.Imported
        assertTrue(File(home, imported.name + "/mods/a.jar").exists())
        assertEquals(2, imported.files)
        assertTrue(imported.markerMissing)
        assertEquals("b", File(home, imported.name + "/options.txt").readText())
    }

    @Test
    fun anMrPackIsRecognisedByItsExtension() {
        val home = versionsHome()
        val notAPack = File.createTempFile("broken-", ".mrpack")
        notAPack.deleteOnExit()
        notAPack.writeText("not a zip")
        val result = TransferCoordinator.importFrom(notAPack, home, MrPackInstaller.Source { _, _ -> false })
        assertTrue(result is TransferCoordinator.Outcome.Failed)
        assertEquals(
            "transfer_error_unreadable",
            (result as TransferCoordinator.Outcome.Failed).messageKey
        )
    }

    @Test
    fun everyRefusalHasItsOwnMessageKey() {
        assertEquals("transfer_error_unsafe_path", TransferCoordinator.keyFor(com.movtery.zalithlauncher.transfer.mrpack.MrPackRules.Problem.UNSAFE_PATH))
        assertEquals("transfer_error_unsupported_loader", TransferCoordinator.keyFor(com.movtery.zalithlauncher.transfer.mrpack.MrPackRules.Problem.UNSUPPORTED_LOADER))
        assertEquals("transfer_error_unreadable", TransferCoordinator.keyFor(null))
    }

    @Test
    fun exportingAFolderProducesAZipThatImportsBack() {
        val home = versionsHome()
        val instance = File(home, "Source")
        instance.mkdirs()
        File(instance, "mods").mkdirs()
        File(instance, "mods/x.jar").writeText("x")
        val out = File.createTempFile("export-", ".zip")
        out.deleteOnExit()

        val marker = com.movtery.zalithlauncher.transfer.instance.InstanceFolderTransfer.Marker(name = "Source", minecraftVersion = "1.21.4")
        val exported = TransferCoordinator.exportInstance(instance, out, TransferCoordinator.Format.FOLDER, marker)
        assertTrue(exported is TransferCoordinator.Outcome.Exported)

        val back = TransferCoordinator.importFrom(out, home, MrPackInstaller.Source { _, _ -> false })
        assertTrue(back is TransferCoordinator.Outcome.Imported)
        // 源实例还在，所以导入的那个拿到了 "(2)"
        assertEquals("Source (2)", (back as TransferCoordinator.Outcome.Imported).name)
    }
}
