package com.even.meowproxy

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder

/**
 * Parsed proxy node. Field names mirror the Windows/core JS model
 * (core/parser.js) so both platforms generate the same sing-box outbounds.
 */
data class Node(
    val name: String,
    val protocol: String,
    val server: String,
    val port: Int,
    val uuid: String = "",
    val password: String = "",
    val method: String = "",
    val alterId: Int = 0,
    val security: String = "",
    val transport: String = "tcp",
    val host: String = "",
    val path: String = "",
    val tls: Boolean = false,
    val sni: String = "",
    val flow: String = "",
    val fingerprint: String = "",
    val realityPublicKey: String = "",
    val realityShortId: String = "",
    val alpn: List<String> = emptyList(),
    val insecure: Boolean = false,
    val obfs: String = "",
    val obfsPassword: String = "",
    val congestionControl: String = "",
    val udpRelayMode: String = "",
    val plugin: String = "",
    val pluginOpts: String = "",
    val username: String = "",
    val frontHost: String = "",
    val raw: String = "",
    var latencyMs: Long? = null,
) {
    val isValid: Boolean
        get() = server.isNotBlank() && port in 1..65535
}

/**
 * Original share-link / subscription parser.
 * Supports vmess / vless / trojan / ss / hysteria2 / tuic / sstp links
 * (including pool-filter front:port#name$sstp://... lines),
 * whole-body base64 subscriptions, plain link lists and a Clash YAML
 * `proxies:` subset. No third-party YAML dependency.
 */
object NodeParser {

    private val linkPrefixes = listOf(
        "vmess://", "vless://", "trojan://", "ss://",
        "hysteria2://", "hy2://", "tuic://", "sstp://",
    )

    fun parseLinks(text: String): List<Node> =
        text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
            .mapNotNull { runCatching { parseLink(it) }.getOrNull() }
            .filter { it.isValid }
            .toList()

    /**
     * Parse a subscription body in any of the common shapes:
     * Clash YAML, plain link list, or base64-encoded link list / YAML.
     * Returns an empty list when nothing recognisable is found; callers
     * turn that into a user-visible error.
     */
    fun parseSubscription(body: String): List<Node> {
        val text = body.trim().trimStart('\uFEFF')
        if (text.isEmpty()) return emptyList()
        if (looksLikeClashYaml(text)) {
            val yamlNodes = runCatching { parseClashYaml(text) }.getOrDefault(emptyList())
            if (yamlNodes.isNotEmpty()) return yamlNodes
        }
        if (looksLikeLinks(text)) return parseLinks(text)
        val compact = text.replace(Regex("\\s+"), "")
        if (compact.matches(Regex("^[A-Za-z0-9+/=_-]+$"))) {
            val decoded = runCatching { b64DecodeToString(compact) }.getOrNull()
            if (decoded != null && decoded != text) {
                val nested = parseSubscription(decoded)
                if (nested.isNotEmpty()) return nested
            }
        }
        return parseLinks(text)
    }

    fun parseLink(link: String): Node {
        val trimmed = link.trim()
        val lower = trimmed.lowercase()
        return when {
            trimmed.contains("\$sstp://") -> parsePoolLine(trimmed)
            lower.startsWith("sstp://") -> parseSstp(trimmed, "", "")
            lower.startsWith("vmess://") -> parseVmess(trimmed)
            lower.startsWith("ss://") -> parseShadowsocks(trimmed)
            lower.startsWith("vless://") -> parseUrlStyle(trimmed, "vless")
            lower.startsWith("trojan://") -> parseUrlStyle(trimmed, "trojan")
            lower.startsWith("hysteria2://") -> parseUrlStyle(trimmed, "hysteria2")
            lower.startsWith("hy2://") ->
                parseUrlStyle("hysteria2://" + trimmed.substring(6), "hysteria2")
            lower.startsWith("tuic://") -> parseUrlStyle(trimmed, "tuic")
            else -> throw IllegalArgumentException("unsupported link")
        }
    }

