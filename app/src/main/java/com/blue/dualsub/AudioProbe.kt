package com.blue.dualsub

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Decodes a few stretches of a video's audio and measures where people speak. Call off the main thread. */
class AudioProbe(private val path: String) {

    /** A problem worth telling the user about. */
    class ProbeException(message: String) : Exception(message)

    @Volatile var cancelled = false

    fun run(durationMs: Long, onProgress: (Int) -> Unit): List<SpeechSync.Window> {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(path)
            var hasAudio = false
            var format: MediaFormat? = null
            val decoders = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("audio/")) continue
                hasAudio = true
                // Any track will do: all of them share the video's clock.
                val name = decoders.findDecoderForFormat(f) ?: continue
                val c = MediaCodec.createByCodecName(name)
                codec = c // released below even if configuring fails
                c.configure(f, null, null, 0)
                ex.selectTrack(i)
                format = f
                break
            }
            val c = codec
            val f = format
            if (c == null || f == null) {
                throw ProbeException(
                    if (hasAudio) "This TV can't decode the video's audio format for analysis."
                    else "This video has no readable audio track."
                )
            }
            c.start()

            val spans = SpeechSync.plan(durationMs)
            val total = spans.sumOf { it[1] - it[0] }
            var done = 0L
            val out = ArrayList<SpeechSync.Window>()
            for ((i, span) in spans.withIndex()) {
                if (i > 0) c.flush()
                val levels = decode(ex, c, f, span) { ms -> onProgress(((done + ms) * 100 / total).toInt()) }
                if (cancelled) return emptyList()
                if (levels != null) out.add(SpeechSync.Window(span[0], SpeechSync.speechScore(levels)))
                done += span[1] - span[0]
            }
            return out
        } finally {
            try { codec?.release() } catch (e: Exception) { }
            ex.release()
        }
    }

    private fun decode(
        ex: MediaExtractor, codec: MediaCodec, input: MediaFormat, span: LongArray, onMs: (Long) -> Unit
    ): FloatArray? {
        var rate = input.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = input.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var encoding = AudioFormat.ENCODING_PCM_16BIT
        var meter: SpeechSync.Meter? = null
        val startUs = span[0] * 1000
        val endUs = span[1] * 1000
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var idle = 0
        var reported = 0L
        ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

        while (!cancelled) {
            if (!inputDone) {
                val i = codec.dequeueInputBuffer(5_000)
                if (i >= 0) {
                    val buf = codec.getInputBuffer(i)
                    val n = if (buf == null || ex.sampleTime > endUs) -1 else ex.readSampleData(buf, 0)
                    if (n < 0) {
                        codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                        ex.advance()
                    }
                }
            }
            val o = codec.dequeueOutputBuffer(info, 5_000)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val f = codec.outputFormat
                rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) encoding = f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                continue
            }
            if (o < 0) {
                // a decoder that has stopped answering must not hang the analysis
                if (++idle > 1_000) throw ProbeException("The TV's audio decoder stopped responding.")
                continue
            }
            idle = 0
            val buf = codec.getOutputBuffer(o)
            if (buf != null && info.size > 0) {
                val m = meter ?: SpeechSync.Meter(rate, SpeechSync.frames(span)).also { meter = it }
                buf.position(info.offset)
                buf.limit(info.offset + info.size)
                measure(buf, info.presentationTimeUs - startUs, rate, channels, encoding, m)
                val ms = ((info.presentationTimeUs - startUs) / 1000).coerceIn(0L, span[1] - span[0])
                if (ms - reported >= 5_000) {
                    reported = ms
                    onMs(ms)
                }
            }
            val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || info.presentationTimeUs >= endUs
            codec.releaseOutputBuffer(o, false)
            if (end) break
        }
        return meter?.levels()
    }

    private fun measure(
        raw: ByteBuffer, atUs: Long, rate: Int, channels: Int, encoding: Int, meter: SpeechSync.Meter
    ) {
        val buf = raw.order(ByteOrder.nativeOrder())
        val isFloat = encoding == AudioFormat.ENCODING_PCM_FLOAT
        if (!isFloat && encoding != AudioFormat.ENCODING_PCM_16BIT) {
            throw ProbeException("This TV decodes the audio to a format that can't be analyzed.")
        }
        val floats = if (isFloat) buf.asFloatBuffer() else null
        val shorts = if (isFloat) null else buf.asShortBuffer()
        val n = (floats?.remaining() ?: shorts!!.remaining()) / channels
        // Surround sound keeps the dialogue in the center channel (third in Android's order).
        val first = if (channels >= 6) 2 else 0
        val used = if (channels >= 6) 1 else channels
        val frameUs = SpeechSync.FRAME_MS * 1000L
        for (i in 0 until n) {
            var s = 0f
            for (ch in first until first + used) {
                val k = i * channels + ch
                s += floats?.get(k) ?: (shorts!!.get(k) / 32768f)
            }
            val t = atUs + i * 1_000_000L / rate
            meter.add(if (t < 0) -1 else (t / frameUs).toInt(), s / used)
        }
    }
}
