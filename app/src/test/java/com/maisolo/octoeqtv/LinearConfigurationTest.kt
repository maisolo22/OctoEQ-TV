package com.maisolo.octoeqtv

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class LinearConfigurationTest {
    @Test fun faithfulEngineHasNoCompressionLimiterOrAutomaticInputAttenuation() {
        val config = LinearConfiguration.create()
        LinearConfiguration.validate(config)
        assertTrue(config.isPreEqInUse)
        assertFalse(config.isMbcInUse)
        assertFalse(config.isPostEqInUse)
        assertFalse(config.isLimiterInUse)
        assertEquals(10, config.preEqBandCount)
        for (channel in 0 until 2) {
            assertEquals(0f, config.getInputGainByChannelIndex(channel), 0f)
            val eq = config.getPreEqByChannelIndex(channel)
            for (i in AudioPolicy.centers.indices) {
                assertTrue(eq.getBand(i).isEnabled)
                assertEquals(0f, eq.getBand(i).gain, 0f)
                assertEquals(AudioPolicy.cutoffs[i], eq.getBand(i).cutoffFrequency, 0f)
            }
        }
    }
    @Test(expected = IllegalStateException::class)
    fun rejectAnOemConfigWithUnexpectedGlobalAttenuation() {
        val config = LinearConfiguration.create()
        config.setInputGainAllChannelsTo(-6f)
        LinearConfiguration.validate(config)
    }

    @Test fun frameResolvesLowBandsAndReserveDoesNotFollowEdits() {
        for (gain in listOf(0f, AudioPolicy.SAFE_INPUT_DB)) {
            val config = LinearConfiguration.create(inputDb = gain)
            LinearConfiguration.validate(config, inputDb = gain)
            for (rate in listOf(44100, 48000)) {
                val desired = (config.preferredFrameDuration * rate / 1000).toInt()
                val size = Integer.highestOneBit(desired - 1) * 2
                assertTrue("AOSP bin width must resolve 31 and 62 Hz", rate.toDouble() / size <= 12.0)
            }
            for (value in listOf(3f, -3f, 0f)) {
                val band = config.getPreEqBandByChannelIndex(0, 1)
                band.gain = value
                config.setPreEqBandAllChannelsTo(1, band)
                for (channel in 0..1) {
                    assertEquals(gain, config.getInputGainByChannelIndex(channel), 0f)
                    for (index in AudioPolicy.centers.indices) {
                        assertEquals(if (index == 1) value else 0f,
                            config.getPreEqBandByChannelIndex(channel, index).gain, 0f)
                    }
                }
            }
        }
    }
}