    // pool-filter nodes.txt line: frontHost:443#<name>$sstp://user:pass@host:port
    private fun parsePoolLine(line: String): Node {
        val dollar = line.indexOf("\$sstp://")
        require(dollar >= 0) { "not a pool-filter SSTP line" }
        val head = line.substring(0, dollar)
        val hash = head.indexOf('#')
        val front = (if (hash >= 0) head.substring(0, hash) else head)
            .replace(Regex(":\\d+$"), "")
        val name = if (hash >= 0) head.substring(hash + 1) else ""
        return parseSstp(line.substring(dollar + 1), front, name)
    }

    private fun parseSstp(link: String, frontHost: String, nameOverride: String): Node {
        val uri = URI(link)
        val server = uri.host ?: throw IllegalArgumentException("missing host in sstp link")
        val port = if (uri.port > 0) uri.port else 443
        val userInfo = uri.rawUserInfo ?: ""
        val colon = userInfo.indexOf(':')
        val username = safeDecode(if (colon >= 0) userInfo.substring(0, colon) else userInfo)
        val password = safeDecode(if (colon >= 0) userInfo.substring(colon + 1) else "")
        val name = nameOverride.ifBlank {
            safeDecode(uri.rawFragment ?: "").ifBlank { "sstp $server:$port" }
        }
        return Node(
            name = name,
            protocol = "sstp",
            server = server,
            port = port,
            password = password,
            username = username,
            frontHost = frontHost,
            sni = frontHost.ifBlank { server },
            insecure = true,
            raw = link,
        )
    }

    // ---------------------------------------------------------------- vmess

    private fun parseVmess(link: String): Node {
        val payload = link.substring("vmess://".length).substringBefore('#')
        val json = JSONObject(b64DecodeToString(payload.trim()))
        val transport = normalizeTransport(json.optString("net", "tcp"))
        val host = json.optString("host")
        return Node(
            name = json.optString("ps").ifBlank { "vmess ${json.optString("add")}" },
            protocol = "vmess",
            server = json.optString("add"),
            port = json.optString("port").toIntOrNull()
                ?: json.optInt("port", 0),
            uuid = json.optString("id"),
            alterId = json.optString("aid").toIntOrNull() ?: json.optInt("aid", 0),
            security = json.optString("scy", "auto").ifBlank { "auto" },
            transport = transport,
            host = host,
            path = json.optString("path"),
            tls = json.optString("tls") == "tls",
            sni = json.optString("sni").ifBlank { host },
            fingerprint = json.optString("fp"),
            alpn = splitList(json.optString("alpn")),
            insecure = json.optString("allowInsecure") == "1" ||
                json.optString("insecure") == "1",
            raw = link,
        )
    }

    // ------------------------------------------------- vless/trojan/hy2/tuic

