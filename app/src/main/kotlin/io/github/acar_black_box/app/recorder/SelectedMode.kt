package io.github.acar_black_box.app.recorder

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import io.github.acar_black_box.app.recording.CaptureMode

/**
 * The mode chosen for the next Recording, kept in the app's preferences from one launch to the
 * next. [mode] is observable: Compose recomposes when it changes. Read before the recording service
 * is bound, so that the screen opens on it at once.
 */
internal class SelectedMode private constructor(private val preferences: SharedPreferences) {
    var mode: CaptureMode by mutableStateOf(
        CaptureMode.entries.firstOrNull { it.name == preferences.getString(KEY, null) } ?: CaptureMode.Video,
    )
        private set

    fun select(mode: CaptureMode) {
        this.mode = mode
        preferences.edit { putString(KEY, mode.name) }
    }

    companion object {
        private const val KEY = "mode"

        @Volatile
        private var instance: SelectedMode? = null

        /** The one instance of the app's process, shared by the screen and the recording service. */
        fun of(context: Context): SelectedMode = instance ?: synchronized(this) {
            instance ?: SelectedMode(
                context.applicationContext.getSharedPreferences("capture", Context.MODE_PRIVATE),
            ).also { instance = it }
        }
    }
}
