package com.example.assistant

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Keeps the last notifications in memory only (never saved to disk). */
object NotificationStore {
    @Volatile
    var listenerConnected = false

    private val items = ArrayDeque<String>()

    @Synchronized
    fun add(line: String) {
        items.addFirst(line)
        while (items.size > 50) items.removeLast()
    }

    @Synchronized
    fun latest(count: Int): List<String> = items.take(count)
}

class AssistantNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        NotificationStore.listenerConnected = true
    }

    override fun onListenerDisconnected() {
        NotificationStore.listenerConnected = false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ENGLISH).format(Date(sbn.postTime))
        NotificationStore.add("$time | ${sbn.packageName} | $title: $text")
    }
}
