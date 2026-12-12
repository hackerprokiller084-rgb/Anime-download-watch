package com.example.browser

import com.example.player.DetectedPlayerType
import com.example.player.VideoQualityOption
import com.example.player.WebPlayerInspectionResult
import org.json.JSONObject

/**
 * Safely inspects active WebView video players and applies genuine quality locking ONLY when
 * a supported JS player API (HLS.js, DASH.js, Shaka, JWPlayer, Video.js) is exposed and the
 * stream is not DRM-protected. Never reloads <video>.src, never fakes locking on unsupported
 * cross-origin iframes, and preserves locked quality across buffering and pause/resume.
 */
object WebPlayerQualityController {

    /**
     * Generates a self-contained, read-only JS probe to identify which player is active on the page.
     */
    fun buildInspectPlayerScript(): String = """
        (function() {
          try {
            var detectedUrls = [];
            function addUrl(u) {
              if (!u || typeof u !== 'string') return;
              var trimmed = u.trim();
              if (trimmed.indexOf('https://') !== 0) return;
              if (trimmed.length > 2048) return;
              var low = trimmed.toLowerCase();
              if (low.indexOf('widevine') !== -1 || low.indexOf('license') !== -1 || low.indexOf('/drm') !== -1) return;
              if (detectedUrls.indexOf(trimmed) === -1 && detectedUrls.length < 10) {
                detectedUrls.push(trimmed);
              }
            }

            function collectVideosFromDoc(doc) {
              var list = [];
              try {
                var vids = Array.prototype.slice.call(doc.querySelectorAll('video'));
                for (var i = 0; i < vids.length; i++) list.push(vids[i]);
                var frames = doc.querySelectorAll('iframe');
                for (var f = 0; f < frames.length; f++) {
                  try {
                    if (frames[f].contentDocument) {
                      var subVids = Array.prototype.slice.call(frames[f].contentDocument.querySelectorAll('video'));
                      for (var j = 0; j < subVids.length; j++) list.push(subVids[j]);
                    }
                  } catch (e) {}
                }
              } catch (e) {}
              return list;
            }

            var videos = collectVideosFromDoc(document);
            var primaryVideo = videos.find(function(v) { return v.readyState > 0 || v.currentSrc; }) || videos[0] || null;
            var isDrm = !!(primaryVideo && primaryVideo.mediaKeys);
            var isBuffering = !!(primaryVideo && primaryVideo.readyState < 3 && !primaryVideo.paused && !primaryVideo.ended);
            var activeHeight = primaryVideo ? (primaryVideo.videoHeight || 0) : 0;
            var directVideoSrc = null;

            if (!isDrm) {
              for (var vi = 0; vi < videos.length; vi++) {
                var v = videos[vi];
                if (v.mediaKeys) continue;
                var cand = v.currentSrc || v.src || '';
                if (cand && cand.indexOf('https://') === 0) {
                  if (!directVideoSrc) directVideoSrc = cand;
                  addUrl(cand);
                }
                var sources = v.querySelectorAll ? v.querySelectorAll('source[src]') : [];
                for (var si = 0; si < sources.length; si++) {
                  var sUrl = sources[si].src || '';
                  if (sUrl && sUrl.indexOf('https://') === 0) {
                    if (!directVideoSrc) directVideoSrc = sUrl;
                    addUrl(sUrl);
                  }
                }
              }

              // Scan performance resource entries for recent HLS/MP4 stream fetches
              try {
                if (window.performance && typeof window.performance.getEntriesByType === 'function') {
                  var entries = window.performance.getEntriesByType('resource') || [];
                  for (var ei = entries.length - 1; ei >= 0 && detectedUrls.length < 10; ei--) {
                    var rName = entries[ei] && entries[ei].name ? entries[ei].name : '';
                    var rLow = rName.toLowerCase();
                    if (rLow.indexOf('https://') === 0 && (
                      rLow.indexOf('.m3u8') !== -1 ||
                      rLow.indexOf('.mp4') !== -1 ||
                      rLow.indexOf('.mkv') !== -1 ||
                      rLow.indexOf('.webm') !== -1 ||
                      rLow.indexOf('videoplayback') !== -1 ||
                      rLow.indexOf('master.txt') !== -1
                    )) {
                      addUrl(rName);
                    }
                  }
                }
              } catch (e) {}

              // Scan explicit direct media links on episode pages
              try {
                var anchors = document.querySelectorAll('a[href]');
                for (var ai = 0; ai < anchors.length && detectedUrls.length < 10; ai++) {
                  var href = anchors[ai].href || '';
                  var hLow = href.toLowerCase();
                  if (hLow.indexOf('https://') === 0 && (
                    hLow.indexOf('.mp4') !== -1 ||
                    hLow.indexOf('.mkv') !== -1 ||
                    hLow.indexOf('.webm') !== -1 ||
                    hLow.indexOf('.m3u8') !== -1
                  )) {
                    addUrl(href);
                  }
                }
              } catch (e) {}
            }

            function findHls() {
              if (window.hls && Array.isArray(window.hls.levels)) return window.hls;
              if (primaryVideo && primaryVideo.hls && Array.isArray(primaryVideo.hls.levels)) return primaryVideo.hls;
              var keys = Object.keys(window);
              for (var i = 0; i < keys.length; i++) {
                try {
                  var val = window[keys[i]];
                  if (val && typeof val === 'object' && Array.isArray(val.levels) && typeof val.currentLevel === 'number' && typeof val.autoLevelEnabled === 'boolean') {
                    return val;
                  }
                } catch (e) {}
              }
              return null;
            }

            var hls = findHls();
            if (hls && hls.levels.length > 0) {
              if (!isDrm && hls.url) addUrl(hls.url);
              var heights = hls.levels.map(function(l) { return l.height || 0; }).filter(function(h) { return h > 0; });
              var cur = hls.currentLevel >= 0 && hls.levels[hls.currentLevel] ? (hls.levels[hls.currentLevel].height || activeHeight) : activeHeight;
              return JSON.stringify({
                playerType: 'WEBVIEW_HLS_JS',
                heights: heights,
                activeHeight: cur,
                isLocked: !hls.autoLevelEnabled && hls.currentLevel >= 0,
                isBuffering: isBuffering,
                isDrm: isDrm,
                videoSrc: directVideoSrc || (hls.url && hls.url.indexOf('https://') === 0 ? hls.url : null),
                detectedUrls: detectedUrls
              });
            }

            if (window.shakaPlayer && typeof window.shakaPlayer.getVariantTracks === 'function') {
              try {
                if (!isDrm && typeof window.shakaPlayer.getAssetUri === 'function') addUrl(window.shakaPlayer.getAssetUri());
              } catch (e) {}
              var tracks = window.shakaPlayer.getVariantTracks() || [];
              var sHeights = tracks.map(function(t) { return t.height || 0; }).filter(function(h) { return h > 0; });
              var activeTrack = tracks.find(function(t) { return t.active; });
              var cfg = window.shakaPlayer.getConfiguration ? window.shakaPlayer.getConfiguration() : null;
              return JSON.stringify({
                playerType: 'WEBVIEW_SHAKA',
                heights: sHeights,
                activeHeight: activeTrack ? (activeTrack.height || activeHeight) : activeHeight,
                isLocked: !!(cfg && cfg.abr && cfg.abr.enabled === false),
                isBuffering: isBuffering,
                isDrm: isDrm,
                videoSrc: directVideoSrc,
                detectedUrls: detectedUrls
              });
            }

            if (window.dashPlayer && typeof window.dashPlayer.getBitrateInfoListFor === 'function') {
              try {
                if (!isDrm && typeof window.dashPlayer.getSource === 'function') {
                  var dSrc = window.dashPlayer.getSource();
                  if (typeof dSrc === 'string') addUrl(dSrc);
                }
              } catch (e) {}
              var dList = window.dashPlayer.getBitrateInfoListFor('video') || [];
              var dHeights = dList.map(function(b) { return b.height || 0; }).filter(function(h) { return h > 0; });
              var dSettings = window.dashPlayer.getSettings ? window.dashPlayer.getSettings() : null;
              var autoAbr = !(dSettings && dSettings.streaming && dSettings.streaming.abr && dSettings.streaming.abr.autoSwitchBitrate && dSettings.streaming.abr.autoSwitchBitrate.video === false);
              return JSON.stringify({
                playerType: 'WEBVIEW_DASH_JS',
                heights: dHeights,
                activeHeight: activeHeight,
                isLocked: !autoAbr,
                isBuffering: isBuffering,
                isDrm: isDrm,
                videoSrc: directVideoSrc,
                detectedUrls: detectedUrls
              });
            }

            if (typeof window.jwplayer === 'function') {
              try {
                var jw = window.jwplayer();
                if (!isDrm && jw && typeof jw.getPlaylistItem === 'function') {
                  var item = jw.getPlaylistItem();
                  if (item) {
                    if (item.file) addUrl(item.file);
                    if (Array.isArray(item.sources)) {
                      for (var js = 0; js < item.sources.length; js++) {
                        if (item.sources[js] && item.sources[js].file) addUrl(item.sources[js].file);
                      }
                    }
                  }
                }
                if (jw && typeof jw.getQualityLevels === 'function') {
                  var qLevels = jw.getQualityLevels() || [];
                  var jHeights = qLevels.map(function(q) { return q.height || parseInt(q.label, 10) || 0; }).filter(function(h) { return h > 0; });
                  var jCurIdx = typeof jw.getCurrentQuality === 'function' ? jw.getCurrentQuality() : 0;
                  var jCur = qLevels[jCurIdx];
                  return JSON.stringify({
                    playerType: 'WEBVIEW_JWPLAYER',
                    heights: jHeights,
                    activeHeight: (jCur && (jCur.height || parseInt(jCur.label, 10))) || activeHeight,
                    isLocked: jCurIdx > 0,
                    isBuffering: isBuffering,
                    isDrm: isDrm,
                    videoSrc: directVideoSrc || (detectedUrls.length > 0 ? detectedUrls[0] : null),
                    detectedUrls: detectedUrls
                  });
                }
              } catch (e) {}
            }

            if (typeof window.videojs === 'function' && window.videojs.getAllPlayers) {
              var vPlayers = window.videojs.getAllPlayers() || [];
              var vp = vPlayers[0];
              if (!isDrm && vp && typeof vp.currentSrc === 'function') {
                addUrl(vp.currentSrc());
              }
              if (vp && typeof vp.qualityLevels === 'function') {
                var ql = vp.qualityLevels();
                var vHeights = [];
                var enabledCount = 0;
                for (var j = 0; j < ql.length; j++) {
                  if (ql[j].height) vHeights.push(ql[j].height);
                  if (ql[j].enabled) enabledCount++;
                }
                if (vHeights.length > 0) {
                  return JSON.stringify({
                    playerType: 'WEBVIEW_VIDEO_JS',
                    heights: vHeights,
                    activeHeight: activeHeight,
                    isLocked: enabledCount === 1 && ql.length > 1,
                    isBuffering: isBuffering,
                    isDrm: isDrm,
                    videoSrc: directVideoSrc || (detectedUrls.length > 0 ? detectedUrls[0] : null),
                    detectedUrls: detectedUrls
                  });
                }
              }
            }

            if (primaryVideo) {
              return JSON.stringify({
                playerType: 'WEBVIEW_HTML5_SINGLE',
                heights: activeHeight > 0 ? [activeHeight] : [],
                activeHeight: activeHeight,
                isLocked: false,
                isBuffering: isBuffering,
                isDrm: isDrm,
                videoSrc: directVideoSrc || (detectedUrls.length > 0 ? detectedUrls[0] : null),
                detectedUrls: detectedUrls
              });
            }

            var iframes = document.querySelectorAll('iframe');
            if (iframes && iframes.length > 0) {
              return JSON.stringify({
                playerType: 'THIRD_PARTY_EMBEDDED',
                heights: [],
                activeHeight: 0,
                isLocked: false,
                isBuffering: false,
                isDrm: false,
                videoSrc: detectedUrls.length > 0 ? detectedUrls[0] : null,
                detectedUrls: detectedUrls
              });
            }

            return JSON.stringify({
              playerType: 'NONE',
              heights: [],
              activeHeight: 0,
              isLocked: false,
              isBuffering: false,
              isDrm: false,
              videoSrc: detectedUrls.length > 0 ? detectedUrls[0] : null,
              detectedUrls: detectedUrls
            });
          } catch (err) {
            return JSON.stringify({
              playerType: 'THIRD_PARTY_EMBEDDED',
              heights: [],
              activeHeight: 0,
              isLocked: false,
              isBuffering: false,
              isDrm: false,
              videoSrc: null,
              detectedUrls: []
            });
          }
        })();
    """.trimIndent()