    private fun parseUrlStyle(link: String, protocol: String): Node {
        // Tolerate unencoded spaces / brackets that some panels emit.
        val sanitized = link.replace(" ", "%20").replace("|", "%7C")
            .replace("^", "%5E").replace("`", "%60")
            .replace("{", "%7B").replace("}", "%7D")
        val uri = URI(sanitized)
        // URI.getHost() is null for hosts with underscores etc.; fall
        // back to parsing the raw authority manually.
        val rawAuthority = uri.rawAuthority ?: ""
        val fallbackHostPort = splitHostPort(rawAuthority.substringAfterLast('@'))
        val server = uri.host?.trim('[', ']')
            ?: fallbackHostPort.first.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("missing host in $protocol link")
        val port = when {
            uri.port > 0 -> uri.port
            fallbackHostPort.second > 0 -> fallbackHostPort.second
            else -> 443
        }
        val name = uri.rawFragment?.let { safeDecode(it) }
            ?.takeIf { it.isNotBlank() } ?: "$protocol $server:$port"
        val query = parseQuery(uri.rawQuery)
        fun q(vararg keys: String): String =
            keys.firstNotNullOfOrNull { query[it]?.takeIf { v -> v.isNotEmpty() } } ?: ""

        val userInfo = uri.userInfo
            ?: rawAuthority.substringBeforeLast('@', "")
                .takeIf { rawAuthority.contains('@') }
                ?.let { safeDecode(it) }
            ?: ""
        val uuid = when (protocol) {
            "vless" -> userInfo
            "tuic" -> userInfo.substringBefore(':')
            else -> ""
        }
        val password = when (protocol) {
            "trojan", "hysteria2" -> userInfo
            "tuic" -> userInfo.substringAfter(':', "")
            else -> ""
        }
        val security = q("security").lowercase()
        val transport = normalizeTransport(q("type").ifBlank { "tcp" })
        // gRPC service name travels in `serviceName` (or `path` in some links).
        val path = if (transport == "grpc") {
            q("serviceName", "service_name", "path")
        } else {
            q("path")
        }
        return Node(
            name = name,
            protocol = protocol,
            server = server,
            port = port,
            uuid = uuid,
            password = password,
            transport = transport,
            host = q("host"),
            path = path,
            tls = security == "tls" || security == "reality" ||
                protocol == "trojan" || protocol == "hysteria2" || protocol == "tuic",
            sni = q("sni", "peer"),
            flow = q("flow"),
            fingerprint = q("fp", "fingerprint"),
            realityPublicKey = q("pbk"),
            realityShortId = q("sid"),
            alpn = splitList(q("alpn")),
            insecure = isTruthy(q("allowInsecure")) || isTruthy(q("insecure")),
            obfs = q("obfs"),
            obfsPassword = q("obfs-password", "obfs_password"),
            congestionControl = q("congestion_control", "congestion-controller"),
            udpRelayMode = q("udp_relay_mode", "udp-relay-mode"),
            raw = link,
        )
    }

    // ------------------------------------------------------------ shadowsocks

    private fun parseShadowsocks(link: String): Node {
        val hashIdx = link.indexOf('#')
        val name = if (hashIdx >= 0) safeDecode(link.substring(hashIdx + 1)) else ""
        val withoutFragment = if (hashIdx >= 0) link.substring(0, hashIdx) else link
        val queryIdx = withoutFragment.indexOf('?')
        val query = if (queryIdx >= 0) {
            parseQuery(withoutFragment.substring(queryIdx + 1))
        } else {
            emptyMap()
        }
        val body = (if (queryIdx >= 0) {
            withoutFragment.substring(0, queryIdx)
        } else {
            withoutFragment
        }).substring("ss://".length)

        var method = ""
        var password = ""
        var server = ""
        var port = 0
        if (body.contains('@')) {
            // SIP002: ss://base64(method:password)@host:port
            // (userinfo may also be plain method:password)
            val at = body.lastIndexOf('@')
            val userinfo = body.substring(0, at)
            val hostPort = body.substring(at + 1)
            val decoded = if (userinfo.contains(':')) {
                safeDecode(userinfo)
            } else {
                runCatching { b64DecodeToString(userinfo) }.getOrDefault(userinfo)
            }
            val colon = decoded.indexOf(':')
            if (colon < 0) throw IllegalArgumentException("invalid ss userinfo")
            method = decoded.substring(0, colon)
            password = decoded.substring(colon + 1)
            val hp = splitHostPort(hostPort)
            server = hp.first
            port = hp.second
        } else {
            // Legacy: ss://base64(method:password@host:port)
            val decoded = b64DecodeToString(body)
            val match = Regex("^(.+?):(.+)@(.+):(\\d+)$").find(decoded)
                ?: throw IllegalArgumentException("invalid ss link")
            method = match.groupValues[1]
            password = match.groupValues[2]
            server = match.groupValues[3].trim('[', ']')
            port = match.groupValues[4].toInt()
        }

        // SIP003 plugin: ?plugin=obfs-local;obfs=http;obfs-host=example.com
        var plugin = ""
        var pluginOpts = ""
        val pluginParam = query["plugin"].orEmpty()
        if (pluginParam.isNotEmpty()) {
            val parts = pluginParam.split(';')
            plugin = parts.firstOrNull().orEmpty()
            pluginOpts = parts.drop(1).joinToString(";")
        }
        return Node(
            name = name.ifBlank { "shadowsocks $server:$port" },
            protocol = "shadowsocks",
            server = server,
            port = port,
            password = password,
            method = method,
            plugin = plugin,
            pluginOpts = pluginOpts,
            raw = link,
        )
    }

