
package com.dlink.m920manager

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.webkit.WebView
import android.webkit.WebViewClient

class MainActivity : Activity() {

    private val routerUrl = "http://192.168.0.1"

    private lateinit var root: LinearLayout

    private fun text(
        value: String,
        size: Float = 16f
    ): TextView {
        return TextView(this).apply {
            text = value
            textSize = size
            setTextColor(Color.WHITE)
            setPadding(16, 12, 16, 12)
        }
    }

    private fun button(
        value: String,
        action: () -> Unit
    ): Button {
        return Button(this).apply {
            text = value
            setOnClickListener { action() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(12, 22, 39))
            setPadding(16, 20, 16, 16)
        }

        root.addView(text("D-Link M920 Manager", 24f))
        root.addView(text("Router Management", 15f))

        root.addView(text("Router Address: 192.168.0.1"))

        root.addView(
            button("OPEN ROUTER ADMIN") {
                openRouter()
            }
        )

        root.addView(text("Connection Information", 20f))
        root.addView(text("Router: D-Link DWR-M920"))
        root.addView(text("Firmware: Read from router admin page"))
        root.addView(text("Signal: Not available yet"))
        root.addView(text("LTE Band: Not available yet"))

        root.addView(text("LTE Band Lock", 20f))
        root.addView(text(
            "Band locking will be enabled after the router API is verified."
        ))

        root.addView(
            button("Refresh Router Page") {
                openRouter()
            }
        )

        setContentView(root)
    }

    private fun openRouter() {
        val webView = WebView(this)

        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.webViewClient = WebViewClient()

        setContentView(webView)
        webView.loadUrl(routerUrl)
    }
}
