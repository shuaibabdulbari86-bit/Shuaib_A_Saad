package com.example.locationlab

import android.content.SharedPreferences
import android.util.Base64
import org.json.JSONObject
import java.net.Authenticator
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.net.Socket
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

data class ProxyConfig(
    val enabled: Boolean = false,
    val type: String = "HTTP",
    val host: String = "",
    val port: Int = 8080,
    val user: String = "",
    val pass: String = "",
    val fallbackDirect: Boolean = true,
    val simulatedRegion: String = ""
) {
    val isReady: Boolean get() = enabled && host.isNotBlank() && port in 1..65535

    fun summary(): String {
        if (!enabled) {
            return if (simulatedRegion.isNotBlank()) "غير مفعّل (محاكاة شبكة: $simulatedRegion)" else "غير مفعّل"
        }
        if (host.isBlank() || port !in 1..65535) return "مفعّل (الإعدادات ناقصة)"
        return "مفعّل ($type ${host}:${port})"
    }

    companion object {
        fun load(prefs: SharedPreferences): ProxyConfig = ProxyConfig(
            enabled = prefs.getBoolean("proxy_enabled", false),
            type = prefs.getString("proxy_type", "HTTP") ?: "HTTP",
            host = prefs.getString("proxy_host", "") ?: "",
            port = prefs.getInt("proxy_port", 8080),
            user = prefs.getString("proxy_user", "") ?: "",
            pass = prefs.getString("proxy_pass", "") ?: "",
            fallbackDirect = prefs.getBoolean("proxy_fallback_direct", true),
            simulatedRegion = prefs.getString("proxy_sim_region", "") ?: ""
        )

        fun save(prefs: SharedPreferences, cfg: ProxyConfig) {
            prefs.edit()
                .putBoolean("proxy_enabled", cfg.enabled)
                .putString("proxy_type", cfg.type)
                .putString("proxy_host", cfg.host.trim())
                .putInt("proxy_port", cfg.port)
                .putString("proxy_user", cfg.user.trim())
                .putString("proxy_pass", cfg.pass)
                .putBoolean("proxy_fallback_direct", cfg.fallbackDirect)
                .putString("proxy_sim_region", cfg.simulatedRegion.trim())
                .apply()
        }

        fun saveLastWorking(prefs: SharedPreferences, cfg: ProxyConfig) {
            prefs.edit()
                .putString("last_good_proxy_type", cfg.type)
                .putString("last_good_proxy_host", cfg.host.trim())
                .putInt("last_good_proxy_port", cfg.port)
                .apply()
        }

        fun loadLastWorking(prefs: SharedPreferences): ProxyConfig? {
            val h = prefs.getString("last_good_proxy_host", "")?.trim().orEmpty()
            val p = prefs.getInt("last_good_proxy_port", 0)
            val t = prefs.getString("last_good_proxy_type", "HTTP") ?: "HTTP"
            return if (h.isNotBlank() && p in 1..65535) ProxyConfig(true, t, h, p) else null
        }
    }
}

data class AutoProxyResult(
    val config: ProxyConfig?,
    val ipInfo: IpInfo?,
    val latencyMs: Long,
    val message: String,
    val usedDirectFallback: Boolean = false
)

object ProxyClient {

    @Volatile var lastFailureReason: String = ""

