package com.example.mocklocation

import org.junit.Assert.*
import org.junit.Test

class ProviderMockBackendTest {
    private class FakeAccess : MockProviderAccess {
        var locationOn = true
        val calls = mutableListOf<String>()
        val owned = mutableSetOf<String>()
        val rejectAdd = mutableSetOf<String>()
        val rejectEnable = mutableSetOf<String>()
        val rejectPush = mutableSetOf<String>()
        val rejectRemove = mutableSetOf<String>()
        override fun isLocationEnabled() = locationOn
        override fun add(provider: String) {
            calls.add("add:$provider")
            if (provider in rejectAdd) throw SecurityException("vendor refused add $provider")
            owned.add(provider)
        }
        override fun enable(provider: String) {
            calls.add("enable:$provider")
            if (provider in rejectEnable) throw IllegalStateException("vendor refused enable $provider")
        }
        override fun push(provider: String, target: Coordinates) {
            calls.add("push:$provider")
            if (provider in rejectPush) throw SecurityException("vendor refused push $provider")
        }
        override fun remove(provider: String) {
            calls.add("remove:$provider")
            // Simulate a device that refuses to remove a real/non-owned provider.
            if (provider !in owned || provider in rejectRemove) {
                throw SecurityException("vendor refused removal $provider")
            }
            owned.remove(provider)
        }
        override fun diagnostics() = "AppOps=allowed; Android 16"
    }

    @Test fun canStartWhenRemovingRealProvidersWouldBeRejected() {
        val access = FakeAccess()
        val session = MockSession(ProviderMockBackend(access)) {}
        session.start(Coordinates(25.0, 121.0))
        assertEquals(MockPhase.RUNNING, session.status.phase)
        assertFalse(access.calls.any { it.startsWith("remove:") })
        assertEquals(setOf("gps", "network", "fused"), access.owned)
        assertEquals(3, access.calls.count { it.startsWith("push:") })
    }

    @Test fun allCreationFailuresReportRealErrorsAndAppOpsInsteadOfBlamingSettings() {
        val access = FakeAccess().apply { rejectAdd.addAll(listOf("gps", "network", "fused")) }
        val session = MockSession(ProviderMockBackend(access)) {}
        session.start(Coordinates(25.0, 121.0))
        assertEquals(MockPhase.ERROR, session.status.phase)
        assertTrue(session.status.detail.contains("gps／建立：SecurityException"))
        assertTrue(session.status.detail.contains("vendor refused add gps"))
        assertTrue(session.status.detail.contains("network／建立"))
        assertTrue(session.status.detail.contains("fused／建立"))
        assertTrue(session.status.detail.contains("AppOps=allowed"))
        assertFalse(access.calls.any { it.startsWith("remove:") })
    }

    @Test fun enableFailureCleansUpEverySuccessfullyAddedProvider() {
        val access = FakeAccess().apply { rejectEnable.addAll(listOf("gps", "network", "fused")) }
        val session = MockSession(ProviderMockBackend(access)) {}
        session.start(Coordinates(25.0, 121.0))
        assertEquals(MockPhase.ERROR, session.status.phase)
        assertTrue(session.status.detail.contains("gps／啟用：IllegalStateException"))
        assertTrue(access.owned.isEmpty())
        assertEquals(3, access.calls.count { it.startsWith("remove:") })
        assertFalse(access.calls.any { it.startsWith("push:") })
    }

    @Test fun unsupportedProvidersDoNotPreventWorkingGps() {
        val access = FakeAccess().apply { rejectAdd.addAll(listOf("network", "fused")) }
        val session = MockSession(ProviderMockBackend(access)) {}
        session.start(Coordinates(25.0, 121.0))
        assertEquals(MockPhase.RUNNING, session.status.phase)
        assertEquals(listOf("push:gps"), access.calls.filter { it.startsWith("push:") })
        session.stop()
        assertEquals(listOf("remove:gps"), access.calls.filter { it.startsWith("remove:") })
        assertEquals(MockPhase.STOPPED, session.status.phase)
    }

    @Test fun disabledProviderIsNeverUsedForLocationWrites() {
        val access = FakeAccess().apply { rejectEnable.add("network") }
        val session = MockSession(ProviderMockBackend(access)) {}
        session.start(Coordinates(25.0, 121.0))
        assertEquals(MockPhase.RUNNING, session.status.phase)
        assertFalse(access.calls.contains("push:network"))
        session.stop()
        assertTrue(access.calls.contains("remove:network"))
    }

    @Test fun failedCleanupDoesNotSkipOthersAndCanBeRetried() {
        val access = FakeAccess()
        val backend = ProviderMockBackend(access)
        backend.install()
        access.rejectRemove.add("gps")
        val error = assertThrows(IllegalStateException::class.java) { backend.clear() }
        assertTrue(error.message!!.contains("gps／移除：SecurityException"))
        assertEquals(setOf("gps"), access.owned)
        assertTrue(access.calls.contains("remove:network"))
        assertTrue(access.calls.contains("remove:fused"))
        access.rejectRemove.clear()
        backend.clear()
        assertTrue(access.owned.isEmpty())
    }

    @Test fun failedWritesReportTheStageAndOriginalCauseAndStopTheSession() {
        val access = FakeAccess()
        val session = MockSession(ProviderMockBackend(access)) {}
        session.start(Coordinates(25.0, 121.0))
        access.rejectPush.addAll(listOf("gps", "network", "fused"))
        session.tick()
        assertEquals(MockPhase.ERROR, session.status.phase)
        assertTrue(session.status.detail.contains("gps／送出座標：SecurityException"))
        assertTrue(session.status.detail.contains("vendor refused push gps"))
        assertTrue(access.owned.isEmpty())
        val callsAfterFailure = access.calls.toList()
        session.tick()
        assertEquals(callsAfterFailure, access.calls)
    }

    @Test fun oneSuccessfulWriteIsEnoughButNoSuccessIsNot() {
        val access = FakeAccess().apply { rejectPush.addAll(listOf("network", "fused")) }
        val session = MockSession(ProviderMockBackend(access)) {}
        session.start(Coordinates(25.0, 121.0))
        assertEquals(MockPhase.RUNNING, session.status.phase)
        access.rejectPush.add("gps")
        session.tick()
        assertEquals(MockPhase.ERROR, session.status.phase)
    }

    @Test fun locationOffIsReportedSeparatelyWithoutCallingProviders() {
        val access = FakeAccess().apply { locationOn = false }
        val session = MockSession(ProviderMockBackend(access)) {}
        session.start(Coordinates(25.0, 121.0))
        assertEquals(MockPhase.ERROR, session.status.phase)
        assertTrue(session.status.detail.contains("手機定位已關閉"))
        assertTrue(access.calls.isEmpty())
    }

    @Test fun restartingCleansOnlyOwnedProvidersAndReinstallsThem() {
        val access = FakeAccess()
        val session = MockSession(ProviderMockBackend(access)) {}
        session.start(Coordinates(25.0, 121.0))
        session.start(Coordinates(22.0, 120.0))
        assertEquals(MockPhase.RUNNING, session.status.phase)
        assertEquals(3, access.calls.count { it.startsWith("remove:") })
        assertEquals(6, access.calls.count { it.startsWith("add:") })
        assertEquals(Coordinates(22.0, 120.0), session.status.target)
    }
}
