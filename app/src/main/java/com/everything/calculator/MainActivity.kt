package com.everything.calculator

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.print.PrintAttributes
import android.print.PrintManager
import com.google.ar.core.ArCoreApk
import java.io.ByteArrayOutputStream
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.MotionEvent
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
import android.util.Base64
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.Ink
import com.google.mlkit.vision.digitalink.recognition.WritingArea
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : ComponentActivity() {

    private lateinit var web: WebView
    private var photoUri: Uri? = null

    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val text = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: ""
        js("window.onVoice&&window.onVoice(${JSONObject.quote(text)})")
    }

    private fun listen() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Ask a calculation")
        try {
            speech.launch(i)
        } catch (e: Exception) {
            Toast.makeText(this, "Voice input isn\u2019t available on this phone", Toast.LENGTH_LONG).show()
            js("window.onVoice&&window.onVoice('')")
        }
    }

    private val takePhoto = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = photoUri
        val kind = photoKind
        if (!ok || uri == null) {
            if (kind == "scan") js("window.onScan&&window.onScan('')") else js("window.onPhoto&&window.onPhoto(${JSONObject.quote(kind)},'')")
        } else deliver(kind, uri)
    }
    private val pickPhoto = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) js("window.onPhoto&&window.onPhoto(${JSONObject.quote(photoKind)},'')") else deliver(photoKind, uri)
    }
    private val measure = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val json = r.data?.getStringExtra(MeasureActivity.EXTRA_RESULT) ?: return@registerForActivityResult
        js("window.onMeasure&&window.onMeasure(${JSONObject.quote(json)})")
    }
    private var photoKind = "scan"
    @Volatile private var padOn = false
    private var padLast = 0L

    /** Sends raw stick and trigger positions to the deadzone tester (Android applies no deadzone here). */
    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (padOn && ev.isFromSource(InputDevice.SOURCE_JOYSTICK) && ev.action == MotionEvent.ACTION_MOVE) {
            val now = System.currentTimeMillis()
            if (now - padLast >= 15) {
                padLast = now
                fun ax(a: Int) = ev.getAxisValue(a)
                val lt = maxOf(ax(MotionEvent.AXIS_LTRIGGER), ax(MotionEvent.AXIS_BRAKE))
                val rt = maxOf(ax(MotionEvent.AXIS_RTRIGGER), ax(MotionEvent.AXIS_GAS))
                val name = JSONObject.quote(ev.device?.name ?: "Controller")
                js("window.onPad&&window.onPad(${ax(MotionEvent.AXIS_X)},${ax(MotionEvent.AXIS_Y)},${ax(MotionEvent.AXIS_Z)},${ax(MotionEvent.AXIS_RZ)},$lt,$rt,$name)")
            }
            return true
        }
        return super.dispatchGenericMotionEvent(ev)
    }
    /** The app declares CAMERA for AR, so Android requires it to be granted before a camera intent too. */
    private val askCameraForPhoto = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) takeOrPick(photoKind)
        else {
            Toast.makeText(this, "Camera permission is needed to take a photo", Toast.LENGTH_SHORT).show()
            if (photoKind == "scan") js("window.onScan&&window.onScan('')") else js("window.onPhoto&&window.onPhoto(${JSONObject.quote(photoKind)},'')")
        }
    }
    private var printWeb: WebView? = null

    /** A photo, turned upright and shrunk, as base64 JPEG for the page. */
    private fun photoBase64(uri: Uri, maxEdge: Int): String? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
        var bmp = contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: throw IllegalStateException("no image")
        val rot = contentResolver.openInputStream(uri)?.use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f
        val scale = minOf(1f, maxEdge.toFloat() / maxOf(bmp.width, bmp.height))
        if (rot != 0f || scale < 1f) {
            val mx = Matrix().apply { postScale(scale, scale); postRotate(rot) }
            bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, mx, true)
        }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    } catch (e: Exception) { null }

    private fun deliver(kind: String, uri: Uri) {
        Thread {
            val b64 = photoBase64(uri, if (kind.endsWith("measure")) 2400 else 1568)
            runOnUiThread {
                if (kind == "scan" || kind == "pick-solve") recognize(uri, b64 ?: "")
                else js("window.onPhoto&&window.onPhoto(${JSONObject.quote(kind)},${JSONObject.quote(b64 ?: "")})")
            }
        }.start()
    }

    private fun takeOrPick(kind: String) {
        photoKind = kind
        if (kind.startsWith("pick")) { pickPhoto.launch("image/*"); return }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            askCameraForPhoto.launch(Manifest.permission.CAMERA)
            return
        }
        val dir = File(cacheDir, "scans").apply { mkdirs() }
        val uri = FileProvider.getUriForFile(this, "$packageName.files", File(dir, "photo.jpg"))
        photoUri = uri
        takePhoto.launch(uri)
    }

    /** Prints a worked solution; "Save as PDF" is one of the printers. */
    private fun printHtml(title: String, html: String) {
        val w = WebView(this)
        printWeb = w
        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String?) {
                val pm = getSystemService(PRINT_SERVICE) as PrintManager
                pm.print(title, view.createPrintDocumentAdapter(title), PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).build())
            }
        }
        w.loadDataWithBaseURL("https://appassets.androidplatform.net/", html, "text/html", "utf-8", null)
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
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, request.url))
                    } catch (e: Exception) {
                        Toast.makeText(this@MainActivity, "No app can open this link", Toast.LENGTH_SHORT).show()
                    }
                    return true
                }
            }
            addJavascriptInterface(Bridge(), "Android")
        }
        ViewCompat.setOnApplyWindowInsetsListener(web) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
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

    /** Runs on every launch and every return to the app, not just a cold start. */
    override fun onResume() {
        super.onResume()
        checkUpdates(manual = false)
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

    /** Looks for a newer APK (GitHub release) and a newer calculator page, at most every few hours. */
    private fun checkUpdates(manual: Boolean) {
        if (!BuildConfig.SELF_UPDATE) return
        val prefs = getSharedPreferences("updates", MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!manual && now - prefs.getLong("last", 0) < 30 * 60_000L) return
        prefs.edit().putLong("last", now).apply()
        Thread {
            val pageUpdated = WebContent.refresh(this)
            val r = AppUpdates.latest()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (r != null && r.code > BuildConfig.VERSION_CODE) {
                    AlertDialog.Builder(this)
                        .setTitle("Update available: ${r.name}")
                        .setMessage(r.notes.lineSequence().take(12).joinToString("\n").ifBlank { "A new version is ready to install." })
                        .setPositiveButton("Update") { _, _ -> download(r) }
                        .setNegativeButton("Later", null)
                        .show()
                } else if (pageUpdated) {
                    Toast.makeText(this, "Calculator updated. It will load next time you open the app.", Toast.LENGTH_LONG).show()
                } else if (manual) {
                    Toast.makeText(this, if (r == null) "Couldn\u2019t check for updates (${AppUpdates.lastError.take(80)})" else "You\u2019re up to date (${BuildConfig.VERSION_NAME})", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun download(r: AppUpdates.Release) {
        if (!packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, "Allow installs from Everything Calculator, then tap Update again", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        val dlg = AlertDialog.Builder(this).setTitle("Downloading ${r.name}").setMessage("Starting\u2026").setCancelable(false).show()
        Thread {
            val f = File(File(cacheDir, "updates").apply { mkdirs() }, "update.apk")
            val ok = try {
                val c = URL(r.url).openConnection() as HttpURLConnection
                c.connectTimeout = 10000
                c.readTimeout = 30000
                val total = c.contentLengthLong
                c.inputStream.use { input ->
                    f.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        var shown = -1
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            val pct = if (total > 0) (done * 100 / total).toInt() else -1
                            if (pct != shown) {
                                shown = pct
                                runOnUiThread { dlg.setMessage(if (pct >= 0) "$pct%" else "${done / 1024} KB") }
                            }
                        }
                    }
                }
                true
            } catch (e: Exception) {
                false
            }
            runOnUiThread {
                dlg.dismiss()
                if (ok) {
                    val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
                    startActivity(
                        Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } else {
                    Toast.makeText(this, "Download failed. Try again later.", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    /** Reads handwriting offline with ML Kit. The model (about 20 MB) downloads once, the first time. */
    private val inkModel by lazy {
        DigitalInkRecognitionModel.builder(DigitalInkRecognitionModelIdentifier.fromLanguageTag("en-US")!!).build()
    }
    private val inkRecognizer by lazy { DigitalInkRecognition.getClient(DigitalInkRecognizerOptions.builder(inkModel).build()) }

    private fun recognizeInk(json: String) {
        val o = JSONObject(json)
        val ink = Ink.builder()
        val strokes = o.getJSONArray("s")
        for (i in 0 until strokes.length()) {
            val s = strokes.getJSONArray(i)
            val b = Ink.Stroke.builder()
            for (j in 0 until s.length()) {
                val p = s.getJSONArray(j)
                b.addPoint(Ink.Point.create(p.getDouble(0).toFloat(), p.getDouble(1).toFloat(), p.getLong(2)))
            }
            ink.addStroke(b.build())
        }
        val area = WritingArea(o.optDouble("w", 400.0).toFloat(), o.optDouble("h", 200.0).toFloat())
        val run = {
            inkRecognizer.recognize(ink.build(), com.google.mlkit.vision.digitalink.recognition.RecognitionContext.builder()
                .setPreContext("").setWritingArea(area).build())
                .addOnSuccessListener { r ->
                    val c = JSONArray()
                    r.candidates.take(6).forEach { c.put(it.text) }
                    js("window.onInk&&window.onInk(${JSONObject.quote(JSONObject().put("c", c).toString())})")
                }
                .addOnFailureListener { inkError("Couldn\u2019t read that. Try again.") }
        }
        val manager = RemoteModelManager.getInstance()
        manager.isModelDownloaded(inkModel).addOnSuccessListener { ready ->
            if (ready) run() else {
                js("window.onInk&&window.onInk(${JSONObject.quote("{\"error\":\"Getting handwriting ready. This happens once and needs internet…\"}")})")
                manager.download(inkModel, DownloadConditions.Builder().build())
                    .addOnSuccessListener { run() }
                    .addOnFailureListener { inkError("Handwriting needs internet once to finish setting up.") }
            }
        }.addOnFailureListener { inkError("Handwriting isn\u2019t available on this phone.") }
    }

    private fun inkError(msg: String) =
        js("window.onInk&&window.onInk(${JSONObject.quote(JSONObject().put("error", msg).toString())})")

    private fun shareImage(b64: String, name: String) {
        try {
            val dir = File(cacheDir, "share").apply { mkdirs() }
            val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "image.png" }
            val f = File(dir, safe)
            f.writeBytes(Base64.decode(b64, Base64.DEFAULT))
            val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
            val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(send, "Share graph"))
        } catch (e: Exception) {
            Toast.makeText(this, "Couldn\u2019t share the image", Toast.LENGTH_SHORT).show()
        }
    }

    private fun js(code: String) = runOnUiThread { web.evaluateJavascript(code, null) }

    private fun startScan() = takeOrPick("scan")

    private fun recognize(uri: Uri, b64: String) {
        val img = JSONObject.quote(b64)
        try {
            val image = InputImage.fromFilePath(this, uri)
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).process(image)
                .addOnSuccessListener { result -> js("window.onScan&&window.onScan(${JSONObject.quote(result.text)},$img)") }
                .addOnFailureListener { js("window.onScan&&window.onScan('',$img)") }
        } catch (e: Exception) {
            js("window.onScan&&window.onScan('',$img)")
        }
    }

    inner class Bridge {
        @JavascriptInterface
        fun bubble() = runOnUiThread { startBubble() }

        @JavascriptInterface
        fun haptic() = runOnUiThread { web.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }

        @JavascriptInterface
        fun scan() = runOnUiThread { startScan() }

        /** kind: take-measure, pick-measure or pick-solve */
        @JavascriptInterface
        fun photo(kind: String) = runOnUiThread { takeOrPick(kind) }

        @JavascriptInterface
        fun padStart() { padOn = true }

        @JavascriptInterface
        fun padStop() { padOn = false }

        @JavascriptInterface
        fun printHtml(title: String, html: String) = runOnUiThread { this@MainActivity.printHtml(title, html) }

        /** supported, install (ARCore can be installed) or none */
        @JavascriptInterface
        fun arStatus(): String = try {
            val a = ArCoreApk.getInstance().checkAvailability(this@MainActivity)
            when {
                a == ArCoreApk.Availability.SUPPORTED_INSTALLED -> "supported"
                a == ArCoreApk.Availability.SUPPORTED_APK_TOO_OLD || a == ArCoreApk.Availability.SUPPORTED_NOT_INSTALLED -> "install"
                a.isTransient -> "supported"
                else -> "none"
            }
        } catch (e: Exception) { "none" }

        @JavascriptInterface
        fun arMeasure() = runOnUiThread { measure.launch(Intent(this@MainActivity, MeasureActivity::class.java)) }

        @JavascriptInterface
        fun listen() = runOnUiThread { this@MainActivity.listen() }

        @JavascriptInterface
        fun checkUpdate() = runOnUiThread { checkUpdates(manual = true) }

        @JavascriptInterface
        fun version(): String = "${BuildConfig.VERSION_NAME} (page ${WebContent.currentBuild(this@MainActivity)})"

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

        /** Broadcasts each result so other apps (such as a launcher's notch) can show it, and shows it on the widget. */
        @JavascriptInterface
        fun result(expression: String, value: String) {
            sendBroadcast(Intent(ACTION_RESULT).putExtra("expression", expression).putExtra("result", value))
            CalcWidget.addRecent(this@MainActivity, expression, value)
        }

        @JavascriptInterface
        fun ink(json: String) = runOnUiThread {
            try { recognizeInk(json) } catch (e: Exception) { inkError("Couldn\u2019t read that. Try again.") }
        }

        @JavascriptInterface
        fun shareImage(b64: String, name: String) = runOnUiThread { this@MainActivity.shareImage(b64, name) }

        /** The main colour Android 12+ picks from the wallpaper, or "" on older phones. */
        @JavascriptInterface
        fun wallpaperAccent(): String = if (Build.VERSION.SDK_INT >= 31) {
            val night = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
            val c = getColor(if (night) android.R.color.system_accent1_200 else android.R.color.system_accent1_600)
            String.format("#%06X", 0xFFFFFF and c)
        } else ""

        @JavascriptInterface
        fun canUpdate(): Boolean = BuildConfig.SELF_UPDATE
    }

    companion object {
        const val HOST = "appassets.androidplatform.net"
        const val BASE = "https://$HOST/assets/index.html"
        const val EXTRA_TAB = "tab"
        const val EXTRA_BUBBLE = "bubble"
        const val ACTION_RESULT = "com.everything.calculator.RESULT"

        fun assetLoader(ctx: android.content.Context): WebViewAssetLoader {
            val assets = WebViewAssetLoader.AssetsPathHandler(ctx)
            return WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", WebViewAssetLoader.PathHandler { path ->
                    (if (path == "index.html") WebContent.responseIfNewer(ctx) else null) ?: assets.handle(path)
                })
                .build()
        }
    }
}
