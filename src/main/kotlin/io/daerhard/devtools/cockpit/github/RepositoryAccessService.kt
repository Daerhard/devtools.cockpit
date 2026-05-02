package io.daerhard.devtools.cockpit.github

import io.github.oshai.kotlinlogging.KotlinLogging
import io.daerhard.devtools.cockpit.config.CockpitProperties
import org.springframework.stereotype.Service
import java.nio.file.Files
import java.nio.file.Path

private val logger = KotlinLogging.logger {}

data class RepositoryInfo(
    val fullName: String,
    val shortName: String,
    val owner: String,
    val htmlUrl: String,
    val localPath: String?,
    val cloned: Boolean
)

@Service
class RepositoryAccessService(
    private val properties: CockpitProperties
) {

    private val reposDir: Path = Path.of(System.getProperty("user.home"), "repos")

    fun listRepositories(): List<RepositoryInfo> {
        val githubRepos = properties.github.repositories.map { repoFullName ->
            val (owner, repoName) = splitRepo(repoFullName)
            val localPath = reposDir.resolve(repoName)
            val cloned = Files.isDirectory(localPath.resolve(".git"))

            RepositoryInfo(
                fullName = repoFullName,
                shortName = repoName,
                owner = owner,
                htmlUrl = "https://github.com/$repoFullName",
                localPath = if (cloned) localPath.toString() else null,
                cloned = cloned
            )
        }

        val localRepos = properties.localRepositories.map { path ->
            buildLocalRepositoryInfo(Path.of(path))
        }

        return githubRepos + localRepos
    }

    private fun buildLocalRepositoryInfo(path: Path): RepositoryInfo {
        val folderName = path.fileName.toString()
        val remoteUrl = runCatching {
            ProcessBuilder("git", "-C", path.toString(), "remote", "get-url", "origin")
                .redirectErrorStream(true)
                .start()
                .inputStream.bufferedReader().readText().trim()
        }.getOrNull()

        val githubFullName = remoteUrl?.let { parseGitHubFullName(it) }

        return RepositoryInfo(
            fullName = githubFullName ?: folderName,
            shortName = folderName,
            owner = githubFullName?.substringBefore("/") ?: "",
            htmlUrl = if (githubFullName != null) "https://github.com/$githubFullName" else remoteUrl ?: "",
            localPath = path.toString(),
            cloned = true
        )
    }

    private fun parseGitHubFullName(remoteUrl: String): String? {
        if (!remoteUrl.contains("github.com")) return null
        val cleaned = remoteUrl.removeSuffix(".git")
        return if (remoteUrl.startsWith("http")) {
            cleaned.substringAfter("github.com/").takeIf { it.contains("/") }
        } else {
            cleaned.substringAfter("github.com:").takeIf { it.contains("/") }
        }
    }

    fun cloneRepository(repoFullName: String): RepositoryInfo {
        val (owner, repoName) = splitRepo(repoFullName)
        val localPath = reposDir.resolve(repoName)

        if (Files.isDirectory(localPath.resolve(".git"))) {
            logger.info { "Repository $repoFullName already cloned at $localPath" }
            return RepositoryInfo(
                fullName = repoFullName,
                shortName = repoName,
                owner = owner,
                htmlUrl = "https://github.com/$repoFullName",
                localPath = localPath.toString(),
                cloned = true
            )
        }

        logger.info { "Cloning $repoFullName to $localPath" }
        Files.createDirectories(reposDir)

        val process = ProcessBuilder(
            "git", "clone", "https://github.com/$repoFullName.git",
            localPath.toString()
        ).redirectErrorStream(true).start()

        val output = process.inputStream.bufferedReader().readText()
        val exitCode = process.waitFor()

        return if (exitCode == 0) {
            logger.info { "Cloned $repoFullName successfully" }
            RepositoryInfo(
                fullName = repoFullName,
                shortName = repoName,
                owner = owner,
                htmlUrl = "https://github.com/$repoFullName",
                localPath = localPath.toString(),
                cloned = true
            )
        } else {
            logger.error { "Failed to clone $repoFullName: $output" }
            RepositoryInfo(
                fullName = repoFullName,
                shortName = repoName,
                owner = owner,
                htmlUrl = "https://github.com/$repoFullName",
                localPath = null,
                cloned = false
            )
        }
    }

    private fun splitRepo(repoFullName: String): Pair<String, String> {
        val parts = repoFullName.split("/", limit = 2)
        return if (parts.size == 2) parts[0] to parts[1] else "" to repoFullName
    }
}
