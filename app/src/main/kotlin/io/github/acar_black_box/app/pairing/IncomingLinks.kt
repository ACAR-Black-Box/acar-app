package io.github.acar_black_box.app.pairing

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Pairing links opened on the phone (`acar://pair`), handed from the activity to the root screen.
 * Only the last one waits; once taken, it is not kept.
 */
class IncomingLinks {
    /** Observable: Compose recomposes when a link arrives. */
    var pending: String? by mutableStateOf(null)
        private set

    fun receive(link: String) {
        pending = link
    }

    fun take(): String? = pending.also { pending = null }
}
