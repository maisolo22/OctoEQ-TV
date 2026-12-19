package com.maisolo.octoeqtv

import android.annotation.TargetApi
import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.os.Build

/** One EQ, one session. All native writes are owned by AudioService. */
@Suppress("DEPRECATION")
abstract class EqEngine(val session: Int) {
    abstract val nativeEffect: AudioEffect
    abstract val frequencies: IntArray
    abstract val linear: Boolean
    abstract val label: String
    abstract val bandLevelRange: ShortArray
    open val fixedMargin: Int = 0
    open fun diagnostic(): String = runCatching {
        nativeEffect.descriptor.let { "${it.name} • ${it.implementor}" }
    }.getOrDefault("Pilote non identifié")
    val numberOfBands: Short get() = frequencies.size.toShort()
    val gainKeys by lazy { frequencies.indices.map { AudioPolicy.key(linear, it, fixedMargin > 0) } }
    private val updates = AudioPolicy.BandUpdates()
    private var lastEnabled: Boolean? = null
    fun getCenterFreq(band: Short) = frequencies[band.toInt()] * 1000
    fun hasControl() = nativeEffect.hasControl()
    fun invalidate() { updates.invalidate(); lastEnabled = null }
    fun apply(levels: IntArray, enabled: Boolean) {
        require(levels.size == frequencies.size)
        try {
            val changes = updates.changed(levels)
            val switching = lastEnabled != enabled
            for ((index, gain) in changes) writeBand(index, gain)
            if (switching) {
                check(nativeEffect.setEnabled(enabled) == AudioEffect.SUCCESS) { "Activation refusée" }
                lastEnabled = enabled
            }
            if (enabled && (switching || changes.isNotEmpty())) verifyGain()
        } catch (e: RuntimeException) { invalidate(); throw e }
    }
    protected abstract fun writeBand(index: Int, level: Int)
    protected open fun verifyGain() = Unit
    fun checkSettled() {
        if (lastEnabled == true) verifyGain()
    }
    fun release() = nativeEffect.release()

    companion object {
        fun create(session: Int, mode: EngineMode): Pair<EqEngine?, String?> {
            var reason: String? = null
            if (mode != EngineMode.LEGACY && mode != EngineMode.FIXED) {
                if (Build.VERSION.SDK_INT >= 28) {
                    val preferred = if (mode == EngineMode.VIDEO) AudioPolicy.VIDEO_FRAME_MS else AudioPolicy.PRECISE_FRAME_MS
                    val input = if (mode == EngineMode.SAFE) AudioPolicy.SAFE_INPUT_DB else 0f
                    try { return LinearEq(session, preferred, input) to null }
                    catch (_: RuntimeException) {
                        try { return LinearEq(session, AudioPolicy.SHORT_FRAME_MS, input) to "Trame courte de secours" }
                        catch (e: RuntimeException) { reason = "DynamicsProcessing refusé (${e.javaClass.simpleName})" }
                    }
                } else reason = "DynamicsProcessing : Android 9 minimum"
            }
            return try { LegacyEq(session, mode != EngineMode.LEGACY) to reason }
            catch (e: RuntimeException) { null to listOfNotNull(reason, "Equalizer refusé (${e.javaClass.simpleName})").joinToString(" • ") }
        }
    }
}

@Suppress("DEPRECATION")
private class LegacyEq(session: Int, fixed: Boolean) : EqEngine(session) {
    private val effect = Equalizer(0, session)
    override val nativeEffect get() = effect
    override val linear = false
    private val curve: AudioPolicy.CutOnly?
    override val fixedMargin get() = curve?.margin ?: 0
    override val label get() = if (curve != null) "Equalizer • marge fixe −${fixedMargin / 100} dB par bande"
        else "Equalizer Android • compensation constructeur possible"
    override val frequencies: IntArray
    override val bandLevelRange: ShortArray
    init {
        try {
            frequencies = IntArray(effect.numberOfBands.toInt()) { effect.getCenterFreq(it.toShort()) / 1000 }
            check(frequencies.isNotEmpty()) { "Aucune bande" }
            val range = effect.bandLevelRange
            curve = if (fixed) AudioPolicy.CutOnly(range[0].toInt(), range[1].toInt()) else null
            bandLevelRange = if (curve == null) range else shortArrayOf(curve.min.toShort(), curve.max.toShort())
        } catch (e: RuntimeException) { effect.release(); throw e }
    }
    override fun writeBand(index: Int, level: Int) {
        effect.setBandLevel(index.toShort(), (curve?.nativeLevel(level) ?: level).toShort())
    }
}

