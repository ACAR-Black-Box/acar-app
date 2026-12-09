package io.github.acar_black_box.app.capture

/** Whether the app may use the camera and the microphone. */
enum class PermissionStatus { Pending, Granted, Denied }

/**
 * Where the capture screen learns whether it may use the camera and the microphone, and how it
 * asks for them. [status] is observable: Compose recomposes when it changes.
 */
interface PermissionSource {
    val status: PermissionStatus

    /** Asks Android for the camera and the microphone together. */
    fun requestCameraAndMicrophone()

    /** Reads the permissions again, for instance when the user comes back from Android settings. */
    fun refresh()

    /** Opens this app's page in Android settings, where refused permissions can be granted. */
    fun openSettings()
}
