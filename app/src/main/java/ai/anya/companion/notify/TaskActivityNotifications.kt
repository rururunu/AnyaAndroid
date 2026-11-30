package ai.anya.companion.notify

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import ai.anya.companion.MainActivity
import ai.anya.companion.R
import ai.anya.companion.core.designsystem.R as DesignR
import ai.anya.companion.core.domain.download.PhoneTaskActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

internal val PhoneTaskActivity.label: Int
    get() = when (this) {
        PhoneTaskActivity.Running -> DesignR.string.task_phase_running
        PhoneTaskActivity.Thinking -> DesignR.string.task_phase_thinking
        PhoneTaskActivity.Reading -> DesignR.string.task_phase_reading
        PhoneTaskActivity.UsingTool -> DesignR.string.task_phase_tool_detail
        PhoneTaskActivity.Waiting -> DesignR.string.task_phase_waiting
        PhoneTaskActivity.Reconnecting -> DesignR.string.task_phase_reconnecting_detail
    }

internal val PhoneTaskActivity.eyes: Int
    get() = when (this) {
        PhoneTaskActivity.Running -> R.drawable.eyes_running
        PhoneTaskActivity.Thinking -> R.drawable.eyes_thinking
        PhoneTaskActivity.Reading -> R.drawable.eyes_reading
        PhoneTaskActivity.UsingTool -> R.drawable.eyes_tool
        PhoneTaskActivity.Waiting -> R.drawable.eyes_waiting
        PhoneTaskActivity.Reconnecting -> R.drawable.eyes_syncing
    }

private val PhoneTaskActivity.statusIcon: Int
    get() = when (this) {
        PhoneTaskActivity.Thinking -> R.drawable.blink_thinking
        PhoneTaskActivity.Reading -> R.drawable.blink_reading
        PhoneTaskActivity.UsingTool -> R.drawable.blink_tool
        PhoneTaskActivity.Running -> R.drawable.blink_running
        PhoneTaskActivity.Waiting -> R.drawable.blink_waiting
        PhoneTaskActivity.Reconnecting -> eyes
    }

private const val CHANNEL_ID = "anya_task_activity"
private const val TAG_PREFIX = "anya.task.activity/"
private const val SETTINGS = "task_activity_settings"
private const val ENABLED = "island_enabled"
private const val DISMISSED = "dismissed/"

internal fun openTask(context: Context, session: String?, message: String?): PendingIntent {
    val intent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        action = "ai.anya.companion.TASK/$session/$message"
        putExtra("sessionId", session)
        putExtra("messageId", message)
    }
    return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}

class TaskDismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val tag = intent.action?.takeIf { it.startsWith(TAG_PREFIX) } ?: return
        context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).edit().putBoolean(DISMISSED + tag, true).apply()
    }
}

@Singleton
class TaskActivityNotifications @Inject constructor(@param:ApplicationContext private val context: Context) :
    SharedPreferences.OnSharedPreferenceChangeListener {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val settings = context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE)
    private data class Card(val session: String, val message: String, val phase: PhoneTaskActivity, val startedAt: Long)
    private val active = mutableMapOf<String, Card>()

    @Synchronized
    fun clearStale() {
        XiaomiTaskIsland.refresh(context)
        settings.registerOnSharedPreferenceChangeListener(this)
        manager.activeNotifications.filter { it.tag?.startsWith(TAG_PREFIX) == true }
            .forEach { manager.cancel(it.tag, it.id) }
    }

    @Synchronized
    override fun onSharedPreferenceChanged(prefs: SharedPreferences?, key: String?) {
        if (key != ENABLED) return
        active.forEach { (tag, card) ->
            if (settings.getBoolean(ENABLED, false)) show(tag, card) else manager.cancel(tag, 0)
        }
    }

    @Synchronized
    fun update(sessionId: String, messageId: String, state: PhoneTaskActivity?, startedAtEpochMs: Long) {
        val tag = TAG_PREFIX + messageId
        if (state == null) {
            active.remove(tag)
            manager.cancel(tag, 0)
            settings.edit().remove(DISMISSED + tag).apply()
            return
        }
        val card = Card(sessionId, messageId, state, startedAtEpochMs)
        active[tag] = card
        if (settings.getBoolean(ENABLED, false)) show(tag, card)
    }

    private fun show(tag: String, card: Card) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        if (!manager.areNotificationsEnabled() || settings.getBoolean(DISMISSED + tag, false)) return
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID,
            context.getString(R.string.task_activity_channel), NotificationManager.IMPORTANCE_LOW))
        val dismiss = PendingIntent.getBroadcast(context, 0, Intent(context, TaskDismissReceiver::class.java).setAction(tag),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(card.phase.statusIcon)
            .setContentTitle(context.getString(card.phase.label))
            .setContentText(context.getString(R.string.task_activity_open))
            .setCategory(Notification.CATEGORY_STATUS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openTask(context, card.session, card.message))
            .setDeleteIntent(dismiss)
            // The system also removes the card if the app is suspended and cannot reconcile.
            .setTimeoutAfter(120_000L)
        if (card.startedAt > 0) {
            builder.setWhen(card.startedAt.coerceAtMost(System.currentTimeMillis())).setShowWhen(true).setUsesChronometer(true)
        }
        val compact = when (card.phase) {
            PhoneTaskActivity.UsingTool -> DesignR.string.task_phase_tool
            PhoneTaskActivity.Reconnecting -> DesignR.string.task_phase_syncing
            PhoneTaskActivity.Waiting -> R.string.task_activity_waiting_short
            PhoneTaskActivity.Running -> R.string.task_activity_running_short
            else -> card.phase.label
        }
        val shortText = context.getString(compact)
        if (Build.VERSION.SDK_INT >= 36) {
            builder.setShortCriticalText(shortText)
                .addExtras(Bundle().apply { putBoolean("android.requestPromotedOngoing", true) })
        }
        val notification = builder.build()
        XiaomiTaskIsland.apply(context, notification, context.getString(card.phase.label), shortText)
        manager.notify(tag, 0, notification)
    }
}
