package com.maisolo.octoeqtv

import android.app.Activity
import android.app.AlertDialog
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin

/** Probe contains only 1 kHz. A final deliberate cut there checks that the EQ is audible. */
internal object ReferenceTone {
    const val RATE = 48000
    const val STAGE_MS = 3000L
    const val STAGES = 6
    fun samples(): ShortArray {
        val period = ShortArray(RATE / 1000) { (1000 * sin(2 * PI * it / (RATE / 1000))).roundToInt().toShort() }
        return ShortArray(RATE * 2) { period[(it / 2) % period.size] }
    }
    fun nearest(hz: IntArray, target: Int) =
        hz.indices.minBy { abs(ln(hz[it].toDouble() / target)) }

    fun curve(stage: Int, hz: IntArray, min: Int, max: Int): IntArray {
        val bass = nearest(hz, 62)
        val reference = nearest(hz, 1000)
        require(stage in 0 until STAGES && hz[bass] < 200 && hz[reference] in 600..1600)
        return IntArray(hz.size).apply {
            when (stage) {
                1 -> this[bass] = minOf(max, 300)
                3 -> this[bass] = maxOf(min, -300)
                5 -> this[reference] = maxOf(min, -900)
            }
        }
    }
}

/** Activity-owned, finite, low level. No microphone, focus change or system volume write. */
internal class ListeningTest(private val activity: Activity, private val service: AudioService,
                             private val engine: EqEngine) {
    private val handler = Handler(Looper.getMainLooper())
    private var track: AudioTrack? = null
    private val dialog = AlertDialog.Builder(activity)
        .setTitle("Témoin 1 kHz • volume constant")
        .setMessage("Préparation…")
        .setNegativeButton("Arrêter", null)
        .setOnDismissListener { stop() }.create()

    fun start() {
        try {
            val pcm = ReferenceTone.samples()
            val output = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(ReferenceTone.RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 2).build()
            track = output
            check(output.write(pcm, 0, pcm.size) == pcm.size)
            val loops = (ReferenceTone.STAGES * ReferenceTone.STAGE_MS / 1000).toInt()
            check(output.setLoopPoints(0, ReferenceTone.RATE, loops) == AudioTrack.SUCCESS)
            dialog.show()
            advance(0)
        } catch (_: RuntimeException) { unavailable() }
    }

    private fun advance(stage: Int) {
        val output = track ?: return
        if (!dialog.isShowing || stage == ReferenceTone.STAGES) { stop(); return }
        try {
            val hz = engine.frequencies
            val range = engine.bandLevelRange
            val curve = ReferenceTone.curve(stage, hz, range[0].toInt(), range[1].toInt())
            check(engine.hasControl() && service.preview(engine, curve))
            val band = curve.indexOfFirst { it != 0 }
            val setting = if (band < 0) "Plat" else "${hz[band]} Hz : ${if (curve[band] > 0) "+" else ""}${curve[band] / 100} dB"
            val expected = if (stage == 5) "Contrôle : le son doit baisser maintenant. Si rien ne change, le traitement global est peut-être contourné."
                else "Le son doit rester stable pendant les réglages des graves. Il doit baisser uniquement au dernier essai."
            dialog.setMessage("${stage + 1}/${ReferenceTone.STAGES}  •  $setting\n\n$expected")
            if (stage == 0) output.play()
            handler.postDelayed({ advance(stage + 1) }, ReferenceTone.STAGE_MS)
        } catch (_: RuntimeException) { unavailable() }
    }

    private fun unavailable() {
        stop()
        Toast.makeText(activity, "Test indisponible sur ce moteur ou cette sortie", Toast.LENGTH_LONG).show()
    }
    fun stop() {
        handler.removeCallbacksAndMessages(null)
        val output = track
        track = null
        if (dialog.isShowing) dialog.dismiss()
        if (output != null) {
            runCatching { output.stop() }
            try { output.release() } finally { service.endPreview() }
        }
    }
}
