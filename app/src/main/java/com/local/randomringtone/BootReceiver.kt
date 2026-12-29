package com.local.randomringtone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }
        val appContext = context.applicationContext
        RingtonePrefs.setLastCallStateCommit(appContext, TelephonyManager.EXTRA_STATE_IDLE)

        val pendingResult = goAsync()
        DailySwitchReceiver.restoreAfterBoot(appContext, pendingResult)
    }
}