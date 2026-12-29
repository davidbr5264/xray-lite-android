package com.example.xraylite.config

import org.json.JSONArray
import org.json.JSONObject

object XrayConfigBuilder {

    /**
     * Accepts either a single outbound, or a full config, from which the first
     * proxy outbound is taken.
     */
    fun extractOutbound(text: String): JSONObject {
        val json = JSONObject(text.trim())
        val list = json.optJSONArray("outbounds")
        val outbound = if (list == null) json else (0 until list.length())
            .mapNotNull { list.optJSONObject(it) }
            .firstOrNull { it.optString("protocol") !in setOf("", "freedom", "blackhole", "dns") }
        require(outbound != null && outbound.optString("protocol").isNotEmpty()) {
            "No proxy outbound with a \"protocol\" field"
        }
        return outbound
    }

    /**
     * Wraps a single outbound JSONObject (e.g. vless, vmess, trojan, shadowsocks)
     * into a minimal Xray config using the native TUN inbound (libv2ray passes it the TUN fd).
     */
    fun build(proxyOutbound: JSONObject, mtu: Int = 1400, bypassLan: Boolean = false): String {
        val proxy = SecurityPolicy.harden(proxyOutbound).put("tag", "proxy")

        val local = arrayOf<Any>(
            "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "127.0.0.0/8",
            "169.254.0.0/16", "::1/128", "fc00::/7", "fe80::/10"
        )

        val tun = JSONObject()
            .put("tag", "tun-in")
            .put("protocol", "tun")
            .put("settings", JSONObject().put("name", "xray0").put("MTU", mtu))
            .put("sniffing", JSONObject()
                .put("enabled", true)
                .put("destOverride", array("http", "tls", "quic"))
                // A sniffed domain must not replace a LAN address.
                .put("ipsExcluded", array(*local)))

        // A direct ("freedom") outbound exists only when local bypass is on.
        val outbounds = array(
            proxy,
            JSONObject().put("tag", "dns-out").put("protocol", "dns"),
            JSONObject().put("tag", "block").put("protocol", "blackhole")
        )

        // DNS over HTTPS, sent through the proxy.
        val dns = JSONObject()
            .put("tag", "dns-internal")
            .put("servers", array("https://1.1.1.1/dns-query", "https://8.8.8.8/dns-query"))

        val rules = array(
            rule("proxy").put("inboundTag", array("dns-internal")),
            rule("dns-out").put("inboundTag", array("tun-in")).put("port", "53"),
            // Android Private DNS probes (DoT), so that DNS stays on port 53.
            rule("block").put("port", "853"),
            rule(if (bypassLan) "direct" else "block").put("ip", array(*local))
        )
        if (bypassLan) {
            outbounds.put(JSONObject().put("tag", "direct").put("protocol", "freedom"))
        }

        val root = JSONObject()
            .put("log", JSONObject().put("loglevel", "warning").put("access", "none"))
            .put("dns", dns)
            .put("inbounds", array(tun))
            .put("outbounds", outbounds)
            .put("routing", JSONObject().put("domainStrategy", "AsIs").put("rules", rules))
        return root.toString()
    }

    private fun array(vararg items: Any) = JSONArray().apply { items.forEach { put(it) } }

    private fun rule(outboundTag: String) =
        JSONObject().put("type", "field").put("outboundTag", outboundTag)
}
