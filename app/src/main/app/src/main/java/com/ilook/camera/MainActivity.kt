package com.ilook.camera

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.*
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.core.Camera
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    private val styles = listOf(
        "Standard" to floatArrayOf(1.14f, 1.07f, 0.04f),
        "Vivid" to floatArrayOf(1.32f, 1.12f, 0.05f),
        "Warm" to floatArrayOf(1.12f, 1.06f, 0.10f),
        "Cool" to floatArrayOf(1.08f, 1.06f, -0.05f),
        "Natural" to floatArrayOf(1.04f, 1.03f, 0.02f)
    )
    private var style = 0
    private var front = false
    private var capture: ImageCapture? = null
    private var camera: Camera? = null
    private lateinit var pv: PreviewView
    private lateinit var styleBtn: Button

    private fun matrix(p: FloatArray): ColorMatrix {
        val (s, c, w) = Triple(p[0], p[1], p[2])
        val m = ColorMatrix().apply { setSaturation(s) }
        val t = (1f - c) * 128f + 4f
        m.postConcat(ColorMatrix(floatArrayOf(
            c * (1 + w), 0f, 0f, 0f, t,
            0f, c, 0f, 0f, t,
            0f, 0f, c * (1 - w), 0f, t - 3f,
            0f, 0f, 0f, 1f, 0f)))
        return m
    }

    private fun applyPreview() {
        val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(matrix(styles[style].second)) }
        pv.setLayerType(android.view.View.LAYER_TYPE_HARDWARE, paint)
        styleBtn.text = styles[style].first
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        pv = PreviewView(this).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
        root.addView(pv, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val bar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        val zoom = SeekBar(this).apply { max = 100 }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER; orientation = LinearLayout.HORIZONTAL }
        styleBtn = Button(this)
        val shutter = Button(this).apply { text = "●"; textSize = 34f }
        val flip = Button(this).apply { text = "Flip" }
        row.addView(styleBtn); row.addView(shutter); row.addView(flip)
        bar.addView(zoom, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(48, 0, 48, 0) })
        bar.addView(row)
        root.addView(bar, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply { bottomMargin = 64 })
        setContentView(root)

        styleBtn.setOnClickListener { style = (style + 1) % styles.size; applyPreview() }
        flip.setOnClickListener { front = !front; startCamera() }
        shutter.setOnClickListener { shoot() }
        zoom.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { camera?.cameraControl?.setLinearZoom(p / 100f) }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        pv.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_UP) {
                val pt = pv.meteringPointFactory.createPoint(e.x, e.y)
                camera?.cameraControl?.startFocusAndMetering(
                    FocusMeteringAction.Builder(pt).setAutoCancelDuration(4, TimeUnit.SECONDS).build())
            }
            true
        }
        applyPreview()
        val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) startCamera() else toast("Camera permission needed") }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else ask.launch(Manifest.permission.CAMERA)
    }

    private fun startCamera() {
        val f = ProcessCameraProvider.getInstance(this)
        f.addListener({
            val provider = f.get()
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(pv.surfaceProvider) }
            val sel = ResolutionSelector.Builder().setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY).build()
            capture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .setResolutionSelector(sel).build()
            provider.unbindAll()
            camera = provider.bindToLifecycle(this,
                if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
        }, ContextCompat.getMainExecutor(this))
    }

    private fun shoot() {
        val cap = capture ?: return
        cap.takePicture(ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(img: ImageProxy) {
                Thread {
                    try {
                        val rot = img.imageInfo.rotationDegrees
                        val raw = img.toBitmap(); img.close()
                        val src = if (rot != 0) Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(rot.toFloat()) }, true) else raw
                        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
                        val cv = Canvas(out)
                        cv.drawBitmap(src, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(matrix(styles[style].second)) })
                        val r = Math.max(out.width, out.height) * 0.75f
                        cv.drawRect(0f, 0f, out.width.toFloat(), out.height.toFloat(), Paint().apply {
                            shader = RadialGradient(out.width / 2f, out.height / 2f, r, intArrayOf(0, 0, 0x2E000000), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP) })
                        save(out)
                    } catch (e: Throwable) { runOnUiThread { toast("Save failed: ${e.message}") } }
                }.start()
            }
            override fun onError(e: ImageCaptureException) { toast("Capture failed: ${e.message}") }
        })
    }

    private fun save(bmp: Bitmap) {
        val v = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "iLook_${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/iLook")
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)!!
        contentResolver.openOutputStream(uri)!!.use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        runOnUiThread { toast("Saved to Pictures/iLook (${bmp.width}x${bmp.height})") }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
