package com.theremin.theme

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The accent Themed Launcher (com.themedlauncher) publishes through its exported
 * AccentProvider: one row with `accent` as an ARGB int (plus primary, dark, font...).
 */
object LauncherAccent {
    private val uri: Uri = Uri.parse("content://com.themedlauncher.accent")

    private val state = MutableStateFlow<Color?>(null)

    /** Last accent read; null when the launcher isn't installed or doesn't answer. */
    val current: StateFlow<Color?> = state

    private var observing = false

    fun read(context: Context): Color? = try {
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val column = c.getColumnIndex("accent")
            if (column >= 0 && c.moveToFirst()) Color(c.getInt(column)) else null
        }
    } catch (e: Exception) {
        // Launcher missing, provider changed or refused: the picked accent is used instead.
        null
    }

    fun refresh(context: Context) {
        state.value = read(context)
    }

    /** Re-reads whenever the launcher reports a change. Safe to call more than once. */
    fun observe(context: Context) {
        if (observing) return
        val app = context.applicationContext
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = refresh(app)
        }
        try {
            app.contentResolver.registerContentObserver(uri, true, observer)
            observing = true
        } catch (e: SecurityException) {
            // Not observable; the refresh on every resume still applies.
        }
    }
}
