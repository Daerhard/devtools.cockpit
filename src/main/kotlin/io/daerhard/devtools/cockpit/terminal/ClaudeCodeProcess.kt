package io.daerhard.devtools.cockpit.terminal

import com.pty4j.PtyProcess
import com.pty4j.PtyProcessBuilder
import com.pty4j.WinSize
import io.github.oshai.kotlinlogging.KotlinLogging
import io.daerhard.devtools.cockpit.claude.ClaudeConfigGenerator
import io.daerhard.devtools.cockpit.config.CockpitProperties
import io.daerhard.devtools.cockpit.github.GitHubAppTokenService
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
    private val configGenerator: ClaudeConfigGenerator,
    private val tokenService: GitHubAppTokenService
) {
    private val activeSessions = ConcurrentHashMap<String, ClaudeSession>()

    fun spawn(sessionId: String, workDir: String, resume: Boolean = false): ClaudeSession {
        configGenerator.generateConfig(workDir)

        val env = HashMap<String, String>(System.getenv())
        env["TERM"] = "xterm-256color"

        // Strip any pre-existing GitHub credentials from the inherited shell environment
        // so the agent cannot use personal tokens — only the cockpit's app token is allowed.
        env.remove("GH_TOKEN")
        env.remove("GITHUB_TOKEN")
        env.remove("GITHUB_ENTERPRISE_TOKEN")

        val githubToken = tokenService.getInstallationToken()
        if (githubToken != null) {
            env["GH_TOKEN"] = githubToken
            logger.info { "GitHub App token injected into session $sessionId" }
        } else {
            logger.warn { "No GitHub App token available — GitHub CLI access restricted for session $sessionId" }
        }

        val command = mutableListOf(properties.claude.command)
        if (resume) command += "--continue"
        properties.localRepositories.forEach { path ->
            command += listOf("--add-dir", path)
        }

        logger.info { "Spawning Claude Code CLI in $workDir for session $sessionId" }

        val process = PtyProcessBuilder()
            .setCommand(command.toTypedArray())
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
