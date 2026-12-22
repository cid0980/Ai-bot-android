package com.cid0980.chatboy

import android.content.Context
import android.util.Base64
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import org.json.JSONObject
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class ChatBoyMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val ivB64 = data["iv"] ?: return
        val ctB64 = data["ct"] ?: return
        val sender = data["sender"] ?: "Chat Boy AI"
        val prefs = getSharedPreferences("cb_fcm", Context.MODE_PRIVATE)
        val keyB64 = prefs.getString("keyB64", null) ?: return
        val roomId = prefs.getString("roomId", "") ?: ""
        val subId = prefs.getString("subId", "") ?: ""
        val myName = prefs.getString("senderName", "") ?: ""
        try {
            val rawKey = Base64.decode(keyB64, Base64.DEFAULT)
            val iv = Base64.decode(ivB64, Base64.DEFAULT)
            val ct = Base64.decode(ctB64, Base64.DEFAULT)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(rawKey, "AES"), GCMParameterSpec(128, iv))
            val obj = JSONObject(String(cipher.doFinal(ct), Charsets.UTF_8))
            val text = obj.optString("t", "").trim()
            if (text.isEmpty()) return
            val title = obj.optString("sender", sender).ifBlank { "Chat Boy AI" }
            NotificationHelper.showMessageNotification(
                context = applicationContext,
                title = title,
                body = text,
                roomId = roomId,
                subId = subId,
                keyB64 = keyB64,
                senderName = myName
            )
        } catch (_: Exception) {
            // Fall back silently if payload cannot be decrypted.
        }
    }

    override fun onNewToken(token: String) {
        getSharedPreferences("cb_fcm", Context.MODE_PRIVATE)
            .edit()
            .putString("fcmToken", token)
            .apply()
    }
}