    // ------------------------------------------------------------- Clash YAML

    private fun looksLikeClashYaml(text: String): Boolean =
        text.lineSequence().any { it.trim() == "proxies:" } &&
            text.contains("type:")

    private fun looksLikeLinks(text: String): Boolean {
        val lower = text.lowercase()
        return linkPrefixes.any { lower.contains(it) }
    }

    /**
     * Minimal Clash YAML `proxies:` subset parser: a list of maps with
     * scalar values, one level of nested maps (ws-opts / grpc-opts /
     * reality-opts, plus ws-opts.headers), inline `{k: v}` maps and
     * inline / block lists (alpn). Anchors and multi-line strings are
     * not supported.
     */
    fun parseClashYaml(text: String): List<Node> {
        val proxies = mutableListOf<MutableMap<String, Any>>()
        var inProxies = false
        var current: MutableMap<String, Any>? = null
        var nestedKey: String? = null
        var nestedIndent = -1
        var subKey: String? = null
        var subIndent = -1
        var listKey: String? = null

        for (rawLine in text.lineSequence()) {
            if (rawLine.isBlank() || rawLine.trimStart().startsWith("#")) continue
            val indent = rawLine.length - rawLine.trimStart().length
            val line = rawLine.trim()
            if (!inProxies) {
                if (line == "proxies:") inProxies = true
                continue
            }
            // A new top-level key ends the proxies section.
            if (indent == 0 && !line.startsWith("-")) break

            if (line.startsWith("- ") || line == "-") {
                val rest = line.removePrefix("-").trim()
                // "- item" under a block list key (e.g. alpn:) at deeper
                // indent than the proxy entries themselves.
                if (current != null && listKey != null && rest.isNotEmpty() &&
                    !rest.contains(": ") && !rest.startsWith("{")
                ) {
                    @Suppress("UNCHECKED_CAST")
                    val list = current.getOrPut(listKey) {
                        mutableListOf<String>()
                    } as MutableList<String>
                    list.add(unquote(rest))
                    continue
                }
                current = mutableMapOf()
                proxies.add(current)
                nestedKey = null
                subKey = null
                listKey = null
                if (rest.isEmpty()) continue
                if (rest.startsWith("{")) {
                    parseInlineMap(rest).forEach { (k, v) -> current[k] = v }
                    continue
                }
                // fall through: "- name: xxx" is also a key line
                putYamlEntry(current, rest)?.let { listKey = it }
                continue
            }

            val map = current ?: continue
            when {
                subKey != null && nestedKey != null && indent > subIndent -> {
                    @Suppress("UNCHECKED_CAST")
                    val nested = map[nestedKey] as? MutableMap<String, Any>
                    @Suppress("UNCHECKED_CAST")
                    val sub = nested?.get(subKey) as? MutableMap<String, Any>
                    if (sub != null) putYamlEntry(sub, line)
                }
                nestedKey != null && indent > nestedIndent -> {
                    @Suppress("UNCHECKED_CAST")
                    val nested = map.getOrPut(nestedKey) {
                        mutableMapOf<String, Any>()
                    } as MutableMap<String, Any>
                    val key = line.substringBefore(':').trim()
                    val value = line.substringAfter(':', "").trim()
                    if (value.isEmpty()) {
                        subKey = key
                        subIndent = indent
                        nested[key] = mutableMapOf<String, Any>()
                    } else {
                        subKey = null
                        putYamlEntry(nested, line)
                    }
                }
                else -> {
                    nestedKey = null
                    subKey = null
                    val key = line.substringBefore(':').trim()
                    val value = line.substringAfter(':', "").trim()
                    if (value.isEmpty() && key in nestedYamlKeys) {
                        nestedKey = key
                        nestedIndent = indent
                        map[key] = mutableMapOf<String, Any>()
                        listKey = null
                    } else {
                        listKey = putYamlEntry(map, line)
                    }
                }
            }
        }
        return proxies.mapNotNull { runCatching { nodeFromClashMap(it) }.getOrNull() }
            .filter { it.isValid }
    }

