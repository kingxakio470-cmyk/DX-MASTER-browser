package com.dxmaster.browser

import android.view.View
import android.webkit.WebView
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.webkit.ProfileStore
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

/** একটি Instagram প্যানেল (ID 1 / ID 2) — নিজস্ব প্রোফাইল ও সেশন। */
class PanelController(
    private val activity: MainActivity,
    val root: View,
    private val title: String,
    private val profile: String,
    private val homeUrl: String,
    ext: ExtensionManager
) {
    val web: WebView = root.findViewById(R.id.web)
    private val progress: ProgressBar = root.findViewById(R.id.progress)
    private val btnDesktop: TextView = root.findViewById(R.id.btnDesktop)
    private var desktop = false

    init {
        WebSetup.configure(web, profile)
        WebSetup.setupDownloads(web, profile)
        web.webViewClient = DxWebViewClient(ext)
        web.webChromeClient = DxChromeClient(activity, { p ->
            progress.progress = p
            progress.visibility = if (p in 1..99) View.VISIBLE else View.GONE
        }, activity::openFileChooser)

        val titleView: TextView = root.findViewById(R.id.title)
        titleView.text = "$title ▾"
        titleView.setOnClickListener { showMenu(titleView) }
        root.findViewById<View>(R.id.btnReload).setOnClickListener { web.reload() }
        btnDesktop.setOnClickListener { toggleDesktop() }
        root.findViewById<View>(R.id.btnExpand).setOnClickListener { activity.expandPanel(this) }
        root.findViewById<View>(R.id.btnClose).setOnClickListener { activity.closePanel(this) }

        web.loadUrl(homeUrl)
    }

    private fun showMenu(anchor: View) {
        PopupMenu(activity, anchor).apply {
            menu.add(0, 1, 0, "Instagram Home")
            menu.add(0, 2, 1, "Messages (Direct)")
            menu.add(0, 3, 2, "Clear $title data (logout)")
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> web.loadUrl("https://www.instagram.com/")
                    2 -> web.loadUrl("https://www.instagram.com/direct/inbox/")
                    3 -> clearData()
                }
                true
            }
            show()
        }
    }

    fun toggleDesktop() {
        desktop = !desktop
        btnDesktop.alpha = if (desktop) 1f else 0.5f
        WebSetup.setDesktop(web, desktop)
    }

    fun reload() = web.reload()

    fun clearData() {
        if (!WebSetup.profilesSupported()) {
            Toast.makeText(activity, "WebView আপডেট করুন (Profile সাপোর্ট নেই)", Toast.LENGTH_LONG).show()
            return
        }
        val p = ProfileStore.getInstance().getOrCreateProfile(profile)
        p.cookieManager.removeAllCookies(null)
        p.webStorage.deleteAllData()
        web.clearCache(true)
        web.loadUrl(homeUrl)
        Toast.makeText(activity, "$title cleared", Toast.LENGTH_SHORT).show()
    }

    fun setDark(on: Boolean) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(web.settings, on)
        }
    }
}
