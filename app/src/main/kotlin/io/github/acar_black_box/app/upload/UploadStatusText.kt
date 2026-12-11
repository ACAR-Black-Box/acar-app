package io.github.acar_black_box.app.upload

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.github.acar_black_box.app.R

/**
 * What waits and why, in one line: "3 Segments waiting · no network · 1 Segment refused". Null
 * when nothing is left on the phone.
 */
@Composable
fun uploadStatusText(status: UploadStatus): String? {
    if (status.isEmpty) return null
    val parts = buildList {
        if (status.waiting > 0) {
            add(pluralStringResource(R.plurals.upload_waiting, status.waiting, status.waiting))
            status.cause?.let { add(stringResource(it.text)) }
        }
        if (status.refused > 0) add(pluralStringResource(R.plurals.upload_refused, status.refused, status.refused))
    }
    return parts.joinToString(" · ")
}

private val WaitCause.text: Int
    get() = when (this) {
        WaitCause.NoNetwork -> R.string.upload_cause_no_network
        WaitCause.ServerFull -> R.string.upload_cause_server_full
        WaitCause.ServerOutdated -> R.string.upload_cause_server_outdated
        WaitCause.PhoneUnknown -> R.string.upload_cause_phone_unknown
    }
