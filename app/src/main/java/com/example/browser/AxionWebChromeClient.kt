package com.example.browser

import android.os.Message
import android.view.View
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import com.example.security.AdBlockerEngine

/**
 * WebChromeClient that blocks intrusive popup windows and unwanted web permission prompts
 * (notifications, camera, microphone, geolocation) while supporting fullscreen HTML5 video playback.
 */
class AxionWebChromeClient(
    private val adBlocker: AdBlockerEngine,
    private val isAdBlockEnabled: () -> Boolean,
    private val onProgressChangedCallback: (Int) -> Unit,
    private val onTitleChangedCallback: (String) -> Unit,
    private val onPopupBlockedCallback: () -> Unit,
    private val onEnterFullscreen: (View, CustomViewCallback) -> Unit,
    private val onExitFullscreen: () -> Unit
) : WebChromeClient() {

    override fun onProgressChanged(view: WebView?, newProgress: Int) {
        super.onProgressChanged(view, newProgress)
        onProgressChangedCallback(newProgress.coerceIn(0, 100))
    }

    override fun onReceivedTitle(view: WebView?, title: String?) {
        super.onReceivedTitle(view, title)
        if (!title.isNullOrBlank()) {
            onTitleChangedCallback(title)
        }
    }

    /**
     * Traps window.open() and target="_blank" popup attempts so intrusive ad windows
     * never launch new tabs or external browsers.
     */
    override fun onCreateWindow(
        view: WebView?,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: Message?
    ): Boolean {
        if (isAdBlockEnabled()) {
            adBlocker.recordPopupBlocked()
            onPopupBlockedCallback()
            return false
        }

        // Even when ad blocker is disabled, keep legitimate links in the same WebView
        val hitTest = view?.hitTestResult
        val url = hitTest?.extra
        if (!url.isNullOrBlank() && url.startsWith("https://")) {
            view.loadUrl(url)
        }
        return false
    }

    /**
     * Denies intrusive web permission prompts (notifications, mic, camera) while allowing
     * standard protected video playback resource only if requested explicitly.
     */
    override fun onPermissionRequest(request: PermissionRequest?) {
        val req = request ?: return
        val allowed = req.resources.filter { it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }
        if (allowed.isNotEmpty() && allowed.size == req.resources.size) {
            req.grant(allowed.toTypedArray())
        } else {
            req.deny()
        }
    }

    override fun onGeolocationPermissionsShowPrompt(
        origin: String?,
        callback: GeolocationPermissions.Callback?
    ) {
        callback?.invoke(origin, false, false)
    }

    override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
        if (view != null && callback != null) {
            onEnterFullscreen(view, callback)
        } else {
            super.onShowCustomView(view, callback)
        }
    }

    override fun onHideCustomView() {
        onExitFullscreen()
        super.onHideCustomView()
    }
}
