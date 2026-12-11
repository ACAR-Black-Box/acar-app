package io.github.acar_black_box.app.recording

import com.google.crypto.tink.AccessesPartialKey
import com.google.crypto.tink.HybridDecrypt
import com.google.crypto.tink.HybridEncrypt
import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.hybrid.HpkeParameters
import com.google.crypto.tink.hybrid.HpkePrivateKey
import com.google.crypto.tink.hybrid.HpkePublicKey
import com.google.crypto.tink.hybrid.HybridConfig
import com.google.crypto.tink.subtle.X25519
import com.google.crypto.tink.util.Bytes
import com.google.crypto.tink.util.SecretBytes

/**
 * Turns the content of a Segment into a Segment file that only the holder of a private key can
 * open. The phone has no such key: once sealed, it cannot read its own Segments again.
 */
fun interface SegmentSealer {
    /** Returns the whole Segment file: [header] in clear, then [content] encrypted with it. */
    fun seal(header: SegmentHeader, content: ByteArray): ByteArray
}

/**
 * HPKE (RFC 9180) base mode, DHKEM X25519 / HKDF-SHA256 / AES-256-GCM, one independent encryption
 * per Segment. The encoded header is the HPKE `info`, so it is authenticated with the content.
 *
 * @param recipientPublicKey the 32-byte X25519 public key of whoever will open the Segments.
 */
class HpkeSegmentSealer(recipientPublicKey: ByteArray) : SegmentSealer {
    private val encrypt: HybridEncrypt = primitive(Hpke.publicKey(recipientPublicKey), HybridEncrypt::class.java)

    override fun seal(header: SegmentHeader, content: ByteArray): ByteArray {
        val encodedHeader = header.encode()
        return encodedHeader + encrypt.encrypt(content, encodedHeader)
    }
}

/** A Segment file opened with the private key. */
class OpenedSegment(val header: SegmentHeader, val content: ByteArray)

/**
 * Opens Segment files sealed by [HpkeSegmentSealer]. Only the server holds the private key; the
 * developer tools borrow a development server's to check Recordings.
 *
 * @param recipientPrivateKey the 32-byte X25519 private key.
 */
class HpkeSegmentOpener(recipientPrivateKey: ByteArray) {
    private val decrypt: HybridDecrypt = primitive(Hpke.privateKey(recipientPrivateKey), HybridDecrypt::class.java)

    /** @throws java.security.GeneralSecurityException if the file was altered or sealed for another key. */
    fun open(segmentFile: ByteArray): OpenedSegment {
        val header = SegmentHeader.decode(segmentFile)
        val encodedHeader = segmentFile.copyOfRange(0, SegmentHeader.SIZE)
        val sealed = segmentFile.copyOfRange(SegmentHeader.SIZE, segmentFile.size)
        return OpenedSegment(header, decrypt.decrypt(sealed, encodedHeader))
    }
}

/** X25519 key pairs for HPKE, as raw 32-byte keys. */
object Hpke {
    class KeyPair(val publicKey: ByteArray, val privateKey: ByteArray)

    fun generateKeyPair(): KeyPair {
        val privateKey = X25519.generatePrivateKey()
        return KeyPair(X25519.publicFromPrivate(privateKey), privateKey)
    }

    private val parameters: HpkeParameters = HpkeParameters.builder()
        .setKemId(HpkeParameters.KemId.DHKEM_X25519_HKDF_SHA256)
        .setKdfId(HpkeParameters.KdfId.HKDF_SHA256)
        .setAeadId(HpkeParameters.AeadId.AES_256_GCM)
        // No Tink key-id prefix: the output is exactly the HPKE encapsulated key and ciphertext.
        .setVariant(HpkeParameters.Variant.NO_PREFIX)
        .build()

    @AccessesPartialKey
    internal fun publicKey(bytes: ByteArray): HpkePublicKey =
        HpkePublicKey.create(parameters, Bytes.copyFrom(bytes), null)

    @AccessesPartialKey
    internal fun privateKey(bytes: ByteArray): HpkePrivateKey = HpkePrivateKey.create(
        publicKey(X25519.publicFromPrivate(bytes)),
        SecretBytes.copyFrom(bytes, InsecureSecretKeyAccess.get()),
    )
}

private fun <P : Any> primitive(key: com.google.crypto.tink.Key, type: Class<P>): P {
    HybridConfig.register()
    return KeysetHandle.newBuilder()
        .addEntry(KeysetHandle.importKey(key).withRandomId().makePrimary())
        .build()
        .getPrimitive(RegistryConfiguration.get(), type)
}
