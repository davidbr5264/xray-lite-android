package com.example.xraylite.config

import org.json.JSONObject

/**
 * The saved node is an Xray VLESS + REALITY + Vision outbound. The core takes a flat set
 * of parameters instead (core/config.go), so anything else is rejected here.
 */
object Node {

    private val FLOWS = setOf("xtls-rprx-vision", "xtls-rprx-vision-udp443")

    /** Accepts a single outbound, or a full config, from which the first VLESS outbound is taken. */
    fun extractOutbound(text: String): JSONObject {
        val json = JSONObject(text.trim())
        val list = json.optJSONArray("outbounds") ?: return json
        val outbound = (0 until list.length()).mapNotNull { list.optJSONObject(it) }
            .firstOrNull { it.optString("protocol") == "vless" }
        return requireNotNull(outbound) { "No VLESS outbound found" }
    }

    /** What is passed to the core. Throws IllegalArgumentException for other kinds of node. */
    fun params(
        outbound: JSONObject,
        mtu: Int,
        bypassLan: Boolean = false,
        share: LanShare? = null
    ): String {
        val settings = outbound.optJSONObject("settings")
        val stream = outbound.optJSONObject("streamSettings")
        val reality = stream?.optJSONObject("realitySettings")
        require(
            outbound.optString("protocol") == "vless" && settings != null && reality != null &&
                stream.optString("security") == "reality" &&
                stream.optString("network", "raw") in setOf("raw", "tcp") &&
                settings.optString("flow") in FLOWS &&
                settings.optString("encryption", "none") in setOf("", "none")
        ) { "Only VLESS + REALITY + Vision nodes are supported" }

        val address = settings.optString("address")
        val port = settings.optInt("port")
        val id = settings.optString("id")
        // Xray also calls the public key "password".
        val publicKey = reality.optString("publicKey").ifEmpty { reality.optString("password") }
        require(address.isNotEmpty() && port in 1..65535) { "Invalid server address or port" }
        require(id.isNotEmpty() && publicKey.isNotEmpty()) { "Node has no user ID or public key" }

        val params = JSONObject()
            .put("address", address)
            .put("port", port)
            .put("id", id)
            .put("flow", settings.optString("flow"))
            .put("publicKey", publicKey)
            .put("mtu", mtu)
            .put("bypassLan", bypassLan)
            .put("sharePassword", share?.password.orEmpty())
        for (key in listOf("serverName", "fingerprint", "shortId", "spiderX", "mldsa65Verify")) {
            params.put(key, reality.optString(key))
        }
        return params.toString()
    }
}
