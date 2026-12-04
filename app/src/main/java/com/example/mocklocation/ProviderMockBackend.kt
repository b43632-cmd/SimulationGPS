package com.example.mocklocation

/** Small system boundary so initialization and cleanup can be tested without a device. */
interface MockProviderAccess {
    fun isLocationEnabled(): Boolean
    fun add(provider: String)
    fun enable(provider: String)
    fun push(provider: String, target: Coordinates)
    fun remove(provider: String)
    fun diagnostics(): String
}

class ProviderMockBackend(private val access: MockProviderAccess) : MockBackend {
    private val installed = linkedSetOf<String>()
    private val enabled = linkedSetOf<String>()

    override fun install() {
        check(access.isLocationEnabled()) { "手機定位已關閉。\n${access.diagnostics()}" }
        val failures = mutableListOf<String>()
        for (provider in listOf("gps", "network", "fused")) {
            var stage = "建立"
            try {
                // addTestProvider replaces an existing provider. Removing an unowned/system
                // provider first can fail on OEM builds and must not block creation.
                access.add(provider)
                installed.add(provider)
                stage = "啟用"
                access.enable(provider)
                enabled.add(provider)
            } catch (e: Exception) {
                failures.add(describe(provider, stage, e))
            }
        }
        check(enabled.isNotEmpty()) {
            "沒有可用的模擬定位來源。\n${failures.joinToString("\n")}\n${access.diagnostics()}"
        }
    }

    override fun push(target: Coordinates) {
        check(access.isLocationEnabled()) { "手機定位已關閉，模擬定位已停止。" }
        val failures = mutableListOf<String>()
        var accepted = 0
        for (provider in enabled) {
            try {
                access.push(provider, target)
                accepted++
            } catch (e: Exception) {
                failures.add(describe(provider, "送出座標", e))
            }
        }
        check(accepted > 0) {
            "系統未接受定位座標。\n${failures.joinToString("\n")}\n${access.diagnostics()}"
        }
    }

    override fun clear() {
        enabled.clear()
        val failures = mutableListOf<String>()
        // Only remove providers that this backend successfully added; try every one.
        for (provider in installed.toList()) {
            try {
                access.remove(provider)
                installed.remove(provider)
            } catch (_: IllegalArgumentException) {
                installed.remove(provider) // The provider is already absent.
            } catch (e: Exception) {
                failures.add(describe(provider, "移除", e))
            }
        }
        check(failures.isEmpty()) { "部分模擬定位尚未解除。\n${failures.joinToString("\n")}" }
    }

    private fun describe(provider: String, stage: String, error: Exception): String =
        "$provider／$stage：${error.javaClass.simpleName}: ${error.message ?: "無詳細訊息"}"
}
