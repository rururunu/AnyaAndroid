package ai.anya.companion.feature.settings

import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import ai.anya.companion.core.designsystem.component.GroupedDivider
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect

private const val SETTINGS = "task_activity_settings"
private const val ISLAND_ENABLED = "island_enabled"
private const val GUIDE_SEEN = "notification_guide_seen"

@Composable
public fun NotificationOnboarding(onRequestPermission: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE) }
    var visible by remember(prefs) { mutableStateOf(!prefs.getBoolean(GUIDE_SEEN, false)) }
    if (!visible) return
    val manager = context.getSystemService(NotificationManager::class.java)
    val alreadyAllowed = manager.areNotificationsEnabled()
    val canRequest = Build.VERSION.SDK_INT >= 33 && !alreadyAllowed
    var requestNotifications by rememberSaveable { mutableStateOf(true) }
    var islandEnabled by rememberSaveable { mutableStateOf(prefs.getBoolean(ISLAND_ENABLED, false)) }
    fun dismiss() {
        prefs.edit().putBoolean(GUIDE_SEEN, true).apply()
        visible = false
    }
    AlertDialog(
        onDismissRequest = ::dismiss,
        title = { Text(stringResource(R.string.task_notification_preferences)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (canRequest) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.task_notification_allow),
                        subtitle = stringResource(R.string.task_notification_allow_hint),
                        checked = requestNotifications,
                        onCheckedChange = { requestNotifications = it },
                    )
                } else {
                    Text(stringResource(if (alreadyAllowed) R.string.task_notification_granted else R.string.task_notification_disabled))
                }
                SettingsSwitchRow(
                    title = stringResource(R.string.task_island),
                    subtitle = stringResource(R.string.task_island_hint),
                    checked = islandEnabled,
                    onCheckedChange = { islandEnabled = it },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                prefs.edit().putBoolean(ISLAND_ENABLED, islandEnabled).apply()
                dismiss()
                if (canRequest && requestNotifications) onRequestPermission()
            }) { Text(stringResource(R.string.task_notification_save)) }
        },
        dismissButton = {
            TextButton(onClick = ::dismiss) { Text(stringResource(R.string.task_notification_later)) }
        },
    )
}

@Composable
internal fun TaskNotificationSettings() {
    val context = LocalContext.current
    val manager = context.getSystemService(NotificationManager::class.java)
    val prefs = remember(context) { context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE) }
    var enabled by remember(prefs) { mutableStateOf(prefs.getBoolean(ISLAND_ENABLED, false)) }
    var notificationsAllowed by remember { mutableStateOf(manager.areNotificationsEnabled()) }
    var liveAllowed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(context) {
        enabled = prefs.getBoolean(ISLAND_ENABLED, false)
        notificationsAllowed = manager.areNotificationsEnabled()
        liveAllowed = Build.VERSION.SDK_INT >= 36 && manager.canPostPromotedNotifications()
        onPauseOrDispose { }
    }
    SettingsSwitchRow(
        title = stringResource(R.string.task_island),
        subtitle = stringResource(when {
            !notificationsAllowed -> R.string.task_notification_disabled
            enabled && Build.VERSION.SDK_INT >= 36 && !liveAllowed -> R.string.task_island_system_disabled
            else -> R.string.task_island_hint
        }),
        checked = enabled,
        onCheckedChange = {
            prefs.edit().putBoolean(ISLAND_ENABLED, it).apply()
            enabled = it
        },
    )
    val systemIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    GroupedDivider()
    GeneralSettingsLink(
        title = stringResource(R.string.task_notification_system_settings),
        onClick = { context.startActivity(systemIntent) },
    )
    if (enabled && notificationsAllowed && Build.VERSION.SDK_INT >= 36) {
        GroupedDivider()
        GeneralSettingsLink(
            title = stringResource(R.string.task_island_system_settings),
            onClick = {
                val promoted = Intent("android.settings.MANAGE_APP_PROMOTED_NOTIFICATIONS")
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                try {
                    context.startActivity(promoted)
                } catch (_: ActivityNotFoundException) {
                    context.startActivity(systemIntent)
                }
            },
        )
    }
}
