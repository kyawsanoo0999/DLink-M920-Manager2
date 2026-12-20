package com.dlink.m920manager

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import org.json.JSONArray
import org.json.JSONObject

/**
 * Uses the router's own WebView cookie store and same-origin fetch requests.
 * The router firmware remains untouched; only read-only AT commands are sent.
 */
class RouterWebView(context: Context, private val onReady: (Result<Unit>) -> Unit) {
    private val web = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.loadsImagesAutomatically = false
        CookieManager.getInstance().setAcceptCookie(true)
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                if (!initialPageLoaded) {
                    initialPageLoaded = true
                    onReady(Result.success(Unit))
                    return
                }
                val loginPending = pendingLoginCallback
                if (loginPending != null) {
                    view.evaluateJavascript(
                        "(function(){return JSON.stringify({url:location.href,title:document.title,body:(document.body?document.body.innerText:'').slice(0,500)})})()"
                    ) { value ->
                        pendingLoginCallback = null
                        val decoded = runCatching { JSONArray("[$value]").getString(0) }.getOrDefault(value.orEmpty())
                        loginPending(decoded)
                    }
                    return
                }
                val pending = pendingAtCallback ?: return
                view.evaluateJavascript(
                    "(function(){var e=document.querySelector('textarea');return e?(e.value||e.textContent||''):('NO_TEXTAREA title='+document.title+' url='+location.href)})()"
                ) { value ->
                    val decoded = runCatching { JSONArray("[$value]").getString(0) }.getOrDefault(value.orEmpty())
                    pendingAtCallback = null
                    pending(decoded)
                }
            }
        }
        loadUrl("http://192.168.0.1/")
    }
    private var initialPageLoaded = false
    private var pendingAtCallback: ((String) -> Unit)? = null
    private var pendingLoginCallback: ((String) -> Unit)? = null

    fun view(): WebView = web

    fun login(username: String, password: String, callback: (Result<Unit>) -> Unit) {
        val enc: (String) -> String = { value -> URLEncoder.encode(value, StandardCharsets.UTF_8.name()) }
        val body = "username=${enc(username)}&password=${enc(password)}"
        web.post {
            pendingLoginCallback = { raw ->
                val obj = runCatching { JSONObject(raw) }.getOrNull()
                val url = obj?.optString("url").orEmpty()
                val title = obj?.optString("title").orEmpty()
                val text = obj?.optString("body").orEmpty()
                val ok = !url.endsWith("/login.htm") && !text.contains("login", true) && text.isNotBlank()
                if (ok) callback(Result.success(Unit))
                else callback(Result.failure(IllegalStateException("Router Login မအောင်မြင်ပါ။ URL=$url Title=$title Body=${text.take(180)}")))
            }
            web.postUrl("http://192.168.0.1/boafrm/formLoginSetup", body.toByteArray(StandardCharsets.UTF_8))
        }
    }

    fun readSnapshot(callback: (Result<RouterSnapshot>) -> Unit) {
        runAt("AT+QNWINFO") { qnwResult ->
            if (qnwResult.isFailure) { callback(Result.failure(qnwResult.exceptionOrNull()!!)); return@runAt }
            runAt("AT+QENG=servingcell") { qengResult ->
                if (qengResult.isFailure) { callback(Result.failure(qengResult.exceptionOrNull()!!)); return@runAt }
                runAt("AT+CSQ") { csqResult ->
                    if (csqResult.isFailure) { callback(Result.failure(csqResult.exceptionOrNull()!!)); return@runAt }
                    callback(runCatching {
                        parseSnapshot(JSONObject().put("qnw", qnwResult.getOrThrow()).put("qeng", qengResult.getOrThrow()).put("csq", csqResult.getOrThrow()))
                    })
                }
            }
        }
    }

    // Submit the router form using native WebView navigation and its cookie store.
    private fun runAt(command: String, callback: (Result<String>) -> Unit) {
        val enc: (String) -> String = { value -> URLEncoder.encode(value, StandardCharsets.UTF_8.name()) }
        val body = "atcommand=${enc(command)}&textarea=&save=RUN&submit-url=${enc("/at_command.htm")}"
        web.post {
            if (pendingAtCallback != null) { callback(Result.failure(IllegalStateException("AT command တစ်ခု လုပ်ဆောင်နေဆဲပါ"))); return@post }
            pendingAtCallback = { output ->
                if (output.startsWith("NO_TEXTAREA")) callback(Result.failure(IllegalStateException(output)))
                else if (output.isBlank()) callback(Result.failure(IllegalStateException("AT command ရလဒ် အလွတ်ပြန်လာသည်")))
                else callback(Result.success(output))
            }
            web.postUrl("http://192.168.0.1/boafrm/formAtCommandRun", body.toByteArray(StandardCharsets.UTF_8))
        }
    }
    private fun parseSnapshot(o: JSONObject): RouterSnapshot {
        val qnw = o.optString("qnw")
        val qeng = o.optString("qeng")
        val csqText = o.optString("csq")
        val qnwLine = qnw.lineSequence().firstOrNull { it.contains("+QNWINFO:") }.orEmpty()
        val qnwParts = qnwLine.substringAfter("+QNWINFO:", "").split(",").map { it.trim().trim('"') }
        val qengLine = qeng.lineSequence().firstOrNull { it.contains("+QENG:") }.orEmpty()
        val parts = qengLine.substringAfter("+QENG:", "").split(",").map { it.trim().trim('"') }
        val rat = qnwParts.getOrNull(0).orEmpty().ifBlank { qeng.substringAfter("\\\"WCDMA\\\",", "").substringBefore(",") }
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
            connected=true,
            network=qnwParts.getOrNull(0)?.ifBlank { "--" } ?: "--",
            operator=qnwParts.getOrNull(1)?.ifBlank { "--" } ?: "--",
            band=qnwParts.getOrNull(2)?.ifBlank { "--" } ?: "--",
            earfcn=qnwParts.getOrNull(3)?.ifBlank { channel } ?: channel,
            cellId=cell, pci=psc,
            rsrp=if (power=="--") "--" else "$power dBm",
            rsrq=if (quality=="--") "--" else "$quality dB",
            rssi=if (rssi=="--") "--" else "$rssi dBm",
            sinr=if (sinr=="--") "--" else "$sinr dB",
            csq=csq, ip="192.168.0.1",
            diagnostic="QNW=[${qnw.take(180)}] QENG=[${qeng.take(240)}] CSQ=[${csqText.take(100)}]"
        )
    }

    private fun evaluate(script: String, callback: (String) -> Unit) {
        web.post {
            web.evaluateJavascript(script) { value -> callback(value ?: "null") }
        }
    }

    private fun parse(raw: String): JSONObject = runCatching {
        val decoded = if (raw.startsWith("\"") && raw.endsWith("\"")) {
            JSONArray("[$raw]").getString(0)
        } else raw
        JSONObject(decoded)
    }.getOrElse { JSONObject().put("error", "WebView response parse error: $raw") }

    fun destroy() { web.destroy() }
}
