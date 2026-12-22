package com.cid0980.chatboy

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Base64
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class ReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val bundle = RemoteInput.getResultsFromIntent(intent) ?: return
        val replyText = bundle.getCharSequence(NotificationHelper.KEY_TEXT_REPLY)?.toString()?.trim()
        if (replyText.isNullOrEmpty()) return

        val roomId = intent.getStringExtra(NotificationHelper.EXTRA_ROOM_ID) ?: return
        val subId = intent.getStringExtra(NotificationHelper.EXTRA_SUB_ID) ?: return
        val keyB64 = intent.getStringExtra(NotificationHelper.EXTRA_KEY_B64) ?: return
        val sender = intent.getStringExtra(NotificationHelper.EXTRA_SENDER) ?: ""
        val notifId = intent.getIntExtra(NotificationHelper.EXTRA_NOTIF_ID, 1)

        val pendingResult = goAsync()
        Thread {
            try {
                val (ivB64, ctB64) = encryptPayload(keyB64, replyText.take(2000), sender)
                val body = JSONObject().apply {
                    put("roomId", roomId)
                    put("subId", subId)
                    put("id", UUID.randomUUID().toString())
                    put("iv", ivB64)
                    put("ct", ctB64)
                    put("sender", sender)
                }.toString()

                val conn = (URL("https://chat-boy-ai.onrender.com/api/sw-reply").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 15000
                    readTimeout = 15000
                    setRequestProperty("Content-Type", "application/json")
                }
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
                val code = conn.responseCode
                conn.disconnect()

                val doneText = if (code in 200..299) "Sent: $replyText" else "Reply failed (HTTP $code)"
                val updated = NotificationCompat.Builder(context, NotificationHelper.CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_notify_chat)
                    .setContentTitle("Chat Boy AI")
                    .setContentText(doneText)
                    .setAutoCancel(true)
                    .build()
                try {
                    NotificationManagerCompat.from(context).notify(notifId, updated)
                } catch (_: SecurityException) { }
            } catch (_: Exception) {
                // Keep quiet; user can open app to retry.
            } finally {
                pendingResult.finish()
            }
        }.start()
    }

    private fun encryptPayload(keyB64: String, text: String, sender: String): Pair<String, String> {
        val rawKey = Base64.decode(keyB64, Base64.DEFAULT)
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val obj = JSONObject().apply {
            put("t", text)
            if (sender.isNotEmpty()) put("sender", sender)
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(rawKey, "AES"), GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(obj.toString().toByteArray(Charsets.UTF_8))
        return Pair(
            Base64.encodeToString(iv, Base64.NO_WRAP),
            Base64.encodeToString(ct, Base64.NO_WRAP)
        )
    }
}
