package io.daerhard.devtools.cockpit.github

import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/pull-requests")
class PullRequestController(
    private val gitHubPullRequestService: GitHubPullRequestService
) {

    @GetMapping
    fun listOpenPullRequests(): ResponseEntity<Map<String, Any>> {
        val ghAvailable = gitHubPullRequestService.isGhCliAvailable()
        val pullRequests = if (ghAvailable) {
            gitHubPullRequestService.fetchOpenPullRequests()
        } else {
            emptyList()
        }

        return ResponseEntity.ok(mapOf(
            "ghCliAvailable" to ghAvailable,
            "pullRequests" to pullRequests.map { pr ->
                mapOf(
                    "number" to pr.number,
                    "title" to pr.title,
                    "url" to pr.url,
                    "author" to pr.author,
                    "authorAvatarUrl" to pr.authorAvatarUrl,
                    "repository" to pr.repository,
                    "repoShortName" to pr.repository.substringAfter("/"),
                    "draft" to pr.draft,
                    "createdAt" to pr.createdAt,
                    "updatedAt" to pr.updatedAt,
                    "reviewDecision" to pr.reviewDecision,
                    "statusCheckRollup" to pr.statusCheckRollup,
                    "labels" to pr.labels,
                    "reviewers" to pr.reviewers,
                    "displayStatus" to pr.displayStatus
                )
            },
            "totalCount" to pullRequests.size
        ))
    }

    @GetMapping("/{owner}/{repo}")
    fun listPullRequestsForRepo(
        @PathVariable owner: String,
        @PathVariable repo: String
    ): ResponseEntity<Any> {
        val repoFullName = "$owner/$repo"
        val pullRequests = gitHubPullRequestService.fetchPullRequestsForRepo(repoFullName)

        return ResponseEntity.ok(mapOf(
            "repository" to repoFullName,
            "pullRequests" to pullRequests,
            "totalCount" to pullRequests.size
        ))
    }

    @PostMapping("/{owner}/{repo}/{prNumber}/request-review")
    fun requestReview(
        @PathVariable owner: String,
        @PathVariable repo: String,
        @PathVariable prNumber: Int,
        @RequestParam(defaultValue = "copilot") reviewer: String
    ): ResponseEntity<Map<String, Any>> {
        val repoFullName = "$owner/$repo"
        val result = gitHubPullRequestService.requestReview(repoFullName, prNumber, reviewer)

        return ResponseEntity.ok(mapOf(
            "success" to result.success,
            "message" to result.message
        ))
    }
}
