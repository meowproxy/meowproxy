package com.even.meowproxy

import org.json.JSONArray
import org.json.JSONObject

/**
 * sing-box configuration generator, aligned with the Windows core module
 * (core/singbox-config.js + core/rules.js) and updated to the sing-box
 * 1.15.0-beta.3 config format (beta core; SSTP is an sstp-client
 * endpoint, emitted only for the selected node since endpoints dial
 * eagerly):
 *
 * - DNS servers use the typed format ({type:https,server,detour} /
 *   {type:local}); the legacy `address` field and the `dns`
 *   outbound are gone, DNS hijacking is a route rule action.
 * - Route rules start with sniff, then hijack-dns, then private-CIDR
 *   and push-channel (FCM/APNs) direct rules so notifications are never
 *   delayed by the tunnel.
 * - The selector / urltest keep existing connections alive on node
 *   switches (interrupt_exist_connections=false, tolerance=50) so
 *   Telegram's long connection survives.
 * - TUN inbound has no legacy sniff field; sniffing is a route action.
 */
object SingBoxConfig {

    private val pushDirectDomains = listOf(
        "courier.push.apple.com",
        "api.push.apple.com",
        "api.development.push.apple.com",
    )
    private val pushDirectSuffixes = listOf(
        ".push.apple.com",
        "mtalk.google.com",
        "fcm.googleapis.com",
    )
    private val privateCidrs = listOf(
        "127.0.0.0/8", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16",
        "169.254.0.0/16", "::1/128", "fc00::/7", "fe80::/10",
    )
    private val reservedTags = setOf("PROXY", "AUTO", "direct", "remote", "local")

    fun build(nodes: List<Node>, mode: String, selectedName: String?): String {
        val valid = nodes.filter { it.isValid }
        require(valid.isNotEmpty()) { "no valid nodes" }

        // De-duplicate outbound tags: subscription node names repeat a lot.
        val usedTags = reservedTags.toMutableSet()
        val tags = valid.map { node ->
            var tag = node.name.ifBlank { "${node.protocol} ${node.server}:${node.port}" }
            if (tag in usedTags) {
                var suffix = 2
                while ("$tag ($suffix)" in usedTags) suffix++
                tag = "$tag ($suffix)"
            }
            usedTags.add(tag)
            tag
        }
        val selectedIndex = valid.indexOfFirst { it.name == selectedName }
            .takeIf { it >= 0 } ?: 0
        val selectedTag = tags[selectedIndex]
        val directMode = mode == "direct"

        val plainTags = tags.filterIndexed { i, _ -> valid[i].protocol != "sstp" }
        val selectorTags = plainTags.toMutableList()
        if (valid[selectedIndex].protocol == "sstp") selectorTags.add(selectedTag)
        if (selectorTags.isEmpty()) selectorTags.add(selectedTag)
        val autoTags = plainTags.ifEmpty { selectorTags }

        val outbounds = JSONArray()
        outbounds.put(JSONObject().apply {
            put("type", "selector")
            put("tag", "PROXY")
            put("outbounds", JSONArray(
                if (plainTags.isNotEmpty()) listOf("AUTO") + selectorTags
                else selectorTags))
            put("default", selectedTag)
            put("interrupt_exist_connections", false)
        })
        outbounds.put(JSONObject().apply {
            put("type", "urltest")
            put("tag", "AUTO")
            put("outbounds", JSONArray(autoTags))
            put("url", "https://www.gstatic.com/generate_204")
            put("interval", "3m")
            put("tolerance", 50)
            put("interrupt_exist_connections", false)
        })
        valid.forEachIndexed { index, node ->
            if (node.protocol != "sstp") outbounds.put(outboundOf(node, tags[index]))
        }
        outbounds.put(JSONObject().apply {
            put("type", "direct")
            put("tag", "direct")
        })

        val dnsRules = JSONArray()
        dnsRules.put(JSONObject().apply {
            put("domain", JSONArray(pushDirectDomains))
            put("server", "local")
        })
        dnsRules.put(JSONObject().apply {
            put("domain_suffix", JSONArray(pushDirectSuffixes))
            put("server", "local")
        })

        val routeRules = JSONArray()
        routeRules.put(JSONObject().apply { put("action", "sniff") })
        routeRules.put(JSONObject().apply {
            put("protocol", "dns")
            put("action", "hijack-dns")
        })
        routeRules.put(JSONObject().apply {
            put("ip_cidr", JSONArray(privateCidrs))
            put("action", "route")
            put("outbound", "direct")
        })
        routeRules.put(JSONObject().apply {
            put("domain", JSONArray(pushDirectDomains))
            put("action", "route")
            put("outbound", "direct")
        })
        routeRules.put(JSONObject().apply {
            put("domain_suffix", JSONArray(pushDirectSuffixes))
            put("action", "route")
            put("outbound", "direct")
        })

        val config = JSONObject().apply {
            put("log", JSONObject().apply {
                put("level", "info")
                put("timestamp", true)
            })
            put("dns", JSONObject().apply {
                put("servers", JSONArray().apply {
                    put(JSONObject().apply {
                        put("type", "https")
                        put("tag", "remote")
                        put("server", "1.1.1.1")
                        put("detour", "PROXY")
                    })
                    // No detour on the local server: sing-box 1.15
                    // rejects resolving an endpoint server through a
                    // local DNS detoured to the empty direct outbound,
                    // which broke SSTP dialing.
                    put(JSONObject().apply {
                        put("type", "local")
                        put("tag", "local")
                    })
                })
                put("rules", dnsRules)
                put("final", if (directMode) "local" else "remote")
            })
            put("inbounds", JSONArray().put(JSONObject().apply {
                put("type", "tun")
                put("tag", "tun-in")
                put("address", JSONArray(listOf("172.19.0.1/30")))
                put("mtu", 9000)
                put("auto_route", true)
                put("strict_route", true)
                put("stack", "mixed")
            }))
            put("outbounds", outbounds)
            if (valid[selectedIndex].protocol == "sstp") {
                put("endpoints", JSONArray().put(
                    endpointOf(valid[selectedIndex], selectedTag)))
            }
            put("route", JSONObject().apply {
                put("rules", routeRules)
                put("final", if (directMode) "direct" else "PROXY")
                put("auto_detect_interface", true)
                put("default_domain_resolver", "local")
            })
        }
        return config.toString(2)
    }

