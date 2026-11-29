package com.example.prism.player.effects

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.example.prism.BuildConfig
import com.example.prism.domain.model.equalizer.EqualizerConfig
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.pow

/**
 * Media3 [AudioProcessor] implementing in-house biquad equalization with:
 * - Direct Form II Transposed filter cascade flattened to primitive [FloatArray]s
 * - Planar stereo block-by-band processing (coefficients & delay registers live in FP registers)
 * - Bulk `ShortBuffer` / `FloatBuffer` scratch transfers instead of per-sample `ByteBuffer` calls
 * - Preamp gain adjustment & polynomial soft-knee saturation limiter
 * - Lock-free configuration updates via [AtomicReference]
 * - Zero-allocation hot path in [queueInput] after initial scratch buffer sizing
 */
@OptIn(UnstableApi::class)
@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
class EqualizerAudioProcessor : BaseAudioProcessor() {

    companion object {
        private const val MAX_BANDS = 16
        private const val MAX_CHANNELS = 8
        private const val INITIAL_SCRATCH_SAMPLES = 4096
        private const val INITIAL_SCRATCH_FRAMES = 2048
        private const val INV_32768 = 1.0f / 32768.0f
    }

    private val configRef = AtomicReference(EqualizerConfig())
    @Volatile
    private var pendingRecalcSampleRate: Int = 0

    // Flattened active filter coefficients (audio-thread owned, updated in recalculateCoefficients)
    private val coeffB0 = FloatArray(MAX_BANDS)
    private val coeffB1 = FloatArray(MAX_BANDS)
    private val coeffB2 = FloatArray(MAX_BANDS)
    private val coeffA1 = FloatArray(MAX_BANDS)
    private val coeffA2 = FloatArray(MAX_BANDS)

    // Dedicated L/R delay state registers for the common stereo path (zero channel indexing)
    private val d1L = FloatArray(MAX_BANDS)
    private val d2L = FloatArray(MAX_BANDS)
    private val d1R = FloatArray(MAX_BANDS)
    private val d2R = FloatArray(MAX_BANDS)

    // Flat multi-channel delay registers for mono / surround audio: [band * MAX_CHANNELS + ch]
    private val d1Multi = FloatArray(MAX_BANDS * MAX_CHANNELS)
    private val d2Multi = FloatArray(MAX_BANDS * MAX_CHANNELS)

    // Reusable primitive scratch arrays to eliminate per-sample ByteBuffer virtual calls
    private var shortScratch = ShortArray(INITIAL_SCRATCH_SAMPLES)
    private var floatScratch = FloatArray(INITIAL_SCRATCH_SAMPLES)
    private var workL = FloatArray(INITIAL_SCRATCH_FRAMES)
    private var workR = FloatArray(INITIAL_SCRATCH_FRAMES)

    @Volatile private var isEqEnabled: Boolean = false
    @Volatile private var preampLinear: Float = 1.0f
    @Volatile private var limiterEnabled: Boolean = true
    @Volatile private var activeBandCount: Int = 0

    init {
        updateFromConfig(configRef.get())
    }

    /**
     * Updates the current equalizer configuration thread-safely.
     * Filter coefficients are recalculated on the audio thread on demand, not per sample.
     */
    fun setConfig(config: EqualizerConfig) {
        configRef.set(config)
        updateFromConfig(config)
        if (inputAudioFormat.sampleRate > 0) {
            pendingRecalcSampleRate = inputAudioFormat.sampleRate
        }
    }

    /**
     * Obtiene una copia inmutable de la configuración actual del procesador.
     */
    fun getConfig(): EqualizerConfig = configRef.get()