    private val nestedYamlKeys = setOf(
        "ws-opts", "grpc-opts", "reality-opts", "h2-opts",
        "http-opts", "plugin-opts", "smux",
    )

    /** Stores one `key: value` line; returns the key if it opens a block list. */
    private fun putYamlEntry(map: MutableMap<String, Any>, line: String): String? {
        val colon = line.indexOf(':')
        if (colon < 0) return null
        val key = line.substring(0, colon).trim()
        val value = line.substring(colon + 1).trim()
        if (key.isEmpty()) return null
        when {
            value.isEmpty() -> {
                map[key] = mutableListOf<String>()
                return key
            }
            value.startsWith("{") -> map[key] = parseInlineMap(value)
            value.startsWith("[") -> map[key] =
                value.trim('[', ']').split(',')
                    .map { unquote(it.trim()) }.filter { it.isNotEmpty() }
                    .toMutableList()
            else -> map[key] = unquote(value)
        }
        return null
    }

    private fun parseInlineMap(text: String): MutableMap<String, Any> {
        val result = mutableMapOf<String, Any>()
        val inner = text.trim().removePrefix("{").removeSuffix("}")
        // Split on commas that are not inside quotes or nested braces.
        var depth = 0
        var inQuote: Char? = null
        var start = 0
        val parts = mutableListOf<String>()
        for (i in inner.indices) {
            val c = inner[i]
            when {
                inQuote != null -> if (c == inQuote) inQuote = null
                c == '\'' || c == '"' -> inQuote = c
                c == '{' || c == '[' -> depth++
                c == '}' || c == ']' -> depth--
                c == ',' && depth == 0 -> {
                    parts.add(inner.substring(start, i))
                    start = i + 1
                }
            }
        }
        parts.add(inner.substring(start))
        for (part in parts) {
            val entry = part.trim()
            if (entry.isNotEmpty()) putYamlEntry(result, entry)
        }
        return result
    }

