package com.chunseongjun.crumbleoverlay

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import java.nio.ByteBuffer
import kotlin.math.roundToLong

/**
 * 화면 캡처(MediaProjection) -> 1.5초마다 두 밴드만 잘라 OCR -> 투력컷 계산 -> 오버레이 갱신.
 */
class OverlayService : Service() {

    companion object {
        private const val TAG = "CrumbleOverlay"

        const val ACTION_START = "com.chunseongjun.crumbleoverlay.action.START"
        const val ACTION_STOP = "com.chunseongjun.crumbleoverlay.action.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        private const val CHANNEL_ID = "overlay_status"
        private const val NOTIFICATION_ID = 1001
        private const val CAPTURE_INTERVAL_MS = 1500L

        // 첨부 스크린샷(955x2048)에서 측정한 OCR 밴드 비율.
        // x, y 모두 "화면 폭(W)" 기준 비율이다. 게임 UI가 화면 위·왼쪽에 붙어 화면 폭에 맞춰
        // 커지는 것을 이용해, 세로가 긴 폰(20:9)과 짧은 폰(16:9) 모두에서 같은 위치를 잡는다.
        //   CP 밴드:    x 27.5%..55.5%  y 16.75%..22.51% of W  -> "1T 17G 260M 264K"
        //   단계 밴드:  x 33.0%..67.0%  y 50.58%..56.23% of W  -> "차원의 이면 17단계 반복 중..."
        private const val CP_X0 = 0.275
        private const val CP_Y0 = 0.1675
        private const val CP_X1 = 0.555
        private const val CP_Y1 = 0.2251
        private const val ST_X0 = 0.330
        private const val ST_Y0 = 0.5058
        private const val ST_X1 = 0.670
        private const val ST_Y1 = 0.5623
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var recognizer: TextRecognizer? = null
    private var overlayView: OverlayView? = null

    private lateinit var prefs: SharedPreferences
    private var data: CrumbleData? = null

    private var screenW = 0
    private var screenH = 0
    private var screenDpi = 0

    @Volatile
    private var running = false

    @Volatile
    private var busy = false

    // 아래 값들은 메인 스레드에서만 읽고 쓴다.
    private var pendingTasks = 0
    private var lastCp: Double? = null
    private var lastCpText: String? = null
    private var lastRiftStage = 0
    private var manualRiftStage = -1
    private var mainStage = 1
    private var mode = CpCalculator.MODE_RIFT
    private var savedCp = 0L
    private var savedStage = 0

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection stopped")
            stopSelf()
        }
    }

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Prefs.KEY_MODE || key == Prefs.KEY_MANUAL_RIFT || key == Prefs.KEY_MAIN_STAGE) {
            syncPrefs()
            refreshOverlay()
        }
    }

    private val overlayListener = object : OverlayView.Listener {
        override fun onClose() {
            stopSelf()
        }

        override fun onStageDelta(delta: Int) {
            val d = data ?: return
            val now = System.currentTimeMillis()
            val choice = CpCalculator.resolve(d, now, mode, manualRiftStage, lastRiftStage, mainStage)
            val base = when {
                choice.index > 0 -> choice.index
                choice.mode == CpCalculator.MODE_MAIN -> 1
                else -> 17
            }
            val next = (base + delta).coerceIn(1, choice.maxIndex)
            if (choice.mode == CpCalculator.MODE_MAIN) {
                prefs.edit().putInt(Prefs.KEY_MAIN_STAGE, next).apply()
            } else {
                prefs.edit().putInt(Prefs.KEY_MANUAL_RIFT, next).apply()
            }
        }

        override fun onStageSelected(stage: Int) {
            if (mode == CpCalculator.MODE_MAIN) {
                prefs.edit().putInt(Prefs.KEY_MAIN_STAGE, stage).apply()
            } else {
                prefs.edit().putInt(Prefs.KEY_MANUAL_RIFT, stage).apply()
            }
        }

        override fun onAutoTracking() {
            prefs.edit().putInt(Prefs.KEY_MANUAL_RIFT, -1).apply()
        }
    }

    private val captureRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            try {
                captureFrame()
            } catch (t: Throwable) {
                Log.w(TAG, "capture failed", t)
            }
            if (running) workerHandler?.postDelayed(this, CAPTURE_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs.get(this)
        data = DataRepository.load(this)
        syncPrefs()
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        createNotificationChannel()
    }

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            // 시스템이 서비스를 다시 띄운 경우(화면 공유 동의 데이터 없음)는 종료한다.
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Int.MIN_VALUE)
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (resultCode == Int.MIN_VALUE || resultData == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                // Android 14+: mediaProjection 포그라운드 서비스는 화면 공유 동의를 받은 뒤
                // startForeground 를 먼저 부르고, 그 다음에 getMediaProjection 을 해야 한다.
                startForegroundCompat()
                startProjection(resultCode, resultData)
            }
            else -> {
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        try {
            prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        } catch (_: Throwable) {
        }
        stopEverything()
        super.onDestroy()
    }

    // ---------------------------------------------------------------------
    // 알림 / 포그라운드
    // ---------------------------------------------------------------------

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel),
                NotificationManager.IMPORTANCE_LOW
            )
            channel.description = getString(R.string.notif_channel_desc)
            channel.setShowBadge(false)
            nm.createNotificationChannel(channel)
        }
    }

    private fun startForegroundCompat() {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, OverlayService::class.java).apply { action = ACTION_STOP }
        val stopPi = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_overlay)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setContentIntent(openPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, getString(R.string.notif_stop), stopPi)
            .build()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        )
    }

    // ---------------------------------------------------------------------
    // 화면 캡처 시작 / 정리
    // ---------------------------------------------------------------------

    private fun startProjection(resultCode: Int, resultData: Intent) {
        cleanupSession()
        syncPrefs()

        if (!Settings.canDrawOverlays(this)) {
            setStatus(getString(R.string.status_no_overlay_permission))
            stopSelf()
            return
        }

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection: MediaProjection? = try {
            mpm.getMediaProjection(resultCode, resultData)
        } catch (t: Throwable) {
            Log.w(TAG, "getMediaProjection failed", t)
            null
        }
        if (projection == null) {
            setStatus("화면 공유 권한을 받지 못했어요.")
            stopSelf()
            return
        }
        mediaProjection = projection
        projection.registerCallback(projectionCallback, mainHandler)

        val thread = HandlerThread("CrumbleCapture")
        thread.start()
        workerThread = thread
        val worker = Handler(thread.looper)
        workerHandler = worker

        val size = realScreenSize()
        screenW = size.x
        screenH = size.y
        screenDpi = resources.displayMetrics.densityDpi

        val reader = ImageReader.newInstance(screenW, screenH, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        val display: VirtualDisplay? = try {
            projection.createVirtualDisplay(
                "CrumbleOverlayDisplay",
                screenW,
                screenH,
                screenDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                worker
            )
        } catch (t: Throwable) {
            Log.w(TAG, "createVirtualDisplay failed", t)
            null
        }
        if (display == null) {
            setStatus("화면을 캡처하지 못했어요.")
            stopSelf()
            return
        }
        virtualDisplay = display

        recognizer = TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())

        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dpOf(16)
            y = (screenH * 0.58).toInt()
        }
        val ov = OverlayView(this, wm, lp, overlayListener)
        try {
            wm.addView(ov.view, lp)
        } catch (t: Throwable) {
            Log.w(TAG, "addView overlay failed", t)
            setStatus("오버레이를 띄우지 못했어요.")
            stopSelf()
            return
        }
        overlayView = ov

        running = true
        busy = false
        pendingTasks = 0
        prefs.edit().putBoolean(Prefs.KEY_RUNNING, true).apply()
        setStatus("")
        refreshOverlay()
        worker.post(captureRunnable)
    }

    private fun dpOf(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun cleanupSession() {
        running = false
        busy = false
        pendingTasks = 0
        workerHandler?.removeCallbacksAndMessages(null)
        workerHandler = null
        mainHandler.removeCallbacksAndMessages(null)
        releaseProjection()
        hideOverlay()
        try {
            recognizer?.close()
        } catch (_: Throwable) {
        }
        recognizer = null
        try {
            workerThread?.quitSafely()
        } catch (_: Throwable) {
        }
        workerThread = null
    }

    private fun stopEverything() {
        cleanupSession()
        try {
            prefs.edit().putBoolean(Prefs.KEY_RUNNING, false).apply()
        } catch (_: Throwable) {
        }
    }

    private fun releaseProjection() {
        try {
            virtualDisplay?.release()
        } catch (_: Throwable) {
        }
        virtualDisplay = null
        try {
            imageReader?.close()
        } catch (_: Throwable) {
        }
        imageReader = null
        val p = mediaProjection
        mediaProjection = null
        if (p != null) {
            try {
                p.unregisterCallback(projectionCallback)
            } catch (_: Throwable) {
            }
            try {
                p.stop()
            } catch (_: Throwable) {
            }
        }
    }

    private fun hideOverlay() {
        val ov = overlayView ?: return
        overlayView = null
        try {
            val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            wm.removeView(ov.view)
        } catch (_: Throwable) {
        }
    }

    private fun setStatus(message: String) {
        try {
            prefs.edit().putString(Prefs.KEY_STATUS, message).apply()
        } catch (_: Throwable) {
        }
    }

    private fun syncPrefs() {
        mode = Prefs.mode(prefs)
        manualRiftStage = Prefs.manualRiftStage(prefs)
        mainStage = Prefs.mainStage(prefs)
        savedCp = prefs.getLong(Prefs.KEY_LAST_CP, 0L)
        savedStage = prefs.getInt(Prefs.KEY_LAST_RIFT_STAGE, 0)
        if (lastRiftStage == 0 && savedStage in 1..100) lastRiftStage = savedStage
        if (lastCp == null && savedCp > 0L) {
            lastCp = savedCp.toDouble()
            lastCpText = CpParser.formatPower(savedCp)
        }
    }

    @Suppress("DEPRECATION")
    private fun realScreenSize(): Point {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            Point(bounds.width(), bounds.height())
        } else {
            val point = Point()
            wm.defaultDisplay.getRealSize(point)
            point
        }
    }

    // ---------------------------------------------------------------------
    // 캡처 -> 자르기 -> OCR
    // ---------------------------------------------------------------------

    private fun captureFrame() {
        if (busy || !running) return
        val reader = imageReader ?: return
        val image: Image? = try {
            reader.acquireLatestImage()
        } catch (t: Throwable) {
            Log.w(TAG, "acquireLatestImage failed", t)
            null
        }
        if (image == null) return

        var cpBitmap: Bitmap? = null
        var stageBitmap: Bitmap? = null
        try {
            val w = image.width
            val cpX0 = (CP_X0 * w).toInt()
            val cpX1 = (CP_X1 * w).toInt()
            val cpY0 = (CP_Y0 * w).toInt()
            val cpY1 = (CP_Y1 * w).toInt()
            val stX0 = (ST_X0 * w).toInt()
            val stX1 = (ST_X1 * w).toInt()
            val stY0 = (ST_Y0 * w).toInt()
            val stY1 = (ST_Y1 * w).toInt()

            val cpCrop = cropBand(image, cpX0, cpY0, cpX1, cpY1)
            val stCrop = cropBand(image, stX0, stY0, stX1, stY1)
            if (cpCrop != null) cpBitmap = upscale2x(cpCrop)
            if (stCrop != null) stageBitmap = upscale2x(stCrop)
        } catch (t: Throwable) {
            Log.w(TAG, "crop failed", t)
        } finally {
            try {
                image.close()
            } catch (_: Throwable) {
            }
        }

        val cpToRead = cpBitmap
        val stageToRead = stageBitmap
        if (cpToRead == null && stageToRead == null) return
        mainHandler.post { dispatchRecognition(cpToRead, stageToRead) }
    }

    /** ImageReader 의 RGBA_8888 버퍼에서 (x0,y0)-(x1,y1) 영역만 꺼내 작은 Bitmap 으로 만든다. */
    private fun cropBand(image: Image, x0: Int, y0: Int, x1: Int, y1: Int): Bitmap? {
        val w = image.width
        val h = image.height
        if (w <= 0 || h <= 0) return null
        val left = x0.coerceIn(0, w - 1)
        val right = x1.coerceIn(left + 1, w)
        val top = y0.coerceIn(0, h - 1)
        val bottom = y1.coerceIn(top + 1, h)
        val bw = right - left
        val bh = bottom - top
        if (bw <= 0 || bh <= 0) return null

        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        if (pixelStride != 4) return null

        val rowBytes = bw * 4
        val limit = buffer.limit()
        val tight = ByteBuffer.allocate(rowBytes * bh)
        val dup = buffer.duplicate()
        for (r in 0 until bh) {
            val start = (top + r) * rowStride + left * 4
            val end = start + rowBytes
            if (start < 0 || end > limit) return null
            dup.limit(limit)
            dup.position(start)
            dup.limit(end)
            tight.put(dup)
        }
        tight.rewind()
        val bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        bitmap.copyPixelsFromBuffer(tight)
        return bitmap
    }

    /** OCR 정확도를 높이기 위해 2배로 키운다. */
    private fun upscale2x(src: Bitmap): Bitmap {
        val w = src.width * 2
        val h = src.height * 2
        val out = Bitmap.createScaledBitmap(src, w, h, true)
        if (out !== src) src.recycle()
        return out
    }

    /** 메인 스레드에서 ML Kit 인식 두 개를 띄운다. */
    private fun dispatchRecognition(cpBitmap: Bitmap?, stageBitmap: Bitmap?) {
        val rec = recognizer
        if (rec == null || !running) {
            cpBitmap?.recycle()
            stageBitmap?.recycle()
            return
        }
        busy = true
        var count = 0
        if (cpBitmap != null) {
            count++
            try {
                rec.process(InputImage.fromBitmap(cpBitmap, 0))
                    .addOnSuccessListener { result -> if (running) onCpText(result.text) }
                    .addOnFailureListener { e -> Log.w(TAG, "cp ocr failed", e) }
                    .addOnCompleteListener {
                        cpBitmap.recycle()
                        finishTask()
                    }
            } catch (t: Throwable) {
                Log.w(TAG, "cp ocr start failed", t)
                cpBitmap.recycle()
                count--
            }
        }
        if (stageBitmap != null) {
            count++
            try {
                rec.process(InputImage.fromBitmap(stageBitmap, 0))
                    .addOnSuccessListener { result -> if (running) onStageText(result.text) }
                    .addOnFailureListener { e -> Log.w(TAG, "stage ocr failed", e) }
                    .addOnCompleteListener {
                        stageBitmap.recycle()
                        finishTask()
                    }
            } catch (t: Throwable) {
                Log.w(TAG, "stage ocr start failed", t)
                stageBitmap.recycle()
                count--
            }
        }
        pendingTasks = count
        if (count <= 0) busy = false
    }

    private fun finishTask() {
        pendingTasks--
        if (pendingTasks <= 0) {
            pendingTasks = 0
            busy = false
        }
    }

    private fun onCpText(text: String) {
        if (!running) return
        val value = CpParser.parseCp(text) ?: return
        if (value < 1000.0) return
        val rounded = value.roundToLong()
        val formatted = CpParser.formatPower(rounded)
        val changed = lastCp == null || lastCp != rounded.toDouble()
        lastCp = rounded.toDouble()
        lastCpText = formatted
        if (rounded != savedCp) {
            savedCp = rounded
            prefs.edit().putLong(Prefs.KEY_LAST_CP, rounded).apply()
        }
        if (changed) refreshOverlay()
    }

    private fun onStageText(text: String) {
        if (!running) return
        val stage = CpParser.parseRiftStage(text) ?: return
        if (stage != lastRiftStage) {
            lastRiftStage = stage
            if (stage != savedStage) {
                savedStage = stage
                prefs.edit().putInt(Prefs.KEY_LAST_RIFT_STAGE, stage).apply()
            }
            refreshOverlay()
        }
    }

    // ---------------------------------------------------------------------
    // 오버레이 표시
    // ---------------------------------------------------------------------

    private fun refreshOverlay() {
        val view = overlayView ?: return
        val d = data ?: return
        val now = System.currentTimeMillis()
        val choice = CpCalculator.resolve(d, now, mode, manualRiftStage, lastRiftStage, mainStage)
        val cp = lastCp
        val cut = choice.cut
        val ratio = if (cp != null && cut != null) CpCalculator.ratioPercent(cp, cut) else null
        val dmg = if (cp != null && cut != null) {
            CpCalculator.damagePercent(cp, cut, choice.dmg, choice.floor)
        } else {
            null
        }

        val near = ArrayList<NearRow>()
        if (choice.index > 0) {
            val from = (choice.index - 2).coerceAtLeast(1)
            val to = (choice.index + 2).coerceAtMost(choice.maxIndex)
            for (i in from..to) {
                val rowCut = CpCalculator.cutAt(d, choice.mode, choice.set, i) ?: continue
                val rowRatio = if (cp != null) CpCalculator.ratioPercent(cp, rowCut) else null
                val rowDmg = if (cp != null) {
                    CpCalculator.damagePercent(cp, rowCut, choice.dmg, choice.floor)
                } else {
                    null
                }
                near.add(
                    NearRow(
                        stage = i,
                        label = CpCalculator.labelAt(d, choice.mode, i),
                        ratioPct = rowRatio,
                        dmg = rowDmg,
                        current = i == choice.index
                    )
                )
            }
        }

        val model = OverlayModel(
            mode = choice.mode,
            stageIndex = choice.index,
            stageLabel = choice.shortLabel,
            fullLabel = choice.label,
            manual = choice.manual,
            cut = cut,
            cutText = cut?.let { CpParser.formatPower(it) } ?: "-",
            ratioPct = ratio,
            dmg = dmg,
            cpText = lastCpText,
            near = near,
            set = choice.set
        )
        view.render(model)
    }
}
