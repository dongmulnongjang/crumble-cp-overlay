package com.chunseongjun.crumbleoverlay

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToLong

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var data: CrumbleData

    private lateinit var tvPermission: TextView
    private lateinit var tvRunning: TextView
    private lateinit var tvSeason: TextView
    private lateinit var tvStage: TextView
    private lateinit var tvDetected: TextView
    private lateinit var tvTestResult: TextView
    private lateinit var etTestCp: EditText
    private lateinit var rgMode: RadioGroup
    private lateinit var btnAuto: Button
    private lateinit var tvAccessibility: TextView
    private lateinit var switchBossAuto: SwitchCompat
    private lateinit var tvBossMs: TextView

    private val captureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val resultData = result.data
        if (result.resultCode == Activity.RESULT_OK && resultData != null) {
            val intent = Intent(this, OverlayService::class.java).apply {
                action = OverlayService.ACTION_START
                putExtra(OverlayService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(OverlayService.EXTRA_RESULT_DATA, resultData)
            }
            ContextCompat.startForegroundService(this, intent)
            Toast.makeText(this, "화면 인식을 시작했어요. 게임을 켜 보세요!", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "화면 인식이 취소됐어요.", Toast.LENGTH_SHORT).show()
        }
        updateUi()
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        // 알림 권한을 허용하지 않아도 화면 인식은 그대로 진행한다.
        launchCapture()
    }

    private val modeListener = RadioGroup.OnCheckedChangeListener { _, checkedId ->
        val newMode =
            if (checkedId == R.id.rbMain) CpCalculator.MODE_MAIN else CpCalculator.MODE_RIFT
        prefs.edit().putString(Prefs.KEY_MODE, newMode).apply()
        updateUi()
    }

    private val bossSwitchListener = CompoundButton.OnCheckedChangeListener { _, checked ->
        prefs.edit().putBoolean(Prefs.KEY_BOSS_AUTO, checked).apply()
        if (checked && !AutoMoveAccessibilityService.isEnabledInSettings(this)) {
            Toast.makeText(
                this,
                "접근성 서비스에서 '크럼블 보스 자동 이동'을 켜 주세요. 설정 화면으로 이동합니다.",
                Toast.LENGTH_LONG
            ).show()
            openAccessibilitySettings()
        }
        updateUi()
    }

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        updateUi()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = Prefs.get(this)
        data = DataRepository.load(this)

        tvPermission = findViewById(R.id.tvPermission)
        tvRunning = findViewById(R.id.tvRunning)
        tvSeason = findViewById(R.id.tvSeason)
        tvStage = findViewById(R.id.tvStage)
        tvDetected = findViewById(R.id.tvDetected)
        tvTestResult = findViewById(R.id.tvTestResult)
        etTestCp = findViewById(R.id.etTestCp)
        rgMode = findViewById(R.id.rgMode)
        btnAuto = findViewById(R.id.btnAuto)
        tvAccessibility = findViewById(R.id.tvAccessibility)
        switchBossAuto = findViewById(R.id.switchBossAuto)
        tvBossMs = findViewById(R.id.tvBossMs)

        findViewById<Button>(R.id.btnPermission).setOnClickListener { openOverlaySettings() }
        findViewById<Button>(R.id.btnStart).setOnClickListener { onStartClicked() }
        findViewById<Button>(R.id.btnStop).setOnClickListener { stopOverlay() }
        findViewById<Button>(R.id.btnStageMinus).setOnClickListener { stepStage(-1) }
        findViewById<Button>(R.id.btnStagePlus).setOnClickListener { stepStage(1) }
        findViewById<Button>(R.id.btnCalc).setOnClickListener { runManualTest() }
        btnAuto.setOnClickListener {
            prefs.edit().putInt(Prefs.KEY_MANUAL_RIFT, -1).apply()
            updateUi()
        }

        findViewById<Button>(R.id.btnAccessibility).setOnClickListener { openAccessibilitySettings() }
        findViewById<Button>(R.id.btnBossMinus).setOnClickListener {
            stepBossMove(-Prefs.STEP_BOSS_MOVE_MS)
        }
        findViewById<Button>(R.id.btnBossPlus).setOnClickListener {
            stepBossMove(Prefs.STEP_BOSS_MOVE_MS)
        }
        findViewById<Button>(R.id.btnBossTest).setOnClickListener { runBossMoveTest() }
        switchBossAuto.setOnCheckedChangeListener(bossSwitchListener)

        rgMode.setOnCheckedChangeListener(modeListener)
    }

    override fun onStart() {
        super.onStart()
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        updateUi()
    }

    override fun onStop() {
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        super.onStop()
    }

    private fun openOverlaySettings() {
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } catch (t: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
            } catch (t2: Throwable) {
                Toast.makeText(
                    this,
                    "설정 화면을 열지 못했어요. 설정 > 앱 > 다른 앱 위에 표시에서 허용해 주세요.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (t: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (t2: Throwable) {
                Toast.makeText(
                    this,
                    "설정 > 접근성 > 설치된 서비스에서 '크럼블 보스 자동 이동'을 켜 주세요.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun stepBossMove(deltaMs: Long) {
        Prefs.setBossMoveMs(prefs, Prefs.bossMoveMs(prefs) + deltaMs)
        updateUi()
    }

    private fun runBossMoveTest() {
        if (!AutoMoveAccessibilityService.isRunning()) {
            Toast.makeText(
                this,
                "먼저 '접근성 서비스 허용'으로 서비스를 켜 주세요.",
                Toast.LENGTH_LONG
            ).show()
            if (!AutoMoveAccessibilityService.isEnabledInSettings(this)) {
                openAccessibilitySettings()
            }
            return
        }
        val ms = Prefs.bossMoveMs(prefs)
        val ok = AutoMoveAccessibilityService.swipeRight(ms)
        Toast.makeText(
            this,
            if (ok) "테스트 이동: 화면 가운데 → 오른쪽, " + Prefs.formatBossMoveSeconds(ms)
            else "테스트 이동을 실행하지 못했어요. 접근성 서비스를 껐다 켜 보세요.",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun onStartClicked() {
        if (prefs.getBoolean(Prefs.KEY_RUNNING, false)) {
            Toast.makeText(this, "이미 실행 중이에요.", Toast.LENGTH_SHORT).show()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "먼저 1단계 '다른 앱 위에 표시 허용'을 켜 주세요.", Toast.LENGTH_LONG).show()
            openOverlaySettings()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            launchCapture()
        }
    }

    private fun launchCapture() {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        try {
            captureLauncher.launch(mpm.createScreenCaptureIntent())
        } catch (t: Throwable) {
            Toast.makeText(this, "화면 인식 창을 열지 못했어요: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun stopOverlay() {
        stopService(Intent(this, OverlayService::class.java))
        prefs.edit().putBoolean(Prefs.KEY_RUNNING, false).apply()
        updateUi()
    }

    private fun stepStage(delta: Int) {
        val m = Prefs.mode(prefs)
        if (m == CpCalculator.MODE_MAIN) {
            val maxIdx = data.main.cp.size.coerceAtLeast(1)
            val cur = Prefs.mainStage(prefs).coerceIn(1, maxIdx)
            val next = (cur + delta).coerceIn(1, maxIdx)
            prefs.edit().putInt(Prefs.KEY_MAIN_STAGE, next).apply()
        } else {
            val manual = Prefs.manualRiftStage(prefs)
            val last = prefs.getInt(Prefs.KEY_LAST_RIFT_STAGE, 0)
            val base = when {
                manual >= 1 -> manual
                last in 1..100 -> last
                else -> 17
            }
            val next = (base + delta).coerceIn(1, CpCalculator.RIFT_MAX_STAGE)
            prefs.edit().putInt(Prefs.KEY_MANUAL_RIFT, next).apply()
        }
        updateUi()
    }

    private fun runManualTest() {
        val text = etTestCp.text.toString().trim()
        if (text.isEmpty()) {
            tvTestResult.text = "예: 1T 17G 260M 264K 처럼 적어 주세요."
            return
        }
        val cp = CpParser.parseCp(text)
        if (cp == null) {
            tvTestResult.text = "숫자를 읽지 못했어요. 예: 1T 17G 260M 264K"
            return
        }
        val now = System.currentTimeMillis()
        val choice = CpCalculator.resolve(
            data,
            now,
            Prefs.mode(prefs),
            Prefs.manualRiftStage(prefs),
            prefs.getInt(Prefs.KEY_LAST_RIFT_STAGE, 0),
            Prefs.mainStage(prefs)
        )
        val cut = choice.cut
        if (cut == null) {
            tvTestResult.text = "단계가 정해지지 않았어요. 단계를 고르거나 게임 화면을 읽게 해 주세요."
            return
        }
        val cpLong = cp.roundToLong()
        val result = CpCalculator.calculate(cp, cut, choice.dmg, choice.floor)
        val prefix = if (choice.mode == CpCalculator.MODE_MAIN) {
            "일반 ${choice.label}"
        } else {
            "이면 ${choice.label}"
        }
        val sb = StringBuilder()
        sb.append(prefix).append(" 기준\n")
        sb.append("내 투력: ").append(CpParser.formatPower(cpLong))
            .append(" (").append(CpParser.formatNumber(cpLong)).append(")\n")
        sb.append("컷: ").append(CpParser.formatPower(cut))
            .append(" (").append(CpParser.formatNumber(cut)).append(")\n")
        sb.append("컷 대비 ").append(CpParser.formatPercent1(result.ratioPct))
            .append("% → 피해 ").append(result.damagePct).append("%")
        val nextRatio = result.nextRatio
        val nextDamage = result.nextDamage
        val gap = result.gapToNext
        if (nextRatio != null && nextDamage != null && gap != null) {
            sb.append("\n다음 ").append(nextDamage).append("%까지 ")
                .append(CpParser.formatPower(gap)).append(" 부족")
            sb.append(" (컷의 ").append(CpParser.formatPercent1(nextRatio * 100.0)).append("%)")
        } else {
            sb.append("\n최고 배율 120% 달성!")
        }
        tvTestResult.text = sb.toString()
    }

    private fun updateUi() {
        val overlayOk = Settings.canDrawOverlays(this)
        if (overlayOk) {
            tvPermission.text = "✅ 다른 앱 위에 표시: 허용됨"
            tvPermission.setTextColor(0xFF4ADE80.toInt())
        } else {
            tvPermission.text = "❌ 다른 앱 위에 표시: 아직 허용 안 됨"
            tvPermission.setTextColor(0xFFF87171.toInt())
        }

        val running = prefs.getBoolean(Prefs.KEY_RUNNING, false)
        if (running) {
            tvRunning.text = "🟢 화면 인식: 실행 중"
            tvRunning.setTextColor(0xFF4ADE80.toInt())
        } else {
            val status = prefs.getString(Prefs.KEY_STATUS, "") ?: ""
            tvRunning.text = if (status.isNotEmpty()) "⚪ 화면 인식: 꺼짐\n$status" else "⚪ 화면 인식: 꺼짐"
            tvRunning.setTextColor(0xFF94A3B8.toInt())
        }

        val now = System.currentTimeMillis()
        val df = SimpleDateFormat("M월 d일", Locale.KOREA)
        val cur = CpCalculator.currentSeason(data.rift, now)
        val next = CpCalculator.nextSeason(data.rift, now)
        val activeSet = CpCalculator.activeRiftSet(data.rift, now)
        val seasonSb = StringBuilder()
        if (cur != null) {
            seasonSb.append("지금 시즌 ").append(cur.no).append(" (세트 ").append(cur.set).append(") · ")
                .append(df.format(Date(cur.startMs))).append(" ~ ").append(df.format(Date(cur.endMs)))
        } else {
            seasonSb.append("진행 중인 시즌 없음 · 세트 ").append(activeSet).append(" 기준")
        }
        if (next != null) {
            seasonSb.append("\n다음: 시즌 ").append(next.no)
                .append(" (").append(df.format(Date(next.startMs))).append("부터, 세트 ")
                .append(next.set).append(")")
        }
        tvSeason.text = seasonSb.toString()

        val m = Prefs.mode(prefs)
        rgMode.setOnCheckedChangeListener(null)
        rgMode.check(if (m == CpCalculator.MODE_MAIN) R.id.rbMain else R.id.rbRift)
        rgMode.setOnCheckedChangeListener(modeListener)

        val manualRift = Prefs.manualRiftStage(prefs)
        val lastRift = prefs.getInt(Prefs.KEY_LAST_RIFT_STAGE, 0)
        val mainIdx = Prefs.mainStage(prefs)
        val choice = CpCalculator.resolve(data, now, m, manualRift, lastRift, mainIdx)
        tvStage.text = when {
            m == CpCalculator.MODE_MAIN -> "일반 ${choice.label}"
            manualRift >= 1 -> "${choice.label} (수동)"
            choice.index > 0 -> "${choice.label} (자동)"
            else -> "단계 인식 중…"
        }
        btnAuto.visibility =
            if (m == CpCalculator.MODE_RIFT && manualRift >= 1) View.VISIBLE else View.GONE

        val lastCp = prefs.getLong(Prefs.KEY_LAST_CP, 0L)
        val det = StringBuilder()
        if (lastCp > 0L) {
            det.append("화면에서 읽은 투력: ").append(CpParser.formatPower(lastCp))
        } else {
            det.append("화면에서 읽은 투력: 아직 없음")
        }
        if (lastRift in 1..100) {
            det.append("\n화면에서 읽은 단계: 차원의 이면 ").append(lastRift).append("단계")
        } else {
            det.append("\n화면에서 읽은 단계: 아직 없음")
        }
        val currentCut = choice.cut
        if (lastCp > 0L && currentCut != null) {
            val calc = CpCalculator.calculate(
                lastCp.toDouble(),
                currentCut,
                choice.dmg,
                choice.floor
            )
            det.append("\n→ 현재 선택 기준 ")
                .append(CpParser.formatPercent1(calc.ratioPct))
                .append("% · 피해 ").append(calc.damagePct).append("%")
        }
        tvDetected.text = det.toString()

        // ---- 보스 밀착 이동 카드 ----
        val accReady = AutoMoveAccessibilityService.isRunning()
        val accEnabled = AutoMoveAccessibilityService.isEnabledInSettings(this)
        when {
            accReady -> {
                tvAccessibility.text = "✅ 접근성 서비스: 허용됨 (자동 이동 준비 완료)"
                tvAccessibility.setTextColor(0xFF4ADE80.toInt())
            }
            accEnabled -> {
                tvAccessibility.text = "🟡 접근성 서비스: 허용됨 (연결 중…)"
                tvAccessibility.setTextColor(0xFFFBBF24.toInt())
            }
            else -> {
                tvAccessibility.text = "❌ 접근성 서비스: 아직 허용 안 됨"
                tvAccessibility.setTextColor(0xFFF87171.toInt())
            }
        }
        switchBossAuto.setOnCheckedChangeListener(null)
        switchBossAuto.isChecked = Prefs.isBossAutoMoveEnabled(prefs)
        switchBossAuto.setOnCheckedChangeListener(bossSwitchListener)
        tvBossMs.text = "이동 시간: " + Prefs.formatBossMoveSeconds(Prefs.bossMoveMs(prefs))
    }
}
