package com.kevinbevan.rivals.model

import java.time.Instant

/** One session: a single run of racks between two players. Mirrors `sessions/{sessionId}`. */
data class Session(
    val id: String,
    val playerIds: List<String>,
    val status: Status,
    val startedAt: Instant?,
    val endedAt: Instant? = null,
    val venue: String? = null,
    val createdBy: String,
    /** Denormalised count of racks won, keyed by uid. */
    val frameWins: Map<String, Int> = emptyMap(),
    /** The game being played, or `null` when the session just tracks a score. */
    val gameType: GameType? = null,
    /** Set when the session ends with someone ahead; `null` while it's running, or if it ended tied. */
    val winnerId: String? = null,
    /** The rivalry this session counts toward; `null` for a guest game kept on the phone. */
    val rivalryId: String? = null,
    /** Typed-in names, keyed by player id. Only guest games have them; rivals use their profiles. */
    val names: Map<String, String> = emptyMap(),
    /** The one phone that records racks: its player's uid. Absent in Firestore until someone takes over. */
    val scorerId: String = createdBy,
) {
    val framesPlayed: Int get() = frameWins.values.sum()
}

/** A session with all its racks, in order. */
data class SessionWithFrames(val session: Session, val frames: List<Frame>)
