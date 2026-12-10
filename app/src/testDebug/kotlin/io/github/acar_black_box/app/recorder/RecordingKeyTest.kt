package io.github.acar_black_box.app.recorder

import io.github.acar_black_box.app.recording.DevelopmentKeys
import org.junit.Assert.assertArrayEquals
import org.junit.Test

class RecordingKeyTest {
    @Test
    fun `debug builds seal Segments for the development key kept with the developer tools`() {
        assertArrayEquals(DevelopmentKeys().publicKey, RecordingKey.publicKey)
    }
}
