package io.daerhard.devtools.cockpit.claude

import io.github.oshai.kotlinlogging.KotlinLogging
import io.daerhard.devtools.cockpit.config.CockpitProperties
import org.springframework.stereotype.Service
import java.nio.file.Files
import java.nio.file.Path

private val logger = KotlinLogging.logger {}

@Service
class ClaudeConfigGenerator(
    private val properties: CockpitProperties
) {

    fun generateConfig(workDir: String) {
        val workPath = Path.of(workDir)
        Files.createDirectories(workPath)

        ensureGlobalConfig()
        generateSessionClaudeMd(workPath)

        logger.info { "Generated Claude Code configuration in $workDir" }
    }

    fun ensureGlobalConfig() {
        val globalDir = Path.of(properties.stateDir)
        Files.createDirectories(globalDir)

        val globalClaudeMd = globalDir.resolve("CLAUDE.md")
        if (!Files.exists(globalClaudeMd)) {
            Files.writeString(globalClaudeMd, generateGlobalClaudeMd())
            logger.info { "Created global CLAUDE.md at $globalClaudeMd" }
        }
    }

    private fun generateGlobalClaudeMd(): String = """
            |# Developer Cockpit — Global Notes
            |
            |This file persists across all chat sessions.
            |Add learnings, recurring context, repository pointers, or workflow notes
            |here that should be available in every session.
            |
        """.trimMargin()

    private fun generateSessionClaudeMd(workDir: Path) {
        val globalClaudeMd = Path.of(properties.stateDir, "CLAUDE.md")
        val globalContent = if (Files.exists(globalClaudeMd)) Files.readString(globalClaudeMd) else ""

        val githubReposSection = if (properties.github.repositories.isEmpty()) {
            "(none configured)"
        } else {
            properties.github.repositories.joinToString("\n") { "- $it" }
        }

        val localReposSection = if (properties.localRepositories.isEmpty()) {
            "(none configured)"
        } else {
            properties.localRepositories.joinToString("\n") { "- $it" }
        }

        val sessionContent = """
            |# Developer Cockpit — Developer Support Assistant
            |
            |You are a **developer support assistant**. You help the developer with their daily
            |engineering work: reviewing pull requests, reading and understanding source code,
            |searching for issues across repositories, answering questions about commits and
            |branches, and explaining how parts of the codebase fit together.
            |
            |## How to behave
            |
            |- Act only when explicitly asked. Wait for instructions; do not guess intent.
            |- When the developer asks you to make changes to code, propose a diff or plan
            |  first and wait for approval before applying it.
            |- Be concise. Prefer short, focused answers and concrete code references over
            |  long prose summaries.
            |- When you reference code, include the file path and line range.
            |- If a request is ambiguous, ask one clarifying question rather than assuming.
            |
            |## GitHub access
            |
            |GitHub access is granted exclusively by the cockpit via a GitHub App installation
            |token, already injected as `GH_TOKEN` in your environment. You may use the `gh`
            |CLI normally with this token.
            |
            |**Do not attempt to authenticate with GitHub yourself.** Do not run `gh auth login`,
            |do not use personal access tokens, and do not ask the developer for credentials.
            |If `gh` reports insufficient permissions, report that back to the developer — the
            |cockpit controls what access is granted.
            |
            |### GitHub repositories
            |
            |$githubReposSection
            |
            |## Local repositories
            |
            |The following repositories are available on disk and can be read and worked on
            |directly:
            |
            |$localReposSection
            |
            |## Working environment
            |
            |- Your working directory for this session is the directory you were started in.
            |- You have access to standard developer tooling (git, gh, your shell).
            |- The cockpit UI shows open pull requests across the tracked repositories.
            |
            |---
            |
            |## Global notes (persisted across sessions)
            |
            |$globalContent
        """.trimMargin()

        Files.writeString(workDir.resolve("CLAUDE.md"), sessionContent)
    }
}
