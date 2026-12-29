package com.offnote.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.offnote.shared.readingColorScheme
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Camera screen for QR sign-in: point it at the code shown by the website or
 * the desktop ("Sign in a phone"). The first QR code found is returned to
 * [SettingsActivity] as [EXTRA_TEXT]; it is only validated there, never saved
 * here. Decoding uses ZXing (open source, no Google Play services) on the
 * luminance plane of each CameraX frame. Plain views (no Compose) so the app module needs no Compose library
 * beyond what it already has.
 */
class QrScanActivity : ComponentActivity() {

    companion object {
        const val EXTRA_TEXT = "qr_text"
    }

    private val handled = AtomicBoolean(false)
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    // Used only on cameraExecutor (single thread).
    private val reader = QRCodeReader()
    private val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true,
    )

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else deny()
        }

    private var previewView: PreviewView? = null
    private var hintView: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildLayout()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onDestroy() {
        cameraExecutor.shutdown()
        super.onDestroy()
    }

    // ------------------------------------------------------------- UI

    private fun buildLayout() {
        val root = FrameLayout(this)
        previewView = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        root.addView(previewView)

        val night = DevicePrefs.isDark(this)
        val reading = DevicePrefs.readingOptions?.let { readingColorScheme(DevicePrefs.theme, it.strongerContrast) }
        hintView = TextView(this).apply {
            text = "Point the camera at the sign-in code on the website or your PC."
            textSize = 16f
            setTextColor(reading?.onSurface?.toArgb() ?: if (night) 0xFFEEF0F7.toInt() else 0xFF15171D.toInt())
            setBackgroundColor(reading?.surface?.toArgb() ?: if (night) 0xCC101218.toInt() else 0xCCFFFFFF.toInt())
            setPadding(32, 24, 32, 24)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP,
            )
        }
        root.addView(hintView)

        val cancel = Button(this).apply {
            text = "Cancel"
            contentDescription = "Cancel scanning"
            if (reading != null) {
                backgroundTintList = ColorStateList.valueOf(reading.primary.toArgb())
                setTextColor(reading.onPrimary.toArgb())
            }
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ).apply { bottomMargin = 64 }
            setOnClickListener { finish() }
        }
        root.addView(cancel)
        setContentView(root)
    }

    private fun deny() {
        Toast.makeText(
            this,
            "Camera access was denied, so the code cannot be scanned.",
            Toast.LENGTH_LONG,
        ).show()
        finish()
    }

    // ---------------------------------------------------------- camera

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener(
            {
                try {
                    val provider = future.get()
                    val preview = Preview.Builder().build()
                    val providerView = previewView
                    if (providerView != null) {
                        preview.setSurfaceProvider(providerView.surfaceProvider)
                    }
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    analysis.setAnalyzer(cameraExecutor) { imageProxy ->
                        scanFrame(imageProxy)
                    }
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        this,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis,
                    )
                } catch (e: Exception) {
                    // Never echo frame contents: only the failure.
                    Toast.makeText(this, "The camera could not be started.", Toast.LENGTH_LONG).show()
                    finish()
                }
            },
            ContextCompat.getMainExecutor(this),
        )
    }

    /** Runs on [cameraExecutor]. A frame without a readable code is skipped. */
    private fun scanFrame(imageProxy: ImageProxy) {
        try {
            if (handled.get()) return
            val text = decodeLuminance(imageProxy) ?: return
            // Only the first code wins; later frames are ignored.
            if (handled.compareAndSet(false, true)) {
                runOnUiThread {
                    setResult(RESULT_OK, Intent().putExtra(EXTRA_TEXT, text))
                    finish()
                }
            }
        } finally {
            imageProxy.close()
        }
    }

    /** YUV_420_888 plane 0 is the luminance ZXing needs; rows may be padded. */
    private fun decodeLuminance(imageProxy: ImageProxy): String? {
        val plane = imageProxy.planes.firstOrNull() ?: return null
        val width = imageProxy.width
        val height = imageProxy.height
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val buffer = plane.buffer.duplicate().apply { rewind() }
        val src = ByteArray(buffer.remaining()).also { buffer.get(it) }
        val luma = if (rowStride == width && pixelStride == 1 && src.size >= width * height) {
            src
        } else {
            ByteArray(width * height).also { out ->
                for (y in 0 until height) {
                    val row = y * rowStride
                    for (x in 0 until width) {
                        val i = row + x * pixelStride
                        if (i < src.size) out[y * width + x] = src[i]
                    }
                }
            }
        }
        val source = PlanarYUVLuminanceSource(luma, width, height, 0, 0, width, height, false)
        return try {
            reader.decode(BinaryBitmap(HybridBinarizer(source)), hints).text
        } catch (e: ReaderException) {
            null
        } finally {
            reader.reset()
        }
    }
}
