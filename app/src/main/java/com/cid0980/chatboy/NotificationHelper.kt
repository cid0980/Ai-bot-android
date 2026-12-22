package com.cid0980.chatboy

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput

object NotificationHelper {
    const val CHANNEL_ID = "chat_boy_messages"
    const val KEY_TEXT_REPLY = "key_text_reply"
    const val EXTRA_ROOM_ID = "room_id"
    const val EXTRA_SUB_ID = "sub_id"
    const val EXTRA_KEY_B64 = "key_b64"
    const val EXTRA_SENDER = "sender"
    const val EXTRA_NOTIF_ID = "notif_id"
    const val CHAT_NOTIF_ID = 1001

    private val history = ArrayDeque<Triple<String, String, Long>>()
    private const val MAX_HISTORY = 10

    @Synchronized
    fun clearHistory() {
        history.clear()
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Chat Boy Messages",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Messages with native inline reply"
            }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    @Synchronized
    fun showMessageNotification(
        context: Context,
        title: String,
        body: String,
        roomId: String,
        subId: String,
        keyB64: String,
        senderName: String,
        isSelf: Boolean = false
    ) {
        ensureChannel(context)

        val label = if (isSelf) "You" else title.ifBlank { "Chat Boy AI" }
        history.addLast(Triple(label, body, System.currentTimeMillis()))
        while (history.size > MAX_HISTORY) history.removeFirst()

        val me = Person.Builder().setName("You").build()
        val style = NotificationCompat.MessagingStyle(me)
            .setConversationTitle("Chat Boy AI")
        for ((who, text, ts) in history) {
            val person = if (who == "You") me else Person.Builder().setName(who).build()
            style.addMessage(text, ts, person)
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            context,
            CHAT_NOTIF_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val remoteInput = RemoteInput.Builder(KEY_TEXT_REPLY)
            .setLabel("Write a reply...")
            .build()

        val replyIntent = Intent(context, ReplyReceiver::class.java).apply {
            putExtra(EXTRA_ROOM_ID, roomId)
            putExtra(EXTRA_SUB_ID, subId)
            putExtra(EXTRA_KEY_B64, keyB64)
            putExtra(EXTRA_SENDER, senderName)
            putExtra(EXTRA_NOTIF_ID, CHAT_NOTIF_ID)
        }
        val replyFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val replyPending = PendingIntent.getBroadcast(context, CHAT_NOTIF_ID, replyIntent, replyFlags)

        val replyAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send,
            "Reply",
            replyPending
        ).addRemoteInput(remoteInput).build()

        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setLargeIcon(android.graphics.BitmapFactory.decodeResource(context.resources, R.mipmap.ic_launcher))
            .setStyle(style)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOnlyAlertOnce(isSelf)
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .addAction(replyAction)
            .build()

        try {
            NotificationManagerCompat.from(context).notify(CHAT_NOTIF_ID, notif)
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS permission not granted yet.
        }
    }
}