/** Only the pre-EQ stage is present. No MBC, post-EQ, limiter, or gain normalization. */
@TargetApi(28)
private class LinearEq(session: Int, requestedFrame: Float, private val inputDb: Float) : EqEngine(session) {
    override val linear = true
    override val label: String
    override val frequencies = AudioPolicy.centers.copyOf()
    // Moderate positive boosts; no automatic preamp reduction when any band changes.
    override val bandLevelRange = shortArrayOf(AudioPolicy.MIN_LEVEL.toShort(), AudioPolicy.MAX_LEVEL.toShort())
    private val effect: DynamicsProcessing
    private val channels: Int
    private var repairs = 0
    override val nativeEffect get() = effect
    init {
        val config = LinearConfiguration.create(requestedFrame, inputDb)
        effect = DynamicsProcessing(0, session, config)
        try {
            channels = effect.channelCount
            val actual = effect.config
            LinearConfiguration.validate(actual, channels, inputDb)
            label = "DynamicsProcessing • trame ${actual.preferredFrameDuration.toInt()} ms • entrée ${inputDb.toInt()} dB"
        } catch (e: RuntimeException) { effect.release(); throw e }
    }
    override fun writeBand(index: Int, level: Int) {
        effect.setPreEqBandAllChannelsTo(index, DynamicsProcessing.EqBand(true, AudioPolicy.cutoffs[index], level / 100f))
    }
    override fun verifyGain() {
        if (AudioPolicy.checkInput(channels, inputDb, effect::getInputGainByChannelIndex,
                effect::setInputGainAllChannelsTo)) repairs++
    }
    override fun diagnostic(): String {
        val gains = runCatching { (0 until channels).joinToString(" / ") { "${effect.getInputGainByChannelIndex(it)} dB" } }
            .getOrDefault("indisponible")
        return "${super.diagnostic()}\nEntrée lue : $gains • corrections : $repairs"
    }
}

@TargetApi(28)
internal object LinearConfiguration {
    fun validate(config: DynamicsProcessing.Config, channelCount: Int = 2, inputDb: Float = 0f) {
        check(channelCount in 1..32) { "Nombre de canaux invalide" }
        check(config.isPreEqInUse && config.preEqBandCount == AudioPolicy.centers.size &&
            !config.isMbcInUse && !config.isPostEqInUse && !config.isLimiterInUse) { "Configuration fidèle rejetée" }
        for (channel in 0 until channelCount) {
            check(config.getPreEqByChannelIndex(channel).isEnabled) { "Pré-EQ désactivé" }
            check(kotlin.math.abs(config.getInputGainByChannelIndex(channel) - inputDb) < 0.01f) { "Gain général inattendu" }
            for (band in AudioPolicy.centers.indices) {
                val actual = config.getPreEqBandByChannelIndex(channel, band)
                check(actual.isEnabled && kotlin.math.abs(actual.gain) < 0.01f &&
                    kotlin.math.abs(actual.cutoffFrequency - AudioPolicy.cutoffs[band]) < 1f) { "Bandes fidèles rejetées" }
            }
        }
    }
    fun create(frameMs: Float = AudioPolicy.PRECISE_FRAME_MS, inputDb: Float = 0f): DynamicsProcessing.Config {
        val preEq = DynamicsProcessing.Eq(true, true, AudioPolicy.centers.size)
        for (i in AudioPolicy.centers.indices) preEq.setBand(i, DynamicsProcessing.EqBand(true, AudioPolicy.cutoffs[i], 0f))
        return DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
            true, AudioPolicy.centers.size, false, 0, false, 0, false)
            .setPreferredFrameDuration(frameMs)
            .setInputGainAllChannelsTo(inputDb).setPreEqAllChannelsTo(preEq).build()
    }
}
