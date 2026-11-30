package ai.anya.companion.notify

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import ai.anya.companion.MainActivity
import ai.anya.companion.R
import ai.anya.companion.core.common.di.ApplicationScope
import ai.anya.companion.core.designsystem.haptic.AnyaHaptics
import ai.anya.companion.core.domain.repository.AppUpdateMonitor
import ai.anya.companion.core.domain.download.PhoneTaskActivity
import ai.anya.companion.core.model.protocol.ServerMessage
import ai.anya.companion.core.model.update.AppUpdateInfo
import ai.anya.companion.core.model.update.formatDisplayVersion
import ai.anya.companion.core.network.gateway.RemoteGatewayClient
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Surfaces desktop-side interactions as system notifications with vibration:
 * task finished, ask-user questions, and tool approvals. When the app is in
 * the foreground we only vibrate (the in-app panel is already visible).
 */
@Singleton
class CompanionNotifier @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: Context,
    private val gateway: RemoteGatewayClient,
    private val updateMonitor: AppUpdateMonitor,
    private val taskUpdates: TaskActivityNotifications,
    @ApplicationScope private val appScope: CoroutineScope,
) : ai.anya.companion.core.domain.download.CompletionNotifier {
    private var foregroundCount = 0
    private var notificationId = 1000
    /** requestId → posted notification id, so phone/desktop resolve can clear it. */
    private val postedByRequestId = mutableMapOf<String, Int>()

    fun start(app: Application) {
        taskUpdates.clearStale()
        createChannel(app)
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                foregroundCount++
            }

            override fun onActivityStopped(activity: Activity) {
                foregroundCount = (foregroundCount - 1).coerceAtLeast(0)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        appScope.launch {
            updateMonitor.newlyAvailable.collect { info ->
                postUpdateNotification(app, info)
            }
        }
        appScope.launch {
            gateway.incoming.collect { message ->
                if (message !is ServerMessage.Event) return@collect
                when (message.name) {
                    "chat.completion" -> {
                        if (message.data.string("requestOrigin") == "scheduled") return@collect
                        val session = message.data.string("sessionId") ?: return@collect
                        val turn = message.data.string("messageId") ?: return@collect
                        completed(session, turn)
                    }
                    "chat.finished", "ChatFinished" -> {
                        // Scheduled turns and their delivery replays share the repository's deduplication.
                        if (message.data.string("requestOrigin") != null) return@collect
                        if (message.data.string("sessionId")?.startsWith("session-task-") == true) return@collect
                        onAlert(
                            app,
                            title = "回答完成",
                            body = message.data.string("content")
                                ?.replace('\n', ' ')
                                ?.trim()
                                ?.take(80)
                                .orEmpty()
                                .ifBlank { "Anya 已完成本次回答" },
                            sessionId = message.data.string("sessionId"),
                            requestId = null,
                        )
                    }
                    "ask-user", "ask.user", "AskUser" -> {
                        onAlert(
                            app,
                            title = "需要你的回答",
                            body = message.data.string("title").orEmpty().ifBlank { "桌面端发来一个问题" },
                            sessionId = message.data.string("sessionId"),
                            requestId = message.data.string("requestId"),
                        )
                    }
                    "tool-approval", "tool.approval" -> {
                        onAlert(
                            app,
                            title = "工具审批",
                            body = listOfNotNull(
                                message.data.string("title"),
                                message.data.string("toolName"),
                            ).firstOrNull { it.isNotBlank() } ?: "有工具操作等待你的批准",
                            sessionId = message.data.string("sessionId"),
                            requestId = message.data.string("requestId"),
                        )
                    }
                    "path.permission", "path-permission", "PathPermission" -> {
                        onAlert(
                            app,
                            title = "路径权限",
                            body = listOfNotNull(
                                message.data.string("title"),
                                message.data.string("preview"),
                                message.data.string("toolName"),
                            ).firstOrNull { it.isNotBlank() } ?: "需要路径访问权限",
                            sessionId = message.data.string("sessionId"),
                            requestId = message.data.string("requestId"),
                        )
                    }
                    "file.offer", "file-offer", "FileOffer" -> {
                        val name = message.data.string("name")
                            ?.takeIf { it.isNotBlank() }
                            ?: message.data.string("path")?.substringAfterLast('/')
                            ?: "文件"
                        onAlert(
                            app,
                            title = "收到文件",
                            body = name,
                            sessionId = message.data.string("sessionId"),
                            requestId = message.data.string("offerId"),
                        )
                    }
                    "url.offer", "url-offer", "UrlOffer" -> {
                        val label = message.data.string("label")
                            ?.takeIf { it.isNotBlank() }
                            ?: "预览链接"
                        onAlert(
                            app,
                            title = "收到链接",
                            body = label,
                            sessionId = message.data.string("sessionId"),
                            requestId = message.data.string("offerId"),
                        )
                    }
                    "interaction.resolved", "interaction-resolved" -> {
                        message.data.string("requestId")?.let { clearByRequestId(app, it) }
                    }
                    else -> Unit
                }
            }
        }
    }

    override fun taskActivity(sessionId: String, messageId: String, state: PhoneTaskActivity?, startedAtEpochMs: Long) {
        taskUpdates.update(sessionId, messageId, state, startedAtEpochMs)
    }

    override fun completed(sessionId: String, messageId: String) {
        postNotification(context, context.getString(R.string.task_complete_title),
            context.getString(R.string.task_complete_body), sessionId, null, messageId)
    }

    override fun scheduled(sessionId: String, messageId: String, title: String?, preview: String?): Boolean {
        val name = title?.trim()?.takeIf { it.isNotEmpty() }
        val label = if (name == null) context.getString(R.string.scheduled_notification_channel)
            else context.getString(R.string.scheduled_notification_title, name)
        val text = preview?.trim()?.takeIf { it.isNotEmpty() } ?: context.getString(R.string.scheduled_notification_body)
        return postNotification(context, label, text, sessionId, null, messageId, SCHEDULED_CHANNEL_ID)
    }

    private fun onAlert(
        context: Context,
        title: String,
        body: String,
        sessionId: String?,
        requestId: String?,
    ) {
        if (foregroundCount > 0) {
            vibrate(context)
            return
        }
        postNotification(context, title, body, sessionId, requestId)
    }

    private fun vibrate(context: Context) {
        // Foreground alerts go through the same Pulsar-backed engine as in-app feedback.
        AnyaHaptics(context.applicationContext).notification()
    }

    private fun postNotification(
        context: Context,
        title: String,
        body: String,
        sessionId: String?,
        requestId: String?,
        messageId: String? = null,
        channelId: String = CHANNEL_ID,
    ): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled() ||
            manager.getNotificationChannel(channelId)?.importance == NotificationManager.IMPORTANCE_NONE
        ) return false
        val scheduled = channelId == SCHEDULED_CHANNEL_ID
        // Intent extras do not participate in PendingIntent identity.
        val tag = if (scheduled) "scheduled/${android.net.Uri.encode(sessionId)}/${android.net.Uri.encode(messageId)}" else messageId
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (scheduled) action = "${context.packageName}.$tag"
            if (!sessionId.isNullOrBlank()) putExtra("sessionId", sessionId)
            if (messageId != null) putExtra("messageId", messageId)
        }
        val id = notificationId++
        val pending = PendingIntent.getActivity(
            context,
            messageId?.hashCode() ?: requestId?.hashCode() ?: sessionId?.hashCode() ?: id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(if (scheduled) R.drawable.ic_scheduled_notification else R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOnlyAlertOnce(messageId != null)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        if (tag == null) manager.notify(id, notification)
        else manager.notify(tag, 0, notification)
        if (!requestId.isNullOrBlank()) {
            postedByRequestId[requestId]?.let { manager.cancel(it) }
            postedByRequestId[requestId] = id
        }
        return true
    }

    private fun clearByRequestId(context: Context, requestId: String) {
        val id = postedByRequestId.remove(requestId) ?: return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancel(id)
    }

    private fun postUpdateNotification(context: Context, info: AppUpdateInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val version = formatDisplayVersion(info.version)
        val body = info.notes.replace('\n', ' ').trim().take(120).ifBlank {
            context.getString(R.string.update_notification_body, version)
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_ABOUT, true)
        }
        val pending = PendingIntent.getActivity(
            context,
            UPDATE_NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, UPDATE_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(context.getString(R.string.update_notification_title, version))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(UPDATE_NOTIFICATION_ID, notification)
        updateMonitor.markNotified(info.version)
    }

    private fun createChannel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                SCHEDULED_CHANNEL_ID,
                context.getString(R.string.scheduled_notification_channel),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.scheduled_notification_channel_description)
                enableVibration(true)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Anya 交互提醒",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "任务完成、询问与工具审批提醒"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 40, 60, 40)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                UPDATE_CHANNEL_ID,
                context.getString(R.string.update_notification_channel),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.getString(R.string.update_notification_channel_desc)
            },
        )
    }

    private fun JsonObject.string(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull

    companion object {
        const val EXTRA_OPEN_ABOUT = "ai.anya.companion.OPEN_ABOUT"
        private const val CHANNEL_ID = "anya_alerts"
        private const val SCHEDULED_CHANNEL_ID = "anya_scheduled_messages"
        private const val UPDATE_CHANNEL_ID = "anya_updates"
        private const val UPDATE_NOTIFICATION_ID = 4101
    }
}
