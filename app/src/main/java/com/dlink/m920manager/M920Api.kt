package com.dlink.m920manager

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.CookieManager
import java.net.CookiePolicy
import java.net.HttpURLConnection
import java.net.URL
import android.net.Network
import java.net.URLEncoder

data class RouterSnapshot(
    val connected: Boolean,
    val network: String = "--",
    val operator: String = "--",
    val band: String = "--",
    val earfcn: String = "--",
    val cellId: String = "--",
    val pci: String = "--",
    val rssi: String = "--",
    val rsrp: String = "--",
    val rsrq: String = "--",
    val sinr: String = "--",
    val csq: String = "--",
    val ip: String = "--",
    val uptime: String = "--",
    val clients: String = "--"
)

class M920Api(private val network: Network, private val baseUrl: String = "http://192.168.0.1") {
    // Keep this router's session isolated from Android's process-wide CookieHandler.
    private val cookies = CookieManager(null, CookiePolicy.ACCEPT_ALL)

    private fun request(path: String, method: String = "GET", form: Map<String, String>? = null): String {
        val url = URL(baseUrl + path)
        val conn = (network.openConnection(url) as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 8000
            readTimeout = 10000
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
            setRequestProperty("Referer", "$baseUrl/at_command.htm")
            // Explicitly attach the session cookie for Network-bound connections.
            cookies.get(url.toURI(), requestProperties).forEach { (name, values) ->
                values.forEach { value -> addRequestProperty(name, value) }
            }
            if (form != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                val body = form.entries.joinToString("&") {
                    URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
                }
                outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
        }
        val code = conn.responseCode
        // Save Set-Cookie headers before reading the response body.
        cookies.put(url.toURI(), conn.headerFields)
        val stream = if (code >= 400) conn.errorStream else conn.inputStream
        val body = stream?.bufferedReader()?.use(BufferedReader::readText) ?: ""
        conn.disconnect()
        return body
    }

    fun login(username: String, password: String) {
        request("/boafrm/formLoginSetup", "POST", mapOf(
            "username" to username,
            "password" to password
        ))
        val page = request("/main.html")
        if (page.contains("parent.location='/login.htm'") || page.length < 300) {
            throw IllegalStateException("Login မအောင်မြင်ပါ။ Username/Password စစ်ပါ။")
        }
    }

    private fun runAt(command: String): String {
        val postBody = request("/boafrm/formAtCommandRun", "POST", mapOf(
            "atcommand" to command,
            "textarea" to "",
            "save" to "RUN",
            "submit-url" to "/at_command.htm"
        ))
        val page = request("/at_command.htm")
        if (page.contains("parent.location='/login.htm'") ||
            page.contains("parent.location = '/login.htm'")) {
            throw IllegalStateException("Router Session ကုန်သွားပါပြီ။ ပြန် Login ဝင်ပါ။")
        }
        val regex = Regex("<textarea\\b[^>]*>([\\s\\S]*?)</textarea>", RegexOption.IGNORE_CASE)
        val raw = regex.find(page)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        if (raw.isNotBlank()) return decodeHtml(raw)

        // Some DWR-M920 firmware revisions return the command result in the POST body.
        val postRaw = regex.find(postBody)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        if (postRaw.isNotBlank()) return decodeHtml(postRaw)

        throw IllegalStateException(
            "AT $command: result textarea မတွေ့ပါ (GET=${page.length} chars, POST=${postBody.length} chars). " +
            "Router AT Command page response ကို စစ်ဆေးရန်လိုပါသည်။"
        )
    }

    private fun decodeHtml(value: String): String = value
        .replace("&quot;", "\"")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&#39;", "'")

    fun readSnapshot(): RouterSnapshot {
        val qnw = runAt("AT+QNWINFO")
        val qeng = runAt("AT+QENG=\"servingcell\"")
        val csqText = runAt("AT+CSQ")
        val qnwLine = qnw.lineSequence().firstOrNull { it.contains("+QNWINFO:") }.orEmpty()
        val qnwParts = qnwLine.substringAfter("+QNWINFO:", "").split(",").map { it.trim().trim('"') }
        val qengLine = qeng.lineSequence().firstOrNull { it.contains("+QENG:") }.orEmpty()
        val qengParts = qengLine.substringAfter("+QENG:", "").split(",").map { it.trim().trim('"') }
        val csq = Regex("\\+CSQ:\\s*(\\d+)").find(csqText)?.groupValues?.get(1) ?: "--"

        val rat = qnwParts.getOrNull(0) ?: qengParts.getOrNull(2) ?: "--"
        val isWcdma = rat.contains("WCDMA", true) || rat.contains("HSDPA", true) || rat.contains("UMTS", true)

        // Parse the modem's raw serving-cell line as well as the comma-split fields.
        // WCDMA sample: "servingcell","NOCONN","WCDMA",414,01,2717,1A010A7,10637,215,107,-101,-5,...
        val wcdmaMatch = Regex(
            """\+QENG:\s*"servingcell","[^"]*","WCDMA",\s*\d+,\s*\d+,\s*[^,]+,\s*([^,]+),\s*(\d+),\s*\d+,\s*(\d+),\s*(-?\d+),\s*(-?\d+)""",
            RegexOption.IGNORE_CASE
        ).find(qeng)
        val rsrp: String
        val rsrq: String
        val rssi: String
        val sinr: String
        val pciOrPsc: String
        val cellIdValue: String
        val channelValue: String
        if (isWcdma) {
            cellIdValue = wcdmaMatch?.groupValues?.getOrNull(1)?.trim() ?: qengParts.getOrNull(6) ?: "--"
            channelValue = wcdmaMatch?.groupValues?.getOrNull(2)?.trim() ?: qengParts.getOrNull(7) ?: "--"
            pciOrPsc = wcdmaMatch?.groupValues?.getOrNull(3)?.trim() ?: qengParts.getOrNull(9) ?: "--"
            rsrp = wcdmaMatch?.groupValues?.getOrNull(4)?.trim() ?: qengParts.getOrNull(10) ?: "--"
            rsrq = wcdmaMatch?.groupValues?.getOrNull(5)?.trim() ?: qengParts.getOrNull(11) ?: "--"
            rssi = "--"
            sinr = "--"
        } else {
            cellIdValue = qengParts.getOrNull(6) ?: "--"
            channelValue = qengParts.getOrNull(8) ?: "--"
            pciOrPsc = qengParts.getOrNull(7) ?: "--"
            rsrp = qengParts.getOrNull(13) ?: "--"
            rsrq = qengParts.getOrNull(14) ?: "--"
            rssi = qengParts.getOrNull(15) ?: "--"
            sinr = qengParts.getOrNull(16) ?: "--"
        }

        // Optional UI endpoints must not cancel a valid modem/AT-command connection.
        val signal = runCatching { JSONObject(runSignalJson()) }.getOrNull()
        val lte = signal?.optJSONObject("lte")
        val clients = runCatching {
            JSONObject(runClients()).optString("clients", "")
                .replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
        }.getOrDefault("")

        return RouterSnapshot(
            connected = true,
            network = qnwParts.getOrNull(0) ?: "LTE",
            operator = qnwParts.getOrNull(1) ?: "--",
            band = qnwParts.getOrNull(2) ?: "--",
            earfcn = qnwParts.getOrNull(3) ?: channelValue,
            cellId = cellIdValue,
            pci = pciOrPsc,
            rssi = if (rssi == "--") "--" else "$rssi dBm",
            rsrp = if (rsrp == "--") "--" else "$rsrp dBm",
            rsrq = if (rsrq == "--") "--" else "$rsrq dB",
            sinr = if (sinr == "--") "--" else "$sinr dB",
            csq = csq,
            ip = "192.168.0.1",
            uptime = lte?.optString("upTime", "--") ?: "--",
            clients = clients.ifBlank { "--" }
        )
    }

    private fun runSignalJson(): String =
        request("/getsignal.cgi?cur_time=" + System.currentTimeMillis())

    private fun runClients(): String =
        request("/getsignal.cgi?action=getClient&cur_time=" + System.currentTimeMillis())
}
