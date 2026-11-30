package ai.anya.companion.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import ai.anya.companion.R
import ai.anya.companion.core.common.di.ApplicationScope
import ai.anya.companion.core.domain.download.SessionTaskStatus
import ai.anya.companion.core.domain.repository.ConnectionRepository
import ai.anya.companion.core.domain.repository.ConnectionState
import ai.anya.companion.core.domain.repository.SessionRepository
import ai.anya.companion.notify.eyes
import ai.anya.companion.notify.label
import ai.anya.companion.notify.openTask
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@AndroidEntryPoint
class TaskStatusWidget : AppWidgetProvider() {
    @Inject lateinit var updates: WidgetUpdates

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = updates.refresh()
    override fun onDisabled(context: Context) = updates.stop()
}

@Singleton
class WidgetUpdates @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:ApplicationScope private val scope: CoroutineScope,
    private val sessions: dagger.Lazy<SessionRepository>,
    private val connection: dagger.Lazy<ConnectionRepository>,
) {
    private val manager = AppWidgetManager.getInstance(context)
    private val provider = ComponentName(context, TaskStatusWidget::class.java)
    private var observation: Job? = null
    private data class Display(val session: String?, val title: String?, val task: SessionTaskStatus?, val online: Boolean)

    @Synchronized
    fun refresh() {
        stop()
        if (manager.getAppWidgetIds(provider).isEmpty()) return
        observation = scope.launch {
            val repository = sessions.get()
            combine(repository.activeTaskStatuses, repository.sessions, connection.get().connectionState) { states, catalog, network ->
                val latest = states.maxByOrNull { it.value.startedAtEpochMs }
                Display(latest?.key, latest?.let { task -> catalog.firstOrNull { it.id == task.key }?.title },
                    latest?.value, network == ConnectionState.Connected)
            }.distinctUntilChanged().collect(::render)
        }
    }

    @Synchronized
    fun stop() {
        observation?.cancel()
        observation = null
    }

    private fun render(display: Display) {
        val task = display.task
        val views = RemoteViews(context.packageName, R.layout.task_status_widget)
        val phase = task?.state
        val label = when {
            !display.online -> R.string.task_widget_offline
            phase == null -> R.string.task_widget_idle
            else -> phase.label
        }
        views.setTextViewText(R.id.widget_title, display.title?.takeIf { it.isNotBlank() } ?: context.getString(R.string.app_name))
        views.setTextViewText(R.id.widget_status, context.getString(label))
        views.setImageViewResource(R.id.widget_eyes, if (display.online) phase?.eyes ?: R.drawable.eyes_running else R.drawable.eyes_syncing)
        val started = task?.startedAtEpochMs ?: 0L
        val timed = display.online && started > 0
        views.setViewVisibility(R.id.widget_elapsed, if (timed) View.VISIBLE else View.GONE)
        val elapsed = if (timed) (System.currentTimeMillis() - started).coerceAtLeast(0) else 0
        views.setChronometer(R.id.widget_elapsed, SystemClock.elapsedRealtime() - elapsed, null, timed)
        views.setOnClickPendingIntent(R.id.widget_root, openTask(context, display.session, task?.messageId))
        manager.updateAppWidget(provider, views)
    }
}
