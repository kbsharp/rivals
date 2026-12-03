package com.kevinbevan.rivals.data

import com.kevinbevan.rivals.domain.WritePlan
import com.kevinbevan.rivals.model.Frame
import com.kevinbevan.rivals.model.Session
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow

/** A value read from a store, and whether it includes local writes the server hasn't confirmed. */
data class Synced<T>(val value: T, val hasPendingWrites: Boolean)

/**
 * Where sessions live: Firestore for rivals ([FirestoreSessionStore]), or the phone for guest
 * games ([LocalSessionStore]). [SessionRepository] plays a session the same way against either.
 */
interface SessionStore {
    /** The session, or `null` once it's known not to exist. */
    fun observeSession(sessionId: String): Flow<Synced<Session?>>

    /** The session's racks, in order. */
    fun observeFrames(sessionId: String): Flow<Synced<List<Frame>>>

    /** Names to show for [session]'s players, keyed by player id. */
    fun observeNames(session: Session): Flow<Map<String, String>>

    /** How many racks behind wakes roach mode, from the roach's profile. */
    fun observeRoachTrigger(): Flow<Int> = kotlinx.coroutines.flow.flowOf(com.kevinbevan.rivals.domain.RoachMode.TRIGGER)

    /** The session as it stands, for planning an action. */
    suspend fun loadSession(sessionId: String): Session

    /** All of [session]'s racks. */
    suspend fun loadFrames(session: Session): List<Frame>

    /** Applies [plan] as one atomic write, without waiting for a server. Failures go to [writeErrors]. */
    fun commit(plan: WritePlan)

    val writeErrors: SharedFlow<Exception>
}
