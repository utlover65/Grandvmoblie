package com.utlover65.grandvandroid

import android.content.Context

/**
 * Compatibility facade used by the Android launcher.
 * Settings persistence remains implemented by GrandVSettings.
 */
object GrandVConfig {

    fun load(context: Context): GrandVSettings {
        return GrandVSettings.load(context)
    }

    fun save(context: Context, settings: GrandVSettings) {
        GrandVSettings.save(context, settings)
    }

    fun randomCode(): String {
        return GrandVSettings.randomCode()
    }
}
