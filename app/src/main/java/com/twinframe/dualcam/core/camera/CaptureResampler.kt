package com.twinframe.dualcam.core.camera

import androidx.camera.video.AudioProcessor
import androidx.camera.video.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor as MediaProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Normalize PCM once before AAC encoding. Both crops can then copy the encoded samples. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class CaptureResampler : AudioProcessor {
    private val sonic = SonicAudioProcessor()
    private var passthrough = AudioProcessor.EMPTY_BUFFER

    override fun configure(inputAudioFormat: AudioFormat): AudioFormat {
        sonic.setOutputSampleRateHz(48_000)
        sonic.configure(MediaProcessor.AudioFormat(inputAudioFormat.sampleRate, inputAudioFormat.channelCount, inputAudioFormat.encoding))
        flush()
        return AudioFormat(48_000, inputAudioFormat.channelCount, inputAudioFormat.encoding)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (sonic.isActive) {
            sonic.queueInput(inputBuffer.order(ByteOrder.nativeOrder()))
        } else {
            passthrough = inputBuffer.slice()
            inputBuffer.position(inputBuffer.limit())
        }
    }

    override fun getOutput(): ByteBuffer = if (sonic.isActive) sonic.output else
        passthrough.also { passthrough = AudioProcessor.EMPTY_BUFFER }

    override fun flush() {
        passthrough = AudioProcessor.EMPTY_BUFFER
        sonic.flush(MediaProcessor.StreamMetadata.DEFAULT)
    }

    override fun reset() {
        passthrough = AudioProcessor.EMPTY_BUFFER
        sonic.reset()
    }
}
