package com.local.randomringtone

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.util.concurrent.Executors

class DailySwitchReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_DAILY_SWITCH) return
        val appContext = context.applicationContext
        if (!RingtonePrefs.isDailySwitchEnabled(appContext)) return

        val nextTrigger = System.currentTimeMillis() + AlarmManager.INTERVAL_DAY
        saveNextTriggerMs(appContext, nextTrigger)
        scheduleAlarmAt(appContext, nextTrigger)

        val pendingResult = goAsync()
        executor.execute {
            try {
                RingtoneSwitcher.switchToNext(appContext, "Cambio giornaliero")
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_DAILY_SWITCH = "com.local.randomringtone.ACTION_DAILY_SWITCH"
        private const val REQUEST_CODE = 1001
        private const val PREFS_NAME = "random_ringtone_prefs"
        private const val KEY_DAILY_NEXT_MS = "daily_next_trigger_ms"
        private val executor = Executors.newSingleThreadExecutor()

        private fun prefs(context: Context) =
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        private fun saveNextTriggerMs(context: Context, timestampMs: Long) {
            prefs(context).edit().putLong(KEY_DAILY_NEXT_MS, timestampMs).commit()
        }

        private fun getNextTriggerMs(context: Context): Long =
            prefs(context).getLong(KEY_DAILY_NEXT_MS, 0L)

        fun applySchedule(context: Context, enabled: Boolean) {
            val appContext = context.applicationContext
            val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pi = buildPendingIntent(appContext, PendingIntent.FLAG_UPDATE_CURRENT) ?: return

            if (enabled) {
                val nextTrigger = System.currentTimeMillis() + AlarmManager.INTERVAL_DAY
                saveNextTriggerMs(appContext, nextTrigger)
                scheduleAlarmAt(appContext, nextTrigger, alarmManager, pi)
            } else {
                alarmManager.cancel(pi)
                pi.cancel()
                prefs(appContext).edit().remove(KEY_DAILY_NEXT_MS).commit()
            }
        }

        fun ensureScheduledIfNeeded(context: Context) {
            val appContext = context.applicationContext
            if (!RingtonePrefs.isDailySwitchEnabled(appContext)) return

            val now = System.currentTimeMillis()
            val savedNext = getNextTriggerMs(appContext)

            when {
                savedNext in 1L..now -> {
                    val nextTrigger = now + AlarmManager.INTERVAL_DAY
                    saveNextTriggerMs(appContext, nextTrigger)
                    scheduleAlarmAt(appContext, nextTrigger)
                    executor.execute {
                        RingtoneSwitcher.switchToNext(appContext, "Cambio giornaliero")
                    }
                }
                savedNext > now -> {
                    scheduleAlarmAt(appContext, savedNext)
                }
                else -> {
                    applySchedule(appContext, true)
                }
            }
        }

        fun restoreAfterBoot(context: Context, pendingResult: BroadcastReceiver.PendingResult?) {
            val appContext = context.applicationContext
            if (!RingtonePrefs.isDailySwitchEnabled(appContext)) {
                pendingResult?.finish()
                return
            }

            val now = System.currentTimeMillis()
            val savedNext = getNextTriggerMs(appContext)

            if (savedNext in 1L..now) {
                val nextTrigger = now + AlarmManager.INTERVAL_DAY
                saveNextTriggerMs(appContext, nextTrigger)
                scheduleAlarmAt(appContext, nextTrigger)
                executor.execute {
                    try {
                        RingtoneSwitcher.switchToNext(appContext, "Cambio giornaliero")
                    } finally {
                        pendingResult?.finish()
                    }
                }
            } else {
                val target = if (savedNext > now) savedNext else now + AlarmManager.INTERVAL_DAY
                saveNextTriggerMs(appContext, target)
                scheduleAlarmAt(appContext, target)
                pendingResult?.finish()
            }
        }

        private fun scheduleAlarmAt(
            context: Context,
            triggerAtMs: Long,
            existingManager: AlarmManager? = null,
            existingPi: PendingIntent? = null
        ) {
            val alarmManager = existingManager
                ?: (context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager)
                ?: return
            val pi = existingPi ?: buildPendingIntent(context, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
        }

        private fun buildPendingIntent(context: Context, flags: Int): PendingIntent? {
            val intent = Intent(context, DailySwitchReceiver::class.java).apply {
                action = ACTION_DAILY_SWITCH
            }
            return PendingIntent.getBroadcast(
                context,
                REQUEST_CODE,
                intent,
                flags or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}