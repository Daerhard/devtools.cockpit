package io.daerhard.devtools.cockpit.session

import java.time.Instant
import java.util.UUID

data class ChatSession(
    val id: String = UUID.randomUUID().toString(),
    val createdAt: Instant = Instant.now(),
    var status: SessionStatus = SessionStatus.INITIALIZING,
    var claudeProcessId: Long? = null,
    var workDir: String? = null,
    var name: String? = null
)

enum class SessionStatus {
    INITIALIZING,
    READY,
    TERMINATED,
    ERROR
}
