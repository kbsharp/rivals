package com.kevinbevan.rivals.domain

/**
 * Roach mode: Kevin is at his most dangerous when he's fallen well behind, so once he trails by
 * [TRIGGER] racks the scoreboard says so, and stays that way until he ties it.
 *
 * It's a running joke between two players, so it's guarded by account rather than offered to
 * everyone: only [ROACH] gets it, and only against the accounts in [RIVALS].
 */
object RoachMode {
    /** Kevin. */
    const val ROACH = "drkMD2C2uahyOboZbMY6u7J0w3G2"

    val RIVALS = setOf(
        "nwLPMzZh5wZqNdWy15WBK0vNc5X2", // Julian
        "Q8xZgFrH6eXvUhbnhXicEcEIKAo2", // Lara, for testing
    )

    /** Racks behind that wake the roach, unless he's set his own on his profile. */
    const val TRIGGER = 5
    const val MIN_TRIGGER = 2
    const val MAX_TRIGGER = 15

    /** The trigger from the roach's profile, kept in range; [TRIGGER] if he hasn't set one. */
    fun triggerOf(value: Int?): Int = value?.coerceIn(MIN_TRIGGER, MAX_TRIGGER) ?: TRIGGER

    /** The most roaches on the board at once. */
    const val MAX_ROACHES = 8

    /** Who can go into roach mode in a session between [playerIds], if anyone. */
    fun roachOf(playerIds: List<String>): String? =
        ROACH.takeIf { playerIds.size == 2 && it in playerIds && playerIds.any { p -> p in RIVALS } }

    /**
     * Where the roach stands after racks won by [winners], in order.
     *
     * @property active Trailed by [TRIGGER] or more, and hasn't drawn level since.
     * @property roaches While active: one, and one more for every rack clawed back from the
     *   worst of it, up to [MAX_ROACHES].
     * @property worstDeficit The furthest behind the roach has been, in racks (0 if never behind).
     */
    data class State(val active: Boolean, val roaches: Int, val worstDeficit: Int)

    fun stateOf(roachId: String, winners: List<String>, trigger: Int = TRIGGER): State {
        var diff = 0
        var active = false
        var worstWhileActive = 0
        var worst = 0
        for (w in winners) {
            diff += if (w == roachId) 1 else -1
            worst = minOf(worst, diff)
            if (!active && diff <= -trigger) {
                active = true
                worstWhileActive = diff
            }
            if (active) {
                worstWhileActive = minOf(worstWhileActive, diff)
                if (diff >= 0) active = false
            }
        }
        val roaches = if (active) (1 + diff - worstWhileActive).coerceAtMost(MAX_ROACHES) else 0
        return State(active, roaches, -worst)
    }

    /** The roach won from [trigger] or more down: [winners] in order, [winnerId] who took it. */
    fun isRoachComeback(roachId: String, winnerId: String?, winners: List<String>, trigger: Int = TRIGGER): Boolean =
        winnerId == roachId && stateOf(roachId, winners, trigger).worstDeficit >= trigger
}