    private fun endpointOf(node: Node, tag: String): JSONObject = JSONObject().apply {
        put("type", "sstp-client")
        put("tag", tag)
        put("server", node.server)
        put("server_port", if (node.port > 0) node.port else 443)
        put("username", node.username)
        put("password", node.password)
        put("auth_methods", JSONArray(listOf("mschapv2")))
        if (node.frontHost.isNotEmpty()) put("host", node.frontHost)
        put("tls", JSONObject().apply {
            put("enabled", true)
            put("server_name", node.sni.ifBlank { node.server })
            put("insecure", true)
        })
    }

    private fun outboundOf(node: Node, tag: String): JSONObject = JSONObject().apply {
        put("tag", tag)
        put("server", node.server)
        put("server_port", node.port)
        when (node.protocol) {
            "vmess" -> {
                put("type", "vmess")
                put("uuid", node.uuid)
                put("alter_id", node.alterId)
                put("security", node.security.ifBlank { "auto" })
                transportOf(node)?.let { put("transport", it) }
                tlsOf(node)?.let { put("tls", it) }
            }
            "vless" -> {
                put("type", "vless")
                put("uuid", node.uuid)
                if (node.flow.isNotEmpty()) put("flow", node.flow)
                transportOf(node)?.let { put("transport", it) }
                tlsOf(node)?.let { put("tls", it) }
            }
            "trojan" -> {
                put("type", "trojan")
                put("password", node.password)
                transportOf(node)?.let { put("transport", it) }
                tlsOf(node, force = true)?.let { put("tls", it) }
            }
            "shadowsocks" -> {
                put("type", "shadowsocks")
                put("method", node.method)
                put("password", node.password)
                if (node.plugin.isNotEmpty()) {
                    put("plugin", node.plugin)
                    if (node.pluginOpts.isNotEmpty()) {
                        put("plugin_opts", node.pluginOpts)
                    }
                }
            }
            "hysteria2" -> {
                put("type", "hysteria2")
                put("password", node.password)
                if (node.obfs.isNotEmpty()) {
                    put("obfs", JSONObject().apply {
                        put("type", node.obfs)
                        put("password", node.obfsPassword)
                    })
                }
                tlsOf(node, force = true)?.let { put("tls", it) }
            }
            "tuic" -> {
                put("type", "tuic")
                put("uuid", node.uuid)
                put("password", node.password)
                put(
                    "congestion_control",
                    node.congestionControl.ifBlank { "bbr" },
                )
                put("udp_relay_mode", node.udpRelayMode.ifBlank { "native" })
                tlsOf(node, force = true)?.let { put("tls", it) }
            }
            else -> throw IllegalArgumentException(
                "unsupported protocol: ${node.protocol}"
            )
        }
    }

    private fun transportOf(node: Node): JSONObject? {
        val type = node.transport.lowercase()
        if (type.isEmpty() || type == "tcp") return null
        return JSONObject().apply {
            put("type", type)
            when (type) {
                "ws" -> {
                    put("path", node.path.ifBlank { "/" })
                    if (node.host.isNotEmpty()) {
                        put("headers", JSONObject().apply {
                            put("Host", node.host)
                        })
                    }
                }
                "grpc" -> put("service_name", node.path)
                "http" -> {
                    if (node.host.isNotEmpty()) {
                        put("host", JSONArray(listOf(node.host)))
                    }
                    put("path", node.path.ifBlank { "/" })
                }
                "httpupgrade" -> {
                    if (node.host.isNotEmpty()) put("host", node.host)
                    put("path", node.path.ifBlank { "/" })
                }
                // quic and anything else: type only.
            }
        }
    }

    private fun tlsOf(node: Node, force: Boolean = false): JSONObject? {
        if (!node.tls && !force && node.realityPublicKey.isEmpty()) return null
        return JSONObject().apply {
            put("enabled", true)
            put(
                "server_name",
                node.sni.ifBlank { node.host }.ifBlank { node.server },
            )
            put("insecure", node.insecure)
            if (node.alpn.isNotEmpty()) put("alpn", JSONArray(node.alpn))
            if (node.fingerprint.isNotEmpty()) {
                put("utls", JSONObject().apply {
                    put("enabled", true)
                    put("fingerprint", node.fingerprint)
                })
            }
            if (node.realityPublicKey.isNotEmpty()) {
                put("reality", JSONObject().apply {
                    put("enabled", true)
                    put("public_key", node.realityPublicKey)
                    put("short_id", node.realityShortId)
                })
            }
        }
    }
}