    private fun getRaw(urlStr: String, timeoutMs: Int = 7000): String {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.setRequestProperty("User-Agent", "LocationLab/4.7")
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun openConnection(urlStr: String, cfg: ProxyConfig, timeoutMs: Int): HttpURLConnection {
        val url = URL(urlStr)
        return if (cfg.isReady) {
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
    }

    fun getJson(urlStr: String, cfg: ProxyConfig, timeoutMs: Int = 10_000): JSONObject {
        val conn = openConnection(urlStr, cfg, timeoutMs)
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.setRequestProperty("User-Agent", "LocationLab/4.7")
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return JSONObject(body)
        } finally {
            conn.disconnect()
        }
    }

    private fun parseIpPayload(body: String): IpInfo {
        val j = JSONObject(body)
        if (j.has("loc")) {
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
        val countryObj = j.optJSONObject("country")
        val city = j.optString("city", countryObj?.optString("name") ?: "")
        val country = j.optString("country_code", countryObj?.optString("code") ?: "")
        val org = j.optString("org", j.optString("asn", ""))
        val tz = j.optString("timezone", "")
        val lat = if (j.has("latitude")) j.optDouble("latitude") else null
        val lon = if (j.has("longitude")) j.optDouble("longitude") else null
        return IpInfo(j.optString("ip"), city, country, org, tz, lat, lon)
    }

    fun fetchIp(cfg: ProxyConfig, timeoutMs: Int = 10_000): IpInfo {
        val endpoints = listOf(
            "https://ipinfo.io/json",
            "https://api.iplocate.io/api/lookup"
        )
        var lastErr: Exception? = null
        for (ep in endpoints) {
            try {
                val conn = openConnection(ep, cfg, timeoutMs)
                conn.connectTimeout = timeoutMs
                conn.readTimeout = timeoutMs
                conn.setRequestProperty("User-Agent", "LocationLab/4.7")
                val body = try {
                    val code = conn.responseCode
                    if (code !in 200..299) throw IllegalStateException("HTTP $code")
                    conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } finally {
                    conn.disconnect()
                }
                val info = parseIpPayload(body)
                if (info.ip.isNotBlank()) {
                    lastFailureReason = ""
                    return info
                }
            } catch (e: Exception) {
                lastErr = e
            }
        }
        val rawMsg = lastErr?.message ?: "انتهت المهلة"
        lastFailureReason = classifyError(rawMsg)
        throw IllegalStateException(lastFailureReason)
    }

    fun classifyError(msg: String): String {
        val m = msg.lowercase()
        return when {
            m.contains("407") || m.contains("auth") || m.contains("401") -> "Auth: فشل التحقق من بيانات البروكسي"
            m.contains("tls") || m.contains("ssl") || m.contains("handshake") || m.contains("certificate") -> "TLS/CONNECT: فشل تمرير الاتصال المشفر عبر البروكسي"
            m.contains("connect") && m.contains("refused") -> "TCP: الخادم رفض الاتصال على المنفذ"
            m.contains("timeout") || m.contains("timed out") -> "Timeout: انتهت مهلة الاستجابة من البروكسي"
            else -> msg
        }
    }

    fun test(cfg: ProxyConfig, timeoutMs: Int = 10_000): Pair<IpInfo?, String> {
        if (cfg.host.isBlank() || cfg.port !in 1..65535) {
            return Pair(null, "أدخل عنوان الخادم والمنفذ بشكل صحيح أولًا.")
        }
        val t0 = System.currentTimeMillis()
        return try {
            val info = fetchIp(cfg.copy(enabled = true), timeoutMs)
            val ms = System.currentTimeMillis() - t0
            Pair(
                info,
                "نجح الاتصال (${cfg.type}) خلال ${ms} ms\nIP: ${info.ip}\nالموقع: ${info.city}، ${info.country}\nالمزود: ${info.org}"
            )
        } catch (e: Exception) {
            val reason = classifyError(e.message ?: "انتهت المهلة")
            Pair(null, "فشل الاتصال بالبروكسي [${reason}]")
        }
    }

    private fun parseHostPortLines(text: String, type: String, limit: Int): List<ProxyConfig> {
        val out = ArrayList<ProxyConfig>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || !line.contains(":")) continue
            val parts = line.split(":")
            val h = parts.getOrNull(0)?.trim() ?: continue
            val p = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: continue
            if (h.isNotEmpty() && p in 1..65535) {
                out.add(ProxyConfig(enabled = true, type = type, host = h, port = p))
                if (out.size >= limit) break
            }
        }
        return out
    }

