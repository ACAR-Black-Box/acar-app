package io.github.acar_black_box.app.capture

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit

/** The real Android permissions, asked through the system dialogs. */
@Composable
fun rememberSystemPermissionSource(): PermissionSource {
    val activity = checkNotNull(LocalActivity.current) { "The capture screen lives in an activity" }
    val source = remember(activity) { SystemPermissionSource(activity) }
    // Registered through Compose so the answers still arrive if the activity is recreated meanwhile.
    source.allLauncher = rememberLauncherForActivityResult(RequestMultiplePermissions()) { source.answered() }
    source.notificationLauncher = rememberLauncherForActivityResult(RequestPermission()) { source.answered() }
    source.cameraLauncher = rememberLauncherForActivityResult(RequestPermission()) { source.cameraAnswered() }
    return source
}

private class SystemPermissionSource(private val activity: Activity) : PermissionSource {
    // Asked once, ever: the next launches show the explanation, not the dialogs again.
    private val asked = activity.getSharedPreferences("permissions", Context.MODE_PRIVATE)

    lateinit var allLauncher: ActivityResultLauncher<Array<String>>
    lateinit var notificationLauncher: ActivityResultLauncher<String>
    lateinit var cameraLauncher: ActivityResultLauncher<String>

    override var status by mutableStateOf(readStatus())
        private set
    override var notifications by mutableStateOf(readNotifications())
        private set
    override var camera by mutableStateOf(readCamera())
        private set

    override fun requestAll() {
        allLauncher.launch((CAMERA_AND_MICROPHONE + listOfNotNull(NOTIFICATIONS)).filterNot(::isGranted).toTypedArray())
    }

    override fun requestCamera() {
        cameraLauncher.launch(Manifest.permission.CAMERA)
    }

    fun cameraAnswered() {
        asked.edit { putBoolean(CAMERA_ASKED, true) }
        refresh()
    }

    override fun requestNotifications() {
        NOTIFICATIONS?.let(notificationLauncher::launch)
    }

    fun answered() {
        asked.edit {
            putBoolean(CAMERA_AND_MICROPHONE_ASKED, true)
            putBoolean(NOTIFICATIONS_ASKED, true)
        }
        refresh()
    }

    override fun refresh() {
        status = readStatus()
        notifications = readNotifications()
        camera = readCamera()
    }

    override fun openSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null))
        activity.startActivity(intent)
    }

    private fun readStatus(): PermissionStatus = when {
        CAMERA_AND_MICROPHONE.all(::isGranted) -> PermissionStatus.Granted
        asked.getBoolean(CAMERA_AND_MICROPHONE_ASKED, false) -> PermissionStatus.Denied
        else -> PermissionStatus.Pending
    }

    private fun readCamera(): CameraStatus = when {
        isGranted(Manifest.permission.CAMERA) -> CameraStatus.Granted
        !asked.getBoolean(CAMERA_ASKED, false) && !asked.getBoolean(CAMERA_AND_MICROPHONE_ASKED, false) -> CameraStatus.NotAsked
        ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA) -> CameraStatus.Refused
        else -> CameraStatus.RefusedForGood
    }

    private fun readNotifications(): NotificationStatus {
        val permission = NOTIFICATIONS ?: return NotificationStatus.Granted
        return when {
            isGranted(permission) -> NotificationStatus.Granted
            !asked.getBoolean(NOTIFICATIONS_ASKED, false) -> NotificationStatus.Denied
            // Android shows a rationale between the first and the second refusal, then stops asking.
            ActivityCompat.shouldShowRequestPermissionRationale(activity, permission) -> NotificationStatus.Denied
            else -> NotificationStatus.DeniedForGood
        }
    }

    private fun isGranted(permission: String) =
        ContextCompat.checkSelfPermission(activity, permission) == PackageManager.PERMISSION_GRANTED

    private companion object {
        val CAMERA_AND_MICROPHONE = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

        /** Only Android 13+ has a notification permission. */
        val NOTIFICATIONS = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.POST_NOTIFICATIONS else null

        const val CAMERA_AND_MICROPHONE_ASKED = "cameraAndMicrophoneAsked"
        const val NOTIFICATIONS_ASKED = "notificationsAsked"
        const val CAMERA_ASKED = "cameraAsked"
    }
}
