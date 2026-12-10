package io.github.acar_black_box.app.recording

import com.google.crypto.tink.subtle.X25519
import java.io.File

/** The development key pair, read from the private key kept with the developer tools. */
class DevelopmentKeys {
    val privateKey: ByteArray = File("../tools/dev-key/development-private-key.hex").readText().trim().hexToByteArray()
    val publicKey: ByteArray = X25519.publicFromPrivate(privateKey)

    private val opener = HpkeSegmentOpener(privateKey)

    fun open(segmentFile: File): OpenedSegment = opener.open(segmentFile.readBytes())
}
