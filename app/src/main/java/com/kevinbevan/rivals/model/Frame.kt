package com.kevinbevan.rivals.model

import java.time.Instant

/** A single rack. Mirrors `sessions/{sessionId}/frames/{frameId}`. */
data class Frame(
    val id: String,
    /** 1-based position within the session. */
    val number: Int,
    val winnerId: String,
    val breakerId: String? = null,
    val recordedBy: String,
    val recordedAt: Instant? = null,
    val events: Set<FrameEvent> = emptySet(),
)

/** Wins for [uid] in a tally map, treating a missing key as zero. */
fun Map<String, Int>.winsOf(uid: String): Int = this[uid] ?: 0
