package com.local.randomringtone

import android.content.Context
import android.media.RingtoneManager
import android.net.Uri
import android.provider.Settings
import kotlin.random.Random

object RingtoneSwitcher {
    data class SwitchResult(
        val success: Boolean,
        val selectedId: String? = null,
        val message: String
    )

    private val switchLock = Any()

    fun switchToNext(context: Context, triggerReason: String): SwitchResult = synchronized(switchLock) {
        val appContext = context.applicationContext

        if (!Settings.System.canWrite(appContext)) {
            val msg = "$triggerReason: permesso WRITE_SETTINGS mancante."
            RingtonePrefs.appendLogCommit(appContext, msg)
            return SwitchResult(false, message = msg)
        }

        val enabledItems = RingtonePrefs.getEnabledItems(appContext)
        if (enabledItems.isEmpty()) {
            val msg = "$triggerReason: nessuna suoneria attiva."
            RingtonePrefs.appendLogCommit(appContext, msg)
            return SwitchResult(false, message = msg)
        }

        val activeId = RingtonePrefs.getActiveItemId(appContext)
        val mode = RingtonePrefs.getRotationMode(appContext)
        val candidates = buildCandidates(
            mode,
            enabledItems,
            activeId,
            RingtonePrefs.getCycleQueue(appContext)
        )

        for ((item, remainingQueue) in candidates) {
            val uri = Uri.parse(item.uri)
            if (!isUriReadable(appContext, uri)) continue

            return try {
                val verifyNote = applyRingtoneWithVerify(appContext, RingtoneManager.TYPE_RINGTONE, uri)
                RingtonePrefs.setActiveItemIdCommit(appContext, item.id)
                if (mode == RotationMode.CYCLE && remainingQueue != null) {
                    RingtonePrefs.setCycleQueueCommit(appContext, remainingQueue)
                }

                var notifNote = ""
                if (RingtonePrefs.isRotateNotificationEnabled(appContext)) {
                    if (RingtonePrefs.isNotifUseSameList(appContext)) {
                        val ok = runCatching {
                            RingtoneManager.setActualDefaultRingtoneUri(
                                appContext,
                                RingtoneManager.TYPE_NOTIFICATION,
                                uri
                            )
                        }.isSuccess
                        notifNote = if (ok) " + notifica" else " (notifica bloccata)"
                    } else {
                        val nr = switchNotificationOnly(appContext, triggerReason)
                        notifNote = if (nr.success) " + notifica separata" else ""
                    }
                }

                val msg = "$triggerReason [${modeLabel(mode)}]: ${item.name}$notifNote$verifyNote"
                RingtonePrefs.appendLogCommit(appContext, msg)
                SwitchResult(true, item.id, msg)
            } catch (e: Exception) {
                val msg = "$triggerReason: errore (${e.message ?: "sconosciuto"})"
                RingtonePrefs.appendLogCommit(appContext, msg)
                SwitchResult(false, message = msg)
            }
        }

        val msg = "$triggerReason: nessun file audio leggibile."
        RingtonePrefs.appendLogCommit(appContext, msg)
        return SwitchResult(false, message = msg)
    }

    fun switchNotificationOnly(context: Context, triggerReason: String): SwitchResult = synchronized(switchLock) {
        val appContext = context.applicationContext
        if (!Settings.System.canWrite(appContext)) {
            val msg = "$triggerReason: permesso WRITE_SETTINGS mancante."
            RingtonePrefs.appendLogCommit(appContext, msg)
            return SwitchResult(false, message = msg)
        }
        val enabled = RingtonePrefs.getEnabledNotifItems(appContext)
        if (enabled.isEmpty()) {
            return SwitchResult(false, message = "Nessun suono notifica attivo.")
        }
        val mode = RingtonePrefs.getRotationMode(appContext)
        val candidates = buildCandidates(
            mode,
            enabled,
            RingtonePrefs.getActiveNotifItemId(appContext),
            RingtonePrefs.getNotifCycleQueue(appContext)
        )
        for ((item, remaining) in candidates) {
            val uri = Uri.parse(item.uri)
            if (!isUriReadable(appContext, uri)) continue
            return try {
                RingtoneManager.setActualDefaultRingtoneUri(
                    appContext,
                    RingtoneManager.TYPE_NOTIFICATION,
                    uri
                )
                RingtonePrefs.setActiveNotifItemIdCommit(appContext, item.id)
                if (mode == RotationMode.CYCLE && remaining != null) {
                    RingtonePrefs.setNotifCycleQueueCommit(appContext, remaining)
                }
                val msg = "Notifica [${modeLabel(mode)}]: ${item.name}"
                RingtonePrefs.appendLogCommit(appContext, msg)
                SwitchResult(true, item.id, msg)
            } catch (e: Exception) {
                val msg = "Errore notifica: ${e.message ?: "sconosciuto"}"
                RingtonePrefs.appendLogCommit(appContext, msg)
                SwitchResult(false, message = msg)
            }
        }
        return SwitchResult(false, message = "Nessun audio notifica leggibile.")
    }

