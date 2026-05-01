package io.daerhard.devtools.cockpit.chat

import io.github.oshai.kotlinlogging.KotlinLogging
import io.daerhard.devtools.cockpit.terminal.ClaudeCodeProcess
import io.daerhard.devtools.cockpit.terminal.TerminalOutputReader
import org.springframework.stereotype.Component
import org.springframework.web.socket.BinaryMessage
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.TextMessage
import org.springframework.web.socket.WebSocketSession
import org.springframework.web.socket.handler.TextWebSocketHandler
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

private val logger = KotlinLogging.logger {}

@Component
class TerminalWebSocketHandler(
    private val claudeCodeProcess: ClaudeCodeProcess
) : TextWebSocketHandler() {

    private val sessionOutputReaders = ConcurrentHashMap<String, TerminalOutputReader>()
    private val sessionScheduledTasks = ConcurrentHashMap<String, ScheduledFuture<*>>()
    private val scheduler = Executors.newScheduledThreadPool(4)
    private val outputThreadPool = Executors.newCachedThreadPool()

    override fun afterConnectionEstablished(session: WebSocketSession) {
        val sessionId = extractSessionId(session)
        logger.info { "WebSocket connection established for session $sessionId" }

        val claudeSession = claudeCodeProcess.getSession(sessionId)
        if (claudeSession != null) {
            val reader = TerminalOutputReader(claudeSession.inputStream, sessionId)
            sessionOutputReaders[sessionId] = reader
            outputThreadPool.submit(reader)

            val future = scheduler.scheduleAtFixedRate({
                try {
                    val output = reader.drainBuffer()
                    if (output.isNotEmpty() && session.isOpen) {
                        session.sendMessage(BinaryMessage(ByteBuffer.wrap(output)))
                    }
                } catch (e: Exception) {
                    logger.error(e) { "Error sending output to WebSocket for session $sessionId" }
                }
            }, 100, 50, TimeUnit.MILLISECONDS)
            sessionScheduledTasks[sessionId] = future
        }
    }

    override fun handleTextMessage(session: WebSocketSession, message: TextMessage) {
        val sessionId = extractSessionId(session)
        val payload = message.payload

        if (payload.startsWith("{") && payload.contains("\"type\":\"resize\"")) {
            handleResize(sessionId, payload)
            return
        }

        logger.debug { "Received input for session $sessionId: ${payload.take(100)}" }

        try {
            claudeCodeProcess.sendInput(sessionId, payload)
        } catch (e: IllegalStateException) {
            logger.warn { "Cannot send input for session $sessionId: ${e.message}" }
            session.sendMessage(TextMessage("\r\n[31m● ${e.message}[0m\r\n"))
        } catch (e: Exception) {
            logger.error(e) { "Error sending input to Claude for session $sessionId" }
            session.sendMessage(TextMessage("\r\n[31m● Connection lost: ${e.message}[0m\r\n"))
        }
    }

    override fun afterConnectionClosed(session: WebSocketSession, status: CloseStatus) {
        val sessionId = extractSessionId(session)
        logger.info { "WebSocket connection closed for session $sessionId: $status" }

        sessionScheduledTasks.remove(sessionId)?.cancel(false)
        sessionOutputReaders.remove(sessionId)?.stop()
    }

    private fun handleResize(sessionId: String, payload: String) {
        try {
            val cols = payload.substringAfter("\"cols\":").substringBefore(",").substringBefore("}").trim().toInt()
            val rows = payload.substringAfter("\"rows\":").substringBefore("}").trim().toInt()
            claudeCodeProcess.resize(sessionId, cols, rows)
        } catch (e: Exception) {
            logger.warn { "Failed to parse resize message for session $sessionId: $payload" }
        }
    }

    private fun extractSessionId(session: WebSocketSession): String {
        return session.uri?.query
            ?.split("&")
            ?.firstOrNull { it.startsWith("sessionId=") }
            ?.substringAfter("sessionId=")
            ?: session.id
    }
}
