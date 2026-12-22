package com.cid0980.chatboy

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    @Volatile private var isInForeground = true

    private val requestNotifPerm = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* nothing else needed */ }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        NotificationHelper.ensureChannel(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                requestNotifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    injectNotificationBridge(view)
                }
            }
            addJavascriptInterface(ChatBoyBridge(), "ChatBoyAndroid")
        }
        setContentView(webView)
        webView.loadUrl("https://chat-boy-ai.onrender.com/")
    }

    override fun onResume() {
        super.onResume()
        isInForeground = true
        if (::webView.isInitialized) webView.onResume()
    }

    override fun onPause() {
        isInForeground = false
        super.onPause()
        // Intentionally do NOT pause WebView timers so incoming WebSocket messages
        // can still trigger native notifications with inline Reply while backgrounded.
    }

    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    private fun injectNotificationBridge(view: WebView?) {
        val js = """
            (function() {
              if (window.__cbAndroidHooked) return;
              window.__cbAndroidHooked = true;
              const origWS = window.WebSocket;
              window.WebSocket = function(url, protocols) {
                const ws = protocols ? new origWS(url, protocols) : new origWS(url);
                ws.addEventListener('message', async function(ev) {
                  try {
                    if (!window.ChatBoyAndroid || window.ChatBoyAndroid.isForeground()) return;
                    const data = JSON.parse(ev.data);
                    if (!data || data.type !== 'msg' || !data.message) return;
                    const m = data.message;
                    if (!m.iv || !m.ct) return;
                    const req = indexedDB.open('cb_notif_cfg', 1);
                    req.onsuccess = async function() {
                      try {
                        const db = req.result;
                        const tx = db.transaction('cfg', 'readonly');
                        const g = tx.objectStore('cfg').get('main');
                        g.onsuccess = async function() {
                          const cfg = g.result;
                          if (!cfg || !cfg.enabled || !cfg.keyB64) return;
                          if (m.from && cfg.subId && m.from === cfg.subId) return;
                          const b64d = s => Uint8Array.from(atob(s), c => c.charCodeAt(0));
                          const key = await crypto.subtle.importKey('raw', b64d(cfg.keyB64), { name: 'AES-GCM' }, false, ['decrypt']);
                          const pt = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: b64d(m.iv) }, key, b64d(m.ct));
                          const obj = JSON.parse(new TextDecoder().decode(pt));
                          const text = (obj && typeof obj.t === 'string') ? obj.t.trim() : '';
                          if (!text) return;
                          const title = (obj && obj.sender) ? String(obj.sender) : 'Chat Boy AI';
                          window.ChatBoyAndroid.notifyWithReply(title, text, cfg.roomId || '', cfg.subId || '', cfg.keyB64, cfg.senderName || '');
                        };
                      } catch (e) {}
                    };
                  } catch (e) {}
                });
                return ws;
              };
              window.WebSocket.prototype = origWS.prototype;
            })();
        """.trimIndent()
        view?.evaluateJavascript(js, null)
    }

    inner class ChatBoyBridge {
        @JavascriptInterface
        fun isForeground(): Boolean = isInForeground

        @JavascriptInterface
        fun notifyWithReply(
            title: String,
            body: String,
            roomId: String,
            subId: String,
            keyB64: String,
            senderName: String
        ) {
            NotificationHelper.showMessageNotification(
                context = applicationContext,
                title = title.ifBlank { "Chat Boy AI" },
                body = body,
                roomId = roomId,
                subId = subId,
                keyB64 = keyB64,
                senderName = senderName
            )
        }
    }
}
