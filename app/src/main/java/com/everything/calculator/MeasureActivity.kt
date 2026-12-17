package com.everything.calculator

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.ar.core.Anchor
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.DepthPoint
import com.google.ar.core.Frame
import com.google.ar.core.HitResult
import com.google.ar.core.Plane
import com.google.ar.core.Point
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import org.json.JSONArray
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Locale
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * AR ruler. Aim the centre dot at a surface and tap + at each end.
 * Length: a chain of points. Height: a floor point, then aim at the top.
 * Area: points around a flat shape. Box volume: length, width, then height.
 */
class MeasureActivity : ComponentActivity(), GLSurfaceView.Renderer {

    companion object { const val EXTRA_RESULT = "measure" }

    enum class Mode(val label: String) { LENGTH("Length"), HEIGHT("Height"), AREA("Area"), VOLUME("Box volume") }

    private lateinit var gl: GLSurfaceView
    private lateinit var overlay: Overlay
    private lateinit var status: TextView
    private lateinit var unitsBtn: Button
    private val modeBtns = mutableMapOf<Mode, Button>()

    private var session: Session? = null
    private var installRequested = false
    private var texSet = false
    private var viewW = 1
    private var viewH = 1
    private var geomChanged = true
    private val bg = BackgroundRenderer()

    // shared between the GL thread and the UI thread
    private val lock = Any()
    private val anchors = mutableListOf<Anchor>()
    private var aim: FloatArray? = null
    private var aimDist = -1f
    private var tracking = false
    private var addRequest = false
    private var undoRequest = false
    private var clearRequest = false
    private val viewM = FloatArray(16)
    private val projM = FloatArray(16)
    private var camPos = FloatArray(3)
    private var camFwd = FloatArray(3)
    private var everTracked = false

