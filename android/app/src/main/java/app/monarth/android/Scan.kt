package app.monarth.android

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.provider.Settings
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/** Reading an invitation's QR code with the camera. Nothing of what it sees is kept. The music plays on. */
object Scan {
    private val hints = mapOf(DecodeHintType.TRY_HARDER to true)
    /** The text of a QR code somewhere in a picture (its brightness only, `row` bytes from one line to the next), whichever way up. */
    fun text(light: ByteArray, row: Int, w: Int, h: Int): String? =
        try { QRCodeReader().decode(BinaryBitmap(HybridBinarizer(PlanarYUVLuminanceSource(light, row, h, 0, 0, w, h, false))), hints).text } catch (_: ReaderException) { null }

    private val secret = Regex("/Join#([A-Za-z0-9_\\-]{16,128})(?![A-Za-z0-9_\\-])")
    private val code = Regex("[?&#]c=([0-9]{4}|[A-Za-z0-9]{6})(?![A-Za-z0-9])")
    /** What to join with: the invitation's secret (it stays the same while the code changes), or else the code.
     *  Only that: the address in it is never opened, the person's own server is asked. */
    fun invitation(text: String): Map<String, Any?>? =
        secret.find(text)?.let { mapOf("secret" to it.groupValues[1]) } ?: code.find(text)?.let { mapOf("code" to it.groupValues[1].uppercase()) }

    /** the camera to read with: the back one, or the only one there is */
    fun camera(c: Context): String? = runCatching {
        val m = c.getSystemService(CameraManager::class.java); val all = m.cameraIdList
        all.firstOrNull { m.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK } ?: all.firstOrNull()
    }.getOrNull()
    fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
}

