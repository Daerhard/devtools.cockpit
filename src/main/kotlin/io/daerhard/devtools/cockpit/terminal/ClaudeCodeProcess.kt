package io.daerhard.devtools.cockpit.terminal

import com.pty4j.PtyProcess
import com.pty4j.PtyProcessBuilder
import com.pty4j.WinSize
import io.github.oshai.kotlinlogging.KotlinLogging
import io.daerhard.devtools.cockpit.claude.ClaudeConfigGenerator
import io.daerhard.devtools.cockpit.config.CockpitProperties
import org.springframework.stereotype.Service
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

private val logger = KotlinLogging.logger {}

data class ClaudeSession(
    val sessionId: String,
    val process: Process,
    val inputStream: InputStream,
    val outputStream: OutputStream
)

@Service
class ClaudeCodeProcess(
    private val properties: CockpitProperties,
    private val configGenerator: ClaudeConfigGenerator
) {
    private val activeSessions = ConcurrentHashMap<String, ClaudeSession>()

    fun spawn(sessionId: String, workDir: String): ClaudeSession {
        configGenerator.generateConfig(workDir)

        val env = HashMap<String, String>(System.getenv())
        env["TERM"] = "xterm-256color"

        logger.info { "Spawning Claude Code CLI in $workDir for session $sessionId" }

        val process = PtyProcessBuilder()
            .setCommand(arrayOf(properties.claude.command))
            .setEnvironment(env)
            .setDirectory(workDir)
            .setInitialColumns(220)
            .setInitialRows(50)
            .start()

        val session = ClaudeSession(
            sessionId = sessionId,
            process = process,
            inputStream = process.inputStream,
            outputStream = process.outputStream
        )

        activeSessions[sessionId] = session
        logger.info { "Claude Code process started (PID: ${process.pid()}) for session $sessionId" }
        return session
    }

    fun resize(sessionId: String, cols: Int, rows: Int) {
        val session = activeSessions[sessionId] ?: return
        try {
            (session.process as? PtyProcess)?.winSize = WinSize(cols, rows)
        } catch (e: Exception) {
            logger.warn { "Failed to resize PTY for session $sessionId: ${e.message}" }
        }
    }

    fun sendInput(sessionId: String, input: String) {
        val session = activeSessions[sessionId]
            ?: throw IllegalStateException("No active Claude session for $sessionId")

        if (!session.process.isAlive) {
            activeSessions.remove(sessionId)
            throw IllegalStateException(
                "Claude Code process has exited (exit code: ${session.process.exitValue()}). " +
                    "Start a new session to reconnect."
            )
        }

        session.outputStream.write(input.toByteArray())
        session.outputStream.flush()
    }

    fun isAlive(sessionId: String): Boolean =
        activeSessions[sessionId]?.process?.isAlive == true

    fun terminate(sessionId: String) {
        activeSessions[sessionId]?.let { session ->
            logger.info { "Terminating Claude Code process for session $sessionId" }
            session.process.destroyForcibly()
            activeSessions.remove(sessionId)
        }
    }

    fun getSession(sessionId: String): ClaudeSession? = activeSessions[sessionId]
}