    @Volatile var mode = Mode.LENGTH
    @Volatile var imperial = Locale.getDefault().country in setOf("US", "LR", "MM")

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) fail("The camera permission is needed to measure")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val dp = { v: Float -> TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics) }
        val root = FrameLayout(this)
        gl = GLSurfaceView(this).apply {
            preserveEGLContextOnPause = true
            setEGLContextClientVersion(2)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            setRenderer(this@MeasureActivity)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        overlay = Overlay(this)
        root.addView(gl, FrameLayout.LayoutParams(-1, -1))
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))

        fun pill(text: String, primary: Boolean = false) = Button(this).apply {
            this.text = text
            isAllCaps = false
            setTextColor(if (primary) Color.WHITE else Color.parseColor("#111214"))
            textSize = 15f
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(22f); setColor(if (primary) Color.parseColor("#FF4F00") else Color.parseColor("#EEFFFFFF"))
            }
            minHeight = dp(44f).toInt(); minimumHeight = dp(44f).toInt()
            setPadding(dp(16f).toInt(), 0, dp(16f).toInt(), 0)
        }

        val top = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12f).toInt(), dp(8f).toInt(), dp(12f).toInt(), 0) }
        val modes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        Mode.values().forEach { m ->
            val b = pill(m.label)
            b.setOnClickListener { chooseMode(m) }
            modeBtns[m] = b
            modes.addView(b, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8f).toInt() })
        }
        top.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(modes) })
        status = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 15f; setShadowLayer(6f, 0f, 1f, Color.BLACK)
            setPadding(dp(4f).toInt(), dp(10f).toInt(), dp(4f).toInt(), 0)
            text = "Move your phone slowly to find surfaces"
        }
        top.addView(status)
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f).toInt(), 0, dp(12f).toInt(), dp(16f).toInt())
        }
        val undo = pill("Undo").apply { setOnClickListener { synchronized(lock) { undoRequest = true } } }
        undo.setOnLongClickListener { synchronized(lock) { clearRequest = true }; Toast.makeText(this, "Cleared", Toast.LENGTH_SHORT).show(); true }
        unitsBtn = pill(if (imperial) "in / ft" else "cm / m").apply { setOnClickListener { imperial = !imperial; text = if (imperial) "in / ft" else "cm / m"; this@MeasureActivity.overlay.invalidate() } }
        val add = Button(this).apply {
            text = "+"; textSize = 34f; setTextColor(Color.WHITE); contentDescription = "Add a point"
            background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(Color.parseColor("#FF4F00")); setStroke(dp(4f).toInt(), Color.WHITE) }
            setOnClickListener { synchronized(lock) { addRequest = true }; it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
        }
        val done = pill("Done", true).apply { setOnClickListener { finishWithResults() } }
        val spacer = { View(this) }
        bottom.addView(undo); bottom.addView(spacer(), LinearLayout.LayoutParams(0, 1, 1f))
        bottom.addView(add, LinearLayout.LayoutParams(dp(76f).toInt(), dp(76f).toInt()))
        bottom.addView(spacer(), LinearLayout.LayoutParams(0, 1, 1f))
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        right.addView(unitsBtn); right.addView(done, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8f).toInt() })
        bottom.addView(right)
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            top.setPadding(dp(12f).toInt(), b.top + dp(8f).toInt(), dp(12f).toInt(), 0)
            bottom.setPadding(dp(12f).toInt(), 0, dp(12f).toInt(), b.bottom + dp(16f).toInt())
            insets
        }
        chooseMode(Mode.LENGTH)
    }

    private fun chooseMode(m: Mode) {
        mode = m
        synchronized(lock) { clearRequest = true }
        modeBtns.forEach { (k, b) ->
            (b.background as android.graphics.drawable.GradientDrawable).setColor(Color.parseColor(if (k == m) "#FF4F00" else "#EEFFFFFF"))
            b.setTextColor(if (k == m) Color.WHITE else Color.parseColor("#111214"))
        }
        hint()
    }

    private fun hint() {
        val n = synchronized(lock) { anchors.size }
        val t = when (mode) {
            Mode.LENGTH -> if (n == 0) "Aim the dot at one end and tap +" else "Aim at the next point and tap +"
            Mode.HEIGHT -> if (n % 2 == 0) "Aim at the bottom, on the floor or table, and tap +" else "Now tilt up to the top and tap +"
            Mode.AREA -> if (n < 3) "Tap + at each corner of the shape" else "Keep adding corners. The area closes back to the first point."
            Mode.VOLUME -> listOf("Tap + at both ends of the length", "Tap + at both ends of the width", "Tap + at the bottom, then tilt up to the top").getOrElse(n / 2) { "Box measured. Tap Done." }
        }
        runOnUiThread { if (!tracking && !everTracked) status.text = "Move your phone slowly to find surfaces" else status.text = t }
    }

    private fun fail(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        finish()
    }

    override fun onResume() {
        super.onResume()
        if (session == null) {
            try {
                if (ArCoreApk.getInstance().requestInstall(this, !installRequested) == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
                    installRequested = true
                    return
                }
                if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    askCamera.launch(Manifest.permission.CAMERA)
                    return
                }
                val s = Session(this)
                val cfg = Config(s)
                cfg.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
                cfg.focusMode = Config.FocusMode.AUTO
                cfg.updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                if (s.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) cfg.depthMode = Config.DepthMode.AUTOMATIC
                s.configure(cfg)
                session = s
                texSet = false
            } catch (e: Exception) {
                fail("AR measuring isn\u2019t available on this phone. Use Photo measure instead.")
                return
            }
        }
        try {
            session?.resume()
        } catch (e: Exception) {
            fail("The camera is busy. Close other camera apps and try again.")
            return
        }
        gl.onResume()
    }

    override fun onPause() {
        super.onPause()
        if (session != null) {
            gl.onPause()
            session?.pause()
        }
    }

    override fun onDestroy() {
        session?.close()
        session = null
        super.onDestroy()
    }

    // ---------- rendering ----------

    override fun onSurfaceCreated(g: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        bg.create()
        texSet = false
    }

    override fun onSurfaceChanged(g: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        viewW = width; viewH = height; geomChanged = true
    }

    @Suppress("DEPRECATION")
    override fun onDrawFrame(g: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val s = session ?: return
        if (!texSet) { s.setCameraTextureName(bg.textureId); texSet = true }
        if (geomChanged) { s.setDisplayGeometry(windowManager.defaultDisplay.rotation, viewW, viewH); geomChanged = false }
        val frame: Frame = try { s.update() } catch (e: Exception) { return }
        bg.draw(frame)
        val cam = frame.camera
        val tr = cam.trackingState == TrackingState.TRACKING
        var hit: HitResult? = null
        if (tr) {
            for (h in frame.hitTest(viewW / 2f, viewH / 2f)) {
                val t = h.trackable
                val ok = (t is Plane && t.isPoseInPolygon(h.hitPose)) || t is DepthPoint ||
                    (t is Point && t.orientationMode == Point.OrientationMode.ESTIMATED_SURFACE_NORMAL)
                if (ok) { hit = h; break }
            }
        }
        synchronized(lock) {
            tracking = tr
            if (tr) everTracked = true
            cam.getProjectionMatrix(projM, 0, 0.05f, 100f)
            cam.getViewMatrix(viewM, 0)
            camPos = cam.pose.translation
            val z = cam.pose.zAxis
            camFwd = floatArrayOf(-z[0], -z[1], -z[2])
            val virtual = virtualTop()
            aim = virtual ?: hit?.hitPose?.translation
            aimDist = if (virtual != null) dist(camPos, virtual) else hit?.distance ?: -1f
            if (clearRequest) { anchors.forEach { it.detach() }; anchors.clear(); clearRequest = false }
            if (undoRequest) { anchors.removeLastOrNull()?.detach(); undoRequest = false }
            if (addRequest) {
                addRequest = false
                when {
                    !tr -> toast("Hold steady while it finds surfaces")
                    mode == Mode.VOLUME && anchors.size >= 6 -> toast("Box already measured. Undo or tap Done.")
                    virtual != null -> anchors.add(s.createAnchor(Pose.makeTranslation(virtual[0], virtual[1], virtual[2])))
                    hit != null -> anchors.add(hit.createAnchor())
                    else -> toast("Aim the dot at a surface")
                }
                hint()
            }
        }
        overlay.postInvalidate()
    }

    /** For the top of a height: where the centre ray meets the upright plane through the base point. */
    private fun virtualTop(): FloatArray? {
        val n = anchors.size
        val wantsTop = (mode == Mode.HEIGHT && n % 2 == 1) || (mode == Mode.VOLUME && n == 5)
        if (!wantsTop) return null
        val b = anchors[n - 1].pose.translation
        val nx = camPos[0] - b[0]; val nz = camPos[2] - b[2]
        val len = sqrt(nx * nx + nz * nz); if (len < 1e-4f) return null
        val ux = nx / len; val uz = nz / len
        val denom = ux * camFwd[0] + uz * camFwd[2]
        if (abs(denom) < 1e-4f) return null
        val t = (ux * (b[0] - camPos[0]) + uz * (b[2] - camPos[2])) / denom
        if (t <= 0f || t > 20f) return null
        val y = camPos[1] + t * camFwd[1]
        return floatArrayOf(b[0], y, b[2])
    }

    private fun toast(t: String) = runOnUiThread { Toast.makeText(this, t, Toast.LENGTH_SHORT).show() }

    // ---------- measurements ----------

    private fun dist(a: FloatArray, b: FloatArray): Float {
        val dx = a[0] - b[0]; val dy = a[1] - b[1]; val dz = a[2] - b[2]
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun polyArea(p: List<FloatArray>): Float {
        var x = 0f; var y = 0f; var z = 0f
        for (i in p.indices) {
            val a = p[i]; val b = p[(i + 1) % p.size]
            x += a[1] * b[2] - a[2] * b[1]; y += a[2] * b[0] - a[0] * b[2]; z += a[0] * b[1] - a[1] * b[0]
        }
        return 0.5f * sqrt(x * x + y * y + z * z)
    }

    fun len(m: Float): String = if (imperial) {
        val inch = m / 0.0254f
        if (inch < 36f) String.format(Locale.US, "%.1f in", inch) else String.format(Locale.US, "%d ft %.1f in", (inch / 12).toInt(), inch % 12)
    } else if (m < 1f) String.format(Locale.US, "%.1f cm", m * 100) else String.format(Locale.US, "%.2f m", m)

    fun area(m2: Float): String = if (imperial) {
        val f2 = m2 / 0.09290304f
        if (f2 < 2f) String.format(Locale.US, "%.1f in²", m2 / 0.00064516f) else String.format(Locale.US, "%.2f ft²", f2)
    } else if (m2 < 0.1f) String.format(Locale.US, "%.1f cm²", m2 * 1e4f) else String.format(Locale.US, "%.3f m²", m2)

    fun vol(m3: Float): String = if (imperial) {
        val f3 = m3 / 0.028316847f
        if (f3 < 1f) String.format(Locale.US, "%.1f in³ (%.2f gal)", m3 / 1.6387064e-5f, m3 / 0.003785411f) else String.format(Locale.US, "%.2f ft³", f3)
    } else String.format(Locale.US, "%.1f L (%.4f m³)", m3 * 1000, m3)

    /** Labelled results for the current points: (name, value text). */
    fun results(pts: List<FloatArray>): List<Pair<String, String>> {
        val r = mutableListOf<Pair<String, String>>()
        when (mode) {
            Mode.LENGTH -> {
                var tot = 0f
                for (i in 1 until pts.size) { val d = dist(pts[i - 1], pts[i]); tot += d; r.add("Length $i" to len(d)) }
                if (pts.size > 2) r.add(0, "Total length" to len(tot))
            }
            Mode.HEIGHT -> for (i in 1 until pts.size step 2) r.add("Height ${(i + 1) / 2}" to len(abs(pts[i][1] - pts[i - 1][1])))
            Mode.AREA -> if (pts.size >= 3) {
                var per = 0f
                for (i in pts.indices) per += dist(pts[i], pts[(i + 1) % pts.size])
                r.add("Area" to area(polyArea(pts))); r.add("Perimeter" to len(per)); r.add("Corners" to pts.size.toString())
            }
            Mode.VOLUME -> {
                val names = listOf("Length", "Width", "Height")
                val d = (1 until pts.size step 2).map { i -> if (i == 5) abs(pts[5][1] - pts[4][1]) else dist(pts[i - 1], pts[i]) }
                d.forEachIndexed { i, v -> r.add(names[i] to len(v)) }
                if (d.size == 3) { r.add(0, "Volume" to vol(d[0] * d[1] * d[2])); r.add("Surface area" to area(2 * (d[0] * d[1] + d[1] * d[2] + d[0] * d[2]))) }
            }
        }
        return r
    }

    private fun finishWithResults() {
        val pts = synchronized(lock) { anchors.filter { it.trackingState != TrackingState.STOPPED }.map { it.pose.translation } }
        val res = results(pts)
        if (res.isEmpty()) { finish(); return }
        val rows = JSONArray()
        res.forEach { rows.put(JSONArray().put(it.first).put(it.second)) }
        rows.put(JSONArray().put("Measured with").put("AR (${mode.label.lowercase()}), typically within 1–2 cm at arm’s length"))
        setResult(RESULT_OK, Intent().putExtra(EXTRA_RESULT, org.json.JSONObject().put("rows", rows).toString()))
        finish()
    }

    // ---------- drawing on top of the camera ----------

    inner class Overlay(ctx: Context) : View(ctx) {
        private val d = resources.displayMetrics.density
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = 3.5f * d; strokeCap = Paint.Cap.ROUND }
        private val dash = Paint(line).apply { pathEffect = DashPathEffect(floatArrayOf(10 * d, 8 * d), 0f); alpha = 220 }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF4F00") }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 2.5f * d }
        private val labelBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E6111214") }
        private val labelTx = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 15 * d; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#33FF4F00") }
        private val vp = FloatArray(16)

        private fun project(p: FloatArray): PointF? {
            val c = FloatArray(4)
            Matrix.multiplyMV(c, 0, vp, 0, floatArrayOf(p[0], p[1], p[2], 1f), 0)
            if (c[3] <= 0.01f) return null
            return PointF((c[0] / c[3] * 0.5f + 0.5f) * width, (1f - (c[1] / c[3] * 0.5f + 0.5f)) * height)
        }

        private fun label(c: Canvas, x: Float, y: Float, t: String) {
            val w = labelTx.measureText(t) + 20 * d
            c.drawRoundRect(RectF(x - w / 2, y - 30 * d, x + w / 2, y - 4 * d), 13 * d, 13 * d, labelBg)
            c.drawText(t, x, y - 11 * d, labelTx)
        }

        override fun onDraw(c: Canvas) {
            val pts: List<FloatArray>
            val aimP: FloatArray?
            val ad: Float
            val tr: Boolean
            synchronized(lock) {
                Matrix.multiplyMM(vp, 0, projM, 0, viewM, 0)
                pts = anchors.filter { it.trackingState != TrackingState.STOPPED }.map { it.pose.translation }
                aimP = aim; ad = aimDist; tr = tracking
            }
            val scr = pts.map { project(it) }
            // shape fill for area
            if (mode == Mode.AREA && scr.size >= 3 && scr.all { it != null }) {
                val path = android.graphics.Path()
                scr.forEachIndexed { i, p -> if (i == 0) path.moveTo(p!!.x, p.y) else path.lineTo(p!!.x, p.y) }
                path.close(); c.drawPath(path, fill)
            }
            // segments
            val pairs = when (mode) {
                Mode.LENGTH -> (1 until pts.size).map { it - 1 to it }
                Mode.AREA -> (1 until pts.size).map { it - 1 to it } + if (pts.size >= 3) listOf(pts.size - 1 to 0) else emptyList()
                else -> (1 until pts.size step 2).map { it - 1 to it }
            }
            pairs.forEachIndexed { k, (i, j) ->
                val a = scr[i]; val b = scr[j]
                if (a != null && b != null) {
                    c.drawLine(a.x, a.y, b.x, b.y, if (mode == Mode.AREA && j == 0) dash else line)
                    val v = if ((mode == Mode.HEIGHT) || (mode == Mode.VOLUME && k == 2)) abs(pts[j][1] - pts[i][1]) else dist(pts[i], pts[j])
                    label(c, (a.x + b.x) / 2, (a.y + b.y) / 2, len(v))
                }
            }
            scr.forEach { p -> if (p != null) { c.drawCircle(p.x, p.y, 7 * d, dot); c.drawCircle(p.x, p.y, 7 * d, ring) } }
            // rubber band from the last point to the aim
            val open = when (mode) { Mode.LENGTH, Mode.AREA -> pts.isNotEmpty(); Mode.HEIGHT -> pts.size % 2 == 1; Mode.VOLUME -> pts.size % 2 == 1 && pts.size < 6 }
            val cx = width / 2f; val cy = height / 2f
            if (open && aimP != null) {
                val last = scr.lastOrNull(); val ap = project(aimP)
                if (last != null && ap != null) {
                    c.drawLine(last.x, last.y, ap.x, ap.y, dash)
                    val v = if (mode == Mode.HEIGHT || (mode == Mode.VOLUME && pts.size == 5)) abs(aimP[1] - pts.last()[1]) else dist(pts.last(), aimP)
                    label(c, cx, cy - 26 * d, len(v))
                }
            }
            // reticle
            val ok = tr && aimP != null
            ring.color = if (ok) Color.WHITE else Color.parseColor("#88FFFFFF")
            c.drawCircle(cx, cy, 18 * d, ring); c.drawCircle(cx, cy, 3.5f * d, if (ok) dot else ring)
            ring.color = Color.WHITE
            if (ok && ad > 0 && !open) label(c, cx, cy + 58 * d, len(ad) + " away")
            // running totals at the bottom of the view
            val res = results(pts)
            if (res.isNotEmpty() && (mode == Mode.AREA || mode == Mode.VOLUME || (mode == Mode.LENGTH && pts.size > 2))) label(c, cx, height - 150 * d, res.first().first + ": " + res.first().second)
            if (!tr) hint()
        }
    }
}