/** What the camera sees, with a frame to hold the code in. `on`: whether what it reads is wanted. */
@Composable
fun Finder(camera: String, on: Boolean, read: (String) -> Unit) {
    val c = LocalContext.current; val activity = LocalActivity.current
    var allowed by remember { mutableStateOf(Scan.allowed(c)) }; var asked by remember { mutableStateOf(allowed) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it; asked = true }
    // (not while an invitation's link is looked up: it needs no camera)
    LaunchedEffect(on) { if (on && !allowed && !asked) { kotlinx.coroutines.delay(200); ask.launch(Manifest.permission.CAMERA) } }
    LifecycleResumeEffect(Unit) { allowed = Scan.allowed(c); onPauseOrDispose { } }
    val shape = RoundedCornerShape(24.dp)
    if (!allowed && asked) {
        Column(Modifier.tap(label = "Allow camera") {
            // (refused for good: Android doesn't ask again, only its settings can change it)
            if (activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == true) ask.launch(Manifest.permission.CAMERA)
            else runCatching { c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", c.packageName, null)).apply { if (c !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }) }
        }.fillMaxWidth().height(150.dp).background(SurfaceHi, shape), Arrangement.Center, Alignment.CenterHorizontally) { Txt("Allow camera", q(16, Pink)) }
        return
    }
    val wanted by rememberUpdatedState(on); val told by rememberUpdatedState(read)
    Box(Modifier.fillMaxWidth().height(290.dp).clip(shape).background(SurfaceHi).semantics { contentDescription = "Camera. Point it at the invitation's QR code" }, Alignment.Center) {
        if (allowed) {
            val eye = remember(camera) { Eye(c, camera) { if (wanted) told(it) } }
            AndroidView({ eye.view }, Modifier.fillMaxSize())
            LifecycleResumeEffect(eye) { eye.start(); onPauseOrDispose { eye.stop() } }
        }
        // (only the corners of the frame)
        Canvas(Modifier.size(200.dp)) {
            val k = 52.dp.toPx(); val line = Stroke(3.dp.toPx()); val e = 5.dp.toPx(); val w = size.width
            for (x in listOf(0f, w - k)) for (y in listOf(0f, w - k)) clipRect(x, y, x + k, y + k) {
                drawRoundRect(Color.White.copy(alpha = 0.9f), Offset(e, e), androidx.compose.ui.geometry.Size(w - 2 * e, w - 2 * e), CornerRadius(26.dp.toPx()), style = line)
            }
        }
    }
}

/** The camera, its picture on `view`, and the codes in it (told on the main thread). Everything of the camera happens on its own thread. */
private class Eye(private val c: Context, private val id: String, private val read: (String) -> Unit) : TextureView.SurfaceTextureListener {
    val view = TextureView(c).also { it.surfaceTextureListener = this }
    private val main = Handler(c.mainLooper)
    private val manager = c.getSystemService(CameraManager::class.java)
    private val info = manager.getCameraCharacteristics(id)
    /** about 1280 x 720: enough for a code across a table, and quickly looked through */
    private val size: Size = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.YUV_420_888).orEmpty().toList()
        .let { all -> all.filter { it.width <= 1280 && it.height <= 960 }.maxByOrNull { it.width * it.height } ?: all.minByOrNull { it.width * it.height } } ?: Size(640, 480)
    /** one run of the camera, from start to stop */
    private inner class Run(val face: Surface) {
        val thread = HandlerThread("qr").apply { start() }; val hand = Handler(thread.looper)
        @Volatile var over = false
        var device: CameraDevice? = null
        val frames: ImageReader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
        fun end() {
            over = true
            hand.post { runCatching { device?.close() }; frames.close(); face.release(); thread.quitSafely() }
        }
    }
    private var run: Run? = null
    private var wanted = false

    fun start() { wanted = true; open() }
    fun stop() { wanted = false; run?.end(); run = null }

    @SuppressLint("MissingPermission") // (only made once it is allowed; taken away meanwhile, it fails quietly)
    private fun open() {
        val t = view.surfaceTexture
        if (!wanted || run != null || t == null || !Scan.allowed(c)) return
        t.setDefaultBufferSize(size.width, size.height); fit()
        val r = Run(Surface(t)); run = r
        r.frames.setOnImageAvailableListener({ f ->
            val i = runCatching { f.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            val text = i.use { val p = it.planes[0]; val b = ByteArray(p.buffer.remaining()); p.buffer.get(b); runCatching { Scan.text(b, p.rowStride, it.width, it.height) }.getOrNull() }
            if (text != null) main.post { if (!r.over) read(text) }
        }, r.hand)
        fun lost(why: String) { DebugLog.log("scan", why); main.post { if (run === r) { r.end(); run = null } } }
        r.hand.post {
            try {
                manager.openCamera(id, object : CameraDevice.StateCallback() {
                    override fun onOpened(d: CameraDevice) { r.device = d; if (r.over) d.close() else runCatching { show(r, d) }.onFailure { lost("the camera shows nothing: $it") } }
                    override fun onDisconnected(d: CameraDevice) { d.close(); lost("the camera went to another app") }
                    override fun onError(d: CameraDevice, e: Int) { d.close(); lost("the camera failed: $e") }
                }, r.hand)
            } catch (e: Exception) { lost("the camera does not open: $e") }
        }
    }
    private fun show(r: Run, d: CameraDevice) {
        val both = listOf(r.face, r.frames.surface)
        d.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR, both.map { OutputConfiguration(it) }, { r.hand.post(it) }, object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) {
                if (r.over) return
                runCatching {
                    val q = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW); both.forEach { q.addTarget(it) }
                    if (info.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.contains(CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE) == true) q.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                    s.setRepeatingRequest(q.build(), null, r.hand); DebugLog.log("scan", "the camera is on, $size")
                }.onFailure { DebugLog.log("scan", "no picture: $it") }
            }
            override fun onConfigureFailed(s: CameraCaptureSession) { DebugLog.log("scan", "the camera refuses $size") }
        }))
    }

    /** the picture upright and filling the view, whichever way the screen is turned */
    private fun fit() {
        val w = view.width.toFloat(); val h = view.height.toFloat(); if (w == 0f || h == 0f) return
        val turned = (info.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90) % 180 != 0
        val pw = (if (turned) size.height else size.width).toFloat(); val ph = (if (turned) size.width else size.height).toFloat()
        val turn = view.display?.rotation ?: 0 // (quarter turns)
        val k = if (turn % 2 == 0) maxOf(w / pw, h / ph) else maxOf(w / ph, h / pw)
        view.setTransform(Matrix().apply { setScale(pw * k / w, ph * k / h, w / 2, h / 2); postRotate(-90f * turn, w / 2, h / 2) })
    }
    override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) = open()
    override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) = fit()
    override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { run?.end(); run = null; return true }
    override fun onSurfaceTextureUpdated(t: SurfaceTexture) {}
}
