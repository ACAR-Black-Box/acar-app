package io.github.acar_black_box.app.pairing

import com.google.crypto.tink.Aead
import com.google.crypto.tink.integration.android.AndroidKeystore

/**
 * A Tink AEAD backed by an AES-256-GCM key of the Android Keystore, made on first use. The key needs
 * neither the user's authentication nor an unlocked phone: sending (#10) must work phone in pocket.
 *
 * Tink's `AndroidKeysetManager` is not used: when the Keystore fails, it falls back to keeping its
 * keyset in clear, which would defeat the point.
 */
object KeystoreAead {
    private const val ALIAS = "acar_pairing"

    fun get(): Aead {
        if (!AndroidKeystore.hasKey(ALIAS)) AndroidKeystore.generateNewAes256GcmKey(ALIAS)
        return AndroidKeystore.getAead(ALIAS)
    }
}
