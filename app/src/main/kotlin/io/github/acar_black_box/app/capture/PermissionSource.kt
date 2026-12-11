package io.github.acar_black_box.app.capture

/** Whether the app may use the camera and the microphone; Pending until the user was asked once. */
enum class PermissionStatus { Pending, Granted, Denied }

/**
 * Whether the app may show its notification. Granted below Android 13, where no permission exists.
 */
enum class NotificationStatus {
    Granted,

    /** Refused, or not asked yet: Android will still ask. */
    Denied,

    /** Refused twice: Android no longer asks, only its settings can grant it. */
    DeniedForGood,
}

/** Whether the app may use the camera alone, as the QR code scan needs it. */
enum class CameraStatus {
    /** Never asked yet. */
    NotAsked,
    Granted,

    /** Refused: Android will still ask. */
    Refused,

    /** Refused for good: Android no longer asks, only its settings can grant it. */
    RefusedForGood,
}

/**
 * Where the capture screen learns what it may use, and how it asks for it. [status],
 * [notifications] and [camera] are observable: Compose recomposes when they change.
 */
interface PermissionSource {
    val status: PermissionStatus
    val notifications: NotificationStatus
    val camera: CameraStatus

    /** Asks Android for whichever of the camera, the microphone and the notifications is missing. */
    fun requestAll()

    /** Asks Android for the camera alone, to scan a QR code. */
    fun requestCamera()

    /** Asks Android for the notifications again. */
    fun requestNotifications()

    /** Reads the permissions again, for instance when the user comes back from Android settings. */
    fun refresh()

    /** Opens this app's page in Android settings, where refused permissions can be granted. */
    fun openSettings()
}
