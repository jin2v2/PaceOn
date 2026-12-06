package com.isixs.paceon.watch.health

import org.junit.Assert.*
import org.junit.Test

class RunStartGateTest {
    @Test fun `schedule requires preparation and readiness`() {
        val gate = RunStartGate()
        assertFalse(gate.schedule("run", 4000, 1000))
        gate.prepare("run")
        assertFalse(gate.schedule("run", 4000, 1000))
        gate.ready("run")
        assertTrue(gate.schedule("run", 4000, 1000))
    }
    @Test fun `foreign expired and excessive future schedules are rejected`() {
        val gate = RunStartGate().apply { prepare("run"); ready("run") }
        assertFalse(gate.schedule("other", 4000, 1000))
        assertFalse(gate.schedule("run", 999, 1000))
        assertFalse(gate.schedule("run", 50000, 1000))
    }
    @Test fun `same schedule is idempotent and start is issued only once at deadline`() {
        val gate = RunStartGate().apply { prepare("run"); ready("run") }
        repeat(50) { assertTrue(gate.schedule("run", 4000, 1000)) }
        assertFalse(gate.schedule("run", 5000, 1000))
        assertFalse(gate.issueStart("run", 3999))
        assertTrue(gate.issueStart("run", 4000))
        assertFalse(gate.issueStart("run", 5000))
    }
    @Test fun `cancelled preparation cannot start or accept stale scheduling`() {
        val gate = RunStartGate().apply { prepare("run"); ready("run"); schedule("run", 4000, 1000) }
        assertFalse(gate.cancel("foreign"))
        assertTrue(gate.cancel("run"))
        assertFalse(gate.issueStart("run", 5000))
        assertFalse(gate.schedule("run", 6000, 5000))
    }
    @Test fun `an issued measurement cannot be discarded as mere preparation`() {
        val gate = RunStartGate().apply { prepare("run"); ready("run"); schedule("run", 4000, 1000) }
        assertTrue(gate.issueStart("run", 4000))
        assertFalse(gate.cancel("run"))
    }
}
