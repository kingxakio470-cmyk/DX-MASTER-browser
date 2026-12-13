package com.dxmaster.browser

import android.content.Context
import android.net.Uri
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

data class ExtInfo(val id: String, val name: String, val version: String, val enabled: Boolean)

/**
 * ZIP থেকে extension ইনস্টল করে এবং manifest.json-এর content_scripts (JS/CSS)
 * মিলে যাওয়া পেজে ইনজেক্ট করে। (পূর্ণ Chrome extension সাপোর্ট নয়।)
 */
class ExtensionManager(private val ctx: Context) {

    private val prefs = ctx.getSharedPreferences("extensions", Context.MODE_PRIVATE)
    private val root = File(ctx.filesDir, "extensions").also { it.mkdirs() }

    fun list(): List<ExtInfo> =
        (root.listFiles() ?: emptyArray())
            .filter { it.isDirectory && !it.name.startsWith(".") && File(it, "manifest.json").isFile }
            .mapNotNull { dir ->
                runCatching {
                    val m = JSONObject(File(dir, "manifest.json").readText())
                    ExtInfo(dir.name, displayName(m), m.optString("version", "1.0"), prefs.getBoolean("en_${dir.name}", true))
                }.getOrNull()
            }
            .sortedBy { it.name.lowercase() }

    fun setEnabled(id: String, on: Boolean) = prefs.edit().putBoolean("en_$id", on).apply()

    fun remove(id: String) {
        File(root, id).deleteRecursively()
        prefs.edit().remove("en_$id").apply()
    }

    private fun displayName(m: JSONObject): String {
        val n = m.optString("name", "Extension")
        return if (n.startsWith("__MSG_")) "Extension ${m.optString("version", "")}".trim() else n
    }

    fun importZip(uri: Uri): Result<String> = runCatching {
        val tmp = File(root, ".tmp_${System.currentTimeMillis()}").also { it.mkdirs() }
        try {
            ctx.contentResolver.openInputStream(uri)!!.use { ins ->
                ZipInputStream(ins.buffered()).use { zip ->
                    var e = zip.nextEntry
                    while (e != null) {
                        val out = File(tmp, e.name)
                        if (!out.canonicalPath.startsWith(tmp.canonicalPath + File.separator)) {
                            throw SecurityException("Invalid ZIP entry")
                        }
                        if (e.isDirectory) out.mkdirs() else {
                            out.parentFile?.mkdirs()
                            FileOutputStream(out).use { zip.copyTo(it) }
                        }
                        e = zip.nextEntry
                    }
                }
            }
            val manifest = tmp.walkTopDown()
                .filter { it.isFile && it.name == "manifest.json" }
                .minByOrNull { it.path.length }
                ?: throw IllegalStateException("ZIP-এ manifest.json পাওয়া যায়নি")
            val name = displayName(JSONObject(manifest.readText()))
            val id = name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "ext" }
            val target = File(root, id)
            target.deleteRecursively()
            manifest.parentFile!!.copyRecursively(target, true)
            prefs.edit().putBoolean("en_$id", true).apply()
            name
        } finally {
            tmp.deleteRecursively()
        }
    }

    fun inject(web: WebView, url: String) {
        if (!url.startsWith("http")) return
        val js = StringBuilder()
        for (info in list().filter { it.enabled }) {
            val dir = File(root, info.id)
            val m = runCatching { JSONObject(File(dir, "manifest.json").readText()) }.getOrNull() ?: continue
            val cs = m.optJSONArray("content_scripts") ?: continue
            for (i in 0 until cs.length()) {
                val c = cs.getJSONObject(i)
                if (!matchesAny(c.optJSONArray("matches"), url)) continue
                if (matchesAny(c.optJSONArray("exclude_matches"), url)) continue
                c.optJSONArray("css")?.forEachString { f ->
                    readFile(dir, f)?.let {
                        js.append("(function(){var s=document.createElement('style');s.textContent=${JSONObject.quote(it)};(document.head||document.documentElement).appendChild(s);})();\n")
                    }
                }
                c.optJSONArray("js")?.forEachString { f ->
                    readFile(dir, f)?.let {
                        js.append("(function(){try{\n$it\n}catch(e){console.error('[DX ext] '+${JSONObject.quote(info.name)},e);}})();\n")
                    }
                }
            }
        }
        if (js.isNotEmpty()) web.evaluateJavascript(SHIM + js, null)
    }

    private fun readFile(dir: File, rel: String): String? {
        val f = File(dir, rel)
        return if (f.isFile && f.canonicalPath.startsWith(dir.canonicalPath)) f.readText() else null
    }

    private fun JSONArray.forEachString(block: (String) -> Unit) {
        for (i in 0 until length()) block(getString(i))
    }

    private fun matchesAny(arr: JSONArray?, url: String): Boolean {
        if (arr == null) return false
        for (i in 0 until arr.length()) if (matchPattern(arr.getString(i), url)) return true
        return false
    }

    /** Chrome match pattern → Regex */
    private fun matchPattern(pattern: String, url: String): Boolean {
        if (pattern == "<all_urls>") return url.startsWith("http")
        val m = Regex("^(\\*|https?|file)://([^/]*)(/.*)$").matchEntire(pattern) ?: return false
        val (scheme, host, path) = m.destructured
        val schemeRx = if (scheme == "*") "https?" else Regex.escape(scheme)
        val hostRx = when {
            host == "*" -> ".*"
            host.startsWith("*.") -> "(?:.*\\.)?" + Regex.escape(host.substring(2))
            else -> Regex.escape(host)
        }
        val pathRx = path.split("*").joinToString(".*") { Regex.escape(it) }
        return Regex("^$schemeRx://$hostRx$pathRx$").matches(url)
    }

    companion object {
        private const val SHIM =
            "if(!window.chrome||!window.chrome.runtime){window.chrome=window.chrome||{};" +
                "window.chrome.runtime={id:'dx-master',getURL:function(p){return p;},sendMessage:function(){},onMessage:{addListener:function(){}}};" +
                "window.chrome.storage={local:{get:function(k,cb){cb&&cb({});},set:function(o,cb){cb&&cb();}}};}\n"
    }
}
