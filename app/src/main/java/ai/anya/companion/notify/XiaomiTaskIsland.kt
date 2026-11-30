package ai.anya.companion.notify

import android.app.Notification
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import ai.anya.companion.R
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Optional HyperOS 3 local focus notification for a Xiaomi-approved task business. */
internal object XiaomiTaskIsland {
    @Volatile private var allowed = false
    private var nextCheck = 0L

    @Synchronized
    fun refresh(context: Context) {
        if (!Build.MANUFACTURER.equals("Xiaomi", true) || context.getString(R.string.xiaomi_task_business).isBlank()) return
        val now = SystemClock.elapsedRealtime()
        if (now < nextCheck) return
        nextCheck = now + TimeUnit.MINUTES.toMillis(1)
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            allowed = try {
                val resolver = app.contentResolver
                Settings.System.getInt(resolver, "notification_focus_protocol", 0) >= 3 &&
                    resolver.call(Uri.parse("content://miui.statusbar.notification.public"), "canShowFocus",
                        null, Bundle().apply { putString("package", app.packageName) })
                        ?.getBoolean("canShowFocus", false) == true
            } catch (_: RuntimeException) {
                false
            }
        }
    }

    fun apply(context: Context, notification: Notification, title: String, shortText: String) {
        refresh(context)
        if (!allowed) return
        val picture = "miui.focus.pic_eyes"
        val icon = JSONObject().put("type", 1).put("pic", picture)
        val text = JSONObject().put("title", shortText)
        val big = JSONObject().put("imageTextInfoLeft",
            JSONObject().put("type", 1).put("picInfo", icon).put("textInfo", text))
        val island = JSONObject().put("bigIslandArea", big).put("smallIslandArea", JSONObject().put("picInfo", icon))
        val base = JSONObject().put("type", 2).put("title", title)
            .put("content", context.getString(R.string.task_activity_open))
        val parameters = JSONObject().put("protocol", 1)
            .put("business", context.getString(R.string.xiaomi_task_business))
            .put("updatable", true).put("enableFloat", false).put("islandFirstFloat", false)
            .put("filterWhenNoPermission", false)
            .put("baseInfo", base).put("param_island", island)
        notification.extras.putBundle("miui.focus.pics", Bundle().apply { putParcelable(picture, notification.smallIcon) })
        notification.extras.putString("miui.focus.param", JSONObject().put("param_v2", parameters).toString())
    }
}
