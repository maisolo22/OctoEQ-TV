package com.maisolo.octoeqtv

import android.media.audiofx.AudioEffect
import android.media.audiofx.Virtualizer

internal const val TV_TRIAL = "precise_surround_tv"

internal data class SurroundRequest(val level: Int, val tv: Boolean) {
    companion object {
        fun forMode(mode: EngineMode, enabled: Boolean, preview: Boolean, level: Int, tv: Boolean): SurroundRequest {
            if (!enabled || preview || mode.surroundKey == null || level <= 0) return SurroundRequest(0, false)
            return SurroundRequest(level.coerceAtMost(1000), mode == EngineMode.PRECISE && tv)
        }
    }
}

internal interface SurroundDriver {
    val adjustable: Boolean
    fun hasControl(): Boolean
    fun strength(value: Short)
    fun enable(on: Boolean)
    fun route(tv: Boolean): Boolean
    fun status(): String
    fun release()
}

@Suppress("DEPRECATION")
internal class AndroidSurround(session: Int, onControl: () -> Unit) : SurroundDriver {
    private val effect = Virtualizer(0, session)
    override val adjustable: Boolean
    init {
        try {
            adjustable = effect.strengthSupported
            effect.setControlStatusListener { _, _ -> onControl() }
        } catch (e: RuntimeException) {
            effect.release()
            throw e
        }
    }
    override fun hasControl() = effect.hasControl()
    override fun strength(value: Short) = effect.setStrength(value)
    override fun enable(on: Boolean) {
        if (effect.enabled != on) check(effect.setEnabled(on) == AudioEffect.SUCCESS)
    }
    override fun route(tv: Boolean): Boolean {
        if (!tv) return effect.forceVirtualizationMode(Virtualizer.VIRTUALIZATION_MODE_AUTO)
        // A few TVs only expose a headphone algorithm. Try it only on explicit opt-in.
        val speakers = try { effect.forceVirtualizationMode(Virtualizer.VIRTUALIZATION_MODE_TRANSAURAL) }
            catch (_: UnsupportedOperationException) { false }
        return speakers || effect.forceVirtualizationMode(Virtualizer.VIRTUALIZATION_MODE_BINAURAL)
    }
    override fun status(): String {
        val mode = when (effect.virtualizationMode) {
            Virtualizer.VIRTUALIZATION_MODE_BINAURAL -> "Binaural"
            Virtualizer.VIRTUALIZATION_MODE_TRANSAURAL -> "Enceintes"
            else -> return "Inactif sur cette sortie"
        }
        val level = if (adjustable) "${effect.roundedStrength.toInt() / 10} %" else "intensité fixe"
        return "$mode • $level"
    }
    override fun release() {
        runCatching { effect.setControlStatusListener(null) }
        effect.release()
    }
}

/** One optional effect per session. At zero, including the volume test, it is detached. */
internal class Surround(private val createDriver: (() -> Unit) -> SurroundDriver, private val refresh: () -> Unit) {
    private var driver: SurroundDriver? = null
    private var previous: SurroundRequest? = null
    private var trial = false
    private var generation = 0
    private var note: String? = null
    val fixed: Boolean get() = driver?.adjustable == false

    fun status(): String {
        note?.let { return it }
        val current = driver ?: return "Désactivé"
        return try {
            if (current.hasControl()) current.status() else "Contrôle indisponible"
        } catch (_: RuntimeException) { "État non communiqué" }
    }

    fun apply(request: SurroundRequest) {
        if (previous == request) return // EQ band changes must not touch the virtualizer.
        note = null
        if (request.level == 0) {
            close()
            previous = request
            return
        }
        try {
            val activeGeneration = generation
            val current = driver ?: createDriver {
                if (activeGeneration == generation) {
                    previous = null
                    refresh()
                }
            }.also { driver = it }
            if (!current.hasControl()) {
                note = "Contrôle indisponible"
            } else {
                if (current.adjustable) current.strength(request.level.toShort())
                current.enable(true)
                if (request.tv != trial || (request.tv && previous == null)) {
                    if (current.route(request.tv)) {
                        trial = request.tv
                    } else {
                        close()
                        note = if (request.tv) "Essai TV refusé • choisir Auto" else "Retour en Auto refusé"
                    }
                }
            }
        } catch (_: RuntimeException) {
            close()
            note = "Surround indisponible • EQ conservé"
        }
        previous = request
    }

    fun close() {
        generation++
        val current = driver
        driver = null
        previous = null
        if (current != null) {
            if (runCatching { current.hasControl() }.getOrDefault(false)) {
                runCatching { current.enable(false) }
                if (trial) runCatching { current.route(false) }
            }
            runCatching { current.release() }
        }
        trial = false
    }
}