    private fun nodeFromClashMap(map: Map<String, Any>): Node {
        fun str(vararg keys: String): String =
            keys.firstNotNullOfOrNull { (map[it] as? String)?.takeIf { v -> v.isNotEmpty() } }
                ?: ""
        @Suppress("UNCHECKED_CAST")
        fun nested(key: String): Map<String, Any> =
            map[key] as? Map<String, Any> ?: emptyMap()
        fun nestedStr(map2: Map<String, Any>, vararg keys: String): String =
            keys.firstNotNullOfOrNull {
                (map2[it] as? String)?.takeIf { v -> v.isNotEmpty() }
            } ?: ""

        val rawType = str("type").lowercase()
        val protocol = when (rawType) {
            "ss" -> "shadowsocks"
            "hy2" -> "hysteria2"
            else -> rawType
        }
        if (protocol !in setOf(
                "vmess", "vless", "trojan", "shadowsocks", "hysteria2", "tuic"
            )
        ) {
            throw IllegalArgumentException("unsupported clash type: $rawType")
        }
        val server = str("server")
        val port = str("port").toIntOrNull() ?: 0
        val transport = normalizeTransport(str("network").ifBlank { "tcp" })
        val wsOpts = nested("ws-opts")
        @Suppress("UNCHECKED_CAST")
        val wsHeaders = wsOpts["headers"] as? Map<String, Any> ?: emptyMap()
        val grpcOpts = nested("grpc-opts")
        val realityOpts = nested("reality-opts")
        val host = when (transport) {
            "ws", "httpupgrade" -> nestedStr(wsHeaders, "Host", "host")
                .ifBlank { str("host") }
            else -> str("host")
        }
        val path = when (transport) {
            "grpc" -> nestedStr(grpcOpts, "grpc-service-name", "service-name")
                .ifBlank { str("path") }
            "ws", "httpupgrade", "http" -> nestedStr(wsOpts, "path")
                .ifBlank { str("path") }
            else -> str("path")
        }
        val realityPublicKey = nestedStr(realityOpts, "public-key")
        val tlsFlag = str("tls").lowercase()
        val alpn: List<String> = when (val raw = map["alpn"]) {
            is List<*> -> raw.map { it.toString() }.filter { it.isNotEmpty() }
            is String -> splitList(raw)
            else -> emptyList()
        }
        return Node(
            name = str("name").ifBlank { "$protocol $server:$port" },
            protocol = protocol,
            server = server,
            port = port,
            uuid = str("uuid"),
            password = str("password"),
            method = str("cipher", "method"),
            alterId = str("alterId", "alter-id").toIntOrNull() ?: 0,
            security = str("cipher").takeIf { protocol == "vmess" } ?: "",
            transport = transport,
            host = host,
            path = path,
            tls = tlsFlag == "true" || realityPublicKey.isNotEmpty() ||
                protocol == "trojan" || protocol == "hysteria2" ||
                protocol == "tuic",
            sni = str("servername", "sni", "peer"),
            flow = str("flow"),
            fingerprint = str("client-fingerprint", "fingerprint", "fp"),
            realityPublicKey = realityPublicKey,
            realityShortId = nestedStr(realityOpts, "short-id"),
            alpn = alpn,
            insecure = str("skip-cert-verify").lowercase() == "true",
            obfs = str("obfs"),
            obfsPassword = str("obfs-password", "obfs_password"),
            congestionControl = str("congestion-controller", "congestion_control"),
            udpRelayMode = str("udp-relay-mode", "udp_relay_mode"),
            plugin = str("plugin"),
            pluginOpts = pluginOptsString(nested("plugin-opts")),
            raw = "",
        )
    }

    private fun pluginOptsString(map: Map<String, Any>): String =
        map.entries.joinToString(";") { (k, v) -> "$k=$v" }

    // ---------------------------------------------------------------- helpers

    private fun normalizeTransport(raw: String): String =
        when (raw.trim().lowercase()) {
            "", "tcp", "raw", "none" -> "tcp"
            "ws", "websocket" -> "ws"
            "h2", "http" -> "http"
            "grpc" -> "grpc"
            "httpupgrade" -> "httpupgrade"
            "quic" -> "quic"
            else -> raw.trim().lowercase()
        }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrEmpty()) return emptyMap()
        val result = mutableMapOf<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            if (eq < 0) {
                result[safeDecode(pair)] = ""
            } else {
                result[safeDecode(pair.substring(0, eq))] =
                    safeDecode(pair.substring(eq + 1))
            }
        }
        return result
    }

    private fun splitHostPort(hostPort: String): Pair<String, Int> {
        val trimmed = hostPort.trim()
        return if (trimmed.startsWith("[")) {
            val close = trimmed.indexOf(']')
            val host = trimmed.substring(1, close)
            val port = trimmed.substring(close + 1).removePrefix(":")
                .toIntOrNull() ?: 0
            host to port
        } else {
            val colon = trimmed.lastIndexOf(':')
            if (colon < 0) {
                trimmed to 0
            } else {
                trimmed.substring(0, colon) to
                    (trimmed.substring(colon + 1).toIntOrNull() ?: 0)
            }
        }
    }

    private fun splitList(raw: String): List<String> =
        raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun isTruthy(value: String): Boolean =
        value == "1" || value.equals("true", ignoreCase = true)

    private fun safeDecode(value: String): String =
        runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)

    private fun unquote(value: String): String {
        val trimmed = value.trim()
        return when {
            trimmed.length >= 2 && trimmed.first() == '\'' &&
                trimmed.last() == '\'' ->
                trimmed.substring(1, trimmed.length - 1).replace("''", "'")
            trimmed.length >= 2 && trimmed.first() == '"' &&
                trimmed.last() == '"' ->
                trimmed.substring(1, trimmed.length - 1)
                    .replace("\\\"", "\"").replace("\\\\", "\\")
            else -> trimmed
        }
    }

    /** Base64 (standard or URL-safe, padding optional) to UTF-8 string. */
    fun b64DecodeToString(input: String): String {
        var s = input.trim().replace(Regex("\\s+"), "")
            .replace('-', '+').replace('_', '/')
        while (s.length % 4 != 0) s += "="
        return String(java.util.Base64.getDecoder().decode(s), Charsets.UTF_8)
    }
}

