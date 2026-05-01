package io.daerhard.devtools.cockpit.github

import io.github.oshai.kotlinlogging.KotlinLogging
import io.daerhard.devtools.cockpit.config.CockpitProperties
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.springframework.stereotype.Service

private val logger = KotlinLogging.logger {}

private val json = Json { ignoreUnknownKeys = true }

data class ReviewRequestResult(
    val success: Boolean,
    val message: String
)

data class PullRequestInfo(
    val number: Int,
    val title: String,
    val url: String,
    val author: String,
    val authorAvatarUrl: String,
    val repository: String,
    val draft: Boolean,
    val createdAt: String,
    val updatedAt: String,
    val reviewDecision: String,
    val statusCheckRollup: String,
    val labels: List<String>,
    val reviewers: List<String>,
    val displayStatus: String
)

@Service
class GitHubPullRequestService(
    private val properties: CockpitProperties
) {

    fun fetchOpenPullRequests(): List<PullRequestInfo> {
        if (!isGhCliAvailable()) {
            logger.warn { "GitHub CLI (gh) not available — cannot fetch PRs" }
            return emptyList()
        }

        val allPrs = properties.github.repositories.flatMap { repo ->
            fetchPullRequestsForRepo(repo)
        }

        val filtered = filterByTeam(allPrs)

        return filtered.sortedByDescending { it.updatedAt }
    }

    fun fetchPullRequestsForRepo(repoFullName: String): List<PullRequestInfo> {
        try {
            val process = ProcessBuilder(
                "gh", "pr", "list",
                "--repo", repoFullName,
                "--state", "open",
                "--json", "number,title,url,author,isDraft,createdAt,updatedAt,reviewDecision,statusCheckRollup,labels,reviewRequests,body",
                "--limit", "30"
            ).redirectErrorStream(false).start()

            val output = process.inputStream.bufferedReader().readText()
            val errorOutput = process.errorStream.bufferedReader().readText()
            val exitCode = process.waitFor()

            if (exitCode != 0) {
                logger.error { "gh pr list failed for $repoFullName: $errorOutput" }
                return emptyList()
            }

            if (output.isBlank() || output.trim() == "[]") {
                return emptyList()
            }

            return parsePullRequests(output, repoFullName)
        } catch (e: Exception) {
            logger.error(e) { "Failed to fetch PRs for $repoFullName" }
            return emptyList()
        }
    }

    private fun filterByTeam(prs: List<PullRequestInfo>): List<PullRequestInfo> {
        val teamMembers = properties.github.teamMembers
        if (teamMembers.isEmpty()) {
            return prs
        }

        val teamLower = teamMembers.map { it.lowercase() }
        val botAuthors = properties.github.aiBotAuthors.map { it.lowercase() }

        return prs.filter { pr ->
            val authorLower = pr.author.lowercase()
            when {
                teamLower.contains(authorLower) -> true
                botAuthors.any { bot -> authorLower.contains(bot) } -> {
                    prBodyReferencesTeamMember(pr, teamLower)
                }
                else -> false
            }
        }
    }

    private fun prBodyReferencesTeamMember(pr: PullRequestInfo, teamLower: List<String>): Boolean {
        val bodyLower = prBodyCache[PrKey(pr.repository, pr.number)]?.lowercase() ?: return false
        return teamLower.any { member -> bodyLower.contains(member) }
    }

    private data class PrKey(val repo: String, val number: Int)
    private val prBodyCache = mutableMapOf<PrKey, String>()

    private fun parsePullRequests(jsonString: String, repoFullName: String): List<PullRequestInfo> {
        val array = json.parseToJsonElement(jsonString).jsonArray

        return array.mapNotNull { element ->
            try {
                val obj = element.jsonObject

                val authorLogin = obj["author"]?.jsonObject?.get("login")?.jsonPrimitive?.content ?: "unknown"
                val isDraft = obj["isDraft"]?.jsonPrimitive?.boolean ?: false
                val reviewDecision = obj["reviewDecision"]?.jsonPrimitive?.content ?: ""
                val number = obj["number"]!!.jsonPrimitive.int
                val body = obj["body"]?.jsonPrimitive?.content ?: ""

                prBodyCache[PrKey(repoFullName, number)] = body

                PullRequestInfo(
                    number = number,
                    title = obj["title"]!!.jsonPrimitive.content,
                    url = obj["url"]!!.jsonPrimitive.content,
                    author = authorLogin,
                    authorAvatarUrl = buildAvatarUrl(authorLogin),
                    repository = repoFullName,
                    draft = isDraft,
                    createdAt = obj["createdAt"]?.jsonPrimitive?.content ?: "",
                    updatedAt = obj["updatedAt"]?.jsonPrimitive?.content ?: "",
                    reviewDecision = reviewDecision,
                    statusCheckRollup = extractStatusCheckRollup(obj["statusCheckRollup"]?.jsonArray),
                    labels = extractLabels(obj["labels"]?.jsonArray),
                    reviewers = extractReviewers(obj["reviewRequests"]?.jsonArray),
                    displayStatus = computeDisplayStatus(isDraft, reviewDecision)
                )
            } catch (e: Exception) {
                logger.error(e) { "Failed to parse PR from $repoFullName" }
                null
            }
        }
    }

    private fun computeDisplayStatus(isDraft: Boolean, reviewDecision: String): String {
        return when {
            isDraft -> "DRAFT"
            reviewDecision.equals("APPROVED", ignoreCase = true) -> "APPROVED"
            reviewDecision.equals("CHANGES_REQUESTED", ignoreCase = true) -> "CHANGES_REQUESTED"
            reviewDecision.equals("REVIEW_REQUIRED", ignoreCase = true) -> "REVIEW_REQUIRED"
            else -> "OPEN"
        }
    }

    private fun extractStatusCheckRollup(rollup: JsonArray?): String {
        if (rollup == null || rollup.isEmpty()) return "UNKNOWN"

        val states = rollup.map { check ->
            val obj = check.jsonObject
            obj["conclusion"]?.jsonPrimitive?.content
                ?: obj["status"]?.jsonPrimitive?.content
                ?: "UNKNOWN"
        }
        return when {
            states.any { it.equals("FAILURE", ignoreCase = true) } -> "FAILURE"
            states.any { it.equals("IN_PROGRESS", ignoreCase = true) || it.equals("PENDING", ignoreCase = true) } -> "PENDING"
            states.all { it.equals("SUCCESS", ignoreCase = true) } -> "SUCCESS"
            else -> "UNKNOWN"
        }
    }

    private fun extractLabels(labels: JsonArray?): List<String> {
        if (labels == null) return emptyList()
        return labels.mapNotNull { it.jsonObject["name"]?.jsonPrimitive?.content }
    }

    private fun extractReviewers(requests: JsonArray?): List<String> {
        if (requests == null) return emptyList()
        return requests.mapNotNull {
            val obj = it.jsonObject
            obj["login"]?.jsonPrimitive?.content ?: obj["name"]?.jsonPrimitive?.content
        }
    }

    private fun buildAvatarUrl(login: String): String {
        if (login == "unknown") return ""
        return "https://github.com/$login.png?size=32"
    }

    fun requestReview(repoFullName: String, prNumber: Int, reviewer: String): ReviewRequestResult {
        if (!isGhCliAvailable()) {
            return ReviewRequestResult(false, "GitHub CLI not available")
        }

        return try {
            val process = ProcessBuilder(
                "gh", "pr", "edit", prNumber.toString(),
                "--repo", repoFullName,
                "--add-reviewer", reviewer
            ).redirectErrorStream(true).start()

            val output = process.inputStream.bufferedReader().readText()
            val exitCode = process.waitFor()

            if (exitCode == 0) {
                logger.info { "Requested review from $reviewer on $repoFullName#$prNumber" }
                ReviewRequestResult(true, "Review requested from $reviewer")
            } else {
                logger.error { "Failed to request review on $repoFullName#$prNumber: $output" }
                ReviewRequestResult(false, output.trim().ifEmpty { "Failed to request review" })
            }
        } catch (e: Exception) {
            logger.error(e) { "Error requesting review on $repoFullName#$prNumber" }
            ReviewRequestResult(false, "Error: ${e.message}")
        }
    }

    fun isGhCliAvailable(): Boolean {
        return try {
            val process = ProcessBuilder("gh", "auth", "status")
                .redirectErrorStream(true).start()
            val exitCode = process.waitFor()
            exitCode == 0
        } catch (e: Exception) {
            false
        }
    }
}
