package it.adrian.aphrodite

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import java.util.UUID

internal val Context.alerts get() = getSharedPreferences("alerts", Context.MODE_PRIVATE)
internal val Context.notices get() = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
internal const val RING = 12

// None of the push payload is used as a URL, label or signaling frame.
class AlertsService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        // Rebind on the next authenticated foreground visit. Never persist
        // tokens in application preferences or access WebView cookies here.
        alerts.edit().putBoolean("refresh", true).apply()
    }

    override fun onMessageReceived(message: RemoteMessage) {
        if (!alerts.getBoolean("enabled", false)) return
        val data = message.data
        val kind = data["kind"] ?: return
        if (kind in setOf("hangup", "answered")) {
            val id = data["callId"] ?: return
            notices.cancel(id, RING)
            alerts.edit().remove("ring.$id").apply()
            return
        }
        if (!notices.areNotificationsEnabled()) return
        val call = kind == "call"
        if (!call && kind !in setOf("message", "request", "login", "garden")) return
        val channel = if (call) "calls" else "activity"
        notices.createNotificationChannel(NotificationChannel(channel,
            if (call) "Chiamate" else "Attività",
            if (call) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT))
        val builder = Notification.Builder(this, channel).setSmallIcon(R.drawable.notice)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true)
            .setContentTitle("Aphrodite")
        val id = data["callId"].orEmpty()
        val expires = data["expiresAt"]?.toLongOrNull() ?: 0L
        val mode = data["mode"]
        val nonce = UUID.randomUUID().toString()
        fun tap(action: String): PendingIntent {
            val intent = Intent(this, GardenActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra("tap", action)
                putExtra("nonce", nonce)
                putExtra("id", id)
                putExtra("expires", expires)
                putExtra("mode", mode)
            }
            return PendingIntent.getActivity(this, (nonce + action).hashCode(), intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
        }
        if (!call) {
            alerts.edit().putString("activity", nonce).apply()
            notices.notify(11, builder.setContentText("Hai una nuova attività.")
                .setContentIntent(tap(if (kind == "garden") "garden" else "chat")).build())
            return
        }
        val remaining = expires - System.currentTimeMillis()
        if (!id.matches(Regex("[a-zA-Z0-9_-]{1,128}")) || remaining !in 1L..300000L ||
            (mode != "audio" && mode != "video")) return
        // Remove a stale challenge before the next ring, even if a cancellation
        // could not reach the device. Only one call per user is supported.
        alerts.edit().apply {
            alerts.all.keys.filter { it.startsWith("ring.") }.forEach { remove(it) }
            putString("ring.$id", nonce)
        }.apply()
        val answer = tap("answer")
        val decline = tap("decline")
        builder.setCategory(Notification.CATEGORY_CALL).setTimeoutAfter(remaining)
            .setContentIntent(tap("show")).setContentText(if (mode == "video") "Videochiamata" else "Chiamata vocale")
        if (Build.VERSION.SDK_INT >= 31) {
            val caller = Person.Builder().setName("Aphrodite").build()
            builder.setStyle(Notification.CallStyle.forIncomingCall(caller, decline, answer)
                .setIsVideo(mode == "video"))
        } else {
            builder.addAction(Notification.Action.Builder(null, "Rifiuta", decline).build())
            builder.addAction(Notification.Action.Builder(null, "Rispondi", answer).build())
        }
        notices.notify(id, RING, builder.build())
    }
}

// Keep the existing WebRTC audio session eligible for capture when the phone
// leaves the foreground. This service never opens the mic or starts a call.
class OngoingCall : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        notices.createNotificationChannel(NotificationChannel("audio", "Chiamata attiva",
            NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, GardenActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        startForeground(13, Notification.Builder(this, "audio").setContentIntent(open)
            .setSmallIcon(R.drawable.notice).setContentTitle("Aphrodite").setContentText("Chiamata in corso")
            .setCategory(Notification.CATEGORY_CALL).setOngoing(true).setVisibility(Notification.VISIBILITY_PRIVATE)
            .build())
        return START_NOT_STICKY
    }
}
