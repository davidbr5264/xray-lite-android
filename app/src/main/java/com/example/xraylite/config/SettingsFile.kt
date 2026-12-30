package com.example.xraylite.config

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * Settings shared by the UI process and the VPN process. SharedPreferences caches per process,
 * so the VPN process would miss changes; this file is read fresh each time.
 * Only the UI process writes.
 */
object SettingsFile {
    private const val NAME = "settings.json"
    private const val OLD_PREFS = "xraylite"

    private fun file(context: Context) = File(context.filesDir, NAME)

    private fun oldPrefs(context: Context) = context.getSharedPreferences(OLD_PREFS, Context.MODE_PRIVATE)

    fun read(context: Context): JSONObject {
        val file = file(context)
        if (file.exists()) return runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
        // Nothing written since the update: use what an earlier version saved.
        val json = JSONObject()
        oldPrefs(context).all.forEach { (key, value) ->
            json.put(key, if (value is Set<*>) JSONArray(value.toList()) else value)
        }
        return json
    }

    fun update(context: Context, change: JSONObject.() -> Unit) {
        val text = read(context).apply(change).toString()
        val temp = File(context.filesDir, "$NAME.tmp")
        FileOutputStream(temp).use {
            it.write(text.toByteArray())
            it.fd.sync()
        }
        // Atomic, so the other process sees either the old file or the new one.
        check(temp.renameTo(file(context))) { "Could not save settings" }
        val old = oldPrefs(context)
        if (old.all.isNotEmpty()) old.edit().clear().apply()
    }
}
