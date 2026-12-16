package com.volvasight.muvyn.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

/**
 * [StyleFx] in the sound path, after the listener's own tuning and before the transition sweep, so a style sits
 * on top of their equalizer and spatial settings instead of replacing them. Stays in the path while Normal, as
 * the equalizer does; then it only copies the buffer through, and only two-channel sound is touched.
 */
@UnstableApi
class SoundStyleProcessor : BaseAudioProcessor() {
    private val fx = StyleFx()
    @Volatile private var style = SoundStyle.Normal

    fun set(s: SoundStyle) { style = s }

    override fun onConfigure(f: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (f.encoding == C.ENCODING_PCM_16BIT) f else AudioProcessor.AudioFormat.NOT_SET

    override fun queueInput(input: ByteBuffer) {
        if (!input.hasRemaining()) return
        fx.set(style)
        val out = replaceOutputBuffer(input.remaining())
        input.order(out.order())
        if (fx.active && inputAudioFormat.channelCount == 2) {
            while (input.remaining() >= 4) {
                fx.process(input.getShort() / 32768f, input.getShort() / 32768f)
                out.putShort(Math.round(Leveler.soften(fx.outL) * 32768f).coerceIn(-32768, 32767).toShort())
                out.putShort(Math.round(Leveler.soften(fx.outR) * 32768f).coerceIn(-32768, 32767).toShort())
            }
        }
        out.put(input)
        out.flip()
    }

    override fun onFlush(metadata: AudioProcessor.StreamMetadata) { if (isActive) { fx.set(style); fx.configure(inputAudioFormat.sampleRate) } }
}
