package io.daerhard.devtools.cockpit.github

import io.daerhard.devtools.cockpit.config.CockpitProperties
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClient

private val logger = KotlinLogging.logger {}

private val PR_QUERY = """
    query GetPullRequests(${'$'}owner: String!, ${'$'}name: String!) {
      repository(owner: ${'$'}owner, name: ${'$'}name) {
        pullRequests(states: [OPEN], first: 30, orderBy: {field: UPDATED_AT, direction: DESC}) {
          nodes {
            number
            title
            url
            author { login avatarUrl }
            isDraft
            createdAt
            updatedAt
            reviewDecision
            commits(last: 1) {
              nodes { commit { statusCheckRollup { state } } }
            }
            labels(first: 10) { nodes { name } }
            reviewRequests(first: 10) {
              nodes {
                requestedReviewer {
                  ... on User { login }
                  ... on Team { name }
                }
              }
            }
            body
          }
        }
      }
    }
""".trimIndent()

data class ReviewRequestResult(val success: Boolean, val message: String)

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
    private val properties: CockpitProperties,
    private val tokenService: GitHubAppTokenService
) {

    private val restClient = RestClient.create("https://api.github.com")

    private data class PrKey(val repo: String, val number: Int)
    private val prBodyCache = mutableMapOf<PrKey, String>()

    fun isAvailable(): Boolean = tokenService.isConfigured() && tokenService.getInstallationToken() != null

    fun fetchOpenPullRequests(): List<PullRequestInfo> {
        val token = tokenService.getInstallationToken() ?: run {
            logger.warn { "GitHub App token not available — cannot fetch PRs" }
            return emptyList()
        }

        val allPrs = properties.github.repositories.flatMap { repo ->
            fetchPullRequestsForRepo(repo, token)
        }

        return filterByTeam(allPrs).sortedByDescending { it.updatedAt }
    }

    fun fetchPullRequestsForRepo(repoFullName: String): List<PullRequestInfo> {
        val token = tokenService.getInstallationToken() ?: return emptyList()
        return fetchPullRequestsForRepo(repoFullName, token)
    }

    private fun fetchPullRequestsForRepo(repoFullName: String, token: String): List<PullRequestInfo> {
        val parts = repoFullName.split("/", limit = 2)
        if (parts.size != 2) return emptyList()
        val (owner, name) = parts

        return try {
            val requestBody = buildJsonObject {
                put("query", PR_QUERY)
                putJsonObject("variables") {
                    put("owner", owner)
                    put("name", name)
                }
            }.toString()

            val response = restClient.post()
                .uri("/graphql")
                .header("Authorization", "token $token")
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .contentType(MediaType.APPLICATION_JSON)
                .body(requestBody)
                .retrieve()
                .body(String::class.java) ?: return emptyList()

            parsePullRequests(response, repoFullName)
        } catch (e: Exception) {
            logger.error(e) { "Failed to fetch PRs for $repoFullName" }
            emptyList()
        }
    }

    private fun parsePullRequests(responseJson: String, repoFullName: String): List<PullRequestInfo> {
        return try {
            val root = Json.parseToJsonElement(responseJson).jsonObject
            val nodes = root["data"]?.jsonObject
                ?.get("repository")?.jsonObject
                ?.get("pullRequests")?.jsonObject
                ?.get("nodes")?.jsonArray ?: return emptyList()

            nodes.mapNotNull { element ->
                try {
                    val obj = element.jsonObject
                    val number = obj["number"]!!.jsonPrimitive.content.toInt()
                    val isDraft = obj["isDraft"]?.jsonPrimitive?.content?.toBoolean() ?: false
                    val reviewDecision = obj["reviewDecision"]?.jsonPrimitive?.content ?: ""
                    val authorLogin = obj["author"]?.jsonObject?.get("login")?.jsonPrimitive?.content ?: "unknown"
                    val authorAvatar = obj["author"]?.jsonObject?.get("avatarUrl")?.jsonPrimitive?.content ?: ""
                    val body = obj["body"]?.jsonPrimitive?.content ?: ""

                    prBodyCache[PrKey(repoFullName, number)] = body

                    PullRequestInfo(
                        number = number,
                        title = obj["title"]!!.jsonPrimitive.content,
                        url = obj["url"]!!.jsonPrimitive.content,
                        author = authorLogin,
                        authorAvatarUrl = authorAvatar,
                        repository = repoFullName,
                        draft = isDraft,
                        createdAt = obj["createdAt"]?.jsonPrimitive?.content ?: "",
                        updatedAt = obj["updatedAt"]?.jsonPrimitive?.content ?: "",
                        reviewDecision = reviewDecision,
                        statusCheckRollup = extractStatusRollup(obj),
                        labels = obj["labels"]?.jsonObject?.get("nodes")?.jsonArray
                            ?.mapNotNull { it.jsonObject["name"]?.jsonPrimitive?.content }
                            ?: emptyList(),
                        reviewers = obj["reviewRequests"]?.jsonObject?.get("nodes")?.jsonArray
                            ?.mapNotNull { node ->
                                val reviewer = node.jsonObject["requestedReviewer"]?.jsonObject
                                reviewer?.get("login")?.jsonPrimitive?.content
                                    ?: reviewer?.get("name")?.jsonPrimitive?.content
                            }
                            ?: emptyList(),
                        displayStatus = computeDisplayStatus(isDraft, reviewDecision)
                    )
                } catch (e: Exception) {
                    logger.error(e) { "Failed to parse PR from $repoFullName" }
                    null
                }
            }
        } catch (e: Exception) {
            logger.error(e) { "Failed to parse PR response for $repoFullName" }
            emptyList()
        }
    }

    private fun extractStatusRollup(obj: JsonObject): String {
        val state = obj["commits"]?.jsonObject
            ?.get("nodes")?.jsonArray
            ?.firstOrNull()?.jsonObject
            ?.get("commit")?.jsonObject
            ?.get("statusCheckRollup")?.jsonObject
            ?.get("state")?.jsonPrimitive?.content
        return when (state?.uppercase()) {
            "SUCCESS" -> "SUCCESS"
            "FAILURE", "ERROR" -> "FAILURE"
            "PENDING", "EXPECTED" -> "PENDING"
            else -> "UNKNOWN"
        }
    }

    private fun computeDisplayStatus(isDraft: Boolean, reviewDecision: String): String = when {
        isDraft -> "DRAFT"
        reviewDecision.equals("APPROVED", ignoreCase = true) -> "APPROVED"
        reviewDecision.equals("CHANGES_REQUESTED", ignoreCase = true) -> "CHANGES_REQUESTED"
        reviewDecision.equals("REVIEW_REQUIRED", ignoreCase = true) -> "REVIEW_REQUIRED"
        else -> "OPEN"
    }

    private fun filterByTeam(prs: List<PullRequestInfo>): List<PullRequestInfo> {
        val teamMembers = properties.github.teamMembers
        if (teamMembers.isEmpty()) return prs

        val teamLower = teamMembers.map { it.lowercase() }
        val botAuthors = properties.github.aiBotAuthors.map { it.lowercase() }

        return prs.filter { pr ->
            val authorLower = pr.author.lowercase()
            when {
                teamLower.contains(authorLower) -> true
                botAuthors.any { bot -> authorLower.contains(bot) } ->
                    prBodyReferencesTeamMember(pr, teamLower)
                else -> false
            }
        }
    }

    private fun prBodyReferencesTeamMember(pr: PullRequestInfo, teamLower: List<String>): Boolean {
        val bodyLower = prBodyCache[PrKey(pr.repository, pr.number)]?.lowercase() ?: return false
        return teamLower.any { member -> bodyLower.contains(member) }
    }

    fun requestReview(repoFullName: String, prNumber: Int, reviewer: String): ReviewRequestResult {
        val token = tokenService.getInstallationToken()
            ?: return ReviewRequestResult(false, "GitHub App token not available")

        return try {
            val body = """{"reviewers":["$reviewer"]}"""
            restClient.post()
                .uri("/repos/$repoFullName/pulls/$prNumber/requested_reviewers")
                .header("Authorization", "token $token")
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .toBodilessEntity()

            logger.info { "Requested review from $reviewer on $repoFullName#$prNumber" }
            ReviewRequestResult(true, "Review requested from $reviewer")
        } catch (e: Exception) {
            logger.error(e) { "Failed to request review on $repoFullName#$prNumber" }
            ReviewRequestResult(false, e.message ?: "Failed to request review")
        }
    }
}