    private fun updateFromConfig(config: EqualizerConfig) {
        isEqEnabled = config.enabled
        preampLinear = 10f.pow(config.preampDb / 20f)
        limiterEnabled = config.limiterEnabled
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) {
            throw UnhandledAudioFormatException(inputAudioFormat)
        }
        recalculateCoefficients(inputAudioFormat.sampleRate)
        pendingRecalcSampleRate = 0
        return inputAudioFormat
    }

    private fun recalculateCoefficients(sampleRate: Int) {
        if (sampleRate <= 0) return
        val config = configRef.get() ?: return
        val bands = config.bands
        var active = 0

        for (band in bands) {
            if (active >= MAX_BANDS) break
            if (!band.enabled) continue

            val coeffs = BiquadCoefficients.calculate(
                type = band.type,
                frequencyHz = band.frequencyHz,
                sampleRate = sampleRate,
                gainDb = band.gainDb,
                q = band.q,
            )
            // Skipping BYPASS bands yields bit-perfect bypass when preset is Flat
            if (coeffs === BiquadCoefficients.BYPASS) continue

            coeffB0[active] = coeffs.b0
            coeffB1[active] = coeffs.b1
            coeffB2[active] = coeffs.b2
            coeffA1[active] = coeffs.a1
            coeffA2[active] = coeffs.a2
            active++
        }

        // Clear inactive filter slots so reactivated bands start without stale ringing
        if (active < MAX_BANDS) {
            d1L.fill(0f, active, MAX_BANDS)
            d2L.fill(0f, active, MAX_BANDS)
            d1R.fill(0f, active, MAX_BANDS)
            d2R.fill(0f, active, MAX_BANDS)
            d1Multi.fill(0f, active * MAX_CHANNELS, MAX_BANDS * MAX_CHANNELS)
            d2Multi.fill(0f, active * MAX_CHANNELS, MAX_BANDS * MAX_CHANNELS)
        }

        activeBandCount = active
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val probeStart = EqualizerProbe.onQueueInputStart()
        try {
            val remaining = inputBuffer.remaining()
            if (remaining == 0) return

            val pendingRate = pendingRecalcSampleRate
            if (pendingRate > 0) {
                pendingRecalcSampleRate = 0
                recalculateCoefficients(pendingRate)
            }

            val bandCount = activeBandCount
            val preamp = preampLinear
            // Instantaneous bit-perfect bypass when disabled or all bands & preamp are neutral
            if (!isEqEnabled || (bandCount == 0 && abs(preamp - 1.0f) < 1e-4f)) {
                val output = replaceOutputBuffer(remaining)
                output.put(inputBuffer)
                output.flip()
                return
            }

            val encoding = inputAudioFormat.encoding
            val channelCount = inputAudioFormat.channelCount.coerceIn(1, MAX_CHANNELS)
            val output = replaceOutputBuffer(remaining)
            output.order(ByteOrder.nativeOrder())
            inputBuffer.order(ByteOrder.nativeOrder())

            val useLimiter = limiterEnabled

            if (encoding == C.ENCODING_PCM_16BIT) {
                val sampleCount = remaining / 2
                if (channelCount == 2) {
                    processStereo16Bit(inputBuffer, output, sampleCount, bandCount, preamp, useLimiter)
                } else {
                    processMultiChannel16Bit(inputBuffer, output, sampleCount, channelCount, bandCount, preamp, useLimiter)
                }
            } else if (encoding == C.ENCODING_PCM_FLOAT) {
                val sampleCount = remaining / 4
                if (channelCount == 2) {
                    processStereoFloat(inputBuffer, output, sampleCount, bandCount, preamp, useLimiter)
                } else {
                    processMultiChannelFloat(inputBuffer, output, sampleCount, channelCount, bandCount, preamp, useLimiter)
                }
            }
        } finally {
            EqualizerProbe.onQueueInputEnd(probeStart)
        }
    }

    private fun ensureShortScratch(sampleCount: Int): ShortArray {
        if (shortScratch.size < sampleCount) shortScratch = ShortArray(sampleCount)
        return shortScratch
    }

    private fun ensureFloatScratch(sampleCount: Int): FloatArray {
        if (floatScratch.size < sampleCount) floatScratch = FloatArray(sampleCount)
        return floatScratch
    }

    private fun ensureStereoWork(frameCount: Int) {
        if (workL.size < frameCount) workL = FloatArray(frameCount)
        if (workR.size < frameCount) workR = FloatArray(frameCount)
    }

    private fun processStereo16Bit(
        inputBuffer: ByteBuffer,
        output: ByteBuffer,
        sampleCount: Int,
        bandCount: Int,
        preamp: Float,
        useLimiter: Boolean,
    ) {
        val frameCount = sampleCount / 2
        if (frameCount == 0) return

        val shorts = ensureShortScratch(sampleCount)
        ensureStereoWork(frameCount)
        val inPos = inputBuffer.position()
        inputBuffer.asShortBuffer().get(shorts, 0, sampleCount)
        inputBuffer.position(inPos + sampleCount * 2)

        val lBuf = workL
        val rBuf = workR
        val scale = INV_32768 * preamp
        var sIdx = 0
        for (i in 0 until frameCount) {
            lBuf[i] = shorts[sIdx++] * scale
            rBuf[i] = shorts[sIdx++] * scale
        }

        filterStereoBlock(lBuf, rBuf, frameCount, bandCount)

        sIdx = 0
        if (useLimiter) {
            for (i in 0 until frameCount) {
                shorts[sIdx++] = (softClip(lBuf[i]) * 32767.0f).toInt().coerceIn(-32768, 32767).toShort()
                shorts[sIdx++] = (softClip(rBuf[i]) * 32767.0f).toInt().coerceIn(-32768, 32767).toShort()
            }
        } else {
            for (i in 0 until frameCount) {
                shorts[sIdx++] = (lBuf[i] * 32767.0f).toInt().coerceIn(-32768, 32767).toShort()
                shorts[sIdx++] = (rBuf[i] * 32767.0f).toInt().coerceIn(-32768, 32767).toShort()
            }
        }

        output.asShortBuffer().put(shorts, 0, sampleCount)
        output.position(0)
        output.limit(sampleCount * 2)
    }

    private fun processStereoFloat(
        inputBuffer: ByteBuffer,
        output: ByteBuffer,
        sampleCount: Int,
        bandCount: Int,
        preamp: Float,
        useLimiter: Boolean,
    ) {
        val frameCount = sampleCount / 2
        if (frameCount == 0) return

        val floats = ensureFloatScratch(sampleCount)
        ensureStereoWork(frameCount)
        val inPos = inputBuffer.position()
        inputBuffer.asFloatBuffer().get(floats, 0, sampleCount)
        inputBuffer.position(inPos + sampleCount * 4)

        val lBuf = workL
        val rBuf = workR
        var fIdx = 0
        for (i in 0 until frameCount) {
            lBuf[i] = floats[fIdx++] * preamp
            rBuf[i] = floats[fIdx++] * preamp
        }

        filterStereoBlock(lBuf, rBuf, frameCount, bandCount)

        fIdx = 0
        if (useLimiter) {
            for (i in 0 until frameCount) {
                floats[fIdx++] = softClip(lBuf[i])
                floats[fIdx++] = softClip(rBuf[i])
            }
        } else {
            for (i in 0 until frameCount) {
                floats[fIdx++] = lBuf[i]
                floats[fIdx++] = rBuf[i]
            }
        }

        output.asFloatBuffer().put(floats, 0, sampleCount)
        output.position(0)
        output.limit(sampleCount * 4)
    }

    /**
     * Block-by-band stereo Direct Form II Transposed filter loop.
     * Processing one band across the whole frame block keeps all 5 filter coefficients
     * and both channel delay registers in CPU FP registers for the entire inner loop.
     */
    private fun filterStereoBlock(
        lBuf: FloatArray,
        rBuf: FloatArray,
        frameCount: Int,
        bandCount: Int,
    ) {
        for (b in 0 until bandCount) {
            val b0 = coeffB0[b]
            val b1 = coeffB1[b]
            val b2 = coeffB2[b]
            val a1 = coeffA1[b]
            val a2 = coeffA2[b]

            var s1L = d1L[b]
            var s2L = d2L[b]
            for (i in 0 until frameCount) {
                val x = lBuf[i]
                val y = b0 * x + s1L
                s1L = b1 * x - a1 * y + s2L
                s2L = b2 * x - a2 * y
                lBuf[i] = y
            }
            d1L[b] = s1L
            d2L[b] = s2L

            var s1R = d1R[b]
            var s2R = d2R[b]
            for (i in 0 until frameCount) {
                val x = rBuf[i]
                val y = b0 * x + s1R
                s1R = b1 * x - a1 * y + s2R
                s2R = b2 * x - a2 * y
                rBuf[i] = y
            }
            d1R[b] = s1R
            d2R[b] = s2R
        }
    }

    private fun processMultiChannel16Bit(
        inputBuffer: ByteBuffer,
        output: ByteBuffer,
        sampleCount: Int,
        channelCount: Int,
        bandCount: Int,
        preamp: Float,
        useLimiter: Boolean,
    ) {
        val shorts = ensureShortScratch(sampleCount)
        val floats = ensureFloatScratch(sampleCount)
        val inPos = inputBuffer.position()
        inputBuffer.asShortBuffer().get(shorts, 0, sampleCount)
        inputBuffer.position(inPos + sampleCount * 2)

        val scale = INV_32768 * preamp
        for (i in 0 until sampleCount) {
            floats[i] = shorts[i] * scale
        }

        filterMultiChannelBlock(floats, sampleCount, channelCount, bandCount)

        if (useLimiter) {
            for (i in 0 until sampleCount) {
                shorts[i] = (softClip(floats[i]) * 32767.0f).toInt().coerceIn(-32768, 32767).toShort()
            }
        } else {
            for (i in 0 until sampleCount) {
                shorts[i] = (floats[i] * 32767.0f).toInt().coerceIn(-32768, 32767).toShort()
            }
        }

        output.asShortBuffer().put(shorts, 0, sampleCount)
        output.position(0)
        output.limit(sampleCount * 2)
    }

    private fun processMultiChannelFloat(
        inputBuffer: ByteBuffer,
        output: ByteBuffer,
        sampleCount: Int,
        channelCount: Int,
        bandCount: Int,
        preamp: Float,
        useLimiter: Boolean,
    ) {
        val floats = ensureFloatScratch(sampleCount)
        val inPos = inputBuffer.position()
        inputBuffer.asFloatBuffer().get(floats, 0, sampleCount)
        inputBuffer.position(inPos + sampleCount * 4)

        for (i in 0 until sampleCount) {
            floats[i] = floats[i] * preamp
        }

        filterMultiChannelBlock(floats, sampleCount, channelCount, bandCount)

        if (useLimiter) {
            for (i in 0 until sampleCount) {
                floats[i] = softClip(floats[i])
            }
        }

        output.asFloatBuffer().put(floats, 0, sampleCount)
        output.position(0)
        output.limit(sampleCount * 4)
    }

    private fun filterMultiChannelBlock(
        samples: FloatArray,
        sampleCount: Int,
        channelCount: Int,
        bandCount: Int,
    ) {
        for (b in 0 until bandCount) {
            val b0 = coeffB0[b]
            val b1 = coeffB1[b]
            val b2 = coeffB2[b]
            val a1 = coeffA1[b]
            val a2 = coeffA2[b]
            val stateBase = b * MAX_CHANNELS
            for (ch in 0 until channelCount) {
                val stateIdx = stateBase + ch
                var s1 = d1Multi[stateIdx]
                var s2 = d2Multi[stateIdx]
                var i = ch
                while (i < sampleCount) {
                    val x = samples[i]
                    val y = b0 * x + s1
                    s1 = b1 * x - a1 * y + s2
                    s2 = b2 * x - a2 * y
                    samples[i] = y
                    i += channelCount
                }
                d1Multi[stateIdx] = s1
                d2Multi[stateIdx] = s2
            }
        }
    }

    override fun onFlush() {
        d1L.fill(0f, 0, MAX_BANDS)
        d2L.fill(0f, 0, MAX_BANDS)
        d1R.fill(0f, 0, MAX_BANDS)
        d2R.fill(0f, 0, MAX_BANDS)
        d1Multi.fill(0f, 0, MAX_BANDS * MAX_CHANNELS)
        d2Multi.fill(0f, 0, MAX_BANDS * MAX_CHANNELS)
    }

    override fun onReset() {
        pendingRecalcSampleRate = 0
        onFlush()
        activeBandCount = 0
    }

    /**
     * Polynomial soft-knee limiter / saturation function.
     * Linearly transparent for signal levels below 2/3 (~ -3.5 dBFS), smoothly compressing
     * above 2/3 toward 1.0 to eliminate harsh digital clipping without expensive transcendentals.
     */
    private fun softClip(x: Float): Float {
        if (BuildConfig.DEBUG && (x > 0.666667f || x < -0.666667f)) {
            EqualizerProbe.onClip()
        }
        return when {
            x > 1.333333f -> 1.0f
            x < -1.333333f -> -1.0f
            x > 0.666667f -> {
                val diff = x - 0.666667f
                x - (diff * diff) * 0.75f
            }
            x < -0.666667f -> {
                val diff = x + 0.666667f
                x + (diff * diff) * 0.75f
            }
            else -> x
        }
    }
}
