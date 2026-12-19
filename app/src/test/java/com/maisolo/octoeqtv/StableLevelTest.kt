package com.maisolo.octoeqtv

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class StableLevelTest {
    @Test fun relativeBoostsNeverActivatePositiveGainCorrectionOrMoveOtherBands() {
        for (min in listOf(-1500, -1200, -600, -300, -200)) {
            val curve = AudioPolicy.CutOnly(min, 1500)
            val base = IntArray(5) { curve.nativeLevel(0) }
            assertTrue(base.all { it in min until 0 })
            for (index in base.indices) {
                for (level in listOf(300, -300, 200, -1200, 0, 600)) {
                    val hardware = IntArray(5) { curve.nativeLevel(if (it == index) level else 0) }
                    assertTrue(hardware.all { it in min..0 })
                    assertEquals(level.coerceIn(curve.min, curve.max), hardware[index] - base[index])
                    for (other in base.indices) if (other != index) assertEquals(base[other], hardware[other])
                }
            }
        }
    }

    @Test fun neverApplyUnrequestedMakeupGainAndRepairDriftOnEitherChannel() {
        for (target in listOf(0f, -6f)) {
            val channels = floatArrayOf(target, target)
            var writes = 0
            fun checkGain() = AudioPolicy.checkInput(2, target, channels::get) { db ->
                writes++
                channels.fill(db)
            }
            repeat(8) { assertFalse(checkGain()) }
            assertEquals(0, writes)
            channels[1] -= 1.5f
            assertTrue(checkGain())
            assertArrayEquals(floatArrayOf(target, target), channels, 0f)
            assertFalse(checkGain())
            assertEquals(1, writes)
        }
    }

    @Test fun rejectIgnoredCorrectionAfterOneAttempt() {
        var attempts = 0
        assertThrows(IllegalStateException::class.java) {
            AudioPolicy.checkInput(2, 0f, { -4f }) { attempts++ }
        }
        assertEquals(1, attempts)
    }

    @Test fun changingEqDoesNotKeepRewritingHardwareBassAndSurround() {
        val control = AudioPolicy.Strength()
        val writes = mutableListOf<Int>()
        fun apply(value: Int) = control.apply(value) { writes.add(it.toInt()) }
        repeat(10) { apply(500) }
        apply(600)
        control.invalidate()
        apply(600)
        assertEquals(listOf(500, 600, 600), writes)
    }

    @Test fun migrateModesWithoutMixingThreeCalibrationCurves() {
        assertEquals(EngineMode.PRECISE, EngineMode.from(null, true))
        assertEquals(EngineMode.LEGACY, EngineMode.from(null, false))
        assertEquals(EngineMode.SAFE, EngineMode.from("SAFE", false))
        assertEquals("band_2", AudioPolicy.key(false, 2))
        assertEquals("linear_band_2", AudioPolicy.key(true, 2))
        assertEquals("fixed_band_2", AudioPolicy.key(false, 2, true))
    }

    @Test fun probeLeavesReferenceUntouchedUntilAudibleControlStep() {
        for (hz in listOf(AudioPolicy.centers, intArrayOf(60, 230, 910, 3600, 14000))) {
            val ref = ReferenceTone.nearest(hz, 1000)
            val bass = ReferenceTone.nearest(hz, 62)
            val steps = (0 until ReferenceTone.STAGES).map { ReferenceTone.curve(it, hz, -1200, 300) }
            assertEquals(listOf(0, 300, 0, -300, 0, 0), steps.map { it[bass] })
            assertEquals(listOf(0, 0, 0, 0, 0, -900), steps.map { it[ref] })
            assertTrue(steps.all { it.count { level -> level != 0 } <= 1 })
        }
    }

    @Test fun referenceIsLowLevelStereoAndContainsNoSignificantBass() {
        val pcm = ReferenceTone.samples()
        assertEquals(2 * ReferenceTone.RATE, pcm.size)
        assertTrue(pcm.indices.step(2).all { pcm[it] == pcm[it + 1] && abs(pcm[it].toInt()) <= 1000 })
        fun amplitude(hz: Int): Double {
            var real = 0.0
            var imag = 0.0
            for (i in 0 until ReferenceTone.RATE) {
                val angle = 2 * PI * i * hz / ReferenceTone.RATE
                real += pcm[i * 2] * cos(angle)
                imag += pcm[i * 2] * sin(angle)
            }
            return 2 * hypot(real, imag) / ReferenceTone.RATE
        }
        assertEquals(1000.0, amplitude(1000), 1.0)
        for (hz in listOf(31, 60, 62, 125, 250)) assertTrue(amplitude(hz) < 0.1)
    }
}
