package io.daerhard.devtools.cockpit.chat

import io.daerhard.devtools.cockpit.github.GitHubPullRequestService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/health")
class HealthController(
    private val gitHubPullRequestService: GitHubPullRequestService
) {

    @GetMapping
    fun health(): Map<String, Any> {
        val ghAvailable = gitHubPullRequestService.isAvailable()
        val claudeAvailable = isClaudeCliAvailable()

        return mapOf(
            "status" to if (ghAvailable && claudeAvailable) "healthy" else "degraded",
            "github" to mapOf(
                "ghCliAvailable" to ghAvailable,
                "message" to if (ghAvailable) "GitHub App authenticated"
                            else "GitHub App not configured (set COCKPIT_GITHUB_APP_* env vars)"
            ),
            "claude" to mapOf(
                "available" to claudeAvailable,
                "message" to if (claudeAvailable) "claude CLI found"
                            else "Install: npm install -g @anthropic-ai/claude-code"
            )
        )
    }

    private fun isClaudeCliAvailable(): Boolean {
        return try {
            val process = ProcessBuilder("claude", "--version")
                .redirectErrorStream(true).start()
            process.waitFor() == 0
        } catch (_: Exception) {
            false
        }
    }
}
