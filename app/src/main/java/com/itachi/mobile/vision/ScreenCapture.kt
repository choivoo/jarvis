package com.itachi.mobile.vision

import android.app.Activity
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import androidx.core.graphics.createBitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.itachi.mobile.R
import com.itachi.mobile.predict.Notify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** One screenshot per request, each with Android's own consent dialog. The image is never written to storage. */
class ScreenCapture(private val context: Context) {
    sealed interface Result {
        data class Text(val text: String, val width: Int, val height: Int) : Result
        data object Denied : Result
        data class Error(val reason: String) : Result
    }

    suspend fun captureText(): Result {
        val request = CompletableDeferred<Result>()
        pending?.complete(Result.Error("새 요청으로 대체됨"))
        pending = request
        return try {
            context.startActivity(Intent(context, CaptureConsentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            request.await()
        } finally {
            if (pending === request) pending = null
            context.stopService(Intent(context, CaptureService::class.java))
        }
    }

    companion object {
        @Volatile internal var pending: CompletableDeferred<Result>? = null
        internal val observing = MutableStateFlow(false)
        /** True only while frames are being received. */
        val active: StateFlow<Boolean> = observing
    }
}

class CaptureConsentActivity : ComponentActivity() {
    private val ask = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == Activity.RESULT_OK && data != null) {
            startForegroundService(Intent(this, CaptureService::class.java).putExtra("code", r.resultCode).putExtra("data", data))
        } else ScreenCapture.pending?.complete(ScreenCapture.Result.Denied)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) ask.launch(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
    }
}

class CaptureService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("capture").apply { start() }
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var last: Image? = null
    private var frameTaken = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        val data = intent?.let { IntentCompat.getParcelableExtra(it, "data", Intent::class.java) }
        if (intent?.action == STOP || data == null) { done(ScreenCapture.Result.Denied); return START_NOT_STICKY }
        try { begin(intent.getIntExtra("code", 0), data) } catch (e: Exception) { done(ScreenCapture.Result.Error(e.javaClass.simpleName)) }
        return START_NOT_STICKY
    }

    private fun begin(code: Int, data: Intent) {
        val p = getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data) ?: return done(ScreenCapture.Result.Denied)
        projection = p
        p.registerCallback(object : MediaProjection.Callback() {
            // Stopping it ourselves after the frame was taken also lands here.
            override fun onStop() { if (!frameTaken) done(ScreenCapture.Result.Denied) }
        }, main)
        val b = getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        val r = ImageReader.newInstance(b.width(), b.height(), PixelFormat.RGBA_8888, 3)
        reader = r
        // Keep only the newest frame; the consent dialog is still fading out in the first ones.
        r.setOnImageAvailableListener({ rd -> synchronized(this) { rd.acquireLatestImage()?.let { last?.close(); last = it } } }, Handler(thread.looper))
        ScreenCapture.observing.value = true
        display = p.createVirtualDisplay("itachi", b.width(), b.height(), resources.displayMetrics.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, null)
        main.postDelayed(::recognize, 1200)
    }

    private fun recognize() {
        frameTaken = true
        val bmp = synchronized(this) { last?.toBitmap().also { last?.close(); last = null } }
        release()
        if (bmp == null) return done(ScreenCapture.Result.Error("화면 이미지를 받지 못함"))
        val client = TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        client.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { done(ScreenCapture.Result.Text(it.text, bmp.width, bmp.height)) }
            .addOnFailureListener { done(ScreenCapture.Result.Error("글자 인식 오류")) }
            .addOnCompleteListener { client.close(); bmp.recycle() }
    }

    private fun Image.toBitmap(): Bitmap {
        val plane = planes[0]
        val full = createBitmap(plane.rowStride / plane.pixelStride, height)
        full.copyPixelsFromBuffer(plane.buffer)
        return if (full.width == width) full else Bitmap.createBitmap(full, 0, 0, width, height).also { full.recycle() }
    }

    private fun release() {
        ScreenCapture.observing.value = false
        display?.release(); display = null
        synchronized(this) { last?.close(); last = null }
        reader?.close(); reader = null
        projection?.let { projection = null; it.stop() }
    }

    private fun done(r: ScreenCapture.Result) {
        ScreenCapture.pending?.complete(r)
        stopSelf()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null); frameTaken = true; release(); thread.quitSafely()
        ScreenCapture.pending?.complete(ScreenCapture.Result.Error("중지됨"))
        super.onDestroy()
    }

    private fun notification(): Notification = NotificationCompat.Builder(this, Notify.SERVICE)
        .setSmallIcon(R.drawable.ic_core).setContentTitle("화면을 한 번 캡처하는 중").setOngoing(true)
        .addAction(0, "중지", PendingIntent.getService(this, 1, Intent(this, CaptureService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)).build()

    companion object { private const val NOTIFICATION = 41; private const val STOP = "stop" }
}
