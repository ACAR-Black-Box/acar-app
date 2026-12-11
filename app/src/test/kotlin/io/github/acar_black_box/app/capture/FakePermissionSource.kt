package io.github.acar_black_box.app.capture

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Stands in for Android: the test decides what the user answers and what settings hold. */
class FakePermissionSource : PermissionSource {
    override var status by mutableStateOf(PermissionStatus.Pending)
        private set
    override var notifications by mutableStateOf(NotificationStatus.Denied)
        private set
    override var camera by mutableStateOf(CameraStatus.NotAsked)
        private set

    var requests = 0
        private set
    var notificationRequests = 0
        private set
    var cameraRequests = 0
        private set
    var settingsOpened = false
        private set
    private var grantedInSettings = false
    private var notificationRefusals = 0

    override fun requestAll() {
        requests++
    }

    override fun requestCamera() {
        cameraRequests++
    }

    override fun requestNotifications() {
        notificationRequests++
    }

    override fun refresh() {
        if (grantedInSettings) {
            status = PermissionStatus.Granted
            camera = CameraStatus.Granted
        }
    }

    override fun openSettings() {
        settingsOpened = true
    }

    /** The user answers the system dialog for the camera and the microphone. */
    fun answer(granted: Boolean) {
        status = if (granted) PermissionStatus.Granted else PermissionStatus.Denied
        if (granted) camera = CameraStatus.Granted
    }

    /** The user answers the system dialog for the camera alone; after two refusals, Android stops asking. */
    fun answerCamera(granted: Boolean) {
        camera = when {
            granted -> CameraStatus.Granted
            camera == CameraStatus.Refused -> CameraStatus.RefusedForGood
            else -> CameraStatus.Refused
        }
    }

    /** The user answers the system dialog for notifications; after two refusals, Android stops asking. */
    fun answerNotifications(granted: Boolean) {
        if (!granted) notificationRefusals++
        notifications = when {
            granted -> NotificationStatus.Granted
            notificationRefusals >= 2 -> NotificationStatus.DeniedForGood
            else -> NotificationStatus.Denied
        }
    }

    /** The user grants both permissions from Android settings, outside the app. */
    fun grantInSettings() {
        grantedInSettings = true
    }
}
