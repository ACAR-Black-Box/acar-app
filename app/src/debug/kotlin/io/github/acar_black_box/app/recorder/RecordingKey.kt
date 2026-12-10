package io.github.acar_black_box.app.recorder

/**
 * Debug builds only: the development public key, whose private half is public in
 * `tools/dev-key/`. It lets a developer open real Segments with `./gradlew verifySegments`.
 */
internal object RecordingKey {
    val publicKey: ByteArray? = "b37306d2b7417e51d268c6b838253fe213b2a8a71f911eb975dbf3a380303a2a".hexToByteArray()
}
