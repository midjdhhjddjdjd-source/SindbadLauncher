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

package com.movtery.zalithlauncher.transfer.instance

import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertFalse
import junit.framework.TestCase.assertNotNull
import junit.framework.TestCase.assertNull
import junit.framework.TestCase.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 导出再导入一个实例目录：包根就是实例本身，已有实例不覆盖，危险路径拒收。
 */
class InstanceFolderTransferTest {

    private fun instance(vararg files: Pair<String, String>): File {
        val dir = File.createTempFile("instance-src-", "")
        dir.delete()
        dir.mkdirs()
        dir.deleteOnExit()
        files.forEach { (path, content) ->
            val file = File(dir, path)
            file.parentFile?.mkdirs()
            file.writeText(content)
            file.deleteOnExit()
        }
        return dir
    }

    private fun tempTarget(): File {
        val parent = File.createTempFile("instance-target-", "")
        parent.delete()
        parent.mkdirs()
        parent.deleteOnExit()
        return File(parent, "new-instance")
    }

    private fun zipOf(entries: Map<String, String>): File {
        val file = File.createTempFile("instance-pack-", ".zip")
        file.deleteOnExit()
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return file
    }

    @Test
    fun anExportedInstanceUnpacksAtTheRoot() {
        val src = instance(
            "mods/example.jar" to "mod-bytes",
            "config/settings.json" to "{}",
            "saves/world/level.dat" to "level"
        )
        val out = File.createTempFile("instance-out-", ".zip")
        out.deleteOnExit()
        val marker = InstanceFolderTransfer.Marker(
            name = "My 1.21.4",
            minecraftVersion = "1.21.4",
            loader = "fabric-loader",
            loaderVersion = "0.16.9"
        )

        val result = InstanceFolderTransfer.export(src, out, marker)
        assertTrue(result is InstanceFolderTransfer.ExportResult.Exported)
        assertEquals(3, (result as InstanceFolderTransfer.ExportResult.Exported).files)

        // 包里的路径就是实例里的路径，没有多套一层目录
        val names = java.util.zip.ZipFile(out).use { zip ->
            zip.entries().asSequence().map { it.name }.toList()
        }
        assertTrue(names.contains("mods/example.jar"))
        assertTrue(names.contains("config/settings.json"))
        assertTrue(names.contains("saves/world/level.dat"))
        assertTrue(names.contains(InstanceFolderTransfer.MARKER_ENTRY))

        val readMarker = InstanceFolderTransfer.readMarker(out)
        assertNotNull(readMarker)
        assertEquals("My 1.21.4", readMarker!!.name)
        assertEquals("fabric-loader", readMarker.loader)
    }

    @Test
    fun anExportImportsBackIntoANewInstance() {
        val src = instance("mods/example.jar" to "mod-bytes", "options.txt" to "lang:ar_eg")
        val out = File.createTempFile("instance-out-", ".zip")
        out.deleteOnExit()
        InstanceFolderTransfer.export(
            src, out,
            InstanceFolderTransfer.Marker(name = "P", minecraftVersion = "1.21.4")
        )

        val target = tempTarget()
        val result = InstanceFolderTransfer.import(out, target)
        assertTrue(result is InstanceFolderTransfer.ImportResult.Imported)
        val imported = result as InstanceFolderTransfer.ImportResult.Imported
        assertEquals(2, imported.files)
        assertFalse(imported.markerMissing)
        assertEquals("mod-bytes", File(target, "mods/example.jar").readText())
        assertEquals("lang:ar_eg", File(target, "options.txt").readText())
        // 临时目录不留
        assertFalse(File(target.parentFile, target.name + ".importing").exists())
    }

    @Test
    fun anExistingInstanceIsNeverOverwritten() {
        val target = tempTarget()
        target.mkdirs()
        File(target, "options.txt").writeText("mine")

        val pack = zipOf(mapOf("options.txt" to "theirs"))
        val result = InstanceFolderTransfer.import(pack, target)
        assertTrue(result is InstanceFolderTransfer.ImportResult.Refused)
        assertEquals(
            InstanceFolderTransfer.Reason.INSTANCE_EXISTS,
            (result as InstanceFolderTransfer.ImportResult.Refused).reason
        )
        assertEquals("mine", File(target, "options.txt").readText())
    }

    @Test
    fun aPathThatEscapesTheInstanceIsRefused() {
        val target = tempTarget()
        val pack = zipOf(
            mapOf(
                "mods/ok.jar" to "fine",
                "../../escaped.txt" to "bad"
            )
        )
        val result = InstanceFolderTransfer.import(pack, target)
        assertTrue(result is InstanceFolderTransfer.ImportResult.Refused)
        val refused = result as InstanceFolderTransfer.ImportResult.Refused
        assertEquals(InstanceFolderTransfer.Reason.UNSAFE_PATH, refused.reason)
        assertEquals("../../escaped.txt", refused.problem)
        assertFalse(target.exists())
        assertFalse(File(target.parentFile, "escaped.txt").exists())
    }

    @Test
    fun aPackWithoutOurMarkerStillImports() {
        val target = tempTarget()
        val pack = zipOf(mapOf("mods/other.jar" to "other"))
        val result = InstanceFolderTransfer.import(pack, target)
        assertTrue(result is InstanceFolderTransfer.ImportResult.Imported)
        assertTrue((result as InstanceFolderTransfer.ImportResult.Imported).markerMissing)
        assertEquals("other", File(target, "mods/other.jar").readText())
    }

    @Test
    fun aMissingSourceDirectoryIsRefused() {
        val out = File.createTempFile("instance-out-", ".zip")
        out.deleteOnExit()
        val result = InstanceFolderTransfer.export(
            File("/nonexistent/instance"),
            out,
            InstanceFolderTransfer.Marker()
        )
        assertTrue(result is InstanceFolderTransfer.ExportResult.Failed)
        assertEquals(
            InstanceFolderTransfer.Reason.SOURCE_MISSING,
            (result as InstanceFolderTransfer.ExportResult.Failed).reason
        )
    }

    @Test
    fun unsafePathRulesAreExplicit() {
        assertTrue(InstanceFolderTransfer.isSafePath("mods/example.jar"))
        assertFalse(InstanceFolderTransfer.isSafePath("/etc/passwd"))
        assertFalse(InstanceFolderTransfer.isSafePath("C:/windows/system32"))
        assertFalse(InstanceFolderTransfer.isSafePath("mods/../../escape"))
        assertFalse(InstanceFolderTransfer.isSafePath(""))
        assertNull(InstanceFolderTransfer.readMarker(File("/nonexistent.zip")))
    }
}