/** Draws the camera image behind everything (adapted from the ARCore samples). */
class BackgroundRenderer {
    var textureId = -1
        private set
    private var program = 0
    private var posAttr = 0
    private var texAttr = 0
    private val quad: FloatBuffer = floatBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
    private val tex: FloatBuffer = floatBuffer(FloatArray(8))

    private fun floatBuffer(a: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); position(0) }

    fun create() {
        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        textureId = t[0]
        val target = GLES11Ext.GL_TEXTURE_EXTERNAL_OES
        GLES20.glBindTexture(target, textureId)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        val vs = shader(GLES20.GL_VERTEX_SHADER, "attribute vec4 a_Position;attribute vec2 a_TexCoord;varying vec2 v_TexCoord;void main(){gl_Position=a_Position;v_TexCoord=a_TexCoord;}")
        val fs = shader(GLES20.GL_FRAGMENT_SHADER, "#extension GL_OES_EGL_image_external : require\nprecision mediump float;varying vec2 v_TexCoord;uniform samplerExternalOES sTexture;void main(){gl_FragColor=texture2D(sTexture,v_TexCoord);}")
        program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        posAttr = GLES20.glGetAttribLocation(program, "a_Position")
        texAttr = GLES20.glGetAttribLocation(program, "a_TexCoord")
    }

    private fun shader(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        return s
    }

    fun draw(frame: Frame) {
        if (frame.hasDisplayGeometryChanged()) {
            quad.position(0); tex.position(0)
            frame.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, quad, Coordinates2d.TEXTURE_NORMALIZED, tex)
            quad.position(0); tex.position(0)
        }
        if (frame.timestamp == 0L) return
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glUseProgram(program)
        GLES20.glVertexAttribPointer(posAttr, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glVertexAttribPointer(texAttr, 2, GLES20.GL_FLOAT, false, 0, tex)
        GLES20.glEnableVertexAttribArray(posAttr)
        GLES20.glEnableVertexAttribArray(texAttr)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(posAttr)
        GLES20.glDisableVertexAttribArray(texAttr)
        GLES20.glDepthMask(true)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }
}
