package com.example.xraylite.config

import org.json.JSONArray
import org.json.JSONObject

/** Rejects outbounds that would expose traffic, and tightens the ones that pass. */
object SecurityPolicy {

    // Xray reads JSON keys case-insensitively, so these are compared in lower case.
    private val FORBIDDEN_KEYS = setOf("allowinsecure", "downloadsettings", "vnext", "servers")
    private val AEAD_METHODS = setOf(
        "aes-128-gcm", "aes-256-gcm", "chacha20-poly1305", "chacha20-ietf-poly1305",
        "xchacha20-poly1305", "xchacha20-ietf-poly1305"
    )
    private val STREAM_KEYS = setOf(
        "network", "security", "tlsSettings", "realitySettings", "rawSettings", "tcpSettings",
        "wsSettings", "grpcSettings", "httpupgradeSettings", "xhttpSettings", "hysteriaSettings"
    )

    /** Returns a cleaned copy. Throws IllegalArgumentException for unsafe nodes. */
    fun harden(source: JSONObject): JSONObject {
        rejectForbidden(source)

        // Allow-list: drops sendThrough, proxySettings, sockopt and anything else.
        val outbound = copy(source, setOf("protocol", "settings", "streamSettings", "mux"))
        val protocol = outbound.optString("protocol")
        val settings = requireNotNull(outbound.optJSONObject("settings")) { "Node has no settings" }
        val stream = outbound.optJSONObject("streamSettings")?.let { copy(it, STREAM_KEYS) }
        stream?.let { outbound.put("streamSettings", it) }

        val security = stream?.optString("security").orEmpty()
        val tls = security == "tls" || security == "reality"

        when (protocol) {
            "vless" -> require(tls || settings.optString("encryption") !in setOf("", "none")) {
                "VLESS without TLS, REALITY or VLESS encryption is plaintext"
            }
            "trojan" -> require(tls) { "Trojan without TLS is plaintext" }
            "vmess" -> require(tls && settings.optString("security") !in setOf("none", "zero")) {
                "VMess must use TLS or REALITY with encryption on"
            }
            "shadowsocks" -> {
                val method = settings.optString("method").lowercase()
                require(method in AEAD_METHODS || method.startsWith("2022-")) {
                    "Weak or missing Shadowsocks cipher: \"$method\""
                }
            }
            "hysteria" -> require(security == "tls") { "Hysteria requires TLS" }
            "wireguard" -> Unit
            else -> throw IllegalArgumentException("Protocol \"$protocol\" is not allowed")
        }

        if (stream != null && tls) {
            val key = "${security}Settings"
            val tlsSettings = stream.optJSONObject(key) ?: JSONObject().also { stream.put(key, it) }
            // These can write session keys to disk or weaken the handshake.
            remove(tlsSettings, setOf("masterkeylog", "maxversion", "minversion", "show"))
            if (security == "tls") tlsSettings.put("minVersion", "1.3")
            if (protocol != "hysteria" && tlsSettings.optString("fingerprint").isEmpty()) {
                tlsSettings.put("fingerprint", "chrome")
            }
        }
        return outbound
    }

    private fun copy(source: JSONObject, keys: Set<String>): JSONObject {
        val result = JSONObject()
        // Round-trip so that later edits never touch the caller's object.
        val clone = JSONObject(source.toString())
        keys.forEach { key -> clone.opt(key)?.let { result.put(key, it) } }
        return result
    }

    private fun remove(target: JSONObject, lowerCaseKeys: Set<String>) {
        target.keys().asSequence().map { it.toString() }.toList()
            .filter { it.lowercase() in lowerCaseKeys }
            .forEach { target.remove(it) }
    }

    private fun rejectForbidden(value: Any?) {
        when (value) {
            is JSONObject -> value.keys().asSequence().map { it.toString() }.toList().also { keys ->
                // "security" and "Security" are one field to Xray, which could undo a check here.
                require(keys.distinctBy { it.lowercase() }.size == keys.size) {
                    "Keys that differ only in letter case are not allowed"
                }
            }.forEach { key ->
                // allowInsecure=false is harmless.
                val harmless = key.lowercase() == "allowinsecure" && value.opt(key) == false
                require(harmless || key.lowercase() !in FORBIDDEN_KEYS) { "\"$key\" is not allowed" }
                rejectForbidden(value.opt(key))
            }
            is JSONArray -> (0 until value.length()).forEach { rejectForbidden(value.opt(it)) }
        }
    }
}
