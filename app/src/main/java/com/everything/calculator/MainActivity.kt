package com.everything.calculator

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : ComponentActivity() {

    private lateinit var web: WebView
    private var photoUri: Uri? = null

    private val takePhoto = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = photoUri
        if (ok && uri != null) recognize(uri) else js("window.onScan&&window.onScan('')")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val loader = assetLoader(this)
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                    loader.shouldInterceptRequest(request.url)

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (request.url.host == HOST) return false
                    startActivity(Intent(Intent.ACTION_VIEW, request.url))
                    return true
                }
            }
            addJavascriptInterface(Bridge(), "Android")
        }
        ViewCompat.setOnApplyWindowInsetsListener(web) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(web)

        val tab = intent?.getStringExtra(EXTRA_TAB)
        if (savedInstanceState == null) web.loadUrl(BASE + (if (tab != null) "#$tab" else "")) else web.restoreState(savedInstanceState)
        if (intent?.getBooleanExtra(EXTRA_BUBBLE, false) == true) startBubble()

        onBackPressedDispatcher.addCallback(this) {
            if (web.canGoBack()) web.goBack() else finish()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_TAB)?.let { tab ->
            if (tab.matches(Regex("[a-z-]+"))) web.evaluateJavascript("location.hash='$tab'", null)
        }
        if (intent.getBooleanExtra(EXTRA_BUBBLE, false)) startBubble()
    }

    private fun startBubble() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Allow \u201cDisplay over other apps\u201d, then tap Float again", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        startForegroundService(Intent(this, BubbleService::class.java))
        moveTaskToBack(true)
    }

    private fun js(code: String) = runOnUiThread { web.evaluateJavascript(code, null) }

    private fun startScan() {
        val dir = File(cacheDir, "scans").apply { mkdirs() }
        val uri = FileProvider.getUriForFile(this, "$packageName.files", File(dir, "scan.jpg"))
        photoUri = uri
        takePhoto.launch(uri)
    }

    private fun recognize(uri: Uri) {
        try {
            val image = InputImage.fromFilePath(this, uri)
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).process(image)
                .addOnSuccessListener { result -> js("window.onScan&&window.onScan(${JSONObject.quote(result.text)})") }
                .addOnFailureListener { js("window.onScan&&window.onScan('')") }
        } catch (e: Exception) {
            js("window.onScan&&window.onScan('')")
        }
    }

    inner class Bridge {
        @JavascriptInterface
        fun bubble() = runOnUiThread { startBubble() }

        @JavascriptInterface
        fun haptic() = runOnUiThread { web.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }

        @JavascriptInterface
        fun scan() = runOnUiThread { startScan() }

        /** Fetches live exchange rates off the UI thread and hands the JSON back to the page. */
        @JavascriptInterface
        fun ratesAsync(base: String) {
            if (!base.matches(Regex("[A-Z]{3}"))) return
            Thread {
                val body = try {
                    val c = URL("https://open.er-api.com/v6/latest/$base").openConnection() as HttpURLConnection
                    c.connectTimeout = 6000
                    c.readTimeout = 6000
                    c.inputStream.bufferedReader().use { it.readText() }
                } catch (e: Exception) { "" }
                js("window.onRates&&window.onRates(${JSONObject.quote(base)},${JSONObject.quote(body)})")
            }.start()
        }

        /** Broadcasts each result so other apps (such as a launcher's notch) can show it. */
        @JavascriptInterface
        fun result(expression: String, value: String) {
            sendBroadcast(Intent(ACTION_RESULT).putExtra("expression", expression).putExtra("result", value))
        }
    }

    companion object {
        const val HOST = "appassets.androidplatform.net"
        const val BASE = "https://$HOST/assets/index.html"
        const val EXTRA_TAB = "tab"
        const val EXTRA_BUBBLE = "bubble"
        const val ACTION_RESULT = "com.everything.calculator.RESULT"

        fun assetLoader(ctx: android.content.Context): WebViewAssetLoader =
            WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(ctx))
                .build()
    }
}
