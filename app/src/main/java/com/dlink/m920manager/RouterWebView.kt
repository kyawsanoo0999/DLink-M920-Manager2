package com.dlink.m920manager

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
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
                }
            }
        }
        loadUrl("http://192.168.0.1/")
    }
    private var initialPageLoaded = false

    fun view(): WebView = web

    fun login(username: String, password: String, callback: (Result<Unit>) -> Unit) {
        val u = JSONObject.quote(username)
        val p = JSONObject.quote(password)
        val js = """
            (async function() {
              try {
                const body = new URLSearchParams({username:$u,password:$p});
                const r = await fetch('/boafrm/formLoginSetup', {
                  method:'POST', credentials:'include',
                  headers:{'Content-Type':'application/x-www-form-urlencoded'},
                  body:body.toString()
                });
                const t = await (await fetch('/main.html', {credentials:'include'})).text();
                const ok = !t.includes("parent.location='/login.htm'") && t.length > 300;
                return JSON.stringify({ok:ok, status:r.status, length:t.length});
              } catch(e) { return JSON.stringify({error:String(e)}); }
            })();
        """.trimIndent()
        evaluate(js) { raw ->
            val obj = parse(raw)
            if (obj.optBoolean("ok")) callback(Result.success(Unit))
            else callback(Result.failure(IllegalStateException(obj.optString("error", "Router WebView Login မအောင်မြင်ပါ"))))
        }
    }

    fun readSnapshot(callback: (Result<RouterSnapshot>) -> Unit) {
        val js = """
          (async function() {
            async function at(command) {
              const body = new URLSearchParams({
                atcommand:command, textarea:'', save:'RUN', 'submit-url':'/at_command.htm'
              });
              const post = await fetch('/boafrm/formAtCommandRun', {
                method:'POST', credentials:'include',
                headers:{'Content-Type':'application/x-www-form-urlencoded'},
                body:body.toString()
              });
              const postHtml = await post.text();
              const get = await fetch('/at_command.htm', {credentials:'include'});
              const html = await get.text();
              const doc = new DOMParser().parseFromString(html, 'text/html');
              const result = doc.querySelector('textarea')?.value || doc.querySelector('textarea')?.textContent || '';
              if (!result.trim()) {
                const postDoc = new DOMParser().parseFromString(postHtml, 'text/html');
                const postResult = postDoc.querySelector('textarea')?.value || postDoc.querySelector('textarea')?.textContent || '';
                if (postResult.trim()) return postResult;
                throw new Error('AT result မတွေ့ပါ: '+command+'; POST='+post.status+'/'+postHtml.length+' GET='+get.status+'/'+html.length+' URL='+get.url+' TITLE='+doc.title);
              }
              return result;
            }
            try {
              const qnw = await at('AT+QNWINFO');
              const qeng = await at('AT+QENG=servingcell');
              const csqText = await at('AT+CSQ');
              return JSON.stringify({qnw:qnw,qeng:qeng,csq:csqText,debug:'AT commands returned; lengths='+qnw.length+'/'+qeng.length+'/'+csqText.length});
            } catch(e) { return JSON.stringify({error:String(e)}); }
          })();
        """.trimIndent()
        evaluate(js) { raw ->
            val obj = parse(raw)
            if (obj.has("error")) {
                callback(Result.failure(IllegalStateException(obj.optString("error"))))
            } else {
                callback(runCatching { parseSnapshot(obj) })
            }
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
