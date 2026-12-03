package com.kevinbevan.rivals.ui.session

import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.toRoute
import com.kevinbevan.rivals.data.SessionRepository
import com.kevinbevan.rivals.data.Synced
import com.kevinbevan.rivals.data.isPermissionDenied
import com.kevinbevan.rivals.domain.Highlight
import com.kevinbevan.rivals.domain.RoachMode
import com.kevinbevan.rivals.domain.ScoreRules
import com.kevinbevan.rivals.domain.highlightsOf
import com.kevinbevan.rivals.model.Frame
import com.kevinbevan.rivals.model.FrameEvent
import com.kevinbevan.rivals.model.GameType
import com.kevinbevan.rivals.model.Session
import com.kevinbevan.rivals.model.SessionWithFrames
import com.kevinbevan.rivals.model.Status
import com.kevinbevan.rivals.model.winsOf
import com.kevinbevan.rivals.ui.appContainer
import com.kevinbevan.rivals.ui.messageFor
import com.kevinbevan.rivals.ui.navigation.SessionRoute
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One player's side of the scoreboard: their racks this session. */
data class PlayerSide(val uid: String, val name: String, val frames: Int)

/**
 * The session's last rack, for the receipt on the status line: which rack, whose, and from
 * which phone. It's what Undo takes back and what a tag goes on.
 */
data class FrameReceipt(
    val number: Int,
    val winnerId: String,
    val winnerName: String,
    /** Recorded on the other phone. Never set in a guest game, which only has one. */
    val theirPhone: Boolean,
    val events: Set<FrameEvent>,
    /** Set when this rack and the one before it look like one rack recorded on both phones. */
    val double: DoubleFrame? = null,
)

/** Two racks recorded on different phones within [DoubleFrameSeconds] of each other. */
data class DoubleFrame(
    /** The earlier rack's number. */
    val first: Int,
    val secondsApart: Long,
)

/**
 * A line that takes the receipt's place on the status line for a few seconds: what an undo
 * took back, or something that went wrong. [key] tells one notice from the next.
 */
data class Notice(val key: Long, val text: String, val warning: Boolean = false, val roach: Boolean = false)

/** Roach mode is on: [roachId] trailed by [trigger] or more and hasn't tied it since. */
data class RoachBoard(val roachId: String, val roaches: Int, val trigger: Int = RoachMode.TRIGGER)

data class SessionUiState(
    val loading: Boolean = true,
    /** The session has ended (here or on the other phone), or doesn't exist. */
    val ended: Boolean = false,
    val me: PlayerSide? = null,
    val rival: PlayerSide? = null,
    /** The game being played; `null` when none is named. */
    val gameType: GameType? = null,
    /** When the session started, for the clock. */
    val startedAt: Instant? = null,
    /** The session's last rack; `null` when none has been played. */
    val lastFrame: FrameReceipt? = null,
    val canUndo: Boolean = false,
    /**
     * This phone records the racks. The other player's phone watches: the same board, live,
     * but its halves don't score and it has no Undo, tags or game setting until it takes over.
     */
    val scoring: Boolean = true,
    /** Who's scoring, when it isn't this phone. */
    val scorerName: String? = null,
    /** Some of what's on screen is saved on this phone but not yet on the server. */
    val pendingSync: Boolean = false,
    /** Shown on the status line in place of the receipt; cleared by [SessionViewModel.dismissNotice]. */
    val notice: Notice? = null,
    /** The session has ended, here or on the other phone: the final panel. */
    val fullTime: FullTime? = null,
    /** Roach mode, while it's on. */
    val roach: RoachBoard? = null,
    /**
     * Set when a rack, here or on the other phone, wakes roach mode: the board's flash and
     * pop-up play once per key. Never set by an undo or by opening the board mid-comeback.
     */
    val roachAlarm: Long? = null,
    /** Set when a rack ties it up and ends roach mode: the roaches' stampede plays once per key. */
    val roachScatter: Long? = null,
)

