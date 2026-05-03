package io.daerhard.devtools.cockpit.session

import kotlinx.serialization.Serializable

@Serializable
data class SessionHistoryEntry(
    val id: String,
    val name: String? = null,
    val createdAt: String,
    val terminatedAt: String? = null,
    val status: String
)
