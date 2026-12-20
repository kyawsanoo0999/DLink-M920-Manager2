package com.dlink.m920manager

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val bg = Color.rgb(10, 20, 36)
    private val cardColor = Color.rgb(21, 36, 57)
    private val blue = Color.rgb(35, 119, 220)
    private val green = Color.rgb(35, 190, 120)
    private val white = Color.WHITE
    private val muted = Color.rgb(160, 177, 198)
    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var api: M920Api? = null
    private val credentialStore by lazy { CredentialStore(this) }
    private var lastUsername = ""
    private var connected = false
    @Volatile private var connecting = false
    private lateinit var root: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var detailText: TextView
    private lateinit var refreshButton: Button
    private val values = linkedMapOf<String, TextView>()

    private val autoRefresh = object : Runnable {
        override fun run() {
            if (connected) refreshData() else {
                val saved = credentialStore.load()
                if (saved != null && !connecting) connectRouter(saved.first, saved.second)
            }
            handler.postDelayed(this, 15000)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(value: String, size: Float = 14f, color: Int = white, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
        }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        setBackgroundColor(cardColor)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
    }

    private fun addMetric(parent: LinearLayout, name: String, key: String) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(7), 0, dp(7))
        }
        row.addView(label(name, 13f, muted), LinearLayout.LayoutParams(0, -2, 1f))
        val value = label("--", 14f, white, true)
        values[key] = value
        row.addView(value)
        parent.addView(row)
    }

    private fun button(caption: String, action: () -> Unit) = Button(this).apply {
        text = caption
        isAllCaps = false
        setOnClickListener { action() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildDashboard()
        val saved = credentialStore.load()
        if (saved != null) {
            lastUsername = saved.first
            connectRouter(saved.first, saved.second)
        } else {
            showLoginDialog()
        }
        handler.postDelayed(autoRefresh, 15000)
    }

    private fun buildDashboard() {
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
        root.addView(label("D-LINK", 13f, blue, true))
        root.addView(label("M920 Manager", 26f, white, true))
        root.addView(label("Live Router & LTE Signal Monitor", 13f, muted))
        root.addView(View(this), LinearLayout.LayoutParams(1, dp(18)))

        val status = card()
        status.addView(label("Router Connection", 17f, white, true))
        statusText = label("●  Not connected", 15f, muted, true)
        statusText.setPadding(0, dp(10), 0, dp(5))
        status.addView(statusText)
        detailText = label("Connect to Wi-Fi of DWR-M920, then sign in.", 12f, muted)
        status.addView(detailText)
        root.addView(status)

        val network = card()
        network.addView(label("Network Information", 17f, white, true))
        addMetric(network, "Network / RAT", "network")
        addMetric(network, "Operator Code", "operator")
        addMetric(network, "Band / Radio", "band")
        addMetric(network, "EARFCN / UARFCN", "earfcn")
        addMetric(network, "Cell ID", "cell")
        addMetric(network, "PCI / PSC", "pci")
        addMetric(network, "Router IP", "ip")
        addMetric(network, "Connected Wi-Fi Clients", "clients")
        root.addView(network)

        val signal = card()
        signal.addView(label("Live Modem Signal", 17f, white, true))
        addMetric(signal, "RSRP / RSCP", "rsrp")
        addMetric(signal, "RSRQ / Ec/Io", "rsrq")
        addMetric(signal, "RSSI (LTE)", "rssi")
        addMetric(signal, "SINR (LTE)", "sinr")
        addMetric(signal, "Modem CSQ", "csq")
        addMetric(signal, "Connection Uptime", "uptime")
        signal.addView(label("LTE reports RSRP/RSRQ/RSSI/SINR; WCDMA reports RSCP and Ec/Io. RF-Margin is not exposed by the verified commands.", 11f, muted))
        root.addView(signal)

        refreshButton = button("Refresh Now") { refreshData() }
        root.addView(refreshButton)
        root.addView(button("Router Admin Page") { openAdminPage() })
        root.addView(button("Open Wi-Fi Settings") { startActivity(android.content.Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)) })
        root.addView(button("Change Router Login") { showLoginDialog() })
        root.addView(button("Forget Saved Login") {
            credentialStore.clear()
            Toast.makeText(this, "သိမ်းထားသော Login အချက်အလက် ဖျက်ပြီးပါပြီ", Toast.LENGTH_SHORT).show()
            showLoginDialog()
        })
        root.addView(label("Auto refresh: every 15 seconds • Read-only monitoring", 11f, muted).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(8))
        })
        setContentView(scroll)
    }

    private fun showLoginDialog() {
        val username = EditText(this).apply {
            hint = "Router username"
            setSingleLine(true)
            setText(if (lastUsername.isBlank()) "admin" else lastUsername)
        }
        val password = EditText(this).apply {
            hint = "Router password"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(username)
            addView(password)
        }
        AlertDialog.Builder(this)
            .setTitle("Connect to DWR-M920")
            .setMessage("ဖုန်းကို DWR-M920 Wi-Fi ချိတ်ထားပြီး Router အကောင့်ဖြင့် Login ဝင်ပါ။ Login အောင်မြင်ပါက Password ကို စာဝှက်သိမ်းထားပြီး Forget Saved Login နှိပ်မှသာ ဖျက်ပါမည်။")
            .setView(box)
            .setCancelable(false)
            .setPositiveButton("Connect") { _, _ ->
                val u = username.text.toString().trim()
                val p = password.text.toString()
                if (u.isBlank() || p.isBlank()) {
                    Toast.makeText(this, "Username/Password ဖြည့်ပါ", Toast.LENGTH_LONG).show()
                    showLoginDialog()
                } else {
                    lastUsername = u
                    connectRouter(u, p)
                }
            }
            .setNegativeButton("Cancel") { _, _ ->
                statusText.text = "●  Not connected"
            }
            .show()
    }

    private fun findRouterWifiNetwork(): Network {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val candidates = cm.allNetworks.filter { n ->
            cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
        for (n in candidates) {
            try {
                val conn = n.openConnection(java.net.URL("http://192.168.0.1/")) as java.net.HttpURLConnection
                conn.connectTimeout = 2500
                conn.readTimeout = 2500
                val code = conn.responseCode
                val body = (if (code >= 400) conn.errorStream else conn.inputStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                conn.disconnect()
                if (code in 200..399 && body.length > 80) return n
            } catch (_: Exception) { }
        }
        throw IllegalStateException("192.168.0.1 ကို မရောက်နိုင်ပါ။ ဖုန်းကို DWR-M920 Wi-Fi ချိတ်ပြီး ပြန်စမ်းပါ။")
    }

    private fun connectRouter(username: String, password: String) {
        if (connecting) return
        connecting = true
        runOnUiThread { setBusy(true, "DWR-M920 Wi-Fi ကိုရှာပြီး ချိတ်ဆက်နေပါသည်…") }
        executor.execute {
            try {
                val client = M920Api(findRouterWifiNetwork())
                client.login(username, password)
                credentialStore.save(username, password)
                api = client
                connected = true
                val snapshotResult = runCatching { client.readSnapshot() }
                val snapshot = snapshotResult.getOrNull()
                runOnUiThread {
                    setBusy(false, if (snapshot != null) "Connected • DWR-M920" else "Login OK • Data read failed")
                    if (snapshot != null) {
                        applySnapshot(snapshot)
                    } else {
                        detailText.text = "Data read error: " + (snapshotResult.exceptionOrNull()?.message ?: "Unknown error")
                    }
                    Toast.makeText(this, if (snapshot != null) "DWR-M920 Login အောင်မြင်ပါပြီ" else "Data ဖတ်မရပါ။ အောက်က Error ကို Screenshot ပို့ပါ။", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                connected = false
                api = null
                runOnUiThread {
                    setBusy(false, "Connection failed")
                    detailText.text = e.message ?: "Router ဆက်သွယ်မှု မအောင်မြင်ပါ"
                    Toast.makeText(this, "DWR-M920 Wi-Fi ချိတ်ထားမှုနှင့် Router Login ကို စစ်ပါ။", Toast.LENGTH_LONG).show()
                    if (credentialStore.load() == null) showLoginDialog()
                }
            } finally { connecting = false }
        }
    }

    private fun refreshData() {
        val client = api ?: run {
            val saved = credentialStore.load()
            if (saved != null) connectRouter(saved.first, saved.second) else showLoginDialog()
            return
        }
        setBusy(true, "Reading live router data…")
        executor.execute {
            try {
                val snapshot = client.readSnapshot()
                runOnUiThread {
                    setBusy(false, "Connected • Updated just now")
                    applySnapshot(snapshot)
                }
            } catch (e: Exception) {
                connected = false
                runOnUiThread {
                    setBusy(false, "Session expired / router unavailable")
                    detailText.text = e.message ?: "Refresh failed"
                    Toast.makeText(this, "Router ပြတ်တောက်နေပါသည်။ ပြန်ချိတ်ဆက်နေပါသည်။", Toast.LENGTH_LONG).show()
                    val saved = credentialStore.load()
                    if (saved != null) connectRouter(saved.first, saved.second) else showLoginDialog()
                }
            }
        }
    }

    private fun setBusy(busy: Boolean, message: String) {
        statusText.text = if (busy) "●  Connecting…" else if (connected) "●  Connected" else "●  Not connected"
        statusText.setTextColor(if (connected && !busy) green else muted)
        detailText.text = message
        refreshButton.isEnabled = !busy
    }

    private fun applySnapshot(s: RouterSnapshot) {
        fun put(key: String, value: String) { values[key]?.text = value }
        put("network", s.network)
        put("operator", s.operator)
        put("band", s.band)
        put("earfcn", s.earfcn)
        put("cell", s.cellId)
        put("pci", s.pci)
        put("rsrp", s.rsrp)
        put("rsrq", s.rsrq)
        put("rssi", s.rssi)
        put("sinr", s.sinr)
        put("csq", s.csq)
        put("ip", s.ip)
        put("uptime", s.uptime)
        put("clients", s.clients)
    }

    private fun openAdminPage() {
        try {
            startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("http://192.168.0.1")))
        } catch (_: Exception) {
            Toast.makeText(this, "Browser ဖွင့်မရပါ", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(autoRefresh)
        executor.shutdownNow()
        super.onDestroy()
    }
}
