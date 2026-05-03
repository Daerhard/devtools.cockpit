package io.daerhard.devtools.cockpit.session

import io.github.oshai.kotlinlogging.KotlinLogging
import io.daerhard.devtools.cockpit.config.CockpitProperties
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.springframework.stereotype.Service
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

private val logger = KotlinLogging.logger {}

@Service
class SessionManager(
    private val properties: CockpitProperties,
    private val historyService: SessionHistoryService
) {
    private val sessions = ConcurrentHashMap<String, ChatSession>()

    fun createSession(name: String? = null): ChatSession {
        val session = ChatSession(name = name)
        val workDir = Path.of(properties.stateDir, "sessions", session.id)
        Files.createDirectories(workDir)
        session.workDir = workDir.toString()
        sessions[session.id] = session
        logger.info { "Created chat session ${session.id}" }
        persistState(session)
        historyService.record(session)
        return session
    }

    fun getSession(sessionId: String): ChatSession? = sessions[sessionId]

    fun updateSession(session: ChatSession) {
        sessions[session.id] = session
        persistState(session)
    }

    fun terminateSession(sessionId: String) {
        sessions[sessionId]?.let { session ->
            session.status = SessionStatus.TERMINATED
            sessions[sessionId] = session
            persistState(session)
            historyService.record(session, Instant.now())
            logger.info { "Terminated session $sessionId" }
        }
    }

    fun reactivateSession(sessionId: String): ChatSession {
        val entry = historyService.load().find { it.id == sessionId }
            ?: throw IllegalArgumentException("Session $sessionId not found in history")
        val workDir = Path.of(properties.stateDir, "sessions", sessionId)
        if (!Files.exists(workDir)) {
            throw IllegalStateException("Work directory not found for session $sessionId")
        }
        val session = ChatSession(
            id = sessionId,
            status = SessionStatus.INITIALIZING,
            workDir = workDir.toString(),
            name = entry.name
        )
        sessions[sessionId] = session
        persistState(session)
        historyService.record(session)
        logger.info { "Reactivated session $sessionId" }
        return session
    }

    fun listSessions(): List<ChatSession> = sessions.values.toList()

    fun getHistory(): List<SessionHistoryEntry> = historyService.load()

    private fun persistState(session: ChatSession) {
        val stateDir = Path.of(properties.stateDir, "sessions", session.id)
        Files.createDirectories(stateDir)
        val stateFile = stateDir.resolve("state.json")
        val json = Json { prettyPrint = true }
        Files.writeString(stateFile, json.encodeToString(sessionToMap(session)))
    }

    private fun sessionToMap(session: ChatSession): Map<String, String> = buildMap {
        put("id", session.id)
        put("status", session.status.name)
        put("createdAt", session.createdAt.toString())
        session.name?.let { put("name", it) }
    }
}
