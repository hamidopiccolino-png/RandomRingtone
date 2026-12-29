package com.local.randomringtone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager
import java.util.concurrent.Executors

class PhoneStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return

        val newState = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        val appContext = context.applicationContext
        val previousState = RingtonePrefs.getLastCallState(appContext)

        if (newState == previousState) {
            RingtonePrefs.appendLogCommit(appContext, "PHONE_STATE duplicato: $newState")
            return
        }

        RingtonePrefs.setLastCallStateCommit(appContext, newState)
        RingtonePrefs.appendLogCommit(
            appContext,
            "PHONE_STATE: ${previousState ?: "null"} -> $newState"
        )

        val wasActiveOrRinging =
            previousState == TelephonyManager.EXTRA_STATE_RINGING ||
                previousState == TelephonyManager.EXTRA_STATE_OFFHOOK

        if (wasActiveOrRinging && newState == TelephonyManager.EXTRA_STATE_IDLE) {
            val pendingResult = goAsync()
            executor.execute {
                try {
                    RingtoneSwitcher.switchToNext(
                        appContext,
                        "Fine chiamata ($previousState -> IDLE)"
                    )
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }

    companion object {
        private val executor = Executors.newSingleThreadExecutor()
    }
}