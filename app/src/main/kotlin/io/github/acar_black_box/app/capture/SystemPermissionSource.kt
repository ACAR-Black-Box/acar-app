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
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

private val CAMERA_AND_MICROPHONE = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

/** The real Android permissions, asked through the system dialog. */
@Composable
fun rememberSystemPermissionSource(): PermissionSource {
    val context = LocalContext.current
    val status = remember(context) {
        mutableStateOf(if (context.hasCameraAndMicrophone()) PermissionStatus.Granted else PermissionStatus.Pending)
    }
    // Registered through Compose so the answer still arrives if the activity is recreated meanwhile.
    val launcher = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
        status.value = if (context.hasCameraAndMicrophone()) PermissionStatus.Granted else PermissionStatus.Denied
    }
    return remember(context, status, launcher) { SystemPermissionSource(context, status, launcher) }
}

private class SystemPermissionSource(
    private val context: Context,
    private val state: MutableState<PermissionStatus>,
    private val launcher: ManagedActivityResultLauncher<Array<String>, Map<String, Boolean>>,
) : PermissionSource {

    override val status: PermissionStatus get() = state.value

    override fun requestCameraAndMicrophone() {
        launcher.launch(CAMERA_AND_MICROPHONE)
    }

    override fun refresh() {
        state.value = when {
            context.hasCameraAndMicrophone() -> PermissionStatus.Granted
            // Revoked from settings while away: ask again rather than show the viewfinder.
            state.value == PermissionStatus.Granted -> PermissionStatus.Pending
            else -> state.value
        }
    }

    override fun openSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}

private fun Context.hasCameraAndMicrophone(): Boolean = CAMERA_AND_MICROPHONE.all {
    ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
}
