# Developer Cockpit

A local control panel for your daily engineering work:

- A **CLI-based chat session** with [Claude Code](https://docs.anthropic.com/en/docs/claude-code), spawned per browser tab.
- A **live PR overview** across the GitHub repositories you track, filterable by team members and AI bot authors, with a one-click "Request Copilot review" action.
- A **repository navigator** in the left sidebar — click a repo to filter the PR list, click the ↗ icon to open it on GitHub.

## Architecture

```
┌─────────────────────────┐
│ Browser UI (xterm.js)   │
│  ◀ left sidebar: repos  │
│  ▶ right sidebar: PRs   │
│  ▣ center: chat tabs    │
└──────────┬──────────────┘
           │ WebSocket /ws/terminal  +  REST /api/...
           ▼
┌─────────────────────────┐
│   Spring Boot backend   │
│                         │
│  • Session Manager      │ — chat session lifecycle
│  • Terminal/PTY         │ — spawns Claude Code CLI
│  • Claude config gen    │ — writes generic dev-support CLAUDE.md
│  • GitHub PR service    │ — gh CLI driver
│  • Repository service   │ — repo list + clone helper
└──────────┬──────────────┘
           │
      ┌────┴───────────────┐
      ▼                    ▼
┌──────────┐         ┌──────────┐
│ Claude   │         │ gh CLI   │
│ Code CLI │         │ + ~/repos│
└──────────┘         └──────────┘
```

## Prerequisites

- **JDK 21** (Temurin recommended: `sdk install java 21.0.x-tem`)
- **Claude Code CLI** — `npm install -g @anthropic-ai/claude-code`
- **GitHub CLI** — `brew install gh && gh auth login`
- **Git**

## Quick Start

```bash
cp .env.sample .env
# edit .env: set COCKPIT_GITHUB_REPOSITORIES (comma-separated owner/repo entries)
#           and optionally COCKPIT_GITHUB_TEAM_MEMBERS

source .env
./gradlew bootRun
```

The service starts on port **8090** and opens your browser automatically.

## Configuration

`application.yml` is driven by env vars. The two you'll typically set:

| Variable | Purpose |
|---|---|
| `COCKPIT_GITHUB_REPOSITORIES` | Comma-separated `owner/repo` entries. Drives the left-sidebar repo navigator and the right-sidebar PR list. |
| `COCKPIT_GITHUB_TEAM_MEMBERS` | Comma-separated GitHub usernames. PRs not authored by a team member (or referencing one in the body, for AI bot PRs) are filtered out. Leave empty to show all open PRs. |

Repos cloned by the service land under `~/repos/{repoName}`.
Session state lives under `~/.developer-cockpit/`.

## API

| Method | Path | Description |
|---|---|---|
| `POST` | `/api/sessions` | Create a chat session and spawn Claude Code |
| `GET` | `/api/sessions` | List active sessions |
| `GET` | `/api/sessions/{id}` | Session detail |
| `DELETE` | `/api/sessions/{id}` | Terminate session |
| `WS` | `/ws/terminal?sessionId={id}` | WebSocket terminal bridge |
| `GET` | `/api/repositories` | Configured repos + open-PR counts |
| `GET` | `/api/pull-requests` | All open PRs, team-filtered, across configured repos |
| `GET` | `/api/pull-requests/{owner}/{repo}` | PRs for a single repo |
| `POST` | `/api/pull-requests/{owner}/{repo}/{n}/request-review` | Request review (defaults to `copilot`) |
| `GET` | `/api/health` | gh CLI + Claude CLI availability |

## Build commands

| Task | Command |
|---|---|
| Build | `./gradlew build` |
| Run | `./gradlew bootRun` |
| Test | `./gradlew test` |
| JAR | `./gradlew bootJar` |

## Project layout

```
src/main/kotlin/io/daerhard/devtools/cockpit/
├── DeveloperCockpitApplication.kt
├── config/
│   ├── CockpitProperties.kt
│   ├── WebSocketConfig.kt
│   ├── CorsConfig.kt
│   └── BrowserLauncher.kt
├── session/
│   ├── ChatSession.kt
│   └── SessionManager.kt
├── terminal/
│   ├── ClaudeCodeProcess.kt
│   └── TerminalOutputReader.kt
├── claude/
│   └── ClaudeConfigGenerator.kt
├── github/
│   ├── RepositoryAccessService.kt
│   ├── RepositoryController.kt
│   ├── GitHubPullRequestService.kt
│   └── PullRequestController.kt
└── chat/
    ├── SessionController.kt
    ├── HealthController.kt
    └── TerminalWebSocketHandler.kt
```

## Notes

- This project was forked from an internal investigation tool with AWS, MySQL, and Jira integrations. Those subsystems were removed; the surviving pieces are the chat infrastructure, the PR dashboard, and the team filter.
- No safety guardrails are wired into the spawned Claude Code session — Edit/Write/Bash run with their default permissions. Add a `.claude/settings.json` deny-list or a PreToolUse hook in `ClaudeConfigGenerator` if you want stricter control.
