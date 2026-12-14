package com.movtery.zalithlauncher.game.version.mod.reader

import com.movtery.zalithlauncher.game.addons.modloader.ModLoader
import com.movtery.zalithlauncher.game.version.mod.LocalMod
import com.movtery.zalithlauncher.game.version.mod.ModMetadataReader
import com.movtery.zalithlauncher.utils.file.UnpackZipException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.zip.ZipFile
import org.apache.commons.io.FileUtils
import java.io.File
import java.util.zip.ZipFile as JDKZipFile

object OptiFineModReader : ModMetadataReader {
    override val markerEntries: List<String> = listOf("optifine/Installer.class")

    override suspend fun fromLocal(modFile: File, readIcon: Boolean): LocalMod = withContext(Dispatchers.IO) {
        try {
            JDKZipFile(modFile).use { zip ->
                if (zip.checkOptiFine()) {
                    LocalMod(
                        modFile = modFile,
                        fileSize = FileUtils.sizeOf(modFile),
                        id = "optifine",
                        loader = ModLoader.OPTIFINE,
                        name = "OptiFine",
                        description = null,
                        version = zip.tryGetOptiFineVersion(),
                        authors = listOf("sp614x"),
                        icon = null,
                        checkRemote = false,
                    )
                } else throw UnpackZipException("File $modFile is not a OptiFine mod.")
            }
        } catch (e: Exception) {
            if (e !is UnpackZipException) return@withContext readWithApacheZip(modFile, readIcon)
            else throw e
        }
    }

    @Suppress("UNUSED_PARAMETER")
    private fun readWithApacheZip(modFile: File, readIcon: Boolean): LocalMod {
        val zip = ZipFile.Builder()
            .setFile(modFile)
            .get()

        if (zip.checkOptiFine()) {
            return LocalMod(
                modFile = modFile,
                fileSize = FileUtils.sizeOf(modFile),
                id = "optifine",
                loader = ModLoader.OPTIFINE,
                name = "OptiFine",
                description = null,
                version = zip.tryGetOptiFineVersion(),
                authors = listOf("sp614x"),
                icon = null,
                checkRemote = false,
            )
        } else throw UnpackZipException("File $modFile is not a OptiFine mod.")
    }
}