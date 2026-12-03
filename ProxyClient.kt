package com.example.locationlab

import android.content.SharedPreferences
import android.util.Base64
import org.json.JSONObject
import java.net.Authenticator
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.net.URL

data class ProxyConfig(
    val enabled: Boolean = false,
    val type: String = "HTTP",
    val host: String = "",
    val port: Int = 8080,
    val user: String = "",
    val pass: String = ""
) {
    val isReady: Boolean get() = enabled && host.isNotBlank() && port in 1..65535

    fun summary(): String {
        if (!enabled) return "غير مفعّل"
        if (host.isBlank() || port !in 1..65535) return "مفعّل (الإعدادات ناقصة)"
        return "مفعّل (${type} ${host}:${port})"
    }

    companion object {
        fun load(prefs: SharedPreferences): ProxyConfig = ProxyConfig(
            enabled = prefs.getBoolean("proxy_enabled", false),
            type = prefs.getString("proxy_type", "HTTP") ?: "HTTP",
            host = prefs.getString("proxy_host", "") ?: "",
            port = prefs.getInt("proxy_port", 8080),
            user = prefs.getString("proxy_user", "") ?: "",
            pass = prefs.getString("proxy_pass", "") ?: ""
        )

        fun save(prefs: SharedPreferences, cfg: ProxyConfig) {
            prefs.edit()
                .putBoolean("proxy_enabled", cfg.enabled)
                .putString("proxy_type", cfg.type)
                .putString("proxy_host", cfg.host.trim())
                .putInt("proxy_port", cfg.port)
                .putString("proxy_user", cfg.user.trim())
                .putString("proxy_pass", cfg.pass)
                .apply()
        }
    }
}

object ProxyClient {

    fun getJson(urlStr: String, cfg: ProxyConfig): JSONObject {
        val url = URL(urlStr)
        val conn = if (cfg.isReady) {
            val pType = if (cfg.type.equals("SOCKS5", ignoreCase = true) || cfg.type.equals("SOCKS", ignoreCase = true)) {
                Proxy.Type.SOCKS
            } else {
                Proxy.Type.HTTP
            }
            if (cfg.user.isNotBlank()) {
                Authenticator.setDefault(object : Authenticator() {
                    override fun getPasswordAuthentication(): PasswordAuthentication =
                        PasswordAuthentication(cfg.user, cfg.pass.toCharArray())
                })
            } else {
                Authenticator.setDefault(null)
            }
            val proxy = Proxy(pType, InetSocketAddress(cfg.host.trim(), cfg.port))
            (url.openConnection(proxy) as HttpURLConnection).apply {
                if (pType == Proxy.Type.HTTP && cfg.user.isNotBlank()) {
                    val raw = "${cfg.user}:${cfg.pass}".toByteArray(Charsets.UTF_8)
                    val encoded = Base64.encodeToString(raw, Base64.NO_WRAP)
                    setRequestProperty("Proxy-Authorization", "Basic $encoded")
                }
            }
        } else {
            Authenticator.setDefault(null)
            url.openConnection() as HttpURLConnection
        }

        conn.connectTimeout = 10_000
        conn.readTimeout = 10_000
        conn.setRequestProperty("User-Agent", "LocationLab/4.5")
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return JSONObject(body)
        } finally {
            conn.disconnect()
        }
    }

    fun fetchIp(cfg: ProxyConfig): IpInfo {
        val j = getJson("https://ipinfo.io/json", cfg)
        val loc = j.optString("loc", "").split(",")
        return IpInfo(
            j.optString("ip"),
            j.optString("city"),
            j.optString("country"),
            j.optString("org"),
            j.optString("timezone"),
            loc.getOrNull(0)?.toDoubleOrNull(),
            loc.getOrNull(1)?.toDoubleOrNull()
        )
    }

    fun test(cfg: ProxyConfig): Pair<IpInfo?, String> {
        if (cfg.host.isBlank() || cfg.port !in 1..65535) {
            return Pair(null, "أدخل عنوان الخادم والمنفذ بشكل صحيح أولًا.")
        }
        val t0 = System.currentTimeMillis()
        return try {
            val info = fetchIp(cfg.copy(enabled = true))
            val ms = System.currentTimeMillis() - t0
            Pair(info, "نجح الاتصال خلال ${ms} مللي ثانية\nIP: ${info.ip}\nالموقع: ${info.city}، ${info.country}\nالمزود: ${info.org}")
        } catch (e: Exception) {
            Pair(null, "فشل الاتصال بالبروكسي: ${e.message ?: "انتهت المهلة"}")
        }
    }
}