    /**
     * Generates a safe JS command to apply manual quality locking (or restore Auto) ONLY if
     * the page exposes a supported adaptive player API and is not DRM-protected.
     * Preserves current playback position and never replaces <video>.src.
     */
    fun buildApplyQualityScript(targetQuality: VideoQualityOption): String {
        val targetHeightJs = targetQuality.targetHeight?.toString() ?: "null"
        return """
            (function(targetHeight) {
              try {
                var videos = Array.prototype.slice.call(document.querySelectorAll('video'));
                var primaryVideo = videos.find(function(v) { return v.readyState > 0 || v.currentSrc; }) || videos[0] || null;
                if (primaryVideo && primaryVideo.mediaKeys) {
                  return JSON.stringify({ applied: false, supported: false, reason: 'DRM-protected stream is left untouched.' });
                }

                window.__axionTargetHeight = targetHeight;

                function pickBestIndex(heights, desired) {
                  var bestIdx = -1;
                  var bestDiff = 999999;
                  for (var i = 0; i < heights.length; i++) {
                    var h = heights[i];
                    if (!h || h <= 0) continue;
                    var diff = Math.abs(h - desired);
                    if (diff < bestDiff) {
                      bestDiff = diff;
                      bestIdx = i;
                    }
                  }
                  return bestIdx;
                }

                // 1. HLS.js
                var hls = (window.hls && Array.isArray(window.hls.levels)) ? window.hls
                  : (primaryVideo && primaryVideo.hls && Array.isArray(primaryVideo.hls.levels)) ? primaryVideo.hls : null;
                if (!hls) {
                  var keys = Object.keys(window);
                  for (var k = 0; k < keys.length; k++) {
                    try {
                      var val = window[keys[k]];
                      if (val && typeof val === 'object' && Array.isArray(val.levels) && typeof val.currentLevel === 'number') {
                        hls = val;
                        break;
                      }
                    } catch (e) {}
                  }
                }
                if (hls && hls.levels.length > 0) {
                  var hHeights = hls.levels.map(function(l) { return l.height || 0; });
                  if (targetHeight === null) {
                    hls.currentLevel = -1;
                    hls.loadLevel = -1;
                    hls.nextLevel = -1;
                    window.__axionLockedHlsIndex = -1;
                    return JSON.stringify({ applied: true, supported: true, playerType: 'WEBVIEW_HLS_JS', lockedHeight: 0 });
                  }
                  var idx = pickBestIndex(hHeights, targetHeight);
                  if (idx >= 0) {
                    hls.autoLevelCapping = -1;
                    hls.loadLevel = idx;
                    hls.nextLevel = idx;
                    hls.currentLevel = idx;
                    window.__axionLockedHlsIndex = idx;
                    if (primaryVideo && !primaryVideo.__axionLockGuardAttached) {
                      primaryVideo.__axionLockGuardAttached = true;
                      var enforceHlsLock = function() {
                        if (window.__axionTargetHeight !== null && typeof window.__axionLockedHlsIndex === 'number' && window.__axionLockedHlsIndex >= 0) {
                          if (hls.currentLevel !== window.__axionLockedHlsIndex) {
                            hls.loadLevel = window.__axionLockedHlsIndex;
                            hls.nextLevel = window.__axionLockedHlsIndex;
                            hls.currentLevel = window.__axionLockedHlsIndex;
                          }
                        }
                      };
                      primaryVideo.addEventListener('waiting', enforceHlsLock);
                      primaryVideo.addEventListener('playing', enforceHlsLock);
                      primaryVideo.addEventListener('play', enforceHlsLock);
                    }
                    return JSON.stringify({ applied: true, supported: true, playerType: 'WEBVIEW_HLS_JS', lockedHeight: hHeights[idx] });
                  }
                }

                // 2. Shaka Player
                if (window.shakaPlayer && typeof window.shakaPlayer.getVariantTracks === 'function') {
                  if (targetHeight === null) {
                    window.shakaPlayer.configure({ abr: { enabled: true } });
                    return JSON.stringify({ applied: true, supported: true, playerType: 'WEBVIEW_SHAKA', lockedHeight: 0 });
                  }
                  var sTracks = window.shakaPlayer.getVariantTracks() || [];
                  var sHeights = sTracks.map(function(t) { return t.height || 0; });
                  var sIdx = pickBestIndex(sHeights, targetHeight);
                  if (sIdx >= 0) {
                    window.shakaPlayer.configure({ abr: { enabled: false } });
                    window.shakaPlayer.selectVariantTrack(sTracks[sIdx], false);
                    return JSON.stringify({ applied: true, supported: true, playerType: 'WEBVIEW_SHAKA', lockedHeight: sHeights[sIdx] });
                  }
                }

                // 3. DASH.js
                if (window.dashPlayer && typeof window.dashPlayer.getBitrateInfoListFor === 'function') {
                  if (targetHeight === null) {
                    window.dashPlayer.updateSettings({ streaming: { abr: { autoSwitchBitrate: { video: true } } } });
                    return JSON.stringify({ applied: true, supported: true, playerType: 'WEBVIEW_DASH_JS', lockedHeight: 0 });
                  }
                  var dList = window.dashPlayer.getBitrateInfoListFor('video') || [];
                  var dHeights = dList.map(function(b) { return b.height || 0; });
                  var dIdx = pickBestIndex(dHeights, targetHeight);
                  if (dIdx >= 0) {
                    window.dashPlayer.updateSettings({ streaming: { abr: { autoSwitchBitrate: { video: false } } } });
                    window.dashPlayer.setQualityFor('video', dIdx, false);
                    return JSON.stringify({ applied: true, supported: true, playerType: 'WEBVIEW_DASH_JS', lockedHeight: dHeights[dIdx] });
                  }
                }

                // 4. JWPlayer
                if (typeof window.jwplayer === 'function') {
                  try {
                    var jw = window.jwplayer();
                    if (jw && typeof jw.getQualityLevels === 'function') {
                      var qLevels = jw.getQualityLevels() || [];
                      if (targetHeight === null) {
                        jw.setCurrentQuality(0);
                        return JSON.stringify({ applied: true, supported: true, playerType: 'WEBVIEW_JWPLAYER', lockedHeight: 0 });
                      }
                      var jHeights = qLevels.map(function(q) { return q.height || parseInt(q.label, 10) || 0; });
                      var jIdx = pickBestIndex(jHeights, targetHeight);
                      if (jIdx >= 0) {
                        jw.setCurrentQuality(jIdx);
                        return JSON.stringify({ applied: true, supported: true, playerType: 'WEBVIEW_JWPLAYER', lockedHeight: jHeights[jIdx] });
                      }
                    }
                  } catch (e) {}
                }

                // 5. Video.js qualityLevels plugin
                if (typeof window.videojs === 'function' && window.videojs.getAllPlayers) {
                  var vp = (window.videojs.getAllPlayers() || [])[0];
                  if (vp && typeof vp.qualityLevels === 'function') {
                    var ql = vp.qualityLevels();
                    if (ql && ql.length > 0) {
                      if (targetHeight === null) {
                        for (var a = 0; a < ql.length; a++) ql[a].enabled = true;
                        return JSON.stringify({ applied: true, supported: true, playerType: 'WEBVIEW_VIDEO_JS', lockedHeight: 0 });
                      }
                      var vHeights = [];
                      for (var b = 0; b < ql.length; b++) vHeights.push(ql[b].height || 0);
                      var vIdx = pickBestIndex(vHeights, targetHeight);
                      if (vIdx >= 0) {
                        for (var c = 0; c < ql.length; c++) ql[c].enabled = (c === vIdx);
                        return JSON.stringify({ applied: true, supported: true, playerType: 'WEBVIEW_VIDEO_JS', lockedHeight: vHeights[vIdx] });
                      }
                    }
                  }
                }

                return JSON.stringify({ applied: false, supported: false, reason: 'Player does not expose adaptive quality controls.' });
              } catch (err) {
                return JSON.stringify({ applied: false, supported: false, reason: 'Unable to access embedded player controls.' });
              }
            })($targetHeightJs);
        """.trimIndent()
    }

