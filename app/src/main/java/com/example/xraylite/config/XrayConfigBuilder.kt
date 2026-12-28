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
    fun build(proxyOutbound: JSONObject, mtu: Int = 1400): String {
        val root = JSONObject().apply {
            put("log", JSONObject().put("loglevel", "warning"))

            put("inbounds", JSONArray().apply {
                put(JSONObject().apply {
                    put("tag", "tun-in")
                    put("protocol", "tun")
                    put("settings", JSONObject().apply {
                        put("name", "xray0")
                        put("MTU", mtu)
                    })
                    put("sniffing", JSONObject().apply {
                        put("enabled", true)
                        put("destOverride", JSONArray().apply {
                            put("http")
                            put("tls")
                            put("quic")
                        })
                    })
                })
            })

            put("outbounds", JSONArray().apply {
                put(proxyOutbound.apply { put("tag", "proxy") })
                put(JSONObject().apply {
                    put("tag", "direct")
                    put("protocol", "freedom")
                })
                put(JSONObject().apply {
                    put("tag", "block")
                    put("protocol", "blackhole")
                })
            })

            put("routing", JSONObject().apply {
                put("domainStrategy", "AsIs")
                put("rules", JSONArray().apply {
                    // Reject Android Private DNS probes (DoT :853) so DNS stays on port 53
                    put(JSONObject().apply {
                        put("type", "field")
                        put("port", "853")
                        put("outboundTag", "block")
                    })
                    // Keep private/LAN ranges direct
                    put(JSONObject().apply {
                        put("type", "field")
                        put("ip", JSONArray().apply {
                            put("10.0.0.0/8")
                            put("172.16.0.0/12")
                            put("192.168.0.0/16")
                            put("127.0.0.0/8")
                            put("169.254.0.0/16")
                            put("::1/128")
                            put("fc00::/7")
                            put("fe80::/10")
                        })
                        put("outboundTag", "direct")
                    })
                })
            })
        }
        return root.toString()
    }
}
