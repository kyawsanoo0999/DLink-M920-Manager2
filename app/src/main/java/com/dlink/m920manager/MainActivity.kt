
package com.dlink.m920manager

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private val routerUrl = "http://192.168.0.1"

    private val bg = Color.rgb(10, 20, 36)
    private val cardColor = Color.rgb(21, 36, 57)
    private val blue = Color.rgb(35, 119, 220)
    private val green = Color.rgb(35, 190, 120)
    private val white = Color.WHITE
    private val muted = Color.rgb(160, 177, 198)

    private lateinit var root: LinearLayout
    private lateinit var bandChecks: MutableMap<Int, CheckBox>

    private fun dp(v: Int): Int =
        (v * resources.displayMetrics.density).toInt()

    private fun background(color: Int, radius: Int = 14): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
        }
    }

    private fun text(
        value: String,
        size: Float = 14f,
        color: Int = white,
        bold: Boolean = false
    ): TextView {
        return TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
        }
    }

    private fun card(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(15))
            background = this@MainActivity.background(cardColor)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(14)
            }
        }
    }

    private fun addLine(
        parent: LinearLayout,
        label: String,
        value: String
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(7), 0, dp(7))
        }

        val left = text(label, 13f, muted)
        val right = text(value, 13f, white, true)

        row.addView(left, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(right)

        parent.addView(row)
    }

    private fun heading(value: String): TextView {
        return text(value, 17f, white, true).apply {
            setPadding(0, 0, 0, dp(12))
        }
    }

    private fun makeButton(
        label: String,
        action: () -> Unit
    ): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { action() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showDashboard()
    }

    private fun showDashboard() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(bg)
            isFillViewport = true
        }

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(20))
            setBackgroundColor(bg)
        }

        scroll.addView(root)

        // HEADER
        root.addView(text("D-LINK", 13f, blue, true))
        root.addView(
            text("M920 Manager", 26f, white, true).apply {
                setPadding(0, dp(3), 0, dp(4))
            }
        )
        root.addView(text("Router Control Dashboard", 13f, muted))

        addSpace(18)

        // CONNECTION STATUS
        val statusCard = card()
        statusCard.addView(heading("Connection Status"))

        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val statusDot = text("●", 22f, green, true)
        statusRow.addView(statusDot)
        statusRow.addView(
            text("  Router status not checked", 15f, white, true)
        )
        statusCard.addView(statusRow)
        statusCard.addView(
            text(
                "Connect to your DWR-M920 router to check its status.",
                12f,
                muted
            ).apply {
                setPadding(0, dp(9), 0, 0)
            }
        )

        root.addView(statusCard)

        // NETWORK INFORMATION
        val networkCard = card()
        networkCard.addView(heading("Network Information"))

        addLine(networkCard, "Router Model", "D-Link DWR-M920")
        addLine(networkCard, "Connection Type", "Not detected")
        addLine(networkCard, "Network Operator", "Not detected")
        addLine(networkCard, "IP Address", "Not detected")
        addLine(networkCard, "LTE Band", "Not detected")
        addLine(networkCard, "Frequency / EARFCN", "Not detected")

        root.addView(networkCard)

        // SIGNAL INFORMATION
        val signalCard = card()
        signalCard.addView(heading("Signal Information"))

        addLine(signalCard, "Signal Strength", "Not available")
        addLine(signalCard, "RSSI", "-- dBm")
        addLine(signalCard, "RSRP", "-- dBm")
        addLine(signalCard, "RSRQ", "-- dB")
        addLine(signalCard, "SINR", "-- dB")
        addLine(signalCard, "RF-Margin", "-- dB")
        addLine(signalCard, "Tx Power", "-- dBm")

        signalCard.addView(
            text(
                "Signal readings will appear after router API integration.",
                11f,
                muted
            ).apply {
                setPadding(0, dp(10), 0, 0)
            }
        )

        root.addView(signalCard)

        // DATA SPEED
        val speedCard = card()
        speedCard.addView(heading("Network Speed"))

        addLine(speedCard, "Download", "-- Mbps")
        addLine(speedCard, "Upload", "-- Mbps")
        addLine(speedCard, "MCS", "--")

        root.addView(speedCard)

        // BAND LOCK
        val bandCard = card()
        bandCard.addView(heading("LTE Band Selection"))

        bandCard.addView(
            text(
                "Select the LTE bands supported by your router.",
                12f,
                muted
            )
        )

        val autoCheck = CheckBox(this).apply {
            text = "Auto Band"
            setTextColor(white)
            isChecked = true
        }

        bandCard.addView(autoCheck)

        bandChecks = mutableMapOf()

        val bands = listOf(1, 3, 5, 7, 8, 20, 28, 38, 40)

        for (band in bands) {
            val check = CheckBox(this).apply {
                text = "LTE Band $band  (B$band)"
                setTextColor(white)
                isChecked = false
                isEnabled = false
            }

            bandChecks[band] = check
            bandCard.addView(check)

            check.setOnCheckedChangeListener { _, checked ->
                if (checked) autoCheck.isChecked = false
            }
        }

        autoCheck.setOnCheckedChangeListener { _, checked ->
            if (checked) {
                bandChecks.values.forEach {
                    it.isChecked = false
                }
            }
        }

        val applyButton = makeButton("Apply Band Selection") {
            Toast.makeText(
                this,
                "Band Lock API has not been verified. No router setting was changed.",
                Toast.LENGTH_LONG
            ).show()
        }

        bandCard.addView(applyButton)

        val resetButton = makeButton("Reset to Auto") {
            autoCheck.isChecked = true
            Toast.makeText(
                this,
                "Selection reset locally. Router setting was not changed.",
                Toast.LENGTH_LONG
            ).show()
        }

        bandCard.addView(resetButton)

        bandCard.addView(
            text(
                "Band Lock is not active yet. Router firmware/API verification is required before applying changes.",
                11f,
                muted
            ).apply {
                setPadding(0, dp(8), 0, 0)
            }
        )

        root.addView(bandCard)

        // ROUTER SETTINGS
        val settingsCard = card()
        settingsCard.addView(heading("Router Settings"))

        settingsCard.addView(
            makeButton("Open Router Admin Page") {
                openRouter()
            }
        )

        settingsCard.addView(
            makeButton("Refresh Dashboard") {
                showDashboard()
                Toast.makeText(
                    this,
                    "Dashboard refreshed",
                    Toast.LENGTH_SHORT
                ).show()
            }
        )

        root.addView(settingsCard)

        root.addView(
            text(
                "D-Link M920 Manager  •  Version 1.0",
                11f,
                muted
            ).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, dp(12))
            }
        )

        setContentView(scroll)
    }

    private fun addSpace(height: Int) {
        root.addView(
            View(this),
            LinearLayout.LayoutParams(1, dp(height))
        )
    }

    private fun openRouter() {
        val web = WebView(this)

        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.webViewClient = WebViewClient()

        setContentView(web)
        web.loadUrl(routerUrl)
    }

    @Deprecated("Deprecated in Android")
    override fun onBackPressed() {
        showDashboard()
    }
}
