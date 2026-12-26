package com.bitchord.app.data

import com.metrolist.innertubex.extraction.PoTokenResult
import com.metrolist.innertubex.extraction.TokenProvider
import com.metrolist.innertubex.extraction.TokenProviderCapabilities

/**
 * Clean hook interface for optional on-device WebView PO-token generation.
 * YouTube Music works out of the box with zero PO-token setup; when a WebView-backed
 * attestation provider is registered via [PoTokenHookManager.register], InnerTubeX
 * automatically uses it for player/streaming requests that require PO tokens.
 */
interface PoTokenProviderHook {
    val capabilities: TokenProviderCapabilities
        get() = TokenProviderCapabilities()

    suspend fun fetchPoToken(
        videoId: String,
        visitorData: String,
        cookie: String? = null,
    ): PoTokenResult?

    suspend fun prewarm(videoId: String? = null) {}

    suspend fun invalidate() {}

    suspend fun close() {}
}

object PoTokenHookManager {
    @Volatile private var activeHook: PoTokenProviderHook? = null

    fun register(hook: PoTokenProviderHook?) {
        activeHook = hook
    }

    fun isRegistered(): Boolean = activeHook != null

    /**
     * Bridges the registered [PoTokenProviderHook] into InnerTubeX's [TokenProvider].
     * Always returns null safely when no hook is registered (default zero-setup mode).
     */
    fun asTokenProvider(): TokenProvider = object : TokenProvider {
        override val capabilities: TokenProviderCapabilities
            get() = activeHook?.capabilities ?: TokenProviderCapabilities()

        override suspend fun getPoToken(
            videoId: String,
            visitorData: String,
            cookie: String?,
        ): PoTokenResult? {
            return activeHook?.let { hook ->
                runCatching { hook.fetchPoToken(videoId, visitorData, cookie) }
                    .getOrNull()
            }
        }

        override suspend fun prewarm(videoId: String?) {
            runCatching { activeHook?.prewarm(videoId) }
        }

        override suspend fun invalidateAttestation() {
            runCatching { activeHook?.invalidate() }
        }

        override suspend fun close() {
            runCatching { activeHook?.close() }
        }
    }
}
