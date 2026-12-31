package com.local.randomringtone

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

object RingtonePrefs {
    private const val PREFS_NAME = "random_ringtone_prefs"

    private const val KEY_MIGRATED_V2 = "migrated_v2"
    private const val KEY_ITEMS_JSON = "ringtone_items_json"
    private const val KEY_ACTIVE_ITEM_ID = "active_item_id"
    private const val KEY_ROTATION_MODE = "rotation_mode"
    private const val KEY_CYCLE_QUEUE = "cycle_queue_json"

    private const val KEY_ROTATE_NOTIFICATION = "rotate_notification"
    private const val KEY_NOTIF_USE_SAME_LIST = "notif_use_same_list"
    private const val KEY_NOTIF_ITEMS_JSON = "notif_items_json"
    private const val KEY_NOTIF_ACTIVE_ID = "notif_active_id"
    private const val KEY_NOTIF_CYCLE_QUEUE = "notif_cycle_queue_json"

    private const val KEY_DAILY_SWITCH = "daily_switch"
    private const val KEY_LAST_CALL_STATE = "last_call_state"
    private const val KEY_LOG_HISTORY = "log_history_json"
    private const val KEY_APP_LANGUAGE = "app_language_tag"

    private const val MAX_LOG_ENTRIES = 10
    private const val LEGACY_SLOT_COUNT = 3
    private const val LEGACY_KEY_ACTIVE_SLOT = "active_slot"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun ensureMigrated(context: Context) {
        val p = prefs(context)
        if (p.getBoolean(KEY_MIGRATED_V2, false)) return

        val items = mutableListOf<RingtoneItem>()
        val legacyActive = p.getInt(LEGACY_KEY_ACTIVE_SLOT, -1)
        var migratedActiveId: String? = null

        for (i in 0 until LEGACY_SLOT_COUNT) {
            val uri = p.getString("slot_uri_$i", null)
            val name = p.getString("slot_name_$i", null)
            if (!uri.isNullOrBlank()) {
                val id = UUID.randomUUID().toString()
                items.add(
                    RingtoneItem(
                        id = id,
                        uri = uri,
                        name = name ?: "Suoneria ${i + 1}",
                        enabled = true
                    )
                )
                if (i == legacyActive) migratedActiveId = id
            }
        }

        val editor = p.edit().putBoolean(KEY_MIGRATED_V2, true)
        if (items.isNotEmpty()) {
            editor.putString(KEY_ITEMS_JSON, serializeItems(items))
            if (migratedActiveId != null) editor.putString(KEY_ACTIVE_ITEM_ID, migratedActiveId)
        }
        val legacyLastLog = p.getString("last_log", null)
        if (!legacyLastLog.isNullOrBlank()) {
            editor.putString(KEY_LOG_HISTORY, JSONArray().put(legacyLastLog).toString())
        }
        editor.commit()
    }

    // --- RINGTONES ---
    fun getItems(context: Context): List<RingtoneItem> {
        ensureMigrated(context)
        return parseItems(prefs(context).getString(KEY_ITEMS_JSON, null))
    }

    fun saveItemsCommit(context: Context, items: List<RingtoneItem>) {
        ensureMigrated(context)
        val validIds = items.filter { it.enabled }.map { it.id }.toSet()
        val cleanedQueue = getCycleQueue(context).filter { it in validIds }
        val editor = prefs(context).edit()
            .putString(KEY_ITEMS_JSON, serializeItems(items))
            .putString(KEY_CYCLE_QUEUE, serializeStringList(cleanedQueue))
        val activeId = getActiveItemId(context)
        if (activeId != null && items.none { it.id == activeId }) editor.remove(KEY_ACTIVE_ITEM_ID)
        editor.commit()
    }

    fun getEnabledItems(context: Context): List<RingtoneItem> = getItems(context).filter { it.enabled }

    fun getActiveItemId(context: Context): String? {
        ensureMigrated(context)
        return prefs(context).getString(KEY_ACTIVE_ITEM_ID, null)
    }

    fun setActiveItemIdCommit(context: Context, id: String?) {
        val editor = prefs(context).edit()
        if (id.isNullOrBlank()) editor.remove(KEY_ACTIVE_ITEM_ID)
        else editor.putString(KEY_ACTIVE_ITEM_ID, id)
        editor.commit()
    }

    fun getCycleQueue(context: Context): List<String> =
        parseStringList(prefs(context).getString(KEY_CYCLE_QUEUE, null))

    fun setCycleQueueCommit(context: Context, ids: List<String>) {
        prefs(context).edit().putString(KEY_CYCLE_QUEUE, serializeStringList(ids)).commit()
    }

