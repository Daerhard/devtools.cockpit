package io.daerhard.devtools.cockpit.chat

import io.github.oshai.kotlinlogging.KotlinLogging
import io.daerhard.devtools.cockpit.session.SessionManager
import io.daerhard.devtools.cockpit.session.SessionStatus
import io.daerhard.devtools.cockpit.terminal.ClaudeCodeProcess
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

private val logger = KotlinLogging.logger {}

@RestController
@RequestMapping("/api/sessions")
class SessionController(
    private val sessionManager: SessionManager,
    private val claudeCodeProcess: ClaudeCodeProcess
) {

    @PostMapping
    fun createSession(@RequestBody(required = false) body: Map<String, String?>?): ResponseEntity<Map<String, Any?>> {
        val name = body?.get("name")?.takeIf { it.isNotBlank() }
        val session = sessionManager.createSession(name)

        var claudeAvailable = false
        if (session.workDir != null) {
            try {
                claudeCodeProcess.spawn(session.id, session.workDir!!)
                claudeAvailable = true
                session.status = SessionStatus.READY
            } catch (e: Exception) {
                logger.error(e) { "Failed to spawn Claude Code CLI" }
                session.status = SessionStatus.ERROR
            }
            sessionManager.updateSession(session)
        }

        return ResponseEntity.ok(mapOf(
            "sessionId" to session.id,
            "name" to session.name,
            "status" to session.status.name,
            "claudeAvailable" to claudeAvailable,
            "message" to when {
                !claudeAvailable ->
                    "Claude Code CLI not found. Install it: npm install -g @anthropic-ai/claude-code"
                else ->
                    "Session ready. Connect via WebSocket at /ws/terminal?sessionId=${session.id}"
            }
        ))
    }

    @GetMapping("/history")
    fun getHistory(): ResponseEntity<Any> = ResponseEntity.ok(sessionManager.getHistory())

    @GetMapping("/{sessionId}")
    fun getSession(@PathVariable sessionId: String): ResponseEntity<Any> {
        val session = sessionManager.getSession(sessionId)
            ?: return ResponseEntity.notFound().build()

        return ResponseEntity.ok(mapOf(
            "sessionId" to session.id,
            "name" to session.name,
            "status" to session.status.name,
            "createdAt" to session.createdAt.toString()
        ))
    }

    @GetMapping
    fun listSessions(): ResponseEntity<Any> {
        val sessions = sessionManager.listSessions().map { session ->
            mapOf(
                "sessionId" to session.id,
                "name" to session.name,
                "status" to session.status.name,
                "createdAt" to session.createdAt.toString()
            )
        }
        return ResponseEntity.ok(sessions)
    }

    @PostMapping("/{sessionId}/resume")
    fun resumeSession(@PathVariable sessionId: String): ResponseEntity<Any> {
        val session = try {
            sessionManager.reactivateSession(sessionId)
        } catch (e: IllegalArgumentException) {
            return ResponseEntity.notFound().build()
        } catch (e: IllegalStateException) {
            return ResponseEntity.badRequest().body(mapOf("error" to e.message))
        }

        var claudeAvailable = false
        try {
            claudeCodeProcess.spawn(session.id, session.workDir!!, resume = true)
            claudeAvailable = true
            session.status = SessionStatus.READY
        } catch (e: Exception) {
            logger.error(e) { "Failed to spawn Claude Code CLI for resumed session $sessionId" }
            session.status = SessionStatus.ERROR
        }
        sessionManager.updateSession(session)

        return ResponseEntity.ok(mapOf(
            "sessionId" to session.id,
            "name" to session.name,
            "status" to session.status.name,
            "claudeAvailable" to claudeAvailable,
            "message" to when {
                !claudeAvailable -> "Claude Code CLI not found. Install it: npm install -g @anthropic-ai/claude-code"
                else -> "Session resumed. Connect via WebSocket at /ws/terminal?sessionId=${session.id}"
            }
        ))
    }

    @DeleteMapping("/{sessionId}")
    fun terminateSession(@PathVariable sessionId: String): ResponseEntity<Any> {
        claudeCodeProcess.terminate(sessionId)
        sessionManager.terminateSession(sessionId)
        return ResponseEntity.ok(mapOf("message" to "Session terminated"))
    }
}
