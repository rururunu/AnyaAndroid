package ai.anya.companion

import android.app.Notification
import ai.anya.companion.core.domain.repository.ConnectionRepository
import ai.anya.companion.core.domain.repository.SessionRepository
import android.content.pm.ServiceInfo
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

/**
 * Keep the process alive while the app is in background.
 *
 * Without a foreground service, Android may suspend/kill the WebSocket,
 * causing missed desktop-triggered ask/tool-approval interactions.
 */
@AndroidEntryPoint
class KeepAliveService : Service() {
    @Inject lateinit var connection: dagger.Lazy<ConnectionRepository>
    @Inject lateinit var sessions: dagger.Lazy<SessionRepository>
    private val scope = MainScope()
    private var listener: Job? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = buildOngoingNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTI_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING)
            } else {
                startForeground(NOTI_ID, notification)
            }
        } catch (error: IllegalStateException) {
            timber.log.Timber.w(error, "System declined background messaging service promotion")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (listener == null) {
            listener = scope.launch(Dispatchers.IO) {
                val repository = connection.get()
                repository.backgroundConnectionRequested.collect { enabled ->
                    if (enabled) {
                        repository.nudge()
                        sessions.get().requestDeliverySync()
                    } else {
                        stopSelf()
                    }
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val ch = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.keep_alive_channel),
            NotificationManager.IMPORTANCE_LOW,
        )
        ch.description = getString(R.string.keep_alive_channel_desc)
        ch.setShowBadge(false)
        nm.createNotificationChannel(ch)
    }

    private fun buildOngoingNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.keep_alive_title))
            .setContentText(getString(R.string.keep_alive_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private companion object {
        const val CHANNEL_ID = "anya_keep_alive"
        const val NOTI_ID = 2001
    }
}


