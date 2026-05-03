package io.daerhard.devtools.cockpit.localfolder

import io.daerhard.devtools.cockpit.config.CockpitProperties
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.springframework.stereotype.Service
import java.nio.file.Files
import java.nio.file.Path

private val logger = KotlinLogging.logger {}

@Serializable
private data class LocalFolderStore(val folders: List<String> = emptyList())

@Service
class LocalFolderService(private val properties: CockpitProperties) {

    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private val foldersFile get() = Path.of(properties.stateDir, "local-folders.json")

    fun load(): List<String> {
        val file = foldersFile
        if (!Files.exists(file)) return emptyList()
        return try {
            json.decodeFromString<LocalFolderStore>(Files.readString(file)).folders
        } catch (e: Exception) {
            logger.warn { "Could not read local folders: ${e.message}" }
            emptyList()
        }
    }

    fun add(path: String): List<String> {
        val folders = load().toMutableList()
        if (!folders.contains(path)) folders.add(path)
        save(folders)
        return folders
    }

    fun remove(index: Int): List<String> {
        val folders = load().toMutableList()
        if (index in folders.indices) folders.removeAt(index)
        save(folders)
        return folders
    }

    private fun save(folders: List<String>) {
        try {
            Files.createDirectories(foldersFile.parent)
            Files.writeString(foldersFile, json.encodeToString(LocalFolderStore(folders)))
        } catch (e: Exception) {
            logger.error { "Could not write local folders: ${e.message}" }
        }
    }
}
