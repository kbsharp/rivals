package com.kevinbevan.rivals.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.kevinbevan.rivals.model.GameType

/**
 * The game last played, kept on the phone so the next session opens on it.
 *
 * A session doesn't have to name a game, so the first one ever offers none; after that the
 * picker opens on whatever was played last, whichever rivalry it was played in.
 */
class GameDefaults(private val prefs: SharedPreferences?) {

    constructor(context: Context) : this(
        context.getSharedPreferences("match-defaults", Context.MODE_PRIVATE),
    )

    /** In-memory, for previews and tests. */
    constructor() : this(null)

    private var memory: GameType? = null

    var last: GameType?
        get() = prefs?.let { GameType.fromWire(it.getString(KEY_GAME, null)) } ?: memory
        set(value) {
            memory = value
            prefs?.edit { putString(KEY_GAME, value?.wire) }
        }

    private companion object {
        const val KEY_GAME = "gameType"
    }
}