    /**
     * Parses the JSON string returned by WebView.evaluateJavascript (handling double-quoted JS strings).
     */
    fun parseInspectionJson(rawEvaluateResult: String?): WebPlayerInspectionResult {
        if (rawEvaluateResult.isNullOrBlank() || rawEvaluateResult == "null") {
            return WebPlayerInspectionResult()
        }

        val unwrapped = unwrapEvaluateJavascriptString(rawEvaluateResult)
        return runCatching {
            val json = JSONObject(unwrapped)
            val typeName = json.optString("playerType", DetectedPlayerType.NONE.name)
            val playerType = DetectedPlayerType.entries.firstOrNull { it.name == typeName }
                ?: DetectedPlayerType.THIRD_PARTY_EMBEDDED
            val isDrm = json.optBoolean("isDrm", false)
            val isBuffering = json.optBoolean("isBuffering", false)
            val isLocked = json.optBoolean("isLocked", false)
            val activeHeight = json.optInt("activeHeight", 0)
            val videoSrc = json.optString("videoSrc", "").takeIf { it.startsWith("https://") }
            val detectedUrls = linkedSetOf<String>()
            if (videoSrc != null) {
                detectedUrls.add(videoSrc)
            }
            val urlsArray = json.optJSONArray("detectedUrls")
            if (urlsArray != null) {
                for (i in 0 until urlsArray.length()) {
                    val u = urlsArray.optString(i, "").trim()
                    if (u.startsWith("https://")) {
                        detectedUrls.add(u)
                    }
                }
            }

            val heightsArray = json.optJSONArray("heights")
            val discoveredOptions = linkedSetOf<VideoQualityOption>()
            if (heightsArray != null) {
                for (i in 0 until heightsArray.length()) {
                    val h = heightsArray.optInt(i, 0)
                    VideoQualityOption.fromHeight(h)?.let { discoveredOptions.add(it) }
                }
            }
            val orderedQualities = VideoQualityOption.manualResolutions.filter { it in discoveredOptions }
            val activeOption = if (isLocked) {
                VideoQualityOption.fromHeight(activeHeight) ?: VideoQualityOption.AUTO
            } else {
                VideoQualityOption.AUTO
            }

            val statusMessage = when {
                isDrm -> "Protected/DRM video detected. Axion preserves native playback without modification."
                playerType.supportsQualityLock && orderedQualities.isNotEmpty() -> {
                    if (isLocked && activeOption != VideoQualityOption.AUTO) {
                        "Quality locked at ${activeOption.label}. Adaptive downgrade disabled."
                    } else {
                        "Adaptive quality controls available (${orderedQualities.joinToString { it.label }})."
                    }
                }
                playerType == DetectedPlayerType.WEBVIEW_HTML5_SINGLE -> {
                    val res = if (activeHeight > 0) "${activeHeight}p" else "fixed resolution"
                    "Single-source HTML5 video ($res). Quality is already fixed and will not auto-downgrade."
                }
                playerType == DetectedPlayerType.THIRD_PARTY_EMBEDDED -> {
                    "Embedded third-party player detected. Its internal quality controls are isolated from WebView; open a detected HLS/DASH stream in Axion Media3 Player to enforce resolution locking."
                }
                else -> "No active video player detected on this page yet. Start playing an episode to inspect quality controls."
            }

            WebPlayerInspectionResult(
                playerType = playerType,
                availableQualities = orderedQualities,
                activeQuality = activeOption,
                activeHeight = activeHeight,
                isBuffering = isBuffering,
                isLocked = isLocked,
                isDrmProtected = isDrm,
                detectedVideoSrc = videoSrc ?: detectedUrls.firstOrNull(),
                detectedMediaUrls = detectedUrls.toList(),
                statusMessage = statusMessage
            )
        }.getOrElse {
            WebPlayerInspectionResult(
                playerType = DetectedPlayerType.THIRD_PARTY_EMBEDDED,
                statusMessage = "Embedded player does not expose quality controls."
            )
        }
    }

    fun parseApplyResult(rawEvaluateResult: String?): Pair<Boolean, String?> {
        if (rawEvaluateResult.isNullOrBlank() || rawEvaluateResult == "null") {
            return false to "No supported player responded."
        }
        val unwrapped = unwrapEvaluateJavascriptString(rawEvaluateResult)
        return runCatching {
            val json = JSONObject(unwrapped)
            val applied = json.optBoolean("applied", false)
            val reason = json.optString("reason").takeIf { it.isNotBlank() }
            applied to reason
        }.getOrElse { false to "Could not verify player quality change." }
    }

    private fun unwrapEvaluateJavascriptString(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("\"") && trimmed.endsWith("\"") && trimmed.length >= 2) {
            runCatching { JSONObject("{\"v\":$trimmed}").getString("v") }.getOrDefault(trimmed)
        } else {
            trimmed
        }
    }
}