    fun setSpecificItem(
        context: Context,
        item: RingtoneItem,
        isNotification: Boolean
    ): SwitchResult = synchronized(switchLock) {
        val appContext = context.applicationContext
        if (!Settings.System.canWrite(appContext)) {
            val msg = "Permesso WRITE_SETTINGS mancante."
            RingtonePrefs.appendLogCommit(appContext, msg)
            return SwitchResult(false, message = msg)
        }
        val uri = Uri.parse(item.uri)
        if (!isUriReadable(appContext, uri)) {
            return SwitchResult(false, message = "File audio non più leggibile.")
        }
        return try {
            val type = if (isNotification) RingtoneManager.TYPE_NOTIFICATION else RingtoneManager.TYPE_RINGTONE
            val verifyNote = applyRingtoneWithVerify(appContext, type, uri)
            if (isNotification) {
                RingtonePrefs.setActiveNotifItemIdCommit(appContext, item.id)
            } else {
                RingtonePrefs.setActiveItemIdCommit(appContext, item.id)
                if (RingtonePrefs.isRotateNotificationEnabled(appContext) &&
                    RingtonePrefs.isNotifUseSameList(appContext)
                ) {
                    runCatching {
                        RingtoneManager.setActualDefaultRingtoneUri(
                            appContext,
                            RingtoneManager.TYPE_NOTIFICATION,
                            uri
                        )
                    }
                }
            }
            val label = if (isNotification) "Notifica impostata" else "Impostata"
            val msg = "$label: ${item.name}$verifyNote"
            RingtonePrefs.appendLogCommit(appContext, msg)
            SwitchResult(true, item.id, msg)
        } catch (e: Exception) {
            val msg = "Errore impostazione: ${e.message ?: "sconosciuto"}"
            RingtonePrefs.appendLogCommit(appContext, msg)
            SwitchResult(false, message = msg)
        }
    }

    private fun applyRingtoneWithVerify(context: Context, type: Int, uri: Uri): String {
        RingtoneManager.setActualDefaultRingtoneUri(context, type, uri)
        val firstCheck = runCatching {
            RingtoneManager.getActualDefaultRingtoneUri(context, type)
        }.getOrNull()
        if (firstCheck?.toString() == uri.toString()) return ""

        if (type == RingtoneManager.TYPE_RINGTONE) {
            runCatching {
                Settings.System.putString(context.contentResolver, Settings.System.RINGTONE, uri.toString())
            }
        }
        val secondCheck = runCatching {
            RingtoneManager.getActualDefaultRingtoneUri(context, type)
        }.getOrNull()
        return if (secondCheck?.toString() == uri.toString()) {
            " [fallback OK]"
        } else {
            " [sistema=${secondCheck ?: "null"}]"
        }
    }

    private fun modeLabel(mode: RotationMode): String = when (mode) {
        RotationMode.CYCLE -> "Ciclo"
        RotationMode.SEQUENTIAL -> "Ordine"
        RotationMode.RANDOM -> "Casuale"
    }

    private fun buildCandidates(
        mode: RotationMode,
        enabled: List<RingtoneItem>,
        activeId: String?,
        existingQueue: List<String>
    ): List<Pair<RingtoneItem, List<String>?>> {
        return when (mode) {
            RotationMode.CYCLE -> {
                val byId = enabled.associateBy { it.id }
                val queue = existingQueue.filter { it in byId }.toMutableList()
                if (queue.isEmpty()) {
                    queue.addAll(enabled.map { it.id }.shuffled(Random.Default))
                    if (queue.size > 1 && queue.first() == activeId) {
                        val last = queue.size - 1
                        val tmp = queue[0]
                        queue[0] = queue[last]
                        queue[last] = tmp
                    }
                }
                val out = ArrayList<Pair<RingtoneItem, List<String>?>>()
                val working = queue.toMutableList()
                while (working.isNotEmpty()) {
                    val pickId = working.removeAt(0)
                    val item = byId[pickId] ?: continue
                    out.add(item to working.toList())
                }
                val tried = out.map { it.first.id }.toSet()
                for (item in enabled.filter { it.id !in tried }.shuffled(Random.Default)) {
                    out.add(item to emptyList())
                }
                out
            }
            RotationMode.SEQUENTIAL -> {
                val activeIdx = enabled.indexOfFirst { it.id == activeId }
                val startIdx = if (activeIdx >= 0) (activeIdx + 1) % enabled.size else 0
                List(enabled.size) { offset -> enabled[(startIdx + offset) % enabled.size] to null }
            }
            RotationMode.RANDOM -> {
                val others = enabled.filter { it.id != activeId }.shuffled(Random.Default)
                val same = enabled.filter { it.id == activeId }
                (if (others.isNotEmpty()) others + same else enabled).map { it to null }
            }
        }
    }

    private fun isUriReadable(context: Context, uri: Uri): Boolean {
        return runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        }.getOrDefault(false)
    }
}