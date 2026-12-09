package io.github.acar_black_box.app.capture

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

private val CAMERA_AND_MICROPHONE = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

/** The real Android permissions, asked through the system dialog. */
@Composable
fun rememberSystemPermissionSource(): PermissionSource {
    val context = LocalContext.current
    // Saved so that recreating the activity after a refusal shows the explanation, not the dialog again.
    val status = rememberSaveable { mutableStateOf(context.cameraAndMicrophoneStatus(otherwise = PermissionStatus.Pending)) }
    // Registered through Compose so the answer still arrives if the activity is recreated meanwhile.
    val launcher = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
        status.value = context.cameraAndMicrophoneStatus(otherwise = PermissionStatus.Denied)
    }
    return remember(context, status, launcher) { SystemPermissionSource(context, status, launcher) }
}

private class SystemPermissionSource(
    private val context: Context,
    private val currentStatus: MutableState<PermissionStatus>,
    private val launcher: ManagedActivityResultLauncher<Array<String>, Map<String, Boolean>>,
) : PermissionSource {

    override val status: PermissionStatus get() = currentStatus.value

    override fun requestCameraAndMicrophone() {
        launcher.launch(CAMERA_AND_MICROPHONE)
    }

    override fun refresh() {
        // Revoked from settings while away: ask again rather than show the viewfinder.
        val otherwise = if (status == PermissionStatus.Granted) PermissionStatus.Pending else status
        currentStatus.value = context.cameraAndMicrophoneStatus(otherwise)
    }

    override fun openSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}

/** [PermissionStatus.Granted] when both are granted, [otherwise] when either is missing. */
private fun Context.cameraAndMicrophoneStatus(otherwise: PermissionStatus): PermissionStatus {
    val granted = CAMERA_AND_MICROPHONE.all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }
    return if (granted) PermissionStatus.Granted else otherwise
}
