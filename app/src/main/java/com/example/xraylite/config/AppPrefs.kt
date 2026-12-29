package com.example.xraylite.config

import android.content.Context

enum class AppMode(val label: String) {
    ALL("All apps"),
    ONLY_SELECTED("Only selected apps"),
    EXCEPT_SELECTED("All except selected apps")
}

/** Non-secret settings. */
object AppPrefs {
    private const val PREFS = "xraylite"
    private const val LAN_BYPASS = "lan_bypass"
    private const val APP_MODE = "app_mode"
    private const val APP_LIST = "app_list"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun lanBypass(context: Context): Boolean = prefs(context).getBoolean(LAN_BYPASS, true)

    fun setLanBypass(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(LAN_BYPASS, enabled).apply()
    }

    fun appMode(context: Context): AppMode {
        val name = prefs(context).getString(APP_MODE, null)
        return AppMode.values().firstOrNull { it.name == name } ?: AppMode.ALL
    }

    fun setAppMode(context: Context, mode: AppMode) {
        prefs(context).edit().putString(APP_MODE, mode.name).apply()
    }

    /** Package names. The same list serves both "selected" modes. */
    fun selectedApps(context: Context): Set<String> =
        prefs(context).getStringSet(APP_LIST, null).orEmpty().toSet()

    fun setSelectedApps(context: Context, packages: Set<String>) {
        prefs(context).edit().putStringSet(APP_LIST, packages.toSet()).apply()
    }
}
