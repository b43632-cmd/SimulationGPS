package com.example.mocklocation

enum class MockPhase { STOPPED, STARTING, RUNNING, STOPPING, ERROR }
data class MockStatus(
    val phase: MockPhase = MockPhase.STOPPED,
    val target: Coordinates? = null,
    val detail: String = ""
)

interface MockBackend {
    fun install()
    /** Must throw if no provider accepts the coordinates. */
    fun push(target: Coordinates)
    /** Must try every installed provider, even if one removal fails. */
    fun clear()
}

/** Called on the service main looper: start, tick and stop cannot race one another. */
class MockSession(private val backend: MockBackend, private val onStatus: (MockStatus) -> Unit) {
    var status = MockStatus()
        private set

    fun start(target: Coordinates) {
        publish(MockStatus(MockPhase.STARTING, target))
        try {
            require(target.isValid) { "經緯度超出有效範圍" }
            backend.clear()
            backend.install()
            backend.push(target)
            // A successful start requires an actual successful location write.
            publish(MockStatus(MockPhase.RUNNING, target))
        } catch (e: Exception) {
            fail(e)
        }
    }

    fun tick() {
        if (status.phase != MockPhase.RUNNING) return
        try {
            backend.push(requireNotNull(status.target))
        } catch (e: Exception) {
            fail(e)
        }
    }

    fun stop() {
        publish(status.copy(phase = MockPhase.STOPPING))
        try {
            backend.clear()
            publish(MockStatus())
        } catch (e: Exception) {
            publish(status.copy(phase = MockPhase.ERROR, detail = e.message ?: "無法停止定位"))
        }
    }

    private fun fail(error: Exception) {
        var detail = error.message ?: "定位服務發生錯誤"
        try {
            backend.clear()
        } catch (cleanup: Exception) {
            detail += "；" + (cleanup.message ?: "無法清除模擬定位")
        }
        publish(status.copy(phase = MockPhase.ERROR, detail = detail))
    }

    private fun publish(next: MockStatus) {
        status = next
        onStatus(next)
    }
}
