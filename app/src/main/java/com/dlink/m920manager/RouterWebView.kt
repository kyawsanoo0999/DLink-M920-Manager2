package com.dlink.m920manager

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import java.net.CookieManager
import java.net.CookiePolicy
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

/**
 * DWR-M920 native HTTP session client.
 * Huawei API/token handling is deliberately not used: this firmware uses
 * the web UI form endpoints and its own webuicookie session.
 */
class RouterWebView(
    context: Context,
    private val onReady: (Result<Unit>) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val router = "http://192.168.0.1"
    private val cookieJar = CookieManager(null, CookiePolicy.ACCEPT_ALL)
    @Volatile private var loggedIn = false
    @Volatile private var destroyed = false

    // Kept for compatibility with MainActivity; no hidden WebView is used.
    private val placeholder = WebView(context).apply { visibility = WebView.INVISIBLE }
    fun view(): WebView = placeholder

    init {
        main.post { onReady(Result.success(Unit)) }
    }

    private fun encodeForm(fields: Map<String, String>): ByteArray =
        fields.entries.joinToString("&") {
            URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
        }.toByteArray(Charsets.UTF_8)

    private fun request(path: String, method: String = "GET", fields: Map<String, String>? = null): String {
        val uri = URI(router + path)
        val conn = URL(uri.toString()).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 8000
            conn.readTimeout = 12000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
            conn.setRequestProperty("Referer", "$router/main.html")
            cookieJar.get(uri, conn.requestProperties).forEach { (name, values) ->
                values.forEach { conn.addRequestProperty(name, it) }
            }
            if (fields != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                conn.outputStream.use { it.write(encodeForm(fields)) }
            }
            val code = conn.responseCode
            cookieJar.put(uri, conn.headerFields.filterKeys { it != null })
            val stream = if (code >= 400) conn.errorStream else conn.inputStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code in 300..399) {
                val location = conn.getHeaderField("Location").orEmpty()
                if (location.isNotBlank()) {
                    val next = URI(router).resolve(location)
                    if (next.host == "192.168.0.1" && next.path.isNotBlank()) {
                        return request(next.path + (next.rawQuery?.let { "?$it" } ?: ""))
                    }
                }
            }
            return body
        } finally {
            conn.disconnect()
        }
    }

    private fun isLoginPage(html: String): Boolean {
        val lower = html.lowercase()
        return lower.contains("login.htm") && (
            lower.contains("password") || lower.contains("username") ||
            lower.contains("txt_password") || lower.contains("formlogin")
        )
    }

    fun login(username: String, password: String, callback: (Result<Unit>) -> Unit) {
        worker.execute {
            val result = runCatching {
                cookieJar.cookieStore.removeAll()
                request("/boafrm/formLoginSetup", "POST", mapOf(
                    "username" to username,
                    "password" to password
                ))
                val page = request("/main.html")
                if (page.length < 100 || isLoginPage(page) || cookieJar.cookieStore.cookies.isEmpty()) {
                    throw IllegalStateException("M920 Login မအောင်မြင်ပါ။ Username/Password သို့မဟုတ် webuicookie session ကို စစ်ဆေးပါ။")
                }
                loggedIn = true
            }
            main.post { if (!destroyed) callback(result) }
        }
    }

    fun readSnapshot(callback: (Result<RouterSnapshot>) -> Unit) {
        worker.execute {
            val result = runCatching {
                if (!loggedIn) throw IllegalStateException("Router Login မဝင်ရသေးပါ။")
                val qnw = runAt("AT+QNWINFO")
                val qeng = runAt("AT+QENG=servingcell")
                val csq = runAt("AT+CSQ")
                parseSnapshot(qnw, qeng, csq)
            }
            if (result.isFailure) {
                val message = result.exceptionOrNull()?.message.orEmpty()
                if (message.contains("Session", true) || message.contains("login", true)) loggedIn = false
            }
            main.post { if (!destroyed) callback(result) }
        }
    }

    private fun runAt(command: String): String {
        val post = request("/boafrm/formAtCommandRun", "POST", mapOf(
            "atcommand" to command,
            "textarea" to "",
            "save" to "RUN",
            "submit-url" to "/at_command.htm"
        ))
        val page = request("/at_command.htm")
        if (isLoginPage(page) || page.length < 100) {
            loggedIn = false
            throw IllegalStateException("Router Session ကုန်သွားပါပြီ။ ပြန် Login ဝင်ပါ။")
        }
        val regex = Regex("<textarea\\b[^>]*>([\\s\\S]*?)</textarea>", RegexOption.IGNORE_CASE)
        val raw = regex.find(page)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            .ifBlank { regex.find(post)?.groupValues?.getOrNull(1)?.trim().orEmpty() }
        if (raw.isBlank()) {
            throw IllegalStateException("AT $command ရလဒ် textarea မတွေ့ပါ။ /at_command.htm response ကို စစ်ဆေးရန်လိုပါသည်။")
        }
        return raw.replace("&quot;", "\"").replace("&amp;", "&")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&#39;", "'")
    }

    private fun parseSnapshot(qnw: String, qeng: String, csqText: String): RouterSnapshot {
        val qnwLine = qnw.lineSequence().firstOrNull { it.contains("+QNWINFO:") }.orEmpty()
        val qnwParts = qnwLine.substringAfter("+QNWINFO:", "").split(",").map { it.trim().trim('"') }
        val qengLine = qeng.lineSequence().firstOrNull { it.contains("+QENG:") }.orEmpty()
        val parts = qengLine.substringAfter("+QENG:", "").split(",").map { it.trim().trim('"') }
        if (qnwLine.isBlank() || qengLine.isBlank()) {
            throw IllegalStateException("Modem AT response မပြည့်စုံပါ။ QNWINFO/QENG ကို စစ်ဆေးပါ။")
        }
        val rat = qnwParts.getOrNull(0).orEmpty()
        val wcdma = rat.contains("WCDMA", true) || rat.contains("HSDPA", true) || rat.contains("UMTS", true)
        val csq = Regex("\\+CSQ:\\s*(\\d+)").find(csqText)?.groupValues?.get(1) ?: "--"
        val cell: String
        val channel: String
        val psc: String
        val power: String
        val quality: String
        val rssi: String
        val sinr: String
        if (wcdma) {
            cell = parts.getOrNull(6) ?: "--"
            channel = parts.getOrNull(7) ?: "--"
            psc = parts.getOrNull(9) ?: "--"
            power = parts.getOrNull(10) ?: "--"
            quality = parts.getOrNull(11) ?: "--"
            rssi = "--"; sinr = "--"
        } else {
            cell = parts.getOrNull(6) ?: "--"
            channel = parts.getOrNull(8) ?: "--"
            psc = parts.getOrNull(7) ?: "--"
            power = parts.getOrNull(13) ?: "--"
            quality = parts.getOrNull(14) ?: "--"
            rssi = parts.getOrNull(15) ?: "--"
            sinr = parts.getOrNull(16) ?: "--"
        }
        return RouterSnapshot(
            connected = true,
            network = rat.ifBlank { "--" },
            operator = qnwParts.getOrNull(1) ?: "--",
            band = qnwParts.getOrNull(2) ?: "--",
            earfcn = qnwParts.getOrNull(3)?.ifBlank { channel } ?: channel,
            cellId = cell,
            pci = psc,
            rssi = if (rssi == "--") "--" else "$rssi dBm",
            rsrp = if (power == "--") "--" else "$power dBm",
            rsrq = if (quality == "--") "--" else "$quality dB",
            sinr = if (sinr == "--") "--" else "$sinr dB",
            csq = csq,
            ip = "192.168.0.1"
        )
    }

    fun destroy() {
        destroyed = true
        worker.shutdownNow()
        main.post { placeholder.destroy() }
    }
}
