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
        if (::webView.isInitialized) {
            webView.onResume()
            webView.evaluateJavascript("if(window.__cbActiveWS && window.__cbActiveWS.readyState===1){try{window.__cbActiveWS.send(JSON.stringify({type:'vis',vis:true}));}catch(e){}}", null)
        }
    }

    override fun onPause() {
        isInForeground = false
        if (::webView.isInitialized) {
            webView.evaluateJavascript("if(window.__cbActiveWS && window.__cbActiveWS.readyState===1){try{window.__cbActiveWS.send(JSON.stringify({type:'vis',vis:false}));}catch(e){}}", null)
        }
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
                window.__cbActiveWS = ws;
                const syncCfg = () => {
                  try {
                    const req = indexedDB.open('cb_notif_cfg', 1);
                    req.onsuccess = function() {
                      try {
                        const db = req.result;
                        const tx = db.transaction('cfg', 'readonly');
                        const g = tx.objectStore('cfg').get('main');
                        g.onsuccess = function() {
                          const cfg = g.result;
                          if (cfg && cfg.roomId && cfg.keyB64 && window.ChatBoyAndroid && window.ChatBoyAndroid.syncFcmConfig) {
                            window.ChatBoyAndroid.syncFcmConfig(cfg.roomId || '', cfg.subId || '', cfg.keyB64, cfg.senderName || '');
                          }
                        };
                      } catch (e) {}
                    };
                  } catch (e) {}
                };
                ws.addEventListener('open', function() { setTimeout(syncCfg, 1500); });
                setTimeout(syncCfg, 3000);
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
        fun syncFcmConfig(roomId: String, subId: String, keyB64: String, senderName: String) {
            if (roomId.isBlank() || keyB64.isBlank()) return
            val prefs = applicationContext.getSharedPreferences("cb_fcm", MODE_PRIVATE)
            prefs.edit()
                .putString("roomId", roomId)
                .putString("subId", subId)
                .putString("keyB64", keyB64)
                .putString("senderName", senderName)
                .apply()
            try {
                com.google.firebase.messaging.FirebaseMessaging.getInstance().token
                    .addOnSuccessListener { token ->
                        if (token.isNullOrBlank()) return@addOnSuccessListener
                        prefs.edit().putString("fcmToken", token).apply()
                        Thread {
                            try {
                                val url = java.net.URL("https://chat-boy-ai.onrender.com/api/fcm-register")
                                val conn = url.openConnection() as java.net.HttpURLConnection
                                conn.requestMethod = "POST"
                                conn.connectTimeout = 10000
                                conn.readTimeout = 10000
                                conn.setRequestProperty("Content-Type", "application/json")
                                conn.doOutput = true
                                val payload = org.json.JSONObject()
                                    .put("roomId", roomId)
                                    .put("subId", subId)
                                    .put("token", token)
                                    .toString()
                                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                                conn.responseCode
                                conn.disconnect()
                            } catch (_: Exception) {}
                        }.start()
                    }
            } catch (_: Exception) {}
        }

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
