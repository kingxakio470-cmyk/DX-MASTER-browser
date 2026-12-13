package com.dxmaster.browser

import android.Manifest
import android.app.DownloadManager
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var ext: ExtensionManager
    private val panels = mutableListOf<PanelController>()
    private var expanded: PanelController? = null

    private lateinit var homeContainer: View
    private lateinit var browserContainer: View
    private lateinit var browserWeb: WebView
    private lateinit var browserProgress: ProgressBar
    private lateinit var searchBar: EditText
    private lateinit var btnSpeaker: TextView
    private lateinit var btnCall: TextView
    private lateinit var bDesktop: TextView
    private lateinit var navs: List<TextView>

    private var browserDesktop = false
    private var speakerOn = false
    private var micMuted = false
    private var darkWeb = false
    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    private val audio by lazy { getSystemService(AUDIO_SERVICE) as AudioManager }
    private val prefs by lazy { getSharedPreferences("dx", MODE_PRIVATE) }

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    private val fileLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            filePathCallback?.onReceiveValue(
                WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data)
            )
            filePathCallback = null
        }

    private val zipLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importZip(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        ext = ExtensionManager(this)
        bindViews()
        setupPanels()
        setupBrowser()
        setupButtons()
        askPermissions()
        setupBack()

        if (!WebSetup.profilesSupported()) {
            toast("⚠ Android System WebView আপডেট করুন, নাহলে ID 1 ও ID 2 একই সেশন শেয়ার করবে")
        }
        setNav(navs[0])
    }

    // ---------------------------------------------------------------- setup

    private fun bindViews() {
        homeContainer = findViewById(R.id.homeContainer)
        browserContainer = findViewById(R.id.browserContainer)
        browserWeb = findViewById(R.id.browserWeb)
        browserProgress = findViewById(R.id.browserProgress)
        searchBar = findViewById(R.id.searchBar)
        btnSpeaker = findViewById(R.id.btnSpeaker)
        btnCall = findViewById(R.id.btnCall)
        bDesktop = findViewById(R.id.bDesktop)
        navs = listOf(
            findViewById(R.id.navHome), findViewById(R.id.navBrowser),
            findViewById(R.id.navDownloads), findViewById(R.id.navExt), findViewById(R.id.navMore)
        )
    }

    private fun setupPanels() {
        val row = findViewById<LinearLayout>(R.id.panelsRow)
        listOf(
            Triple("ID 1", "id1", R.drawable.bg_panel_blue),
            Triple("ID 2", "id2", R.drawable.bg_panel_pink)
        ).forEach { (title, profile, bg) ->
            val v = layoutInflater.inflate(R.layout.panel_card, row, false)
            v.setBackgroundResource(bg)
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            lp.setMargins(dp(4), dp(4), dp(4), dp(4))
            row.addView(v, lp)
            panels += PanelController(this, v, title, profile, "https://www.instagram.com/accounts/login/", ext)
        }
    }

    private fun setupBrowser() {
        WebSetup.configure(browserWeb, "browser")
        WebSetup.setupDownloads(browserWeb, "browser")
        browserWeb.webViewClient = DxWebViewClient(ext) { url ->
            if (!searchBar.hasFocus()) searchBar.setText(url)
        }
        browserWeb.webChromeClient = DxChromeClient(this, { p ->
            browserProgress.progress = p
            browserProgress.visibility = if (p in 1..99) View.VISIBLE else View.GONE
        }, ::openFileChooser)

        findViewById<View>(R.id.bBack).setOnClickListener { if (browserWeb.canGoBack()) browserWeb.goBack() }
        findViewById<View>(R.id.bForward).setOnClickListener { if (browserWeb.canGoForward()) browserWeb.goForward() }
        findViewById<View>(R.id.bReload).setOnClickListener { browserWeb.reload() }
        findViewById<View>(R.id.bClose).setOnClickListener { showHome() }
        bDesktop.setOnClickListener {
            browserDesktop = !browserDesktop
            bDesktop.alpha = if (browserDesktop) 1f else 0.5f
            WebSetup.setDesktop(browserWeb, browserDesktop)
            toast(if (browserDesktop) "🖥 Desktop site ON" else "📱 Desktop site OFF")
        }
    }

    private fun setupButtons() {
        searchBar.setOnEditorActionListener { v, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_GO ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                val q = v.text.toString()
                if (q.isNotBlank()) showBrowser(toUrl(q))
                v.clearFocus()
                true
            } else false
        }

        findViewById<View>(R.id.btnSync).setOnClickListener { reloadAll(); toast("🔄 Synced") }
        btnSpeaker.setOnClickListener { toggleSpeaker() }
        btnCall.setOnClickListener { toggleMic() }
        findViewById<View>(R.id.btnSettings).setOnClickListener { openAppSettings() }
        findViewById<View>(R.id.btnThemes).setOnClickListener {
            darkWeb = !darkWeb
            panels.forEach { it.setDark(darkWeb) }
            toast(if (darkWeb) "🌙 Dark web ON" else "☀ Dark web OFF")
        }
        findViewById<View>(R.id.btnAbout).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("DX Master Browser v1.0")
                .setMessage("Dual Instagram (ID 1 / ID 2) • Extension ZIP • Desktop site • Speaker & Mic control")
                .setPositiveButton("OK", null).show()
        }
        findViewById<View>(R.id.btnImport).setOnClickListener { pickZip() }
        findViewById<View>(R.id.btnBookmarks).setOnClickListener { showBookmarks() }
        findViewById<View>(R.id.btnDownloadsTop).setOnClickListener { openDownloads() }
        findViewById<View>(R.id.btnMenu).setOnClickListener { showMoreMenu(it) }

        navs[0].setOnClickListener { showHome() }
        navs[1].setOnClickListener { showBrowser(null) }
        navs[2].setOnClickListener { openDownloads() }
        navs[3].setOnClickListener { showExtensions() }
        navs[4].setOnClickListener { showMoreMenu(it) }
    }

    private fun setupBack() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    browserContainer.visibility == View.VISIBLE ->
                        if (browserWeb.canGoBack()) browserWeb.goBack() else showHome()
                    expanded != null -> restorePanels()
                    else -> {
                        val p = panels.firstOrNull {
                            it.root.visibility == View.VISIBLE && it.web.hasFocus() && it.web.canGoBack()
                        }
                        if (p != null) p.web.goBack() else {
                            isEnabled = false
                            onBackPressedDispatcher.onBackPressed()
                        }
                    }
                }
            }
        })
    }

    // ------------------------------------------------------------ navigation

    private fun showHome() {
        browserContainer.visibility = View.GONE
        homeContainer.visibility = View.VISIBLE
        restorePanels()
        setNav(navs[0])
    }

    private fun showBrowser(url: String?) {
        homeContainer.visibility = View.GONE
        browserContainer.visibility = View.VISIBLE
        setNav(navs[1])
        when {
            url != null -> browserWeb.loadUrl(url)
            browserWeb.url == null -> browserWeb.loadUrl("https://www.google.com")
        }
    }

    private fun setNav(selected: TextView) {
        navs.forEach { it.setTextColor(if (it == selected) 0xFFFF5BE1.toInt() else 0xFFFFFFFF.toInt()) }
    }

    fun expandPanel(p: PanelController) {
        if (expanded == p) { restorePanels(); return }
        expanded = p
        panels.forEach { it.root.visibility = if (it == p) View.VISIBLE else View.GONE }
    }

    fun closePanel(p: PanelController) {
        p.root.visibility = View.GONE
        expanded = null
        if (panels.all { it.root.visibility == View.GONE }) toast("Home ট্যাপ করলে প্যানেল ফিরে আসবে")
    }

    private fun restorePanels() {
        expanded = null
        panels.forEach { it.root.visibility = View.VISIBLE }
    }

    private fun reloadAll() {
        panels.forEach { it.reload() }
    }

    private fun toUrl(q: String): String {
        val t = q.trim()
        return when {
            t.startsWith("http://") || t.startsWith("https://") -> t
            t.contains(" ") || !t.contains(".") -> "https://www.google.com/search?q=" + Uri.encode(t)
            else -> "https://$t"
        }
    }

    // ------------------------------------------------------- audio / calling

    private fun toggleSpeaker() {
        speakerOn = !speakerOn
        audio.mode = if (speakerOn) AudioManager.MODE_IN_COMMUNICATION else AudioManager.MODE_NORMAL
        if (Build.VERSION.SDK_INT >= 31) {
            if (speakerOn) {
                audio.availableCommunicationDevices
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    ?.let { audio.setCommunicationDevice(it) }
            } else audio.clearCommunicationDevice()
        } else {
            @Suppress("DEPRECATION")
            audio.isSpeakerphoneOn = speakerOn
        }
        btnSpeaker.text = if (speakerOn) "🔊 Speaker ON" else "🔈 Speaker"
    }

    private fun toggleMic() {
        micMuted = !micMuted
        audio.isMicrophoneMute = micMuted
        btnCall.text = if (micMuted) "🎙 Mic MUTED" else "📞 Call Control"
        toast(if (micMuted) "Mic muted" else "Mic on")
    }

    // ------------------------------------------------------------ extensions

    private fun pickZip() =
        zipLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))

    private fun importZip(uri: Uri) {
        toast("Importing…")
        Thread {
            val r = ext.importZip(uri)
            runOnUiThread {
                r.onSuccess { toast("✅ Installed: $it"); reloadAll() }
                    .onFailure { toast("❌ ${it.message}") }
            }
        }.start()
    }

    private fun showExtensions() {
        val items = ext.list()
        val b = AlertDialog.Builder(this).setTitle("🧩 Extension Manager")
        if (items.isEmpty()) {
            b.setMessage("কোনো extension নেই। Import ZIP চাপুন।")
        } else {
            b.setMultiChoiceItems(
                items.map { "${it.name}  v${it.version}" }.toTypedArray(),
                items.map { it.enabled }.toBooleanArray()
            ) { _, i, on -> ext.setEnabled(items[i].id, on) }
            b.setNeutralButton("Remove…") { _, _ -> showRemove(items) }
        }
        b.setPositiveButton("Import ZIP") { _, _ -> pickZip() }
        b.setNegativeButton("Done") { _, _ -> reloadAll() }
        b.show()
    }

    private fun showRemove(items: List<ExtInfo>) {
        AlertDialog.Builder(this).setTitle("Remove extension")
            .setItems(items.map { it.name }.toTypedArray()) { _, i ->
                ext.remove(items[i].id); toast("Removed ${items[i].name}"); reloadAll()
            }
            .setNegativeButton("Cancel", null).show()
    }

    // ------------------------------------------------------------- misc UI

    private fun showBookmarks() {
        val list = (prefs.getStringSet("bm", emptySet()) ?: emptySet()).toList().sorted()
        AlertDialog.Builder(this).setTitle("★ Bookmarks")
            .setItems(list.toTypedArray()) { _, i -> showBrowser(list[i]) }
            .setPositiveButton("Add current page") { _, _ ->
                val u = if (browserContainer.visibility == View.VISIBLE) browserWeb.url else null
                if (u == null) toast("Browser-এ একটি পেজ খুলুন") else {
                    prefs.edit().putStringSet("bm", (prefs.getStringSet("bm", emptySet()) ?: emptySet()) + u).apply()
                    toast("★ Saved")
                }
            }
            .setNegativeButton("Close", null).show()
    }

    private fun showMoreMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, if (browserDesktop) "Desktop site: ON (browser)" else "Desktop site: OFF (browser)")
            menu.add(0, 2, 1, "Reload all")
            menu.add(0, 3, 2, "Clear browser data")
            menu.add(0, 4, 3, "App permissions")
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> { showBrowser(null); bDesktop.performClick() }
                    2 -> { reloadAll(); browserWeb.reload() }
                    3 -> {
                        WebSetup.cookieManagerFor("browser").removeAllCookies(null)
                        browserWeb.clearCache(true); browserWeb.clearHistory(); toast("Browser data cleared")
                    }
                    4 -> openAppSettings()
                }
                true
            }
            show()
        }
    }

    private fun openDownloads() {
        try { startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)) } catch (_: Exception) { toast("Downloads app পাওয়া যায়নি") }
    }

    private fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    // ------------------------------------------------------------ permissions

    private fun askPermissions() {
        val need = mutableListOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) need += Manifest.permission.POST_NOTIFICATIONS
        val missing = need.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) permLauncher.launch(missing.toTypedArray())
    }

    fun openFileChooser(cb: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
        filePathCallback?.onReceiveValue(null)
        filePathCallback = cb
        return try {
            fileLauncher.launch(params.createIntent()); true
        } catch (e: Exception) {
            filePathCallback = null; false
        }
    }

    // ----------------------------------------------------------------- utils

    fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        audio.mode = AudioManager.MODE_NORMAL
        audio.isMicrophoneMute = false
        panels.forEach { it.web.destroy() }
        browserWeb.destroy()
        super.onDestroy()
    }
}
