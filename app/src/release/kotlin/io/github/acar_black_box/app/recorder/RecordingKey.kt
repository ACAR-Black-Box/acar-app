package io.github.acar_black_box.app.recorder

/**
 * Release builds: no key until the Pairing (#9) brings the server's. Without one there is nothing
 * to seal Segments with, so the app does not record; no release is published before #9.
 */
internal object RecordingKey {
    val publicKey: ByteArray? = null
}
