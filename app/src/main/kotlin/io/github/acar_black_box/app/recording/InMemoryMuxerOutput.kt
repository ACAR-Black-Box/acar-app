package io.github.acar_black_box.app.recording

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.muxer.SeekableMuxerOutput
import java.nio.ByteBuffer

/** Where a Segment's MP4 is built: in memory, so that nothing readable ever reaches the disk. */
@OptIn(UnstableApi::class)
internal class InMemoryMuxerOutput : SeekableMuxerOutput {
    private var bytes = ByteArray(INITIAL_CAPACITY)
    private var size = 0
    private var position = 0
    private var open = true

    override fun write(source: ByteBuffer): Int {
        val length = source.remaining()
        val end = position + length
        if (end > bytes.size) bytes = bytes.copyOf(maxOf(end, bytes.size * 2))
        source.get(bytes, position, length)
        position = end
        size = maxOf(size, end)
        return length
    }

    override fun getPosition(): Long = position.toLong()

    override fun setPosition(position: Long) {
        this.position = position.toInt()
    }

    override fun getSize(): Long = size.toLong()

    override fun truncate(size: Long) {
        this.size = minOf(this.size, size.toInt())
        position = minOf(position, this.size)
    }

    override fun isOpen(): Boolean = open

    override fun close() {
        open = false
    }

    fun toByteArray(): ByteArray = bytes.copyOf(size)

    private companion object {
        const val INITIAL_CAPACITY = 1 shl 20
    }
}