/** The session, told at the table once it's over, on both phones. */
data class FullTime(
    val venue: String?,
    val length: Duration?,
    /** Who took the session; `null` when it's tied. */
    val winnerId: String?,
    /** "Kevin wins the session 7 – 4". */
    val headline: String,
    /** "11 racks. 2 break & runs and a comeback." */
    val summary: String,
    /** All-time session wins, yours first, this one included; `null` for a quick game. */
    val allTime: Pair<Int, Int>?,
)

/** Two racks from different phones this close together are probably one rack, recorded twice. */
const val DoubleFrameSeconds = 10L

@OptIn(ExperimentalCoroutinesApi::class)
class SessionViewModel(
    private val sessionId: String,
    /** A quick game on the phone: nobody's signed in to it, so racks are recorded by its creator. */
    private val guest: Boolean,
    /** The signed-in player's uid, if any. */
    private val currentUid: () -> String?,
    private val sessionRepository: SessionRepository,
    /** Every session [me] is in, for the all-time score at the end. */
    private val observeSessionsOf: (me: String) -> Flow<List<Session>> = { flowOf(emptyList()) },
) : ViewModel() {

    private data class Local(
        val notice: Notice? = null,
        /** Notices up to this key have had their time on the status line. */
        val noticesSeen: Long = 0,
        /** This phone just ended the session, so leave even if the snapshot hasn't caught up. */
        val exited: Boolean = false,
    )

    private val local = MutableStateFlow(Local())

    // Shared: the board and the scorer announcements both listen to it.
    private val session = sessionRepository.observeSession(sessionId)
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    private val names = session
        .map { it.value }
        .distinctUntilChanged { a, b -> a?.playerIds == b?.playerIds && a?.names == b?.names }
        .flatMapLatest { s -> if (s == null) flowOf(emptyMap()) else sessionRepository.observeNames(s) }

    private var createdBy: String? = null

    /** Who roach mode belongs to in this session, once it's been read. */
    @Volatile private var roachId: String? = null

    /** Racks behind that wake roach mode, from the roach's profile. */
    @Volatile private var roachTrigger: Int = RoachMode.TRIGGER

    private val trigger = session
        .map { s -> s.value?.playerIds?.let(RoachMode::roachOf) != null && !guest }
        .distinctUntilChanged()
        .flatMapLatest { roach -> if (roach) sessionRepository.observeRoachTrigger() else flowOf(RoachMode.TRIGGER) }
        .onStart { emit(RoachMode.TRIGGER) }
        .distinctUntilChanged()

    /** Undos this phone has asked for that haven't shown up in a snapshot yet. */
    private val localUndos = AtomicInteger()

    /** Orders notices, so the newest one has the status line. */
    private val noticeKeys = AtomicLong()

    /**
     * The racks, watched for one going missing, which only an undo does, so both phones can
     * say what was taken back. The racks are remembered from one snapshot to the next, since
     * after the undo the last one is gone.
     */
    private val board = sessionRepository.observeFrames(sessionId)
        .map { snap -> snap.copy(value = snap.value.sortedBy { it.number }) }
        .runningFold(null as Board?) { before, now ->
            val gone = before?.frames?.value?.lastOrNull()
            val roach = roachNews(before, now.value) ?: before?.roach
            if (gone == null || now.value.size >= before.frames.value.size || now.value.any { it.id == gone.id }) {
                return@runningFold Board(now, before?.undone, roach)
            }
            val byMe = localUndos.getAndUpdate { (it - 1).coerceAtLeast(0) } > 0
            Board(now, Undone(noticeKeys.incrementAndGet(), byMe, gone, before.frames.value), roach)
        }
        .filterNotNull()

    /**
     * Roach mode waking up, or ending with the roach in the lead, when a new rack does it.
     * Undos and opening the board mid-session say nothing.
     */
    private fun roachNews(before: Board?, now: List<Frame>): RoachNews? {
        val earlier = before?.frames?.value ?: return null
        if (now.size <= earlier.size) return null
        val roachId = roachId ?: return null
        val was = RoachMode.stateOf(roachId, earlier.map { it.winnerId }, roachTrigger).active
        val is_ = RoachMode.stateOf(roachId, now.map { it.winnerId }, roachTrigger).active
        return when {
            !was && is_ -> RoachNews(noticeKeys.incrementAndGet(), roachId, awake = true)
            was && !is_ -> RoachNews(noticeKeys.incrementAndGet(), roachId, awake = false)
            else -> null
        }
    }

    /** Once the session is over: the all-time score. */
    private val allTime = session
        .map { it.value?.takeIf { s -> s.status == Status.ENDED } }
        .distinctUntilChanged { a, b -> a?.id == b?.id }
        .flatMapLatest { s -> if (s == null) flowOf(null) else allTimeOf(s) }

    private fun allTimeOf(session: Session): Flow<Map<String, Int>?> {
        val me = currentUid()
        if (guest || me == null || session.rivalryId == null) return flowOf(null)
        return observeSessionsOf(me)
            .map<List<Session>, Map<String, Int>?> { all -> ScoreRules.headToHead(all.filter { it.rivalryId == session.rivalryId }) }
            // The panel doesn't wait for it, and does without it if it can't be read.
            .onStart { emit(null) }
            .catch { emit(null) }
    }

    private val namesAndTrigger = combine(names, trigger) { n, t -> n to t }

    val uiState: StateFlow<SessionUiState> = combine(
        session,
        board,
        namesAndTrigger,
        local,
        allTime.onStart { emit(null) },
    ) { session, board, (names, trigger), local, allTime ->
        roachTrigger = trigger
        val s = session.value
        if (s == null || local.exited) return@combine SessionUiState(loading = false, ended = true)
        createdBy = s.createdBy
        if (!guest) roachId = RoachMode.roachOf(s.playerIds)
        val myId = currentUid().takeIf { !guest }?.takeIf { it in s.playerIds } ?: s.playerIds.firstOrNull().orEmpty()
        val rivalId = s.playerIds.firstOrNull { it != myId }.orEmpty()
        val frames = board.frames.value

        fun side(uid: String) = PlayerSide(uid = uid, name = names[uid] ?: "Player", frames = s.frameWins.winsOf(uid))
        val me = side(myId)
        val rivalSide = side(rivalId)
        val roach = if (guest) null else RoachMode.roachOf(s.playerIds)?.let { roachId ->
            RoachMode.stateOf(roachId, frames.map { it.winnerId }, trigger)
                .takeIf { it.active }
                ?.let { RoachBoard(roachId, it.roaches, trigger) }
        }
        if (s.status == Status.ENDED) {
            return@combine SessionUiState(
                loading = false,
                me = me,
                rival = rivalSide,
                gameType = s.gameType,
                fullTime = fullTime(s, frames, allTime, me, rivalSide, trigger),
            )
        }
        SessionUiState(
            loading = false,
            me = me,
            rival = rivalSide,
            gameType = s.gameType,
            startedAt = s.startedAt,
            lastFrame = frames.lastOrNull()?.let { frame ->
                FrameReceipt(
                    number = frame.number,
                    winnerId = frame.winnerId,
                    winnerName = if (frame.winnerId == myId) me.name else rivalSide.name,
                    theirPhone = !guest && frame.recordedBy != myId,
                    events = frame.events,
                    double = doubleFrame(frames.getOrNull(frames.size - 2), frame),
                )
            },
            canUndo = frames.isNotEmpty(),
            scoring = guest || s.scorerId == myId,
            scorerName = s.scorerId.takeIf { !guest && it != myId }?.let { if (it == rivalId) rivalSide.name else "Your rival" },
            pendingSync = session.hasPendingWrites || board.frames.hasPendingWrites,
            // The newest of the two, until it's been shown for long enough.
            notice = listOfNotNull(
                local.notice,
                board.undone?.let { undoNotice(it, me, rivalSide) },
                board.roach?.takeIf { !it.awake }?.let { roachNotice(it, me, rivalSide) },
            )
                .filter { it.key > local.noticesSeen }
                .maxByOrNull { it.key },
            roach = roach,
            roachAlarm = board.roach?.takeIf { it.awake }?.key,
            roachScatter = board.roach?.takeIf { !it.awake }?.key,
        )
    }
        .catch { emit(SessionUiState(loading = false, notice = Notice(0, messageFor(it), warning = true))) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SessionUiState())

    init {
        viewModelScope.launch {
            sessionRepository.writeErrors.collect {
                val scorer = uiState.value.scorerName
                warn(
                    when {
                        guest -> "Couldn't save the game on this phone: ${messageFor(it)}"
                        // Written here while the other phone took over: its racks stand, not these.
                        scorer != null && it.isPermissionDenied() -> "$scorer took over scoring, so that wasn't saved"
                        else -> "Couldn't save to the server: ${messageFor(it)}"
                    },
                )
            }
        }
        // Both phones say when scoring changes hands.
        if (!guest) viewModelScope.launch {
            session.mapNotNull { it.value?.takeIf { s -> s.status == Status.ACTIVE }?.scorerId }
                .distinctUntilChanged()
                .drop(1)
                .collect { uid -> say(if (uid == currentUid()) "You're scoring now" else "${nameOf(uid)} is scoring now") }
        }
    }

    fun recordFrame(winnerId: String) = act {
        if (!uiState.value.scoring) return@act say("${uiState.value.scorerName} is scoring")
        val recordedBy = (if (guest) createdBy else currentUid())
            ?: return@act warn("Sign in again to record racks")
        sessionRepository.recordFrame(sessionId, winnerId, recordedBy)
    }

    fun toggleEvent(event: FrameEvent) = act {
        if (!sessionRepository.toggleLastFrameEvent(sessionId, event)) say("No rack to tag yet")
    }

    fun undo() = act {
        // Counted first: the snapshot showing the rack gone can arrive before this returns.
        localUndos.incrementAndGet()
        if (!sessionRepository.undoLastFrame(sessionId)) {
            localUndos.updateAndGet { (it - 1).coerceAtLeast(0) }
            say("Nothing to undo")
        }
    }

    fun setGameType(gameType: GameType?) = act { sessionRepository.setGameType(sessionId, gameType) }

    /** Ends the session: the final panel follows on both phones, or, if nothing was played, Home. */
    fun endSession() = act {
        if (sessionRepository.endSession(sessionId, endedBy = currentUid().takeIf { !guest })) {
            local.update { it.copy(exited = true) }
        }
    }

    /** Makes this phone the one that records racks; the other phone goes to watching. */
    fun takeOverScoring() = act {
        val me = currentUid().takeIf { !guest } ?: return@act
        sessionRepository.takeOverScoring(sessionId, me)
    }

    /** [notice] has had its time on the status line. */
    fun dismissNotice(notice: Notice) =
        local.update { it.copy(noticesSeen = maxOf(it.noticesSeen, notice.key)) }

    private fun say(text: String, warning: Boolean = false) =
        local.update { it.copy(notice = Notice(noticeKeys.incrementAndGet(), text, warning)) }

    private fun warn(text: String) = say(text, warning = true)

    private fun nameOf(uid: String): String =
        uiState.value.let { listOfNotNull(it.me, it.rival) }.firstOrNull { it.uid == uid }?.name ?: "Player"

    private fun act(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                warn(messageFor(e))
            }
        }
    }

    private fun fullTime(
        session: Session,
        frames: List<Frame>,
        allTime: Map<String, Int>?,
        me: PlayerSide,
        rival: PlayerSide,
        roachTrigger: Int,
    ): FullTime {
        val winner = listOf(me, rival).firstOrNull { it.uid == session.winnerId }
        val loser = if (winner == me) rival else me
        return FullTime(
            venue = session.venue,
            length = session.startedAt?.let { start -> session.endedAt?.let { Duration.between(start, it) } },
            winnerId = winner?.uid,
            // The score never breaks across lines.
            headline = if (winner != null) "${winner.name} wins the session ${winner.frames} – ${loser.frames}"
                else "Session tied, ${me.frames} – ${rival.frames}",
            summary = sessionSummary(SessionWithFrames(session, frames), roachTrigger),
            allTime = allTime?.let { it.winsOf(me.uid) to it.winsOf(rival.uid) },
        )
    }

    /** The rack an undo took back, and every rack as it was just before. */
    private data class Undone(val key: Long, val byMe: Boolean, val frame: Frame, val before: List<Frame>)

    private data class Board(
        val frames: Synced<List<Frame>>,
        /** The latest undo seen while the board was open. */
        val undone: Undone? = null,
        /** The latest change of roach mode seen while the board was open. */
        val roach: RoachNews? = null,
    )

    /** Roach mode woke up ([awake]) or ended with [roachId] taking the lead. */
    private data class RoachNews(val key: Long, val roachId: String, val awake: Boolean)

    /** "ROACH COMEBACK · KEVIN TIES IT 7 – 7". Waking up has the hazard tape instead. */
    private fun roachNotice(news: RoachNews, me: PlayerSide, rival: PlayerSide): Notice {
        val roach = if (news.roachId == me.uid) me else rival
        val other = if (roach == me) rival else me
        return Notice(news.key, "Roach comeback · ${roach.name} ties it ${roach.frames} – ${other.frames}", roach = true)
    }

    /** "KEVIN UNDID RACK 6 · 4 – 2 → 3 – 2", scores from this phone's side. */
    private fun undoNotice(undone: Undone, me: PlayerSide, rival: PlayerSide): Notice {
        val before = undone.before.count { it.winnerId == me.uid } to undone.before.count { it.winnerId == rival.uid }
        val after = if (undone.frame.winnerId == me.uid) before.copy(first = before.first - 1)
            else before.copy(second = before.second - 1)
        val who = when {
            guest -> "Rack ${undone.frame.number} undone"
            undone.byMe -> "${me.name} undid rack ${undone.frame.number}"
            else -> "${rival.name} undid rack ${undone.frame.number}"
        }
        return Notice(
            undone.key,
            "$who · ${before.first} – ${before.second} → ${after.first} – ${after.second}",
        )
    }

    companion object {
        /** "11 racks. 2 break & runs, a golden break and a comeback." */
        internal fun sessionSummary(item: SessionWithFrames, roachTrigger: Int = RoachMode.TRIGGER): String {
            val frames = item.session.framesPlayed
            if (frames == 0) return ""
            val counts = "$frames ${if (frames == 1) "rack" else "racks"}."
            val tags = item.frames.flatMap { it.events }
            val highlights = highlightsOf(item, roachTrigger)
            fun some(n: Int, one: String, many: String) = when (n) {
                0 -> null
                1 -> one
                else -> "$n $many"
            }
            val extras = listOfNotNull(
                some(tags.count { it == FrameEvent.BREAK_AND_RUN }, "a break & run", "break & runs"),
                some(tags.count { it == FrameEvent.GOLDEN_BREAK }, "a golden break", "golden breaks"),
                some(tags.count { it == FrameEvent.THREE_FOULS }, "a rack won on three fouls", "racks won on three fouls"),
                some(highlights.count { it is Highlight.Comeback && it.roach }, "a roach comeback", "roach comebacks"),
                some(highlights.count { it is Highlight.Comeback && !it.roach }, "a comeback", "comebacks"),
                some(highlights.count { it is Highlight.Shutout }, "a shutout", "shutouts"),
            )
            if (extras.isEmpty()) return counts
            val list = if (extras.size == 1) extras.single() else extras.dropLast(1).joinToString(", ") + " and " + extras.last()
            return "$counts ${list.replaceFirstChar(Char::uppercase)}."
        }

        /** [last] looks like [earlier] again, recorded on the other phone. */
        internal fun doubleFrame(earlier: Frame?, last: Frame): DoubleFrame? {
            if (earlier == null || earlier.recordedBy == last.recordedBy) return null
            val a = earlier.recordedAt ?: return null
            val b = last.recordedAt ?: return null
            val apart = Duration.between(a, b).abs().seconds
            if (apart > DoubleFrameSeconds) return null
            return DoubleFrame(first = earlier.number, secondsApart = apart)
        }

        val Factory = viewModelFactory {
            initializer {
                val container = appContainer()
                val route = createSavedStateHandle().toRoute<SessionRoute>()
                SessionViewModel(
                    sessionId = route.sessionId,
                    guest = route.guest,
                    currentUid = { container.authRepository.currentUser?.uid },
                    sessionRepository = container.sessions(route.guest),
                    observeSessionsOf = { me -> container.rivalryRepository.observeSessions(me).map { it.value } },
                )
            }
        }
    }
}
