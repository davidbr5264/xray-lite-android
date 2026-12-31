package com.example.xraylite.config

import android.content.Context
import org.json.JSONArray
import java.security.SecureRandom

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
    private const val SHARE = "lan_share"
    private const val SHARE_PASSWORD = "lan_share_password"

    // No look-alike characters: it is typed by hand on the other device.
    private const val PASSWORD_CHARS = "abcdefghjkmnpqrstuvwxyz23456789"

    /** Null while sharing is off. */
    fun lanShare(context: Context): LanShare? {
        val settings = SettingsFile.read(context)
        val password = settings.optString(SHARE_PASSWORD)
        return if (settings.optBoolean(SHARE) && password.isNotEmpty()) LanShare(password) else null
    }

    /** The password is made the first time sharing is turned on, then kept. UI process only. */
    fun setLanShare(context: Context, enabled: Boolean) {
        SettingsFile.update(context) {
            put(SHARE, enabled)
            if (optString(SHARE_PASSWORD).isEmpty()) {
                val random = SecureRandom()
                put(SHARE_PASSWORD, String(CharArray(12) { PASSWORD_CHARS[random.nextInt(PASSWORD_CHARS.length)] }))
            }
        }
    }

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
