package com.maisolo.octoeqtv

import org.junit.Assert.*
import org.junit.Test

class SurroundTest {
    private class Fake(override val adjustable: Boolean = true) : SurroundDriver {
        val calls = mutableListOf<String>()
        var granted = true
        var refused = false
        var report = "Inactif sur cette sortie"
        override fun hasControl() = granted
        override fun strength(value: Short) { calls.add("level:$value") }
        override fun enable(on: Boolean) { calls.add("enabled:$on") }
        override fun route(tv: Boolean): Boolean { calls.add("tv:$tv"); return !refused }
        override fun status() = report
        override fun release() { calls.add("release") }
    }

    private fun request(level: Int, tv: Boolean = false, enabled: Boolean = true, preview: Boolean = false) =
        SurroundRequest.forMode(EngineMode.PRECISE, enabled, preview, level, tv)

    @Test fun zeroDoesNotAttachAndBandEditsDoNotResendSurround() {
        var opens = 0
        val driver = Fake()
        val fx = Surround({ opens++; driver }, {})
        fx.apply(request(0, true))
        assertEquals(0, opens)
        repeat(20) { fx.apply(request(200)) }
        assertEquals(1, opens)
        assertEquals(listOf("level:200", "enabled:true"), driver.calls)
        assertEquals("Inactif sur cette sortie", fx.status())
        fx.apply(request(0))
        assertEquals(listOf("enabled:false", "release"), driver.calls.takeLast(2))
    }

    @Test fun independentStorageAndOutputSelection() {
        assertNotEquals(EngineMode.LEGACY.surroundKey, EngineMode.PRECISE.surroundKey)
        assertEquals("surround", EngineMode.LEGACY.surroundKey)
        for (mode in listOf(EngineMode.VIDEO, EngineMode.SAFE, EngineMode.FIXED)) {
            assertEquals(request(0), SurroundRequest.forMode(mode, true, false, 600, true))
        }
        assertEquals(request(600), SurroundRequest.forMode(EngineMode.LEGACY, true, false, 600, true))
        assertEquals(SurroundRequest(1000, true), request(2000, true))
    }

    @Test fun listeningTestAndBypassDetachAndRestoreWithoutChangingPreference() {
        val drivers = mutableListOf<Fake>()
        val fx = Surround({ Fake().also { drivers.add(it) } }, {})
        val saved = request(300, tv = true)
        fx.apply(saved)
        fx.apply(request(300, tv = true, preview = true))
        assertEquals(listOf("enabled:false", "tv:false", "release"), drivers.single().calls.takeLast(3))
        fx.apply(saved)
        assertEquals(listOf("level:300", "enabled:true", "tv:true"), drivers.last().calls)
        fx.apply(request(300, tv = true, enabled = false))
        assertEquals("release", drivers.last().calls.last())
        assertEquals(2, drivers.size)
    }

    @Test fun fixedStrengthStillAllowsOnAndOff() {
        val driver = Fake(adjustable = false)
        val fx = Surround({ driver }, {})
        fx.apply(request(100))
        assertTrue(fx.fixed)
        fx.apply(request(0))
        assertEquals(listOf("enabled:true", "enabled:false", "release"), driver.calls)
    }

    @Test fun failureDoesNotInterruptEqOrRepeatOnEachEdit() {
        var attempts = 0
        val unavailable = Surround({ attempts++; throw UnsupportedOperationException() }, {})
        repeat(10) { unavailable.apply(request(300)) }
        assertEquals(1, attempts)
        assertTrue(unavailable.status().contains("indisponible"))
        val driver = Fake().apply { refused = true }
        val fx = Surround({ driver }, {})
        fx.apply(request(300, true))
        assertTrue(fx.status().contains("refusé"))
        assertEquals("release", driver.calls.last())
        fx.apply(request(300))
        assertEquals(driver.report, fx.status())
    }

    @Test fun recoverControlAndOnlyForceModeOnRequest() {
        val driver = Fake().apply { granted = false }
        lateinit var changed: () -> Unit
        val fx = Surround({ callback -> changed = callback; driver }, {})
        fx.apply(request(400))
        assertTrue(driver.calls.isEmpty())
        driver.granted = true
        changed()
        fx.apply(request(400))
        fx.apply(request(400, true))
        fx.apply(request(500, true))
        fx.apply(request(500))
        assertEquals(listOf("tv:true", "tv:false"), driver.calls.filter { it.startsWith("tv:") })
    }
}
