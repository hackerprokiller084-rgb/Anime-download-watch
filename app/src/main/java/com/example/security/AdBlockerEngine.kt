package com.example.security

import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

data class ShieldStats(
    val blockedAds: Int = 0,
    val blockedPopups: Int = 0,
    val blockedRedirects: Int = 0
) {
    val totalBlocked: Int get() = blockedAds + blockedPopups + blockedRedirects
}

sealed interface NavigationDecision {
    data object Allow : NavigationDecision
    data class BlockAdDomain(val host: String) : NavigationDecision
    data class BlockSuspiciousRedirect(val host: String) : NavigationDecision
    data class BlockExternalScheme(val scheme: String) : NavigationDecision
    data class BlockInsecureScheme(val scheme: String) : NavigationDecision
}

/**
 * Browser-level ad, popup, and redirect protection engine.
 * Protects HelloAnime browsing while blocking intrusive ads, popups,
 * malicious redirects, and automatic external app/browser launches.
 */
class AdBlockerEngine {

    private val _stats = MutableStateFlow(ShieldStats())
    val stats: StateFlow<ShieldStats> = _stats.asStateFlow()

    /** Checks whether [host] belongs to the primary HelloAnime site. */
    fun isProtectedHost(host: String?): Boolean {
        val normalized = normalizeHost(host) ?: return false
        return normalized == AdBlockFilterList.PRIMARY_DOMAIN ||
            normalized.endsWith(".${AdBlockFilterList.PRIMARY_DOMAIN}") ||
            AdBlockFilterList.protectedHosts.contains(normalized)
    }

    /** Checks whether [host] matches any blocked ad/tracker domain or subdomain. */
    fun isBlockedDomain(host: String?): Boolean {
        val normalized = normalizeHost(host) ?: return false
        if (isProtectedHost(normalized)) return false

        if (AdBlockFilterList.blockedDomains.contains(normalized)) return true

        // Walk parent domains: e.g., a.b.doubleclick.net -> b.doubleclick.net -> doubleclick.net
        var dotIndex = normalized.indexOf('.')
        while (dotIndex != -1 && dotIndex < normalized.length - 1) {
            val parent = normalized.substring(dotIndex + 1)
            if (AdBlockFilterList.blockedDomains.contains(parent)) {
                return true
            }
            dotIndex = normalized.indexOf('.', dotIndex + 1)
        }
        return false
    }

    /**
     * Evaluates a sub-resource request (scripts, iframes, tracking pixels, ad beacons).
     * Never blocks primary HelloAnime resources or direct legitimate video streams.
     */
    fun shouldBlockSubresource(
        url: String?,
        adBlockEnabled: Boolean
    ): Boolean {
        if (!adBlockEnabled || url.isNullOrBlank()) return false
        val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val host = normalizeHost(parsed.host) ?: return false

        // Never block the primary website
        if (isProtectedHost(host)) return false

        // Check blocked domain list first
        if (isBlockedDomain(host)) {
            recordAdBlocked()
            return true
        }

        // Preserve legitimate media assets from non-blocked CDNs
        val path = parsed.path.orEmpty().lowercase(Locale.US)
        val ext = path.substringAfterLast('.', "")
        if (ext in AdBlockFilterList.legitimateMediaExtensions) {
            return false
        }

        // Check suspicious third-party ad URL signatures
        if (AdBlockFilterList.suspiciousAdUrlPatterns.any { it.containsMatchIn(url) }) {
            recordAdBlocked()
            return true
        }

        return false
    }

    /**
     * Evaluates main-frame navigation requests inside WebViewClient.shouldOverrideUrlLoading.
     * Prevents automatic external browser/app launches, ad redirects, and unsafe schemes.
     */
    fun evaluateNavigation(
        targetUrl: String?,
        currentPageUrl: String?,
        hasUserGesture: Boolean,
        isRedirect: Boolean,
        adBlockEnabled: Boolean
    ): NavigationDecision {
        if (targetUrl.isNullOrBlank()) return NavigationDecision.BlockInsecureScheme("empty")

        val parsed = runCatching { Uri.parse(targetUrl) }.getOrNull()
            ?: return NavigationDecision.BlockInsecureScheme("invalid")

        val scheme = parsed.scheme?.lowercase(Locale.US).orEmpty()

        // Block external app intents, market links, javascript:, file:, content:, data:
        if (scheme != "https" && scheme != "http") {
            recordRedirectBlocked()
            return NavigationDecision.BlockExternalScheme(scheme.ifEmpty { "unknown" })
        }

        // Reject plaintext HTTP unless upgraded/explicitly safe — enforce HTTPS security
        if (scheme == "http") {
            recordRedirectBlocked()
            return NavigationDecision.BlockInsecureScheme("http")
        }

        val targetHost = normalizeHost(parsed.host)
            ?: return NavigationDecision.BlockInsecureScheme("missing-host")

        // Always allow HelloAnime main site navigation
        if (isProtectedHost(targetHost)) {
            return NavigationDecision.Allow
        }

        if (!adBlockEnabled) {
            return NavigationDecision.Allow
        }

        // Block known advertising / tracking / popunder domains
        if (isBlockedDomain(targetHost)) {
            recordRedirectBlocked()
            return NavigationDecision.BlockAdDomain(targetHost)
        }

        // Block unprompted cross-origin redirects without user gesture (classic popunder/hijack)
        val currentHost = currentPageUrl?.let { runCatching { Uri.parse(it).host }.getOrNull() }
            ?.let(::normalizeHost)

        val isCrossOrigin = currentHost != null &&
            targetHost != currentHost &&
            !targetHost.endsWith(".$currentHost")

        if (isCrossOrigin && !hasUserGesture && isRedirect) {
            // Allow if it looks like a legitimate direct media stream/download
            if (!UrlAndMediaValidator.isProbableMediaUrl(targetUrl)) {
                recordRedirectBlocked()
                return NavigationDecision.BlockSuspiciousRedirect(targetHost)
            }
        }

        // Block suspicious ad query/path redirects
        if (AdBlockFilterList.suspiciousAdUrlPatterns.any { it.containsMatchIn(targetUrl) }) {
            recordRedirectBlocked()
            return NavigationDecision.BlockSuspiciousRedirect(targetHost)
        }

        return NavigationDecision.Allow
    }

    fun recordAdBlocked() {
        _stats.update { it.copy(blockedAds = it.blockedAds + 1) }
    }

    fun recordPopupBlocked() {
        _stats.update { it.copy(blockedPopups = it.blockedPopups + 1) }
    }

    fun recordRedirectBlocked() {
        _stats.update { it.copy(blockedRedirects = it.blockedRedirects + 1) }
    }

    fun resetStats() {
        _stats.value = ShieldStats()
    }

    private fun normalizeHost(host: String?): String? {
        val trimmed = host?.trim()?.lowercase(Locale.US)?.trimEnd('.')
        return if (trimmed.isNullOrBlank()) null else trimmed
    }
}
