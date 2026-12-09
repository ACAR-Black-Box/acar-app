package io.github.acar_black_box.app.capture

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Stands in for Android: the test decides what the user answers and what settings hold. */
class FakePermissionSource(initial: PermissionStatus = PermissionStatus.Pending) : PermissionSource {
    override var status by mutableStateOf(initial)
        private set

    var requests = 0
        private set
    var settingsOpened = false
        private set
    private var grantedInSettings = false

    override fun requestCameraAndMicrophone() {
        requests++
    }

    override fun refresh() {
        if (grantedInSettings) status = PermissionStatus.Granted
    }

    override fun openSettings() {
        settingsOpened = true
    }

    /** The user answers the system dialog. */
    fun answer(granted: Boolean) {
        status = if (granted) PermissionStatus.Granted else PermissionStatus.Denied
    }

    /** The user grants both permissions from Android settings, outside the app. */
    fun grantInSettings() {
        grantedInSettings = true
    }
}
