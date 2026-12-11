package io.github.acar_black_box.app.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.os.ConfigurationCompat
import io.github.acar_black_box.app.R
import io.github.acar_black_box.app.pairing.AppPairing
import io.github.acar_black_box.app.pairing.Body
import io.github.acar_black_box.app.pairing.Page
import io.github.acar_black_box.app.pairing.Pairing
import io.github.acar_black_box.app.pairing.Title
import io.github.acar_black_box.app.pairing.maskAddress
import io.github.acar_black_box.app.upload.UploadStatus
import io.github.acar_black_box.app.upload.uploadStatusText
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * The settings, opened from the viewfinder's gear: which server the app is paired with, and how to
 * unpair. The address is only ever shown masked: whoever holds the unlocked phone must not learn
 * where the Recordings go.
 *
 * @param isRecording unpairing is not offered during a Recording, which it would cut.
 * @param uploads what waits to be sent, and why, as the viewfinder tells it.
 */
@Composable
fun SettingsScreen(
    pairing: Pairing,
    appPairing: AppPairing,
    isRecording: Boolean,
    uploads: UploadStatus,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val scope = rememberCoroutineScope()
    // Segments that unpairing would lose, once counted; the confirmation shows while it is set.
    var pendingSegments by remember { mutableStateOf<Int?>(null) }

    Box(modifier.fillMaxSize().background(Color.Black)) {
        Page {
            Title(stringResource(R.string.settings))
            Body(
                stringResource(
                    R.string.settings_paired,
                    maskAddress(pairing.address),
                    pairing.deviceName,
                    formatDate(pairing),
                ),
            )
            uploadStatusText(uploads)?.let { Body(it) }
            Button(
                enabled = !isRecording,
                onClick = { scope.launch { pendingSegments = appPairing.pendingSegmentCount() } },
            ) {
                Text(stringResource(R.string.unpair))
            }
            if (isRecording) Body(stringResource(R.string.unpair_during_recording))
        }
        IconButton(onClick = onBack, modifier = Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(8.dp)) {
            Icon(
                painter = painterResource(R.drawable.ic_arrow_back),
                contentDescription = stringResource(R.string.back),
                tint = Color.White,
            )
        }
    }

    val pending = pendingSegments
    if (pending != null) {
        UnpairConfirmation(
            pendingSegments = pending,
            onConfirm = {
                pendingSegments = null
                scope.launch { appPairing.unpair() }
            },
            onCancel = { pendingSegments = null },
        )
    }
}

@Composable
private fun UnpairConfirmation(pendingSegments: Int, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val consequence = if (pendingSegments > 0) {
        pluralStringResource(R.plurals.unpair_pending, pendingSegments, pendingSegments)
    } else {
        stringResource(R.string.unpair_nothing_pending)
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.unpair_title)) },
        text = { Text(consequence + "\n\n" + stringResource(R.string.unpair_revoke)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.unpair)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
    )
}

/** The day of the Pairing, in the phone's language and time zone: "11 déc. 2026", "Dec 11, 2026". */
@Composable
private fun formatDate(pairing: Pairing): String {
    val locale = ConfigurationCompat.getLocales(LocalConfiguration.current)[0]
    val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).let { if (locale != null) it.withLocale(locale) else it }
    return pairing.pairedAt.atZone(ZoneId.systemDefault()).format(formatter)
}
