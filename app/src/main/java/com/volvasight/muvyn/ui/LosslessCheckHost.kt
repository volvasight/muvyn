package com.volvasight.muvyn.ui

import android.annotation.SuppressLint
import android.graphics.Color as AColor
import android.net.http.SslError
import android.os.Build
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebSettings
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.volvasight.muvyn.data.source.PlaybackSession
import com.volvasight.muvyn.player.LosslessCheck
import com.volvasight.muvyn.player.LosslessCheck.State
import kotlinx.coroutines.launch

private const val CHECK_URL = "https://monochrome.st/challenge"
private val ORIGINS = setOf("https://monochrome.st")
private val CHECK_HOSTS = setOf("monochrome.st", "challenges.cloudflare.com")

/**
 * Wraps the check page's Turnstile render once Turnstile loads (the page calls window.onTurnstile), as Monochrome's own
 * Android app does, and forwards each callback to the app while still calling the page's own.
 */
private val HOOK = """
(function () {
  var send = function (m) { try { MuvynCheck.postMessage(m); } catch (e) {} };
  var wrap = function (ts) {
    if (!ts || ts.__muvyn || typeof ts.render !== 'function') return;
    var render = ts.render;
    ts.render = function (el, opts) {
      var o = Object.assign({}, opts || {});
      var cb = o.callback, bi = o['before-interactive-callback'], ai = o['after-interactive-callback'], ec = o['error-callback'];
      o.callback = function (t) { send('token:' + t); if (cb) return cb(t); };
      o['before-interactive-callback'] = function () { send('state:interactive'); if (bi) return bi(); };
      o['after-interactive-callback'] = function () { send('state:idle'); if (ai) return ai(); };
      o['error-callback'] = function (c) { send('error:' + c); if (ec) return ec(c); };
      return render.call(this, el, o);
    };
    ts.__muvyn = true;
  };
  var onload;
  try {
    Object.defineProperty(window, 'onTurnstile', {
      configurable: true,
      get: function () { return onload; },
      set: function (fn) { onload = function () { wrap(window.turnstile); return fn.apply(this, arguments); }; }
    });
  } catch (e) {}
})();
""".trimIndent()

/**
 * Runs the lossless server's check in a hidden WebView while the app is on screen, and shows a small card only when
 * the check needs a tap or didn't finish. [bottom]: the height the mini player and tabs take, so the card sits above them.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LosslessCheckHost(check: LosslessCheck, session: PlaybackSession, losslessOn: () -> Boolean, bottom: Dp) {
    val state by check.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val on by rememberUpdatedState(losslessOn)
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        var attached = false
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> {
                    if (!attached) { attached = true; check.attach() }
                    // renew now, while a check can run, so a song started later needn't wait
                    if (on() && !session.isFresh()) scope.launch { session.get() }
                }
                Lifecycle.Event.ON_STOP -> if (attached) { attached = false; check.detach() }
                else -> {}
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); if (attached) check.detach() }
    }

    val running = state == State.Running || state == State.Interactive
    // an old System WebView lacks these: the check can't run there, so it fails instead of hanging
    val supported = remember {
        runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) &&
                WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        }.getOrDefault(false)
    }
    LaunchedEffect(running) { if (running && !supported) check.onError() }

    Box(Modifier.fillMaxSize().padding(bottom = bottom + 8.dp)) {
        if (state == State.Interactive || state == State.Failed) {
            Surface(
                Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp).fillMaxWidth()
                    .semantics { liveRegion = LiveRegionMode.Polite },
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shadowElevation = 8.dp,
            ) {
                Column(Modifier.padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = if (state == State.Failed) 4.dp else 16.dp)) {
                    if (state == State.Failed) {
                        Text("Lossless check didn't finish", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Songs play in normal quality for now.", Modifier.padding(top = 4.dp, end = 8.dp),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
                            TextButton(check::dismiss) { Text("Close") }
                            TextButton({
                                check.dismiss()
                                session.retry()
                                scope.launch { session.get() }
                            }) { Text("Try again") }
                        }
                    } else {
                        Text("Quick check for lossless", style = MaterialTheme.typography.titleMedium)
                        // room for the check's own box, drawn over the card below
                        Spacer(Modifier.height(12.dp + 65.dp))
                    }
                }
            }
        }
        if (running && supported) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(AColor.TRANSPARENT)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        // the check page is https and stays that way: no http piece inside it, no file or
                        // content access, nothing of the page kept beyond its own storage
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        if (Build.VERSION.SDK_INT >= 26) settings.safeBrowsingEnabled = true
                        webViewClient = object : WebViewClient() {
                            // the check page and Cloudflare stay in here; anything else is not opened, not even in the browser
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                                request.url.scheme != "https" || request.url.host !in CHECK_HOSTS
                            // a certificate that doesn't check out ends the check; never proceed past it,
                            // and never write the address (or anything from the page) to a log
                            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                                handler.cancel()
                                check.onError()
                            }
                            // a crashed check page must not take the app with it
                            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                                check.onError(); return true
                            }
                        }
                        WebViewCompat.addWebMessageListener(this, "MuvynCheck", ORIGINS) { _, message, _, isMainFrame, _ ->
                            if (!isMainFrame) return@addWebMessageListener
                            val m = message.data ?: return@addWebMessageListener
                            when (m.substringBefore(':')) {
                                // a Turnstile token is a few hundred characters; anything far longer is not one
                                "token" -> m.substringAfter(':').takeIf { it.isNotEmpty() && it.length <= 8_192 }?.let(check::onToken) ?: check.onError()
                                "state" -> check.onInteractive(m.substringAfter(':') == "interactive")
                                "error" -> check.onError()
                            }
                        }
                        WebViewCompat.addDocumentStartJavaScript(this, HOOK, ORIGINS)
                        loadUrl(CHECK_URL)
                    }
                },
                onRelease = { it.destroy() },
                // off screen until Turnstile asks for a tap
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp)
                    .offset { if (state == State.Interactive) IntOffset.Zero else IntOffset(0, 100_000) }
                    .size(300.dp, 65.dp),
            )
        }
    }
}
