package com.example.xraylite.config

import android.content.Context
import org.json.JSONArray

enum class AppMode(val label: String) {
    ALL("All apps"),
    ONLY_SELECTED("Only selected apps"),
    EXCEPT_SELECTED("All except selected apps")
}

/** Non-secret settings. */
object AppPrefs {
    private const val LAN_BYPASS = "lan_bypass"
    private const val APP_MODE = "app_mode"
    private const val APP_LIST = "app_list"

    fun lanBypass(context: Context): Boolean = SettingsFile.read(context).optBoolean(LAN_BYPASS, true)

    fun setLanBypass(context: Context, enabled: Boolean) {
        SettingsFile.update(context) { put(LAN_BYPASS, enabled) }
    }

    fun appMode(context: Context): AppMode {
        val name = SettingsFile.read(context).optString(APP_MODE)
        return AppMode.values().firstOrNull { it.name == name } ?: AppMode.ALL
    }

    fun setAppMode(context: Context, mode: AppMode) {
        SettingsFile.update(context) { put(APP_MODE, mode.name) }
    }

    /** Package names. The same list serves both "selected" modes. */
    fun selectedApps(context: Context): Set<String> {
        val list = SettingsFile.read(context).optJSONArray(APP_LIST) ?: return emptySet()
        return (0 until list.length()).mapTo(mutableSetOf()) { list.getString(it) }
    }

    fun setSelectedApps(context: Context, packages: Set<String>) {
        SettingsFile.update(context) { put(APP_LIST, JSONArray(packages.toList())) }
    }
}