/**
 * Subscription download over HttpURLConnection. Callers must invoke this
 * off the main thread. The URL is never logged.
 */
object SubscriptionFetcher {

    fun fetch(url: String): List<Node> {
        val body = fetchText(url)
        val nodes = NodeParser.parseSubscription(body)
        if (nodes.isEmpty()) {
            throw IOException("MPERR:subNoNodes")
        }
        return nodes
    }

    fun fetchText(url: String): String {
        var current = url.trim()
        repeat(6) {
            val connection = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 15_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "MeowProxy/27.0.1.2-alpha")
                setRequestProperty("Accept", "*/*")
            }
            try {
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location")
                        ?: throw IOException("MPERR:subRedirectNoLocation:$code")
                    current = URL(URL(current), location).toString()
                    return@repeat
                }
                if (code !in 200..299) {
                    throw IOException("MPERR:subFetchHttp:$code")
                }
                return connection.inputStream.bufferedReader(Charsets.UTF_8)
                    .use { it.readText() }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("MPERR:subTooManyRedirects")
    }
}

/**
 * Node persistence in SharedPreferences.
 *
 * Stores the raw share-link list plus a full-fidelity JSON copy (so
 * Clash-YAML nodes, which have no raw link, also survive a restart),
 * the selected node name, and — only when the user imported it manually
 * in the UI — the subscription URL for later updates. Callers must not
 * persist CI-injected subscriptions (intent extras); those are imported
 * in memory only.
 */
object NodeStore {

    private const val PREFS = "meowproxy_nodes"
    private const val KEY_RAW_LINKS = "raw_links"
    private const val KEY_NODES_JSON = "nodes_json"
    private const val KEY_SELECTED = "selected_name"
    private const val KEY_SUB_URL = "subscription_url"

    data class Saved(
        val nodes: List<Node>,
        val selectedName: String?,
        val subscriptionUrl: String?,
    )

