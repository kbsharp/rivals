package com.kevinbevan.rivals.domain

import com.kevinbevan.rivals.data.frameFrom
import com.kevinbevan.rivals.data.sessionFrom
import com.kevinbevan.rivals.domain.DocPath.FrameDoc
import com.kevinbevan.rivals.domain.DocPath.SessionDoc
import com.kevinbevan.rivals.model.Frame
import com.kevinbevan.rivals.model.Session

/**
 * In-memory stand-in for Firestore that applies [WritePlan]s the way a `WriteBatch` would,
 * so tests can play out a whole session and check the resulting documents.
 */
class FakeStore {
    var docs: Docs = emptyMap()
        private set

    fun apply(plan: WritePlan) {
        docs = PlanApplier.apply(docs, plan, TIMESTAMP)
    }

    // Readers that map docs back to models with the same mappers the repositories use.

    fun session(id: String): Session = sessionFrom(id, docs.getValue(SessionDoc(id)))

    fun frames(sessionId: String): List<Frame> =
        docs.filterKeys { it is FrameDoc && it.sessionId == sessionId }
            .map { (path, d) -> frameFrom((path as FrameDoc).frameId, d) }
            .sortedBy { it.number }

    fun lastFrame(sessionId: String): Frame? = frames(sessionId).lastOrNull()

    companion object {
        const val TIMESTAMP = "<server timestamp>"
    }
}
