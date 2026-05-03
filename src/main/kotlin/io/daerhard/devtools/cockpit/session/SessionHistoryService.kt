package io.daerhard.devtools.cockpit.session

import io.github.oshai.kotlinlogging.KotlinLogging
import io.daerhard.devtools.cockpit.config.CockpitProperties
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.springframework.stereotype.Service
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

private val logger = KotlinLogging.logger {}

@Service
class SessionHistoryService(private val properties: CockpitProperties) {

    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private val historyFile get() = Path.of(properties.stateDir, "history.json")

    fun load(): List<SessionHistoryEntry> {
        val file = historyFile
        if (!Files.exists(file)) return emptyList()
        return try {
            json.decodeFromString<List<SessionHistoryEntry>>(Files.readString(file))
        } catch (e: Exception) {
            logger.warn { "Could not read session history: ${e.message}" }
            emptyList()
        }
    }

    fun record(session: ChatSession, terminatedAt: Instant? = null) {
        val history = load().toMutableList()
        val entry = SessionHistoryEntry(
            id = session.id,
            name = session.name,
            createdAt = session.createdAt.toString(),
            terminatedAt = terminatedAt?.toString(),
            status = session.status.name
        )
        val idx = history.indexOfFirst { it.id == session.id }
        if (idx >= 0) history[idx] = entry else history.add(0, entry)
        try {
            Files.createDirectories(historyFile.parent)
            Files.writeString(historyFile, json.encodeToString(history))
        } catch (e: Exception) {
            logger.error { "Could not write session history: ${e.message}" }
        }
    }
}