    private fun tcpReachable(host: String, port: Int, timeoutMs: Int = 1600): Boolean {
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), timeoutMs)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun fetchCandidates(countryCode: String): List<ProxyConfig> {
        val cc = countryCode.ifBlank { "all" }
        val result = ArrayList<ProxyConfig>()
        val seen = HashSet<String>()

        fun addUnique(list: List<ProxyConfig>) {
            for (c in list) {
                val key = "${c.type}:${c.host}:${c.port}"
                if (seen.add(key)) result.add(c)
            }
        }

        // 1) ProxyScrape HTTP & SOCKS5
        try {
            val httpTxt = getRaw("https://api.proxyscrape.com/v2/?request=displayproxies&protocol=http&timeout=5000&country=$cc&ssl=yes&anonymity=all")
            addUnique(parseHostPortLines(httpTxt, "HTTP", 14))
        } catch (_: Exception) { }

        try {
            val socksTxt = getRaw("https://api.proxyscrape.com/v2/?request=displayproxies&protocol=socks5&timeout=5000&country=$cc")
            addUnique(parseHostPortLines(socksTxt, "SOCKS5", 14))
        } catch (_: Exception) { }

        // 2) GeoNode fallback
        if (result.size < 10) {
            try {
                val cParam = if (cc.equals("all", ignoreCase = true)) "" else "&country=${cc.uppercase()}"
                val raw = getRaw("https://proxylist.geonode.com/api/proxy-list?limit=25&page=1&sort_by=lastChecked&sort_type=desc&protocols=http,socks5$cParam")
                val arr = JSONObject(raw).optJSONArray("data")
                if (arr != null) {
                    val list = ArrayList<ProxyConfig>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val ip = obj.optString("ip").trim()
                        val port = obj.optString("port").trim().toIntOrNull() ?: continue
                        val protos = obj.optJSONArray("protocols")
                        val p0 = protos?.optString(0)?.uppercase() ?: "HTTP"
                        val type = if (p0.contains("SOCKS")) "SOCKS5" else "HTTP"
                        if (ip.isNotEmpty() && port in 1..65535) {
                            list.add(ProxyConfig(enabled = true, type = type, host = ip, port = port))
                        }
                    }
                    addUnique(list)
                }
            } catch (_: Exception) { }
        }

        // 3) GitHub mirror fallback for broad/all searches
        if (result.size < 12 && cc.equals("all", ignoreCase = true)) {
            try {
                val ghTxt = getRaw("https://raw.githubusercontent.com/TheSpeedX/PROXY-List/master/http.txt", timeoutMs = 5000)
                addUnique(parseHostPortLines(ghTxt, "HTTP", 14))
            } catch (_: Exception) { }
        }

        return result.take(34)
    }

    fun autoFind(
        countryCode: String,
        cachedProxy: ProxyConfig? = null,
        allowDirectFallback: Boolean = true,
        onProgress: (String) -> Unit
    ): AutoProxyResult {
        Authenticator.setDefault(null)

        // 0) Try last known working proxy first
        if (cachedProxy != null && cachedProxy.host.isNotBlank() && cachedProxy.port in 1..65535) {
            onProgress("جارٍ اختبار آخر بروكسي ناجح محفوظ (${cachedProxy.type} ${cachedProxy.host}:${cachedProxy.port})...")
            val t0 = System.currentTimeMillis()
            try {
                val info = fetchIp(cachedProxy.copy(enabled = true), timeoutMs = 4500)
                val ms = System.currentTimeMillis() - t0
                if (info.ip.isNotBlank()) {
                    return AutoProxyResult(
                        cachedProxy.copy(enabled = true), info, ms,
                        "تمت إعادة استخدام آخر بروكسي ناجح خلال ${ms} ms\n" +
                            "الخادم: ${cachedProxy.type} ${cachedProxy.host}:${cachedProxy.port}\n" +
                            "IP الجديد: ${info.ip} (${info.city}، ${info.country})\nالمزود: ${info.org}"
                    )
                }
            } catch (_: Exception) { }
        }

        onProgress("جارٍ جلب قائمة خوادم البروكسي الحية...")
        var candidates = fetchCandidates(countryCode)
        var usedFallbackAll = false
        if (candidates.isEmpty() && !countryCode.equals("all", ignoreCase = true)) {
            onProgress("لم تتوفر خوادم عامة لهذه الدولة حاليًا، جارٍ البحث في كل الدول...")
            candidates = fetchCandidates("all")
            usedFallbackAll = true
        }
        if (candidates.isEmpty()) {
            return directFallbackOrFail(allowDirectFallback, "تعذّر جلب قائمة البروكسيات الآن (تأكد من الاتصال).")
        }

        onProgress("تم جلب ${candidates.size} خادمًا — جارٍ فحص TCP ثم HTTPS بالتوازي...")

        val found = AtomicBoolean(false)
        val tested = AtomicInteger(0)
        val winner = AtomicReference<AutoProxyResult?>(null)
        val pool = Executors.newFixedThreadPool(8)

        for (cand in candidates) {
            pool.execute {
                if (found.get()) return@execute
                if (!tcpReachable(cand.host, cand.port, timeoutMs = 1500)) {
                    tested.incrementAndGet()
                    return@execute
                }
                val t0 = System.currentTimeMillis()
                try {
                    val info = fetchIp(cand, timeoutMs = 4500)
                    val ms = System.currentTimeMillis() - t0
                    if (info.ip.isNotBlank() && found.compareAndSet(false, true)) {
                        val note = if (usedFallbackAll) " (تحويل تلقائي إلى أي دولة متاحة)" else ""
                        val msg = "تم العثور على بروكسي شغّال خلال ${ms} ms${note}\n" +
                            "الخادم: ${cand.type} ${cand.host}:${cand.port}\n" +
                            "IP الجديد: ${info.ip} (${info.city}، ${info.country})\nالمزود: ${info.org}"
                        winner.set(AutoProxyResult(cand, info, ms, msg))
                    }
                } catch (_: Exception) {
                    val n = tested.incrementAndGet()
                    if (!found.get() && n % 5 == 0) {
                        onProgress("تم فحص $n من ${candidates.size} خادمًا...")
                    }
                }
            }
        }

        pool.shutdown()
        try {
            val deadline = System.currentTimeMillis() + 18_000L
            while (!found.get() && !pool.isTerminated && System.currentTimeMillis() < deadline) {
                pool.awaitTermination(250, TimeUnit.MILLISECONDS)
            }
        } catch (_: Exception) { }
        pool.shutdownNow()

        val win = winner.get()
        if (win != null) return win

        val reason = lastFailureReason.ifBlank { "Timeout/TLS" }
        return directFallbackOrFail(
            allowDirectFallback,
            "لم يستجب أي بروكسي من أصل ${candidates.size} خادمًا [$reason]."
        )
    }

    private fun directFallbackOrFail(allowDirectFallback: Boolean, failMsg: String): AutoProxyResult {
        if (!allowDirectFallback) {
            return AutoProxyResult(null, null, 0L, "$failMsg جرّب مجددًا أو اختر «أي دولة متاحة».")
        }
        val t0 = System.currentTimeMillis()
        return try {
            val info = fetchIp(ProxyConfig(enabled = false), timeoutMs = 6000)
            val ms = System.currentTimeMillis() - t0
            AutoProxyResult(
                config = null,
                ipInfo = info,
                latencyMs = ms,
                message = "$failMsg\nتم الرجوع تلقائيًا للاتصال المباشر (${ms} ms)\nIP الحالي: ${info.ip} (${info.city}، ${info.country})",
                usedDirectFallback = true
            )
        } catch (_: Exception) {
            AutoProxyResult(null, null, 0L, "$failMsg وتعذّر أيضًا الاتصال المباشر.")
        }
    }
}
