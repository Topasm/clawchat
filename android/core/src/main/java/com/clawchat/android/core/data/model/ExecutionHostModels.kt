package com.clawchat.android.core.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A machine that can run work: the server's own, or a desktop app that checks in. */
@Serializable
data class ExecutionHost(
    val id: String,
    val label: String,
    val kind: String = "local",
    @SerialName("is_enabled") val isEnabled: Boolean = true,
    @SerialName("last_seen_at") val lastSeenAt: String? = null,
    /** Null from a server that does not say yet. */
    @SerialName("is_online") val isOnline: Boolean? = null,
)