    // --- NOTIFICATIONS ---
    fun isRotateNotificationEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ROTATE_NOTIFICATION, false)

    fun setRotateNotificationCommit(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ROTATE_NOTIFICATION, enabled).commit()
    }

    fun isNotifUseSameList(context: Context): Boolean =
        prefs(context).getBoolean(KEY_NOTIF_USE_SAME_LIST, true)

    fun setNotifUseSameListCommit(context: Context, sameList: Boolean) {
        prefs(context).edit().putBoolean(KEY_NOTIF_USE_SAME_LIST, sameList).commit()
    }

    fun getNotifItems(context: Context): List<RingtoneItem> =
        parseItems(prefs(context).getString(KEY_NOTIF_ITEMS_JSON, null))

    fun saveNotifItemsCommit(context: Context, items: List<RingtoneItem>) {
        val validIds = items.filter { it.enabled }.map { it.id }.toSet()
        val cleanedQueue = getNotifCycleQueue(context).filter { it in validIds }
        val editor = prefs(context).edit()
            .putString(KEY_NOTIF_ITEMS_JSON, serializeItems(items))
            .putString(KEY_NOTIF_CYCLE_QUEUE, serializeStringList(cleanedQueue))
        val activeId = getActiveNotifItemId(context)
        if (activeId != null && items.none { it.id == activeId }) editor.remove(KEY_NOTIF_ACTIVE_ID)
        editor.commit()
    }

    fun getEnabledNotifItems(context: Context): List<RingtoneItem> =
        getNotifItems(context).filter { it.enabled }

    fun getActiveNotifItemId(context: Context): String? =
        prefs(context).getString(KEY_NOTIF_ACTIVE_ID, null)

    fun setActiveNotifItemIdCommit(context: Context, id: String?) {
        val editor = prefs(context).edit()
        if (id.isNullOrBlank()) editor.remove(KEY_NOTIF_ACTIVE_ID)
        else editor.putString(KEY_NOTIF_ACTIVE_ID, id)
        editor.commit()
    }

    fun getNotifCycleQueue(context: Context): List<String> =
        parseStringList(prefs(context).getString(KEY_NOTIF_CYCLE_QUEUE, null))

    fun setNotifCycleQueueCommit(context: Context, ids: List<String>) {
        prefs(context).edit().putString(KEY_NOTIF_CYCLE_QUEUE, serializeStringList(ids)).commit()
    }

    // --- GENERAL ---
    fun getRotationMode(context: Context): RotationMode =
        RotationMode.fromKey(prefs(context).getString(KEY_ROTATION_MODE, RotationMode.CYCLE.key))

    fun setRotationModeCommit(context: Context, mode: RotationMode) {
        prefs(context).edit().putString(KEY_ROTATION_MODE, mode.key).commit()
    }

    fun isDailySwitchEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DAILY_SWITCH, false)

    fun setDailySwitchCommit(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_DAILY_SWITCH, enabled).commit()
    }

    fun getLastCallState(context: Context): String? =
        prefs(context).getString(KEY_LAST_CALL_STATE, null)

    fun setLastCallStateCommit(context: Context, state: String) {
        prefs(context).edit().putString(KEY_LAST_CALL_STATE, state).commit()
    }

    fun getLogHistory(context: Context): List<String> {
        ensureMigrated(context)
        return parseStringList(prefs(context).getString(KEY_LOG_HISTORY, null))
    }

    fun appendLogCommit(context: Context, message: String) {
        val time = SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault()).format(Date())
        val updated = ArrayList<String>(MAX_LOG_ENTRIES)
        updated.add("[$time] $message")
        for (item in getLogHistory(context)) {
            if (updated.size >= MAX_LOG_ENTRIES) break
            updated.add(item)
        }
        prefs(context).edit().putString(KEY_LOG_HISTORY, serializeStringList(updated)).commit()
    }

    fun clearLogCommit(context: Context) {
        prefs(context).edit().remove(KEY_LOG_HISTORY).commit()
    }

    fun getAppLanguageTag(context: Context): String =
        prefs(context).getString(KEY_APP_LANGUAGE, "").orEmpty()

    fun setAppLanguageTagCommit(context: Context, tag: String) {
        prefs(context).edit().putString(KEY_APP_LANGUAGE, tag).commit()
    }

    private fun parseItems(raw: String?): List<RingtoneItem> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val list = ArrayList<RingtoneItem>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val id = obj.optString("id")
                val uri = obj.optString("uri")
                if (id.isNotBlank() && uri.isNotBlank()) {
                    list.add(
                        RingtoneItem(
                            id = id,
                            uri = uri,
                            name = obj.optString("name", "Suoneria"),
                            mimeType = obj.optString("mimeType", "audio/mpeg"),
                            durationMs = obj.optLong("durationMs", 0L),
                            enabled = obj.optBoolean("enabled", true),
                            isTrimmed = obj.optBoolean("isTrimmed", false)
                        )
                    )
                }
            }
            list
        }.getOrDefault(emptyList())
    }

    private fun serializeItems(items: List<RingtoneItem>): String {
        val arr = JSONArray()
        for (item in items) {
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("uri", item.uri)
                    .put("name", item.name)
                    .put("mimeType", item.mimeType)
                    .put("durationMs", item.durationMs)
                    .put("enabled", item.enabled)
                    .put("isTrimmed", item.isTrimmed)
            )
        }
        return arr.toString()
    }

    private fun parseStringList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val list = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val v = arr.optString(i)
                if (v.isNotBlank()) list.add(v)
            }
            list
        }.getOrDefault(emptyList())
    }

    private fun serializeStringList(values: List<String>): String {
        val arr = JSONArray()
        for (v in values) arr.put(v)
        return arr.toString()
    }
}