    fun save(
        context: Context,
        nodes: List<Node>,
        selectedName: String?,
        subscriptionUrl: String?,
    ) {
        val rawLinks = JSONArray()
        val nodesJson = JSONArray()
        for (node in nodes) {
            if (node.raw.isNotEmpty()) rawLinks.put(node.raw)
            nodesJson.put(nodeToJson(node))
        }
        val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_RAW_LINKS, rawLinks.toString())
            .putString(KEY_NODES_JSON, nodesJson.toString())
            .putString(KEY_SELECTED, selectedName)
        if (subscriptionUrl != null) {
            editor.putString(KEY_SUB_URL, subscriptionUrl)
        }
        editor.apply()
    }

    fun load(context: Context): Saved {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val selected = prefs.getString(KEY_SELECTED, null)
        val subUrl = prefs.getString(KEY_SUB_URL, null)
        val jsonText = prefs.getString(KEY_NODES_JSON, null)
        if (!jsonText.isNullOrEmpty()) {
            val nodes = runCatching {
                val array = JSONArray(jsonText)
                (0 until array.length()).map { nodeFromJson(array.getJSONObject(it)) }
                    .filter { it.isValid }
            }.getOrDefault(emptyList())
            if (nodes.isNotEmpty()) return Saved(nodes, selected, subUrl)
        }
        val rawText = prefs.getString(KEY_RAW_LINKS, null)
        if (!rawText.isNullOrEmpty()) {
            val nodes = runCatching {
                val array = JSONArray(rawText)
                (0 until array.length())
                    .mapNotNull {
                        runCatching { NodeParser.parseLink(array.getString(it)) }
                            .getOrNull()
                    }
                    .filter { it.isValid }
            }.getOrDefault(emptyList())
            if (nodes.isNotEmpty()) return Saved(nodes, selected, subUrl)
        }
        return Saved(emptyList(), selected, subUrl)
    }

    private fun nodeToJson(node: Node): JSONObject = JSONObject().apply {
        put("name", node.name)
        put("protocol", node.protocol)
        put("server", node.server)
        put("port", node.port)
        put("uuid", node.uuid)
        put("password", node.password)
        put("method", node.method)
        put("alterId", node.alterId)
        put("security", node.security)
        put("transport", node.transport)
        put("host", node.host)
        put("path", node.path)
        put("tls", node.tls)
        put("sni", node.sni)
        put("flow", node.flow)
        put("fingerprint", node.fingerprint)
        put("realityPublicKey", node.realityPublicKey)
        put("realityShortId", node.realityShortId)
        put("alpn", JSONArray(node.alpn))
        put("insecure", node.insecure)
        put("obfs", node.obfs)
        put("obfsPassword", node.obfsPassword)
        put("congestionControl", node.congestionControl)
        put("udpRelayMode", node.udpRelayMode)
        put("plugin", node.plugin)
        put("pluginOpts", node.pluginOpts)
        put("username", node.username)
        put("frontHost", node.frontHost)
        put("raw", node.raw)
    }

    private fun nodeFromJson(json: JSONObject): Node {
        val alpnArray = json.optJSONArray("alpn")
        val alpn = if (alpnArray == null) {
            emptyList()
        } else {
            (0 until alpnArray.length()).map { alpnArray.optString(it) }
                .filter { it.isNotEmpty() }
        }
        return Node(
            name = json.optString("name"),
            protocol = json.optString("protocol"),
            server = json.optString("server"),
            port = json.optInt("port"),
            uuid = json.optString("uuid"),
            password = json.optString("password"),
            method = json.optString("method"),
            alterId = json.optInt("alterId"),
            security = json.optString("security"),
            transport = json.optString("transport", "tcp").ifBlank { "tcp" },
            host = json.optString("host"),
            path = json.optString("path"),
            tls = json.optBoolean("tls"),
            sni = json.optString("sni"),
            flow = json.optString("flow"),
            fingerprint = json.optString("fingerprint"),
            realityPublicKey = json.optString("realityPublicKey"),
            realityShortId = json.optString("realityShortId"),
            alpn = alpn,
            insecure = json.optBoolean("insecure"),
            obfs = json.optString("obfs"),
            obfsPassword = json.optString("obfsPassword"),
            congestionControl = json.optString("congestionControl"),
            udpRelayMode = json.optString("udpRelayMode"),
            plugin = json.optString("plugin"),
            pluginOpts = json.optString("pluginOpts"),
            username = json.optString("username"),
            frontHost = json.optString("frontHost"),
            raw = json.optString("raw"),
        )
    }
}

/** UI settings: language, subscription auto-update, last update time. */
object AppSettings {
    private const val PREFS = "meowproxy_settings"
    private const val KEY_LANG = "language"
    private const val KEY_AUTO_UPDATE = "auto_update"
    private const val KEY_LAST_UPDATE = "last_sub_update"

    data class Settings(
        val language: String = "zh",
        val autoUpdate: Boolean = true,
        val lastSubUpdate: Long = 0L,
    )

    fun load(context: Context): Settings {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Settings(
            language = prefs.getString(KEY_LANG, "zh") ?: "zh",
            autoUpdate = prefs.getBoolean(KEY_AUTO_UPDATE, true),
            lastSubUpdate = prefs.getLong(KEY_LAST_UPDATE, 0L),
        )
    }

    fun saveLanguage(context: Context, language: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_LANG, language).apply()
    }

    fun saveAutoUpdate(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTO_UPDATE, enabled).apply()
    }

    fun saveLastSubUpdate(context: Context, timeMs: Long) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putLong(KEY_LAST_UPDATE, timeMs).apply()
    }

    fun language(context: Context): String = load(context).language
}
