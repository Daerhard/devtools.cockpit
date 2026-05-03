package io.daerhard.devtools.cockpit.config

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "cockpit")
data class CockpitProperties(
    val claude: ClaudeProperties = ClaudeProperties(),
    val github: GitHubProperties = GitHubProperties(),
    val localRepositories: List<String> = emptyList(),
    val stateDir: String = "\${user.home}/.developer-cockpit"
) {
    data class ClaudeProperties(
        val command: String = "claude",
        val workDir: String = "\${user.home}/.developer-cockpit/workspace"
    )

    data class GitHubProperties(
        val repositories: List<String> = emptyList(),
        val teamMembers: List<String> = emptyList(),
        val aiBotAuthors: List<String> = listOf("devin[bot]", "app/devin-ai", "copilot", "github-actions[bot]", "app/devtools-cockpit"),
        val app: GitHubAppProperties = GitHubAppProperties()
    )

    data class GitHubAppProperties(
        val id: String = "",
        val privateKeyPath: String = "",
        val installationId: String = ""
    )
}
