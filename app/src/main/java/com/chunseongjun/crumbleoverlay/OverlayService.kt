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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToLong

/**
 * 화면 캡처(MediaProjection) -> 1.5초마다 두 밴드만 잘라 OCR -> 투력컷 계산 -> 오버레이 갱신.
 */
class OverlayService : Service() {

    companion object {
        private const val TAG = "CrumbleOverlay"

        const val ACTION_START = "com.chunseongjun.crumbleoverlay.action.START"
        const val ACTION_STOP = "com.chunseongjun.crumbleoverlay.action.STOP"
        const val ACTION_CRUMBS_TEST = "com.chunseongjun.crumbleoverlay.action.CRUMBS_TEST"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        private const val CHANNEL_ID = "overlay_status"
        private const val NOTIFICATION_ID = 1001
        private const val CAPTURE_INTERVAL_MS = 1500L

        // 첨부 스크린샷(955x2048)에서 측정한 OCR 밴드 비율.
        // x, y 모두 "화면 폭(W)" 기준 비율이다. 게임 UI가 화면 위·왼쪽에 붙어 화면 폭에 맞춰
        // 커지는 것을 이용해, 세로가 긴 폰(20:9)과 짧은 폰(16:9) 모두에서 같은 위치를 잡는다.
        //   CP 밴드:        x 27.5%..55.5%  y 16.75%..22.51% of W  -> "1T 17G 260M 264K"
        //   단계 밴드(일반): x 33.0%..67.0%  y 50.58%..56.23% of W  -> "차원의 이면 17단계 반복 중..."
        //   단계 밴드(보스): x 38.5%..60.5%  y 41.0%..45.2% of W   -> 보스 HP 바 아래 "차원의 이면 17단계"
        private const val CP_X0 = 0.275
        private const val CP_Y0 = 0.1675
        private const val CP_X1 = 0.555
        private const val CP_Y1 = 0.2251
        private const val ST_X0 = 0.330
        private const val ST_Y0 = 0.5058
        private const val ST_X1 = 0.670
        private const val ST_Y1 = 0.5623
        private const val STB_X0 = 0.385
        private const val STB_Y0 = 0.410
        private const val STB_X1 = 0.605
        private const val STB_Y1 = 0.452

        // 보스 화면 판정 박스 (첨부 스크린샷 955x2048 에서 측정, 화면 폭 W 기준 비율)
        //   보스 배지(빨간 악마 아이콘): x 20.5%..28.0%  y 32.7%..40.0% of W
        //   보스 HP 바(분홍색 채움):     x 28.3%..80.0%  y 37.2%..39.6% of W
        //
        // 보스 이름 OCR 박스 (첨부 스크린샷 955x2048, 1000325507 에서 측정, 화면 폭 W 기준 비율)
        //   "초코크림 늑대 망치공주" — 흰 글자 + 검은 외곽선 픽셀 bbox x 270..467, y 326..352
        //   박스 픽셀: (264, 318)-(486, 355)
        //     왼쪽: 빨간 악마 배지 오른쪽 끝(약 x=267) / 오른쪽: '자동 소환 예약' 패널 왼쪽(약 x=508)
        //     위: 보스 이름 줄 위 여백 / 아래: HP 바 검은 테두리(352~355) 바로 위
        //   보스 화면 상단 HUD 라서 CP 밴드처럼 "위에서부터 W 비율"로 잡는다.
        private const val BOSS_NAME_X0 = 0.276
        private const val BOSS_NAME_Y0 = 0.333
        private const val BOSS_NAME_X1 = 0.509
        private const val BOSS_NAME_Y1 = 0.372
        // 프리셋 전환 시퀀스가 X 닫기까지 끝난 뒤, 오른쪽으로 밀기 전에 잠깐 기다리는 시간
        private const val PRESET_AFTER_CLOSE_MOVE_DELAY_MS = 300L
        private const val BOSS_ICON_X0 = 0.205
        private const val BOSS_ICON_Y0 = 0.327
        private const val BOSS_ICON_X1 = 0.280
        private const val BOSS_ICON_Y1 = 0.400
        private const val BOSS_HP_X0 = 0.283
        private const val BOSS_HP_Y0 = 0.372
        private const val BOSS_HP_X1 = 0.800
        private const val BOSS_HP_Y1 = 0.396
        // 실제 측정값: 보스 화면 = 배지 빨강 0.41, HP 분홍 0.75 / 일반 화면 = 0.00, 0.00
        private const val BOSS_ICON_RED_THRESHOLD = 0.15
        private const val BOSS_HP_PINK_THRESHOLD = 0.06
        private const val BOSS_HP_RIM_THRESHOLD = 0.03

        // 보스 등장 판정(연속 프레임), 해제(재무장) 판정, 자동 이동 최소 간격
        private const val BOSS_CONFIRM_FRAMES = 2
        private const val BOSS_CLEAR_FRAMES = 2
        private const val BOSS_MOVE_COOLDOWN_MS = 12000L

        // -----------------------------------------------------------------
        // 부스러기 쟁탈전 자동 수거 (선택 기능 · 기본 OFF)
        //   - 화면 맨 위 "부스러기 쟁탈전 / 의뢰 지도" 글자를 OCR 로 확인해서
        //     의뢰 지도 화면일 때만 포탈 4곳을 차례로 탭한다.
        //   - 탭 뒤 가운데 보상 팝업("채굴 성공! / 점령한 포탈 / 획득한 보상")이
        //     실제로 떴을 때만 아래 가운데 주황 X 로 닫는다.
        //     ★ 팝업이 없으면 X 를 누르지 않는다 (의뢰 지도 화면에서는 그 X 가 화면을 닫아 버림).
        //
        //  * 상단 화면 확인 박스 (스크린샷 955x2048 실측, 화면 폭 W 기준 비율)
        //      제목 "부스러기 쟁탈전" 픽셀 x 288..679, y 140..210
        //      부제 "의뢰 지도"       픽셀 x 413..540, y 218..244
        //      -> x 28.5%~72.5% of W, y 13.5%~26.5% of W (위에서부터)
        //  * 보상 팝업 박스 (영상 프레임 f_04.jpg 540x1160 실측, 화면 가운데(H/2) 기준 W 비율)
        //      "채굴 성공!"     y 397..427 (가운데에서 -0.339W .. -0.283W)
        //      "점령한 포탈 ..." y 456..470 (가운데에서 -0.230W .. -0.204W)
        //      "획득한 보상"     y 656..673 (가운데에서 +0.141W .. +0.172W)
        //      -> x 5%~95% of W, y = H/2 + (-0.36W .. +0.20W)
        // -----------------------------------------------------------------
        private const val CRUMBS_GUARD_X0 = 0.285
        private const val CRUMBS_GUARD_Y0 = 0.135
        private const val CRUMBS_GUARD_X1 = 0.725
        private const val CRUMBS_GUARD_Y1 = 0.265
        private const val CRUMBS_POPUP_X0 = 0.05
        private const val CRUMBS_POPUP_X1 = 0.95
        private const val CRUMBS_POPUP_DY0 = -0.36
        private const val CRUMBS_POPUP_DY1 = 0.20
        private const val CRUMBS_MAX_SLOTS = 4
        private const val CRUMBS_POPUP_SETTLE_MS = 900L   // 슬롯 탭 → 보상 팝업이 다 뜰 때까지
        private const val CRUMBS_AFTER_CLOSE_MS = 600L    // 주황 X 탭 → 팝업이 닫혀 다음 슬롯 탭까지
        private const val CRUMBS_NEXT_SLOT_MS = 300L      // 팝업이 없을 때 다음 슬롯까지
        private const val CRUMBS_TICK_MS = 15000L         // 주기 확인 간격(15초)
        private const val CRUMBS_GUARD_KEYWORDS = "부스러기,의뢰,쟁탈전"
        private const val CRUMBS_POPUP_KEYWORDS = "채굴,성공,획득한,보상"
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

    // 보스 화면 감지 상태 (메인 스레드에서만 읽고 쓴다)
    private var bossVisible = false
    private var bossStreak = 0
    private var noBossStreak = 0
    private var lastBossMoveAt = 0L

    // 부스러기 쟁탈전 자동 수거 상태 (메인 스레드에서만 읽고 쓴다)
    private var crumbsRunning = false
    private var crumbsGen = 0
    private var crumbsSlot = 1
    private var crumbsCollected = 0
    private var lastCrumbsAttemptAt = 0L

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
        } else if (key == Prefs.KEY_BOSS_AUTO || key == Prefs.KEY_BOSS_MOVE_MS) {
            refreshOverlay()
        } else if (key == Prefs.KEY_BOSS_PRESET_AUTO || key == Prefs.KEY_LAST_BOSS_NAME) {
            refreshOverlay()
        } else if (key == Prefs.KEY_CRUMBS_AUTO_COLLECT || key == Prefs.KEY_CRUMBS_INTERVAL_MIN ||
            key == Prefs.KEY_LAST_CRUMBS_COLLECT
        ) {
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

        override fun onBossMoveToggle() {
            val next = !Prefs.isBossAutoMoveEnabled(prefs)
            prefs.edit().putBoolean(Prefs.KEY_BOSS_AUTO, next).apply()
            refreshOverlay()
        }

        override fun onBossMoveDelta(deltaMs: Long) {
            val next = Prefs.bossMoveMs(prefs) + deltaMs
            Prefs.setBossMoveMs(prefs, next)
            refreshOverlay()
        }

        override fun onBossMoveTest() {
            AutoMoveAccessibilityService.swipeRight(Prefs.bossMoveMs(prefs))
        }

        override fun onBossPresetToggle() {
            val next = !Prefs.isBossPresetAutoEnabled(prefs)
            prefs.edit().putBoolean(Prefs.KEY_BOSS_PRESET_AUTO, next).apply()
            refreshOverlay()
        }

        override fun onCrumbsToggle() {
            val next = !Prefs.isCrumbsAutoCollectEnabled(prefs)
            prefs.edit().putBoolean(Prefs.KEY_CRUMBS_AUTO_COLLECT, next).apply()
            refreshOverlay()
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

    /** 15초마다 부스러기 쟁탈전 자동 수거가 때가 됐는지 확인한다. */
    private val crumbsTickRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            try {
                maybeAutoCrumbs()
            } catch (t: Throwable) {
                Log.w(TAG, "crumbs tick failed", t)
            }
            if (running) mainHandler.postDelayed(this, CRUMBS_TICK_MS)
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
            ACTION_CRUMBS_TEST -> {
                if (running) {
                    mainHandler.post { startCrumbsSequence(true) }
                } else {
                    setStatus(getString(R.string.crumbs_status_need_capture))
                    stopSelf()
                }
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
        crumbsRunning = false
        crumbsSlot = 1
        crumbsCollected = 0
        lastCrumbsAttemptAt = 0L
        crumbsGen++
        prefs.edit().putBoolean(Prefs.KEY_RUNNING, true).apply()
        setStatus("")
        refreshOverlay()
        worker.post(captureRunnable)
        mainHandler.postDelayed(crumbsTickRunnable, CRUMBS_TICK_MS)
    }

    private fun dpOf(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun cleanupSession() {
        running = false
        busy = false
        pendingTasks = 0
        bossVisible = false
        bossStreak = 0
        noBossStreak = 0
        lastBossMoveAt = 0L
        val wasCrumbs = crumbsRunning
        crumbsRunning = false
        crumbsSlot = 1
        crumbsCollected = 0
        // 시퀀스 잠금이 남아 있지 않게 푼다 (수거 중이었을 때만 접근성 서비스 잠금도 풀어 준다)
        if (wasCrumbs) AutoMoveAccessibilityService.endSequence()
        crumbsGen++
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

        var bossNow = false
        var cpBitmap: Bitmap? = null
        var stageBitmap: Bitmap? = null
        var bossNameBitmap: Bitmap? = null
        try {
            val w = image.width
            // 1) 색 비율만으로 보스 화면인지 먼저 판정한다 (OCR 없이 빠름).
            bossNow = try {
                detectBoss(image)
            } catch (t: Throwable) {
                Log.w(TAG, "boss detect failed", t)
                false
            }
            val cpX0 = (CP_X0 * w).toInt()
            val cpX1 = (CP_X1 * w).toInt()
            val cpY0 = (CP_Y0 * w).toInt()
            val cpY1 = (CP_Y1 * w).toInt()
            val stX0 = (ST_X0 * w).toInt()
            val stX1 = (ST_X1 * w).toInt()
            val stY0 = (ST_Y0 * w).toInt()
            val stY1 = (ST_Y1 * w).toInt()
            val stbX0 = (STB_X0 * w).toInt()
            val stbX1 = (STB_X1 * w).toInt()
            val stbY0 = (STB_Y0 * w).toInt()
            val stbY1 = (STB_Y1 * w).toInt()
            val bnX0 = (BOSS_NAME_X0 * w).toInt()
            val bnX1 = (BOSS_NAME_X1 * w).toInt()
            val bnY0 = (BOSS_NAME_Y0 * w).toInt()
            val bnY1 = (BOSS_NAME_Y1 * w).toInt()

            val cpCrop = cropBand(image, cpX0, cpY0, cpX1, cpY1)
            // 2) 보스 화면이면 보스 전용 단계 밴드(HP 바 바로 아래), 아니면 일반 단계 밴드.
            val stCrop = if (bossNow) {
                cropBand(image, stbX0, stbY0, stbX1, stbY1)
            } else {
                cropBand(image, stX0, stY0, stX1, stY1)
            }
            // 3) 보스 화면이면 보스 이름 박스도 잘라 둔다 (OCR 은 상승 에지에서 한 번만).
            val bnCrop = if (bossNow) cropBand(image, bnX0, bnY0, bnX1, bnY1) else null
            if (cpCrop != null) cpBitmap = upscale2x(cpCrop)
            if (stCrop != null) stageBitmap = upscale2x(stCrop)
            if (bnCrop != null) bossNameBitmap = upscale2x(bnCrop)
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
        val bossFrame = bossNow
        val bossNameToRead = bossNameBitmap
        if (cpToRead == null && stageToRead == null && !bossFrame) return
        mainHandler.post {
            onBossFrame(bossFrame, bossNameToRead)
            dispatchRecognition(cpToRead, stageToRead)
        }
    }

    /**
     * ImageReader 의 RGBA_8888 버퍼에서 두 박스의 픽셀 색만 세어 보스 화면인지 판정한다.
     *  - 보스 배지 박스: 빨간 픽셀 비율 >= 0.15  (악마 아이콘은 보스가 살아 있는 동안 항상 보인다)
     *  - 보스 HP 바 박스: 분홍 채움 비율 >= 0.06 또는 어두운 붉은 테두리 비율 >= 0.03
     * 두 조건을 모두 만족해야 true. (첨부 스크린샷: 보스 0.41/0.75, 일반 0.00/0.00)
     */
    private fun detectBoss(image: Image): Boolean {
        val w = image.width
        val h = image.height
        if (w <= 0 || h <= 0) return false
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        if (pixelStride != 4) return false
        val limit = buffer.limit()

        // 1) 보스 배지(빨간 악마 아이콘) — r, g, b 순서 (RGBA_8888)
        val ix0 = (BOSS_ICON_X0 * w).toInt().coerceIn(0, w - 1)
        val ix1 = (BOSS_ICON_X1 * w).toInt().coerceIn(ix0 + 1, w)
        val iy0 = (BOSS_ICON_Y0 * w).toInt().coerceIn(0, h - 1)
        val iy1 = (BOSS_ICON_Y1 * w).toInt().coerceIn(iy0 + 1, h)
        var iconRed = 0
        var iconTotal = 0
        var y = iy0
        while (y < iy1) {
            val row = y * rowStride
            var x = ix0
            while (x < ix1) {
                val idx = row + x * 4
                if (idx + 3 < limit) {
                    val r = buffer.get(idx).toInt() and 0xFF
                    val g = buffer.get(idx + 1).toInt() and 0xFF
                    val b = buffer.get(idx + 2).toInt() and 0xFF
                    iconTotal++
                    if (r >= 150 && g <= 115 && b <= 95 && r - g >= 65) iconRed++
                }
                x += 2
            }
            y += 2
        }
        val iconRatio = if (iconTotal > 0) iconRed.toDouble() / iconTotal else 0.0
        if (iconRatio < BOSS_ICON_RED_THRESHOLD) {
            Log.v(TAG, "boss? no (iconRed=" + String.format("%.3f", iconRatio) + ")")
            return false
        }

        // 2) 보스 HP 바(분홍 채움 + 어두운 붉은 테두리)
        val hx0 = (BOSS_HP_X0 * w).toInt().coerceIn(0, w - 1)
        val hx1 = (BOSS_HP_X1 * w).toInt().coerceIn(hx0 + 1, w)
        val hy0 = (BOSS_HP_Y0 * w).toInt().coerceIn(0, h - 1)
        val hy1 = (BOSS_HP_Y1 * w).toInt().coerceIn(hy0 + 1, h)
        var hpPink = 0
        var hpRim = 0
        var hpTotal = 0
        y = hy0
        while (y < hy1) {
            val row = y * rowStride
            var x = hx0
            while (x < hx1) {
                val idx = row + x * 4
                if (idx + 3 < limit) {
                    val r = buffer.get(idx).toInt() and 0xFF
                    val g = buffer.get(idx + 1).toInt() and 0xFF
                    val b = buffer.get(idx + 2).toInt() and 0xFF
                    hpTotal++
                    if (r >= 195 && g <= 140 && b <= 185 && r - g >= 75) {
                        hpPink++
                    } else if (r in 100..190 && g <= 70 && b <= 85 && r - g >= 60) {
                        hpRim++
                    }
                }
                x += 2
            }
            y += 2
        }
        val pinkRatio = if (hpTotal > 0) hpPink.toDouble() / hpTotal else 0.0
        val rimRatio = if (hpTotal > 0) hpRim.toDouble() / hpTotal else 0.0
        val isBoss = pinkRatio >= BOSS_HP_PINK_THRESHOLD || rimRatio >= BOSS_HP_RIM_THRESHOLD
        Log.v(
            TAG,
            "boss=" + isBoss +
                " (iconRed=" + String.format("%.3f", iconRatio) +
                ", hpPink=" + String.format("%.3f", pinkRatio) +
                ", hpRim=" + String.format("%.3f", rimRatio) + ")"
        )
        return isBoss
    }

    /**
     * 메인 스레드에서만 호출된다.
     * 보스 화면이 2프레임 연속으로 잡히면 "살아 있음"으로 바꾸고(상승 에지) 보스 동작을 한 번 실행한다.
     * 보스가 2프레임 연속으로 사라져야 다시 재무장하므로, 보스가 살아 있는 동안에는 반복하지 않는다.
     * 보스 동작은 마지막 실행으로부터 12초가 지났을 때만 다시 실행한다.
     *
     * bossNameBitmap 은 이 프레임에서 잘라 둔 보스 이름 박스 — 상승 에지일 때만 OCR 하고, 아니면 바로 버린다.
     */
    private fun onBossFrame(detected: Boolean, bossNameBitmap: Bitmap? = null) {
        if (!running) {
            bossNameBitmap?.recycle()
            return
        }
        var rising = false
        if (detected) {
            noBossStreak = 0
            bossStreak++
            if (!bossVisible && bossStreak >= BOSS_CONFIRM_FRAMES) {
                bossVisible = true
                rising = true
            }
        } else {
            bossStreak = 0
            noBossStreak++
            if (bossVisible && noBossStreak >= BOSS_CLEAR_FRAMES) {
                bossVisible = false
            }
        }
        if (rising) {
            // 비트맵의 소유권이 onBossConfirmed 로 넘어간다 (OCR 후 recycle).
            onBossConfirmed(bossNameBitmap)
        } else {
            bossNameBitmap?.recycle()
        }
        // 상태(보스 감지·접근성 연결)가 바뀌었을 수 있으니 매 프레임 모델을 맞춘다.
        // OverlayView.render 는 모델이 같으면 바로 돌아간다.
        refreshOverlay()
    }

    /**
     * 보스가 새로 나타났을 때(상승 에지) 한 번만 실행한다.
     *  1) 보스 이름 박스를 ML Kit 한국어 OCR → 다듬어서 Prefs.KEY_LAST_BOSS_NAME 에 저장 (비어 있지 않을 때만)
     *  2) '보스별 프리셋 자동 전환'이 켜져 있고 규칙에 맞는 프리셋이 있으면 → 쿠키→프리셋→N→X 시퀀스
     *  3) '보스 등장 시 오른쪽 이동'이 켜져 있으면 → swipeRight
     *     (프리셋 전환을 먼저 했으면 그 시퀀스가 끝나고 300ms 뒤에 민다)
     */
    private fun onBossConfirmed(bossNameBitmap: Bitmap?) {
        val now = System.currentTimeMillis()
        if (lastBossMoveAt > 0L && now - lastBossMoveAt < BOSS_MOVE_COOLDOWN_MS) {
            Log.i(TAG, "boss action skipped: cooldown")
            bossNameBitmap?.recycle()
            return
        }
        val rec = recognizer
        if (rec == null || bossNameBitmap == null) {
            bossNameBitmap?.recycle()
            runBossActions("", now)
            return
        }
        try {
            rec.process(InputImage.fromBitmap(bossNameBitmap, 0))
                .addOnSuccessListener { result ->
                    if (running) runBossActions(Prefs.cleanBossName(result.text), System.currentTimeMillis())
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "boss name ocr failed", e)
                    if (running) runBossActions("", System.currentTimeMillis())
                }
                .addOnCompleteListener { bossNameBitmap.recycle() }
        } catch (t: Throwable) {
            Log.w(TAG, "boss name ocr start failed", t)
            bossNameBitmap.recycle()
        }
    }

    /** 보스 이름 OCR 결과로 무엇을 할지 정한다 (프리셋 전환 / 오른쪽 이동 / 둘 다 / 아무것도 안 함). */
    private fun runBossActions(bossName: String, now: Long) {
        if (!running) return
        if (bossName.isNotEmpty()) {
            if (bossName != Prefs.lastBossName(prefs)) Prefs.setLastBossName(prefs, bossName)
            Log.i(TAG, "boss name: " + bossName)
        }
        val wantPreset = Prefs.isBossPresetAutoEnabled(prefs)
        val doMove = Prefs.isBossAutoMoveEnabled(prefs)
        if (!wantPreset && !doMove) return
        if (!AutoMoveAccessibilityService.isRunning()) {
            Log.i(TAG, "boss action skipped: accessibility service not connected")
            return
        }
        if (crumbsRunning || AutoMoveAccessibilityService.isSwitchSequenceRunning()) {
            Log.i(TAG, "boss action skipped: another sequence running")
            return
        }
        val targetPreset = if (wantPreset) Prefs.findPresetForBoss(prefs, bossName) else null
        val ms = Prefs.bossMoveMs(prefs)
        when {
            targetPreset != null && doMove -> {
                val started = AutoMoveAccessibilityService.switchPresetSequence(targetPreset) {
                    mainHandler.postDelayed({
                        if (running) {
                            AutoMoveAccessibilityService.swipeRight(ms)
                            Log.i(TAG, "boss auto move after preset " + targetPreset + ": swipeRight " + ms + "ms")
                        }
                    }, PRESET_AFTER_CLOSE_MOVE_DELAY_MS)
                }
                if (started) {
                    lastBossMoveAt = now
                    Log.i(TAG, "boss preset " + targetPreset + " + swipeRight " + ms + "ms")
                }
            }
            targetPreset != null -> {
                val started = AutoMoveAccessibilityService.switchPresetSequence(targetPreset)
                if (started) {
                    lastBossMoveAt = now
                    Log.i(TAG, "boss preset switch: " + targetPreset)
                }
            }
            doMove -> {
                if (AutoMoveAccessibilityService.swipeRight(ms)) {
                    lastBossMoveAt = now
                    Log.i(TAG, "boss auto move: swipeRight " + ms + "ms")
                }
            }
        }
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
    // 부스러기 쟁탈전 자동 수거 (의뢰 지도 → 포탈 4곳 탭 → 보상 팝업이면 X 닫기)
    // ---------------------------------------------------------------------

    /** 15초 틱: 기능이 켜져 있고 간격이 지났으면 수거 시퀀스를 시작한다. */
    private fun maybeAutoCrumbs() {
        if (!running || crumbsRunning) return
        if (!Prefs.isCrumbsAutoCollectEnabled(prefs)) return
        if (!AutoMoveAccessibilityService.isRunning()) return
        val now = System.currentTimeMillis()
        if (lastCrumbsAttemptAt > 0L && now - lastCrumbsAttemptAt < Prefs.crumbsIntervalMs(prefs)) return
        startCrumbsSequence(false)
    }

    /** 테스트 버튼(앱 화면)에서 호출: 켜짐 여부와 상관없이 지금 한 번 실행한다. */
    private fun startCrumbsSequence(manual: Boolean) {
        if (!running) {
            if (manual) setStatus(getString(R.string.crumbs_status_need_capture))
            return
        }
        if (crumbsRunning) return
        if (!AutoMoveAccessibilityService.isRunning()) {
            if (manual) {
                Prefs.setLastCrumbsCollect(prefs, getString(R.string.crumbs_need_accessibility))
                refreshOverlay()
            }
            return
        }
        // 보스 프리셋 전환 등 다른 시퀀스와 겹치지 않게 잠근다.
        if (!AutoMoveAccessibilityService.tryBeginSequence()) {
            Log.i(TAG, "crumbs skipped: another sequence running")
            if (manual) {
                Prefs.setLastCrumbsCollect(prefs, getString(R.string.crumbs_sequence_busy))
                refreshOverlay()
            }
            return
        }
        val w = screenW
        val h = screenH
        if (w <= 0 || h <= 0) {
            AutoMoveAccessibilityService.endSequence()
            if (manual) {
                Prefs.setLastCrumbsCollect(prefs, getString(R.string.crumbs_status_need_capture))
                refreshOverlay()
            }
            return
        }
        crumbsRunning = true
        crumbsSlot = 1
        crumbsCollected = 0
        crumbsGen++
        val gen = crumbsGen
        refreshOverlay()

        // 1) 화면 맨 위가 "부스러기 쟁탈전 / 의뢰 지도" 인지 확인 (의뢰 지도 화면에서만 동작)
        val gx0 = (CRUMBS_GUARD_X0 * w).toInt()
        val gy0 = (CRUMBS_GUARD_Y0 * w).toInt()
        val gx1 = (CRUMBS_GUARD_X1 * w).toInt()
        val gy1 = (CRUMBS_GUARD_Y1 * w).toInt()
        captureBandNow(gx0, gy0, gx1, gy1) { bmp -> onCrumbsGuardCaptured(bmp, gen) }
    }

    /** OCR 글자에서 공백을 모두 지우고 키워드가 하나라도 들어 있는지 본다. */
    private fun containsAnyKeyword(text: String, keywords: String): Boolean {
        val flat = text.replace(Regex("\\s+"), "")
        for (kw in keywords.split(",")) {
            if (kw.isNotEmpty() && flat.contains(kw)) return true
        }
        return false
    }

    private fun isCrumbsActive(gen: Int): Boolean = crumbsRunning && gen == crumbsGen

    private fun onCrumbsGuardCaptured(bitmap: Bitmap?, gen: Int) {
        if (!isCrumbsActive(gen)) {
            bitmap?.recycle()
            return
        }
        val rec = recognizer
        if (bitmap == null || rec == null) {
            bitmap?.recycle()
            finishCrumbs(getString(R.string.crumbs_not_map))
            return
        }
        try {
            rec.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { result ->
                    if (!isCrumbsActive(gen)) return@addOnSuccessListener
                    if (containsAnyKeyword(result.text, CRUMBS_GUARD_KEYWORDS)) {
                        Log.i(TAG, "crumbs guard ok: " + result.text.replace("\n", " "))
                        tapCrumbsSlot(gen)
                    } else {
                        Log.i(TAG, "crumbs guard miss: " + result.text.replace("\n", " "))
                        finishCrumbs(getString(R.string.crumbs_not_map))
                    }
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "crumbs guard ocr failed", e)
                    if (isCrumbsActive(gen)) finishCrumbs(getString(R.string.crumbs_not_map))
                }
                .addOnCompleteListener { bitmap.recycle() }
        } catch (t: Throwable) {
            Log.w(TAG, "crumbs guard ocr start failed", t)
            bitmap.recycle()
            if (isCrumbsActive(gen)) finishCrumbs(getString(R.string.crumbs_not_map))
        }
    }

    /** 지금 차례의 포탈 슬롯을 탭하고, 팝업이 뜰 때까지 기다렸다가 확인한다. */
    private fun tapCrumbsSlot(gen: Int) {
        if (!isCrumbsActive(gen)) return
        val w = screenW.toFloat()
        val h = screenH.toFloat()
        val pt = AutoMoveAccessibilityService.crumbsSlotPoint(crumbsSlot, w, h)
        val ok = AutoMoveAccessibilityService.tap(pt.x.toFloat(), pt.y.toFloat())
        if (!ok) {
            finishCrumbs(getString(R.string.crumbs_tap_failed))
            return
        }
        Log.i(TAG, "crumbs tap slot " + crumbsSlot + " (" + pt.x + "," + pt.y + ")")
        mainHandler.postDelayed({
            if (isCrumbsActive(gen)) captureCrumbsPopup(gen)
        }, CRUMBS_POPUP_SETTLE_MS)
    }

    /** 화면 가운데 보상 팝업 박스를 캡처한다. */
    private fun captureCrumbsPopup(gen: Int) {
        if (!isCrumbsActive(gen)) return
        val w = screenW
        val h = screenH
        val px0 = (CRUMBS_POPUP_X0 * w).toInt()
        val px1 = (CRUMBS_POPUP_X1 * w).toInt()
        val py0 = (h * 0.5 + CRUMBS_POPUP_DY0 * w).toInt()
        val py1 = (h * 0.5 + CRUMBS_POPUP_DY1 * w).toInt()
        captureBandNow(px0, py0, px1, py1) { bmp -> onCrumbsPopupCaptured(bmp, gen) }
    }

    private fun onCrumbsPopupCaptured(bitmap: Bitmap?, gen: Int) {
        if (!isCrumbsActive(gen)) {
            bitmap?.recycle()
            return
        }
        val rec = recognizer
        if (bitmap == null || rec == null) {
            // 팝업을 확인하지 못하면 X 를 누르지 않고 다음 슬롯으로 넘어간다.
            bitmap?.recycle()
            advanceCrumbsSlot(gen, false)
            return
        }
        try {
            rec.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { result ->
                    if (!isCrumbsActive(gen)) return@addOnSuccessListener
                    if (containsAnyKeyword(result.text, CRUMBS_POPUP_KEYWORDS)) {
                        Log.i(TAG, "crumbs popup detected on slot " + crumbsSlot)
                        crumbsCollected++
                        tapCrumbsClose(gen)
                    } else {
                        Log.i(TAG, "crumbs no popup on slot " + crumbsSlot)
                        advanceCrumbsSlot(gen, false)
                    }
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "crumbs popup ocr failed", e)
                    if (isCrumbsActive(gen)) advanceCrumbsSlot(gen, false)
                }
                .addOnCompleteListener { bitmap.recycle() }
        } catch (t: Throwable) {
            Log.w(TAG, "crumbs popup ocr start failed", t)
            bitmap.recycle()
            if (isCrumbsActive(gen)) advanceCrumbsSlot(gen, false)
        }
    }

    /** 보상 팝업이 확인됐을 때만 부른다: 아래 가운데 주황 X 를 탭해 팝업을 닫는다. */
    private fun tapCrumbsClose(gen: Int) {
        if (!isCrumbsActive(gen)) return
        val w = screenW.toFloat()
        val h = screenH.toFloat()
        val pt = AutoMoveAccessibilityService.crumbsClosePoint(w, h)
        val ok = AutoMoveAccessibilityService.tap(pt.x.toFloat(), pt.y.toFloat())
        if (!ok) {
            finishCrumbs(getString(R.string.crumbs_tap_failed))
            return
        }
        Log.i(TAG, "crumbs popup close (" + pt.x + "," + pt.y + ")")
        advanceCrumbsSlot(gen, true)
    }

    /** 다음 슬롯으로 넘어가거나, 4곳을 다 봤으면 요약을 저장하고 끝낸다. */
    private fun advanceCrumbsSlot(gen: Int, afterClose: Boolean) {
        val delay = if (afterClose) CRUMBS_AFTER_CLOSE_MS else CRUMBS_NEXT_SLOT_MS
        mainHandler.postDelayed({
            if (!isCrumbsActive(gen)) return@postDelayed
            crumbsSlot++
            if (crumbsSlot > CRUMBS_MAX_SLOTS) {
                finishCrumbs(null)
            } else {
                tapCrumbsSlot(gen)
            }
        }, delay)
    }

    /**
     * 수거 시퀀스를 끝낸다 (모든 종료 경로에서 부른다).
     *  - 시퀀스 잠금을 풀고 결과를 Prefs 에 저장한다.
     *  - 예: "01:45 · 2곳 수거" / "01:45 · 수거할 보상 없음" / "01:45 · 의뢰 지도 아님 · 대기"
     */
    private fun finishCrumbs(custom: String?) {
        if (!crumbsRunning) return
        crumbsRunning = false
        AutoMoveAccessibilityService.endSequence()
        val now = System.currentTimeMillis()
        lastCrumbsAttemptAt = now
        val time = SimpleDateFormat("HH:mm", Locale.KOREA).format(Date(now))
        val summary = when {
            custom != null -> custom
            crumbsCollected > 0 -> crumbsCollected.toString() + "곳 수거"
            else -> "수거할 보상 없음"
        }
        val text = time + " · " + summary
        Prefs.setLastCrumbsCollect(prefs, text)
        Log.i(TAG, "crumbs finished: " + text)
        refreshOverlay()
    }

    /**
     * 화면을 지금 한 번 캡처해서 (x0,y0)-(x1,y1) 영역만 2배로 키워 돌려준다.
     * 정규 캡처 루프와 같은 작업 스레드에서 차례대로 실행되며,
     * 화면이 그대로라 새 프레임이 아직 없으면 짧게 몇 번 다시 기다린다.
     */
    private fun captureBandNow(x0: Int, y0: Int, x1: Int, y1: Int, callback: (Bitmap?) -> Unit) {
        val worker = workerHandler
        if (worker == null) {
            mainHandler.post { callback(null) }
            return
        }
        worker.post {
            var out: Bitmap? = null
            val reader = imageReader
            if (reader != null && running) {
                for (attempt in 0 until 8) {
                    if (!running) break
                    val image: Image? = try {
                        reader.acquireLatestImage()
                    } catch (t: Throwable) {
                        Log.w(TAG, "crumbs acquireLatestImage failed", t)
                        null
                    }
                    if (image != null) {
                        try {
                            val crop = cropBand(image, x0, y0, x1, y1)
                            if (crop != null) out = upscale2x(crop)
                        } catch (t: Throwable) {
                            Log.w(TAG, "crumbs crop failed", t)
                        } finally {
                            try {
                                image.close()
                            } catch (_: Throwable) {
                            }
                        }
                        if (out != null) break
                    }
                    try {
                        Thread.sleep(120L)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
            val result = out
            mainHandler.post { callback(result) }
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
            set = choice.set,
            bossAuto = Prefs.isBossAutoMoveEnabled(prefs),
            bossMoveMs = Prefs.bossMoveMs(prefs),
            bossVisible = bossVisible,
            accessibilityReady = AutoMoveAccessibilityService.isRunning(),
            presetAuto = Prefs.isBossPresetAutoEnabled(prefs),
            lastBossName = Prefs.lastBossName(prefs),
            crumbsAuto = Prefs.isCrumbsAutoCollectEnabled(prefs),
            crumbsLast = Prefs.lastCrumbsCollect(prefs),
            crumbsIntervalMin = Prefs.crumbsIntervalMin(prefs),
            crumbsBusy = crumbsRunning
        )
        view.render(model)
    }
}
