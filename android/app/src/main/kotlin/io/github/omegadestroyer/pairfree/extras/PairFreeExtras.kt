package io.github.omegadestroyer.pairfree.extras

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import io.github.omegadestroyer.pairfree.R
import io.github.omegadestroyer.pairfree.bluetooth.Paired
import io.github.omegadestroyer.pairfree.protocol.Command
import io.github.omegadestroyer.pairfree.protocol.EarbudState
import io.github.omegadestroyer.pairfree.status.canNotify
import org.json.JSONObject

/**
 * Low-battery local alerts (<= 15%) with 20% hysteresis so each part alerts once per drop.
 */
object BatteryAlertNotifier {
    private const val CHANNEL = "battery_alerts"
    private const val PREF_ENABLED = "extras_battery_alert_enabled"
    private const val LOW_THRESHOLD = 15
    private const val RESET_THRESHOLD = 20
    private val alerted = mutableSetOf<String>()

    fun isEnabled(prefs: SharedPreferences): Boolean = prefs.getBoolean(PREF_ENABLED, true)

    fun setEnabled(prefs: SharedPreferences, enabled: Boolean) {
        prefs.edit { putBoolean(PREF_ENABLED, enabled) }
    }

    @SuppressLint("MissingPermission")
    fun check(context: Context, prefs: SharedPreferences, device: Paired, state: EarbudState) {
        if (!isEnabled(prefs) || !canNotify(context)) return
        val parts = listOf(
            "left" to context.getString(R.string.status_battery_left, "").trim(),
            "right" to context.getString(R.string.status_battery_right, "").trim(),
            "case" to context.getString(R.string.status_battery_case, "").trim(),
        )
        val commands = mapOf(
            "left" to Command.BATTERY_LEFT,
            "right" to Command.BATTERY_RIGHT,
            "case" to Command.BATTERY_CASE,
        )
        val lowParts = mutableListOf<String>()
        for ((key, label) in parts) {
            val pct = state.battery(commands.getValue(key))?.percent ?: continue
            val token = "${device.address}:$key"
            if (pct <= LOW_THRESHOLD) {
                if (alerted.add(token)) {
                    val cleanLabel = label.ifEmpty { key }
                    lowParts += "$cleanLabel $pct%"
                }
            } else if (pct >= RESET_THRESHOLD) {
                alerted.remove(token)
            }
        }
        if (lowParts.isEmpty()) return

        ensureChannel(context)
        val title = context.getString(R.string.battery_alert_title, device.shownName)
        val body = lowParts.joinToString(" · ")
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_status)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(("alert:${device.address}").hashCode(), notification)
    }

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL,
                    context.getString(R.string.battery_alert_channel),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }
    }
}

/**
 * Remembers the last noise-control mode per device and reapplies it on reconnect when enabled.
 */
object AutoReapplyNoise {
    private const val PREF_ENABLED_PREFIX = "extras_reapply_noise_"
    private const val PREF_MODE_PREFIX = "extras_last_noise_"

    fun isEnabled(prefs: SharedPreferences, address: String): Boolean =
        prefs.getBoolean("$PREF_ENABLED_PREFIX$address", false)

    fun setEnabled(prefs: SharedPreferences, address: String, enabled: Boolean) {
        prefs.edit { putBoolean("$PREF_ENABLED_PREFIX$address", enabled) }
    }

    fun savedMode(prefs: SharedPreferences, address: String): Int? =
        if (prefs.contains("$PREF_MODE_PREFIX$address")) prefs.getInt("$PREF_MODE_PREFIX$address", -1).takeIf { it >= 0 } else null

    fun saveMode(prefs: SharedPreferences, address: String, mode: Int) {
        if (mode >= 0) prefs.edit { putInt("$PREF_MODE_PREFIX$address", mode) }
    }
}

/**
 * Exports and imports PairFree SharedPreferences (EQ presets, device options, custom names) as JSON.
 */
object PrefsBackup {
    fun exportJson(prefs: SharedPreferences): String {
        val root = JSONObject()
        val entries = JSONObject()
        for ((k, v) in prefs.all) {
            when (v) {
                is Boolean -> entries.put(k, JSONObject().put("t", "b").put("v", v))
                is Int -> entries.put(k, JSONObject().put("t", "i").put("v", v))
                is Long -> entries.put(k, JSONObject().put("t", "l").put("v", v))
                is Float -> entries.put(k, JSONObject().put("t", "f").put("v", v.toDouble()))
                is String -> entries.put(k, JSONObject().put("t", "s").put("v", v))
            }
        }
        root.put("pairfree_backup_version", 1)
        root.put("entries", entries)
        return root.toString(2)
    }

    fun importJson(prefs: SharedPreferences, jsonText: String): Int {
        val root = JSONObject(jsonText)
        val entries = root.optJSONObject("entries") ?: return 0
        var count = 0
        prefs.edit {
            val keys = entries.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val item = entries.optJSONObject(k) ?: continue
                when (item.optString("t")) {
                    "b" -> { putBoolean(k, item.optBoolean("v")); count++ }
                    "i" -> { putInt(k, item.optInt("v")); count++ }
                    "l" -> { putLong(k, item.optLong("v")); count++ }
                    "f" -> { putFloat(k, item.optDouble("v").toFloat()); count++ }
                    "s" -> { putString(k, item.optString("v")); count++ }
                }
            }
        }
        return count
    }
}
