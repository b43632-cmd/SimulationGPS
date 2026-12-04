package com.example.mocklocation

import org.junit.Assert.*
import org.junit.Test

class MockSessionTest {
    private class FakeBackend : MockBackend {
        var installFails = false
        var pushFails = false
        var clearFails = false
        var clears = 0
        var pushes = 0
        var lastTarget: Coordinates? = null
        var duringPush: () -> Unit = {}
        override fun install() { if (installFails) throw SecurityException("未選取模擬位置 APP") }
        override fun push(target: Coordinates) {
            duringPush()
            pushes++
            if (pushFails) throw SecurityException("位置權限已撤銷")
            lastTarget = target
        }
        override fun clear() {
            clears++
            if (clearFails) throw IllegalStateException("清理失敗")
        }
    }

    @Test fun runningIsReportedOnlyAfterFirstSuccessfulWrite() {
        val backend = FakeBackend()
        val history = mutableListOf<MockStatus>()
        val session = MockSession(backend, history::add)
        backend.duringPush = { assertEquals(MockPhase.STARTING, session.status.phase) }
        session.start(Coordinates(25.0, 121.0))
        assertEquals(listOf(MockPhase.STARTING, MockPhase.RUNNING), history.map { it.phase })
        assertEquals(1, backend.pushes)
    }

    @Test fun setupFailureNeverClaimsRunningAndCleansUp() {
        val backend = FakeBackend().apply { installFails = true }
        val history = mutableListOf<MockStatus>()
        val session = MockSession(backend, history::add)
        session.start(Coordinates(25.0, 121.0))
        assertEquals(MockPhase.ERROR, session.status.phase)
        assertFalse(history.any { it.phase == MockPhase.RUNNING })
        assertEquals(0, backend.pushes)
        assertEquals(2, backend.clears)
    }

    @Test fun firstWriteFailureNeverClaimsRunning() {
        val backend = FakeBackend().apply { pushFails = true }
        val history = mutableListOf<MockStatus>()
        val session = MockSession(backend, history::add)
        session.start(Coordinates(25.0, 121.0))
        assertEquals(MockPhase.ERROR, session.status.phase)
        assertFalse(history.any { it.phase == MockPhase.RUNNING })
    }

    @Test fun runtimePermissionLossChangesStatusAndStopsFurtherWrites() {
        val backend = FakeBackend()
        val session = MockSession(backend) {}
        session.start(Coordinates(25.0, 121.0))
        backend.pushFails = true
        session.tick()
        assertEquals(MockPhase.ERROR, session.status.phase)
        assertTrue(session.status.detail.contains("位置權限"))
        session.tick()
        assertEquals(2, backend.pushes)
    }

    @Test fun stopCleansUpAndSubsequentTicksDoNotWrite() {
        val backend = FakeBackend()
        val history = mutableListOf<MockStatus>()
        val session = MockSession(backend, history::add)
        session.start(Coordinates(25.0, 121.0))
        session.stop()
        session.tick()
        assertEquals(listOf(MockPhase.STOPPING, MockPhase.STOPPED), history.takeLast(2).map { it.phase })
        assertEquals(1, backend.pushes)
        assertNull(session.status.target)
    }

    @Test fun cleanupFailureDoesNotClaimStopped() {
        val backend = FakeBackend()
        val session = MockSession(backend) {}
        session.start(Coordinates(25.0, 121.0))
        backend.clearFails = true
        session.stop()
        assertEquals(MockPhase.ERROR, session.status.phase)
        assertTrue(session.status.detail.contains("清理失敗"))
    }

    @Test fun repeatedStartUsesNewCoordinatesAndCanRecoverFromFailure() {
        val backend = FakeBackend().apply { pushFails = true }
        val session = MockSession(backend) {}
        session.start(Coordinates(25.0, 121.0))
        backend.pushFails = false
        val newTarget = Coordinates(22.0, 120.0)
        session.start(newTarget)
        session.tick()
        assertEquals(MockPhase.RUNNING, session.status.phase)
        assertEquals(newTarget, backend.lastTarget)
    }

    @Test fun invalidTargetNeverReachesProvider() {
        val backend = FakeBackend()
        val session = MockSession(backend) {}
        session.start(Coordinates(Double.NaN, 121.0))
        assertEquals(MockPhase.ERROR, session.status.phase)
        assertEquals(0, backend.pushes)
    }
}
