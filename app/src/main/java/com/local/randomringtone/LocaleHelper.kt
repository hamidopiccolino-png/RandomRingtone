package com.local.randomringtone

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import java.util.Locale

object LocaleHelper {
    fun currentTag(context: Context): String {
        val fromDelegate = AppCompatDelegate.getApplicationLocales().toLanguageTags()
        val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            fromDelegate
        } else {
            fromDelegate.ifBlank { RingtonePrefs.getAppLanguageTag(context) }
        }
        return raw.substringBefore(',').substringBefore('-').trim()
    }

    fun localizedContext(context: Context): Context {
        val tag = currentTag(context)
        if (tag.isBlank()) return context
        val config = Configuration(context.resources.configuration)
        config.setLocale(Locale.forLanguageTag(tag))
        return context.createConfigurationContext(config)
    }

    fun str(context: Context, resId: Int, vararg args: Any): String {
        val ctx = localizedContext(context)
        return if (args.isEmpty()) ctx.getString(resId) else ctx.getString(resId, *args)
    }
}