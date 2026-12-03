package com.kevinbevan.rivals.data

import com.kevinbevan.rivals.domain.DocPath
import com.kevinbevan.rivals.domain.DocPath.FrameDoc
import com.kevinbevan.rivals.domain.DocPath.SessionDoc
import com.kevinbevan.rivals.domain.Docs
import com.kevinbevan.rivals.domain.PlanApplier
import com.kevinbevan.rivals.domain.Schema
import com.kevinbevan.rivals.domain.ScoreRules
import com.kevinbevan.rivals.domain.WritePlan
import com.kevinbevan.rivals.model.Frame
import com.kevinbevan.rivals.model.Session
import com.kevinbevan.rivals.model.capitalised
import java.io.File
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/**
 * Guest games, kept on the phone: the same documents a rivals' session has in Firestore,
 * held in memory and saved to [file] as JSON after every write. Nothing here needs an
 * account or the network. [file] `null` keeps everything in memory (for tests).
 */
class LocalSessionStore(
    private val file: File?,
    private val now: () -> Instant = Instant::now,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : SessionStore {

    private val _docs = MutableStateFlow(file?.let(::read).orEmpty())

    /** Every guest document. */
    val docs: StateFlow<Docs> = _docs.asStateFlow()

    private val saveLock = Mutex()

    private val _writeErrors = MutableSharedFlow<Exception>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val writeErrors: SharedFlow<Exception> = _writeErrors.asSharedFlow()

    /** Every guest game on the phone. */
    fun observeSessions(): Flow<List<Session>> = docs.map(::sessions).distinctUntilChanged()

    fun sessions(docs: Docs = this.docs.value): List<Session> =
        docs.mapNotNull { (path, d) -> (path as? SessionDoc)?.let { sessionFrom(it.sessionId, d) } }

    override fun observeSession(sessionId: String): Flow<Synced<Session?>> =
        docs.map { it[SessionDoc(sessionId)]?.let { d -> sessionFrom(sessionId, d) } }
            .distinctUntilChanged()
            .map { Synced(it, hasPendingWrites = false) }

    override fun observeFrames(sessionId: String): Flow<Synced<List<Frame>>> =
        docs.map { frames(it, sessionId) }.distinctUntilChanged().map { Synced(it, hasPendingWrites = false) }

    override fun observeNames(session: Session): Flow<Map<String, String>> =
        flowOf(session.names.mapValues { capitalised(it.value) })

    override suspend fun loadSession(sessionId: String): Session =
        docs.value[SessionDoc(sessionId)]?.let { sessionFrom(sessionId, it) }
            ?: error("Game $sessionId doesn't exist")

    override suspend fun loadFrames(session: Session): List<Frame> =
        frames(docs.value, session.id)

    override fun commit(plan: WritePlan) {
        _docs.update { PlanApplier.apply(it, plan, now()) }
        save()
    }

    private fun save() {
        val target = file ?: return
        scope.launch {
            // Always writes the latest state, so saves finishing out of order can't lose a write.
            saveLock.withLock {
                try {
                    val tmp = File(target.path + ".tmp")
                    tmp.writeText(encode(docs.value))
                    if (!tmp.renameTo(target)) throw IOException("Couldn't replace $target")
                } catch (e: IOException) {
                    _writeErrors.tryEmit(e)
                }
            }
        }
    }

    private fun frames(docs: Docs, sessionId: String): List<Frame> =
        docs.mapNotNull { (path, d) ->
            (path as? FrameDoc)?.takeIf { it.sessionId == sessionId }?.let { frameFrom(it.frameId, d) }
        }.sortedBy { it.number }

    private fun read(file: File): Docs = try {
        if (file.exists()) decode(file.readText()) else emptyMap()
    } catch (e: Exception) {
        // A corrupt file shouldn't stop the app opening; keep it aside rather than overwrite it.
        file.renameTo(File(file.path + ".corrupt-${System.currentTimeMillis()}"))
        emptyMap()
    }

    companion object {
        private const val INSTANT = "\$instant"

        fun encode(docs: Docs): String = JsonObject(
            docs.entries.associate { (path, fields) -> pathString(path) to toJson(fields) },
        ).toString()

        fun decode(text: String): Docs {
            @Suppress("UNCHECKED_CAST")
            val raw = Json.parseToJsonElement(text).jsonObject.entries.associate { (path, fields) ->
                path to (fromJson(fields) as Map<String, Any?>)
            }
            return fromLegacy(raw).mapKeys { (path, _) -> parsePath(path) }
        }

        private fun pathString(path: DocPath): String = when (path) {
            is SessionDoc -> "sessions/${path.sessionId}"
            is FrameDoc -> "sessions/${path.sessionId}/frames/${path.frameId}"
        }

        private fun parsePath(path: String): DocPath {
            val p = path.split('/')
            return when (p.size) {
                2 -> SessionDoc(p[1])
                4 -> FrameDoc(p[1], p[3])
                else -> error("Bad path $path")
            }
        }

        /**
         * Games saved before sessions lost their matches kept racks under
         * `sessions/{s}/matches/{m}/frames/{f}`. Each such session becomes one score: its racks
         * move up under the session, numbered on across its matches, the tally is their total,
         * the game is the last one named, and an ended game goes to whoever won more racks.
         */
        internal fun fromLegacy(raw: Map<String, Map<String, Any?>>): Map<String, Map<String, Any?>> {
            val segments = raw.keys.associateWith { it.split('/') }
            if (segments.values.none { it.size == 4 && it[2] == "matches" || it.size == 6 }) return raw
            fun number(d: Map<String, Any?>?) = (d?.get(Schema.NUMBER) as? Number)?.toLong() ?: 0L
            val out = LinkedHashMap<String, Map<String, Any?>>()
            raw.filterKeys { segments.getValue(it).size == 4 && segments.getValue(it)[2] == "frames" }.forEach(out::put)
            raw.filterKeys { segments.getValue(it).size == 2 }.forEach { (path, session) ->
                val id = segments.getValue(path)[1]
                val matches = raw.filterKeys { segments.getValue(it).let { p -> p.size == 4 && p[1] == id && p[2] == "matches" } }
                    .entries.sortedBy { number(it.value) }
                val frames = matches.flatMap { (matchPath, _) ->
                    raw.filterKeys { it.startsWith("$matchPath/frames/") }.entries.sortedBy { number(it.value) }
                }
                if (matches.isEmpty() && session.containsKey(Schema.FRAME_WINS)) {
                    out[path] = session
                    return@forEach
                }
                val tally = (session[Schema.PLAYER_IDS] as? List<*>).orEmpty().filterIsInstance<String>()
                    .associateWith { uid -> frames.count { it.value[Schema.WINNER_ID] == uid }.toLong() }
                frames.forEachIndexed { i, (framePath, d) ->
                    out["sessions/$id/frames/${framePath.substringAfterLast('/')}"] = d + (Schema.NUMBER to (i + 1).toLong())
                }
                val game = matches.lastOrNull { it.value[Schema.GAME_TYPE] != null }?.value?.get(Schema.GAME_TYPE)
                val ended = session[Schema.STATUS] == "ended"
                val winner = if (ended) ScoreRules.leader(tally.mapValues { it.value.toInt() }) else null
                out[path] = buildMap {
                    putAll(session - "matchWins")
                    put(Schema.FRAME_WINS, tally)
                    if (game != null) put(Schema.GAME_TYPE, game)
                    if (winner != null) put(Schema.WINNER_ID, winner)
                }
            }
            return out
        }

        private fun toJson(value: Any?): JsonElement = when (value) {
            null -> JsonNull
            is String -> JsonPrimitive(value)
            is Boolean -> JsonPrimitive(value)
            is Number -> JsonPrimitive(value.toLong())
            is Instant -> JsonObject(mapOf(INSTANT to JsonPrimitive(value.toEpochMilli())))
            is List<*> -> JsonArray(value.map(::toJson))
            is Map<*, *> -> JsonObject(value.entries.associate { (k, v) -> k as String to toJson(v) })
            else -> error("Can't store ${value::class.simpleName}")
        }

        private fun fromJson(json: JsonElement): Any? = when (json) {
            JsonNull -> null
            is JsonPrimitive -> if (json.isString) json.content else json.booleanOrNull ?: json.longOrNull
            is JsonArray -> json.map(::fromJson)
            is JsonObject -> json[INSTANT]?.takeIf { json.size == 1 }?.let { Instant.ofEpochMilli((it as JsonPrimitive).longOrNull!!) }
                ?: json.mapValues { fromJson(it.value) }
        }
    }
}
