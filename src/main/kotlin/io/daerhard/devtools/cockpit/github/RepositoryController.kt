package io.daerhard.devtools.cockpit.github

import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/repositories")
class RepositoryController(
    private val repositoryAccessService: RepositoryAccessService,
    private val gitHubPullRequestService: GitHubPullRequestService
) {

    @GetMapping
    fun listRepositories(): ResponseEntity<Map<String, Any>> {
        val repos = repositoryAccessService.listRepositories()
        val ghAvailable = gitHubPullRequestService.isAvailable()

        // Pull-request count per repo, derived from the same data the PR list uses.
        // Falls back to 0 when gh is unavailable so the UI still renders the list.
        val openPrCounts: Map<String, Int> = if (ghAvailable) {
            gitHubPullRequestService.fetchOpenPullRequests()
                .groupingBy { it.repository }
                .eachCount()
        } else {
            emptyMap()
        }

        val payload = repos.map { repo ->
            mapOf(
                "fullName" to repo.fullName,
                "shortName" to repo.shortName,
                "owner" to repo.owner,
                "htmlUrl" to repo.htmlUrl,
                "cloned" to repo.cloned,
                "local" to repo.local,
                "openPrCount" to (openPrCounts[repo.fullName] ?: 0)
            )
        }

        return ResponseEntity.ok(mapOf(
            "repositories" to payload,
            "totalCount" to repos.size,
            "ghCliAvailable" to ghAvailable
        ))
    }
}
