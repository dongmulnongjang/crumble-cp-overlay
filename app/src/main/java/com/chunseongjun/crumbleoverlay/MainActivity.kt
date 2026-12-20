package com.chunseongjun.crumbleoverlay

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Point
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Spinner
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
    // v7.7: 권한 설정 1단계 → 2단계 → 3단계 카드
    private lateinit var tvStep1Badge: TextView
    private lateinit var tvStep2Badge: TextView
    private lateinit var tvStep3Badge: TextView
    private lateinit var btnStep2Details: Button
    private lateinit var tvStage: TextView
    private lateinit var tvDetected: TextView
    private lateinit var tvTestResult: TextView
    private lateinit var etTestCp: EditText
    private lateinit var rgMode: RadioGroup
    private lateinit var btnAuto: Button
    private lateinit var tvAccessibility: TextView
    private lateinit var switchBossAuto: SwitchCompat
    private lateinit var tvBossMs: TextView

    // 보스별 프리셋 자동 전환 카드
    private lateinit var switchBossPresetAuto: SwitchCompat
    private lateinit var tvLastBossName: TextView
    private lateinit var etBossKeyword: EditText
    private lateinit var spBossPreset: Spinner
    private lateinit var btnUseLastBoss: Button
    private lateinit var btnAddBossRule: Button
    private lateinit var llBossRules: LinearLayout
    private lateinit var tvBossRulesEmpty: TextView
    private lateinit var spPresetTest: Spinner
    private lateinit var btnPresetTest: Button
    private var lastRulesSignature: String = ""

    // 부스러기 쟁탈전 자동 수거 카드
    private lateinit var switchCrumbsAuto: SwitchCompat
    private lateinit var spCrumbsInterval: Spinner
    private lateinit var tvLastCrumbsCollect: TextView
    private lateinit var btnCrumbsTest: Button
    private var updatingCrumbsUi = false

    // 부스러기 쟁탈전 밤새 풀자동 (v4) 카드
    private lateinit var switchCrumbsFullAuto: SwitchCompat
    private lateinit var spCrumbsStrongHours: Spinner
    private lateinit var switchCrumbsAutoHire: SwitchCompat
    private lateinit var switchCrumbsAutoUnlock: SwitchCompat
    private lateinit var switchCrumbsAutoReplace: SwitchCompat
    private lateinit var switchCrumbsAutoRefresh: SwitchCompat
    private lateinit var switchCrumbsChainPt: SwitchCompat
    private lateinit var tvCrumbsFullStatus: TextView
    private lateinit var btnCrumbsUnlockTest: Button
    private lateinit var btnCrumbsFullStop: Button
    private var updatingFullUi = false

    // 아르바이트 자동화 (v5) 카드
    private lateinit var switchPartTimeAuto: SwitchCompat
    private lateinit var tvPartTimeStatus: TextView
    private lateinit var btnPartTimeTest: Button

    // 아레나 자동 도전 (v5) 카드
    private lateinit var switchArenaAuto: SwitchCompat
    private lateinit var switchArenaUseDiamond: SwitchCompat
    private lateinit var spArenaMaxRefresh: Spinner
    private lateinit var tvArenaStatus: TextView
    private lateinit var btnArenaStop: Button
    private var updatingArenaUi = false

    // 길드 토벌전 자동 재도전 (v7.3 · v7.6 점수 기록 · v7.7 회차별 기록) 카드
    private lateinit var switchGuildRaidAuto: SwitchCompat
    private lateinit var tvGuildRaidStatus: TextView
    private lateinit var btnGuildRaidStop: Button
    private lateinit var btnGuildRaidResetStats: Button
    private lateinit var btnGuildRaidCopyStats: Button
    private lateinit var svGuildRaidHistory: ScrollView
    private lateinit var tvGuildRaidHistory: TextView

    // 쿠키 레벨 백업 · 1~40위 세팅 · 던전 자동 · 원래 레벨 복구 (v6) 카드
    private lateinit var switchCrumbleDungeonAuto: SwitchCompat
    private lateinit var tvCookieRankStatus: TextView
    private lateinit var btnCookieBackup: Button
    private lateinit var btnCookieApplyRank: Button
    private lateinit var btnCrumbleFullCourse: Button
    private lateinit var btnCookieRestore: Button
    private lateinit var btnCookieStop: Button

    // 기기 화면 비율 프로필 카드 (v7 · 폰 9:19.3 / 갤탭 S7 FE 10:16)
    private lateinit var spDeviceProfile: Spinner
    private lateinit var tvDeviceProfileInfo: TextView
    private var updatingDeviceUi = false

    // 진단 로그 카드 (v7.2)
    private lateinit var tvDiagLog: TextView
    private lateinit var svDiagLog: ScrollView
    private lateinit var btnDiagCopy: Button
    private lateinit var btnDiagClear: Button
    private var lastDiagText: String = ""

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
                "접근성 서비스에서 '동물농장 편해져라 얍'을 켜 주세요. 설정 화면으로 이동합니다.",
                Toast.LENGTH_LONG
            ).show()
            openAccessibilitySettings()
        }
        updateUi()
    }

    private val bossPresetSwitchListener = CompoundButton.OnCheckedChangeListener { _, checked ->
        prefs.edit().putBoolean(Prefs.KEY_BOSS_PRESET_AUTO, checked).apply()
        if (checked && !AutoMoveAccessibilityService.isEnabledInSettings(this)) {
            Toast.makeText(
                this,
                "접근성 서비스에서 '동물농장 편해져라 얍'을 켜 주세요. 설정 화면으로 이동합니다.",
                Toast.LENGTH_LONG
            ).show()
            openAccessibilitySettings()
        }
        updateUi()
    }

    private val crumbsSwitchListener = CompoundButton.OnCheckedChangeListener { _, checked ->
        prefs.edit().putBoolean(Prefs.KEY_CRUMBS_AUTO_COLLECT, checked).apply()
        if (checked && !AutoMoveAccessibilityService.isEnabledInSettings(this)) {
            Toast.makeText(
                this,
                "접근성 서비스에서 '동물농장 편해져라 얍'을 켜 주세요. 설정 화면으로 이동합니다.",
                Toast.LENGTH_LONG
            ).show()
            openAccessibilitySettings()
        }
        updateUi()
    }

    private val crumbsFullSwitchListener = CompoundButton.OnCheckedChangeListener { _, checked ->
        prefs.edit().putBoolean(Prefs.KEY_CRUMBS_FULL_AUTO, checked).apply()
        if (checked && !AutoMoveAccessibilityService.isEnabledInSettings(this)) {
            Toast.makeText(
                this,
                "접근성 서비스에서 '동물농장 편해져라 얍'을 켜 주세요. 설정 화면으로 이동합니다.",
                Toast.LENGTH_LONG
            ).show()
            openAccessibilitySettings()
        }
        updateUi()
    }

    private val crumbsAutoHireListener = CompoundButton.OnCheckedChangeListener { _, checked ->
        prefs.edit().putBoolean(Prefs.KEY_CRUMBS_AUTO_HIRE, checked).apply()
        updateUi()
    }

    private val crumbsAutoUnlockListener = CompoundButton.OnCheckedChangeListener { _, checked ->
        prefs.edit().putBoolean(Prefs.KEY_CRUMBS_AUTO_UNLOCK, checked).apply()
        updateUi()
    }

    private val crumbsAutoReplaceListener = CompoundButton.OnCheckedChangeListener { _, checked ->
        prefs.edit().putBoolean(Prefs.KEY_CRUMBS_AUTO_REPLACE, checked).apply()
        updateUi()
    }

    private val crumbsAutoRefreshListener = CompoundButton.OnCheckedChangeListener { _, checked ->
        prefs.edit().putBoolean(Prefs.KEY_CRUMBS_AUTO_REFRESH, checked).apply()
        updateUi()
    }

    /** v7.4: 풀자동 시 아르바이트 연계 (기본 ON) */
    private val crumbsChainPtListener = CompoundButton.OnCheckedChangeListener { _, checked ->
        Prefs.setCrumbsChainPartTimeEnabled(prefs, checked)
        updateUi()
    }

    private val partTimeSwitchListener = CompoundButton.OnCheckedChangeListener { _, checked ->
        prefs.edit().putBoolean(Prefs.KEY_PARTTIME_AUTO, checked).apply()
        if (checked && !AutoMoveAccessibilityService.isEnabledInSettings(this)) {
            Toast.makeText(
                this,
                "접근성 서비스에서 '동물농장 편해져라 얍'을 켜 주세요. 설정 화면으로 이동합니다.",
                Toast.LENGTH_LONG
            ).show()
            openAccessibilitySettings()
        }
        updateUi()
    }

    private val arenaSwitchListener = CompoundButton.OnCheckedChangeListener { _, checked ->
        prefs.edit().putBoolean(Prefs.KEY_ARENA_AUTO, checked).apply()
        if (checked && !AutoMoveAccessibilityService.isEnabledInSettings(this)) {
            Toast.makeText(
                this,
                "접근성 서비스에서 '동물농장 편해져라 얍'을 켜 주세요. 설정 화면으로 이동합니다.",
                Toast.LENGTH_LONG
            ).show()
            openAccessibilitySettings()
        }
        updateUi()
    }

    private val arenaDiamondListener = CompoundButton.OnCheckedChangeListener { _, checked ->
        prefs.edit().putBoolean(Prefs.KEY_ARENA_USE_DIAMOND, checked).apply()
        updateUi()
    }

    private val crumbleDungeonSwitchListener = CompoundButton.OnCheckedChangeListener { _, checked ->
        prefs.edit().putBoolean(Prefs.KEY_CRUMBLE_DUNGEON_AUTO, checked).apply()
        if (checked && !AutoMoveAccessibilityService.isEnabledInSettings(this)) {
            Toast.makeText(
                this,
                "접근성 서비스에서 '동물농장 편해져라 얍'을 켜 주세요. 설정 화면으로 이동합니다.",
                Toast.LENGTH_LONG
            ).show()
            openAccessibilitySettings()
        }
        updateUi()
    }

    private val guildRaidSwitchListener = CompoundButton.OnCheckedChangeListener { _, checked ->
        if (checked) Prefs.setGuildRaidCount(prefs, 0)   // 켜면 완료 횟수를 0부터 다시 셈
        Prefs.setGuildRaidEnabled(prefs, checked)
        if (checked && !AutoMoveAccessibilityService.isEnabledInSettings(this)) {
            Toast.makeText(
                this,
                "접근성 서비스에서 '동물농장 편해져라 얍'을 켜 주세요. 설정 화면으로 이동합니다.",
                Toast.LENGTH_LONG
            ).show()
            openAccessibilitySettings()
        }
        updateUi()
    }

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        runOnUiThread { updateUi() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = Prefs.get(this)
        data = DataRepository.load(this)

        tvPermission = findViewById(R.id.tvPermission)
        tvRunning = findViewById(R.id.tvRunning)
        tvSeason = findViewById(R.id.tvSeason)
        tvStep1Badge = findViewById(R.id.tvStep1Badge)
        tvStep2Badge = findViewById(R.id.tvStep2Badge)
        tvStep3Badge = findViewById(R.id.tvStep3Badge)
        btnStep2Details = findViewById(R.id.btnStep2Details)
        tvStage = findViewById(R.id.tvStage)
        tvDetected = findViewById(R.id.tvDetected)
        tvTestResult = findViewById(R.id.tvTestResult)
        etTestCp = findViewById(R.id.etTestCp)
        rgMode = findViewById(R.id.rgMode)
        btnAuto = findViewById(R.id.btnAuto)
        tvAccessibility = findViewById(R.id.tvAccessibility)
        switchBossAuto = findViewById(R.id.switchBossAuto)
        tvBossMs = findViewById(R.id.tvBossMs)

        switchBossPresetAuto = findViewById(R.id.switchBossPresetAuto)
        tvLastBossName = findViewById(R.id.tvLastBossName)
        etBossKeyword = findViewById(R.id.etBossKeyword)
        spBossPreset = findViewById(R.id.spBossPreset)
        btnUseLastBoss = findViewById(R.id.btnUseLastBoss)
        btnAddBossRule = findViewById(R.id.btnAddBossRule)
        llBossRules = findViewById(R.id.llBossRules)
        tvBossRulesEmpty = findViewById(R.id.tvBossRulesEmpty)
        spPresetTest = findViewById(R.id.spPresetTest)
        btnPresetTest = findViewById(R.id.btnPresetTest)

        // 부스러기 쟁탈전 자동 수거 카드
        switchCrumbsAuto = findViewById(R.id.switchCrumbsAuto)
        spCrumbsInterval = findViewById(R.id.spCrumbsInterval)
        tvLastCrumbsCollect = findViewById(R.id.tvLastCrumbsCollect)
        btnCrumbsTest = findViewById(R.id.btnCrumbsTest)

        // 부스러기 쟁탈전 밤새 풀자동 (v4) 카드
        switchCrumbsFullAuto = findViewById(R.id.switchCrumbsFullAuto)
        spCrumbsStrongHours = findViewById(R.id.spCrumbsStrongHours)
        switchCrumbsAutoHire = findViewById(R.id.switchCrumbsAutoHire)
        switchCrumbsAutoUnlock = findViewById(R.id.switchCrumbsAutoUnlock)
        switchCrumbsAutoReplace = findViewById(R.id.switchCrumbsAutoReplace)
        switchCrumbsAutoRefresh = findViewById(R.id.switchCrumbsAutoRefresh)
        switchCrumbsChainPt = findViewById(R.id.switchCrumbsChainPt)
        tvCrumbsFullStatus = findViewById(R.id.tvCrumbsFullStatus)
        btnCrumbsUnlockTest = findViewById(R.id.btnCrumbsUnlockTest)
        btnCrumbsFullStop = findViewById(R.id.btnCrumbsFullStop)

        // 아르바이트 자동화 (v5) 카드
        switchPartTimeAuto = findViewById(R.id.switchPartTimeAuto)
        tvPartTimeStatus = findViewById(R.id.tvPartTimeStatus)
        btnPartTimeTest = findViewById(R.id.btnPartTimeTest)

        // 아레나 자동 도전 (v5) 카드
        switchArenaAuto = findViewById(R.id.switchArenaAuto)
        switchArenaUseDiamond = findViewById(R.id.switchArenaUseDiamond)
        spArenaMaxRefresh = findViewById(R.id.spArenaMaxRefresh)
        tvArenaStatus = findViewById(R.id.tvArenaStatus)
        btnArenaStop = findViewById(R.id.btnArenaStop)

        // 길드 토벌전 자동 재도전 (v7.3 · v7.6 점수 기록 · v7.7 회차별 기록) 카드
        switchGuildRaidAuto = findViewById(R.id.switchGuildRaidAuto)
        tvGuildRaidStatus = findViewById(R.id.tvGuildRaidStatus)
        btnGuildRaidStop = findViewById(R.id.btnGuildRaidStop)
        btnGuildRaidResetStats = findViewById(R.id.btnGuildRaidResetStats)
        btnGuildRaidCopyStats = findViewById(R.id.btnGuildRaidCopyStats)
        svGuildRaidHistory = findViewById(R.id.svGuildRaidHistory)
        tvGuildRaidHistory = findViewById(R.id.tvGuildRaidHistory)

        // 쿠키 레벨 백업 · 1~40위 세팅 · 던전 자동 · 원래 레벨 복구 (v6) 카드
        switchCrumbleDungeonAuto = findViewById(R.id.switchCrumbleDungeonAuto)
        tvCookieRankStatus = findViewById(R.id.tvCookieRankStatus)
        btnCookieBackup = findViewById(R.id.btnCookieBackup)
        btnCookieApplyRank = findViewById(R.id.btnCookieApplyRank)
        btnCrumbleFullCourse = findViewById(R.id.btnCrumbleFullCourse)
        btnCookieRestore = findViewById(R.id.btnCookieRestore)
        btnCookieStop = findViewById(R.id.btnCookieStop)

        // 기기 화면 비율 프로필 카드 (v7)
        spDeviceProfile = findViewById(R.id.spDeviceProfile)
        tvDeviceProfileInfo = findViewById(R.id.tvDeviceProfileInfo)

        // 진단 로그 카드 (v7.2)
        tvDiagLog = findViewById(R.id.tvDiagLog)
        svDiagLog = findViewById(R.id.svDiagLog)
        btnDiagCopy = findViewById(R.id.btnDiagCopy)
        btnDiagClear = findViewById(R.id.btnDiagClear)
        btnDiagCopy.setOnClickListener { onDiagCopyClicked() }
        btnDiagClear.setOnClickListener { onDiagClearClicked() }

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
        btnStep2Details.setOnClickListener { openAppDetailsSettings() }
        findViewById<Button>(R.id.btnBossMinus).setOnClickListener {
            stepBossMove(-Prefs.STEP_BOSS_MOVE_MS)
        }
        findViewById<Button>(R.id.btnBossPlus).setOnClickListener {
            stepBossMove(Prefs.STEP_BOSS_MOVE_MS)
        }
        findViewById<Button>(R.id.btnBossTest).setOnClickListener { runBossMoveTest() }
        switchBossAuto.setOnCheckedChangeListener(bossSwitchListener)

        // 프리셋 선택 스피너: "프리셋 1" ~ "프리셋 7"
        spBossPreset.adapter = buildPresetAdapter()
        spPresetTest.adapter = buildPresetAdapter()
        switchBossPresetAuto.setOnCheckedChangeListener(bossPresetSwitchListener)
        btnAddBossRule.setOnClickListener { onAddBossRuleClicked() }
        btnUseLastBoss.setOnClickListener { onUseLastBossClicked() }
        btnPresetTest.setOnClickListener { runPresetTest() }

        // 부스러기 쟁탈전 자동 수거
        switchCrumbsAuto.setOnCheckedChangeListener(crumbsSwitchListener)
        spCrumbsInterval.adapter = buildCrumbsIntervalAdapter()
        spCrumbsInterval.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (updatingCrumbsUi) return
                val minutes = Prefs.CRUMBS_INTERVAL_CHOICES.getOrElse(position) {
                    Prefs.DEFAULT_CRUMBS_INTERVAL_MIN
                }
                Prefs.setCrumbsIntervalMin(prefs, minutes)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {
            }
        }
        btnCrumbsTest.setOnClickListener { runCrumbsTest() }

        // 부스러기 쟁탈전 밤새 풀자동 (v4)
        switchCrumbsFullAuto.setOnCheckedChangeListener(crumbsFullSwitchListener)
        switchCrumbsAutoHire.setOnCheckedChangeListener(crumbsAutoHireListener)
        switchCrumbsAutoUnlock.setOnCheckedChangeListener(crumbsAutoUnlockListener)
        switchCrumbsAutoReplace.setOnCheckedChangeListener(crumbsAutoReplaceListener)
        switchCrumbsAutoRefresh.setOnCheckedChangeListener(crumbsAutoRefreshListener)
        switchCrumbsChainPt.setOnCheckedChangeListener(crumbsChainPtListener)
        spCrumbsStrongHours.adapter = buildStrongHoursAdapter()
        spCrumbsStrongHours.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (updatingFullUi) return
                val hours = Prefs.CRUMBS_STRONG_HOUR_CHOICES.getOrElse(position) {
                    Prefs.DEFAULT_CRUMBS_STRONG_HOURS
                }
                Prefs.setCrumbsStrongHours(prefs, hours)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {
            }
        }
        btnCrumbsUnlockTest.setOnClickListener { runCrumbsFullTest() }
        btnCrumbsFullStop.setOnClickListener { stopCrumbsFull() }

        // 아르바이트 자동화 (v5)
        switchPartTimeAuto.setOnCheckedChangeListener(partTimeSwitchListener)
        btnPartTimeTest.setOnClickListener { runPartTimeTest() }

        // 아레나 자동 도전 (v5)
        switchArenaAuto.setOnCheckedChangeListener(arenaSwitchListener)
        switchArenaUseDiamond.setOnCheckedChangeListener(arenaDiamondListener)
        spArenaMaxRefresh.adapter = buildArenaMaxRefreshAdapter()
        spArenaMaxRefresh.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (updatingArenaUi) return
                val value = Prefs.ARENA_MAX_REFRESH_CHOICES.getOrElse(position) {
                    Prefs.DEFAULT_ARENA_MAX_REFRESH
                }
                Prefs.setArenaMaxRefresh(prefs, value)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {
            }
        }
        btnArenaStop.setOnClickListener { stopArena() }

        // 길드 토벌전 자동 재도전 (v7.3)
        switchGuildRaidAuto.setOnCheckedChangeListener(guildRaidSwitchListener)
        btnGuildRaidStop.setOnClickListener { stopGuildRaid() }
        btnGuildRaidResetStats.setOnClickListener { resetGuildRaidScoreStats() }
        btnGuildRaidCopyStats.setOnClickListener { onGuildRaidCopyStatsClicked() }

        // 쿠키 레벨 백업 · 1~40위 세팅 · 던전 자동 · 원래 레벨 복구 (v6)
        switchCrumbleDungeonAuto.setOnCheckedChangeListener(crumbleDungeonSwitchListener)
        btnCookieBackup.setOnClickListener {
            runVdAction(
                OverlayService.ACTION_COOKIE_BACKUP,
                "① 레벨 백업",
                "쿠키 상세 화면에서 시작해요. > 화살표로 넘기며 이름·레벨·공격력을 저장해요."
            )
        }
        btnCookieApplyRank.setOnClickListener {
            if (Prefs.cookieRankBackupCount(prefs) <= 0) {
                Toast.makeText(this, "먼저 ① 현재 레벨 백업을 실행해 주세요.", Toast.LENGTH_LONG).show()
            } else {
                runVdAction(
                    OverlayService.ACTION_COOKIE_APPLY_RANK,
                    "② 1~40위 세팅",
                    "쿠키 상세 화면에서 시작해요. 순위별로 Lv.1 초기화 후 이전 순위보다 낮게 레벨을 올려요."
                )
            }
        }
        btnCrumbleFullCourse.setOnClickListener {
            runVdAction(
                OverlayService.ACTION_CRUMBLE_FULL,
                "④ 원클릭 풀코스",
                "① 백업 → ② 세팅 → ③ 던전 → ⑤ 복구 순서로 진행해요. 쿠키 상세 화면에서 시작해 주세요."
            )
        }
        btnCookieRestore.setOnClickListener {
            if (Prefs.cookieRankBackupCount(prefs) <= 0) {
                Toast.makeText(this, "먼저 ① 현재 레벨 백업을 실행해 주세요.", Toast.LENGTH_LONG).show()
            } else {
                runVdAction(
                    OverlayService.ACTION_COOKIE_RESTORE,
                    "⑤ 원래 레벨로 복구",
                    "백업해 둔 원래 레벨로 쿠키를 한 마리씩 되돌려요."
                )
            }
        }
        btnCookieStop.setOnClickListener { stopVd() }

        // 기기 화면 비율 프로필 (v7): 자동 감지 (폰 / 갤탭 S7 FE) · 폰 · 태블릿
        val profileAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            ScreenProfile.SELECTION_LABELS
        )
        profileAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spDeviceProfile.adapter = profileAdapter
        spDeviceProfile.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (updatingDeviceUi) return
                Prefs.setDeviceProfile(prefs, ScreenProfile.selectionAt(position))
                updateUi()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {
            }
        }

        rgMode.setOnCheckedChangeListener(modeListener)
    }

    override fun onStart() {
        super.onStart()
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        updateUi()
    }

    /** v7.7: 설정 화면에서 돌아오면 1단계·2단계·3단계 배지를 바로 갱신한다 */
    override fun onResume() {
        super.onResume()
        if (::prefs.isInitialized) updateUi()
    }

    override fun onStop() {
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        super.onStop()
    }

    private fun buildPresetAdapter(): ArrayAdapter<String> {
        val labels = ArrayList<String>()
        for (k in Prefs.PRESET_MIN..Prefs.PRESET_MAX) labels.add("프리셋 $k")
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        return adapter
    }

    private fun buildCrumbsIntervalAdapter(): ArrayAdapter<String> {
        val labels = ArrayList<String>()
        for (m in Prefs.CRUMBS_INTERVAL_CHOICES) labels.add(m.toString() + "분")
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        return adapter
    }

    private fun buildStrongHoursAdapter(): ArrayAdapter<String> {
        val labels = ArrayList<String>()
        for (h in Prefs.CRUMBS_STRONG_HOUR_CHOICES) {
            labels.add(if (h <= 0) "공격 안 함" else h.toString() + "시간 이상")
        }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        return adapter
    }

    private fun buildArenaMaxRefreshAdapter(): ArrayAdapter<String> {
        val labels = ArrayList<String>()
        for (v in Prefs.ARENA_MAX_REFRESH_CHOICES) {
            labels.add(if (v <= 0) "무제한" else v.toString() + "회")
        }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        return adapter
    }
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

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
                    "설정 > 접근성 > 설치된 서비스에서 '동물농장 편해져라 얍'을 켜 주세요.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    /** v7.7: 2단계 · 제한된 설정 허용을 위해 이 앱의 '앱 정보' 화면을 연다 (APK 설치 시에만 필요) */
    private fun openAppDetailsSettings() {
        try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            Toast.makeText(
                this,
                "앱 정보 화면 오른쪽 위 ⋮ → '제한된 설정 허용'을 눌러 주세요.",
                Toast.LENGTH_LONG
            ).show()
        } catch (t: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS))
            } catch (t2: Throwable) {
                try {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                } catch (t3: Throwable) {
                    Toast.makeText(
                        this,
                        "설정 > 앱 > 동물농장 편해져라 얍 > 오른쪽 위 ⋮ > 제한된 설정 허용을 눌러 주세요.",
                        Toast.LENGTH_LONG
                    ).show()
                }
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

    // ---------------------------------------------------------------------
    // 보스별 프리셋 자동 전환
    // ---------------------------------------------------------------------

    private fun onUseLastBossClicked() {
        val last = Prefs.lastBossName(prefs)
        if (last.isEmpty()) {
            Toast.makeText(
                this,
                "아직 감지된 보스 이름이 없어요. 게임에서 보스가 나오면 이름을 자동으로 읽어요.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        etBossKeyword.setText(last)
        etBossKeyword.setSelection(etBossKeyword.text.length)
        Toast.makeText(this, "방금 감지된 보스 이름을 넣었어요: $last", Toast.LENGTH_SHORT).show()
    }

    private fun onAddBossRuleClicked() {
        val keyword = Prefs.cleanBossName(etBossKeyword.text.toString())
        if (keyword.isEmpty()) {
            Toast.makeText(this, "보스 이름 일부를 먼저 적어 주세요. (예: 늑대)", Toast.LENGTH_LONG).show()
            return
        }
        val preset = spBossPreset.selectedItemPosition + Prefs.PRESET_MIN
        val rules = Prefs.getBossRules(prefs).toMutableList()
        val key = Prefs.normalizeBossKey(keyword)
        val existing = rules.indexOfFirst { Prefs.normalizeBossKey(it.keyword) == key }
        if (existing >= 0) {
            rules[existing] = BossRule(rules[existing].keyword, preset)
        } else {
            rules.add(BossRule(keyword, preset))
        }
        Prefs.saveBossRules(prefs, rules)
        etBossKeyword.setText("")
        Toast.makeText(this, "규칙 저장: '$keyword' → 프리셋 $preset", Toast.LENGTH_SHORT).show()
        updateUi()
    }

    private fun removeBossRule(index: Int) {
        val rules = Prefs.getBossRules(prefs).toMutableList()
        if (index !in rules.indices) return
        val removed = rules.removeAt(index)
        Prefs.saveBossRules(prefs, rules)
        Toast.makeText(this, "규칙 삭제: '${removed.keyword}'", Toast.LENGTH_SHORT).show()
        updateUi()
    }

    private fun runPresetTest() {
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
        val preset = spPresetTest.selectedItemPosition + Prefs.PRESET_MIN
        val started = AutoMoveAccessibilityService.switchPresetSequence(preset)
        Toast.makeText(
            this,
            if (started) "프리셋 $preset 전환 테스트: 쿠키 → 프리셋 → 프리셋 $preset → 닫기 (약 2초)"
            else "이미 프리셋 전환이 실행 중이에요.",
            Toast.LENGTH_LONG
        ).show()
    }

    // ---------------------------------------------------------------------
    // 부스러기 쟁탈전 자동 수거
    // ---------------------------------------------------------------------

    private fun runCrumbsTest() {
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
        if (!prefs.getBoolean(Prefs.KEY_RUNNING, false)) {
            Toast.makeText(
                this,
                "먼저 '화면 인식 시작' 버튼을 눌러 주세요.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        try {
            val intent = Intent(this, OverlayService::class.java).apply {
                action = OverlayService.ACTION_CRUMBS_TEST
            }
            startService(intent)
            Toast.makeText(
                this,
                "쟁탈전 수거 테스트를 시작했어요. 의뢰 지도 화면이면 돈 아이콘을 1번 눌러 일괄 수거해요.",
                Toast.LENGTH_LONG
            ).show()
        } catch (t: Throwable) {
            Toast.makeText(this, "테스트를 시작하지 못했어요: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    // ---------------------------------------------------------------------
    // 부스러기 쟁탈전 밤새 풀자동 (v4)
    // ---------------------------------------------------------------------

    private fun runCrumbsFullTest() {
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
        if (!prefs.getBoolean(Prefs.KEY_RUNNING, false)) {
            Toast.makeText(
                this,
                "먼저 '화면 인식 시작' 버튼을 눌러 주세요.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        try {
            val intent = Intent(this, OverlayService::class.java).apply {
                action = OverlayService.ACTION_CRUMBS_FULL_TEST
            }
            startService(intent)
            Toast.makeText(
                this,
                "풀자동 1회 테스트를 시작했어요. 의뢰 지도 화면에서 수거·봉인 해제·공격을 한 번 살펴봐요.",
                Toast.LENGTH_LONG
            ).show()
        } catch (t: Throwable) {
            Toast.makeText(this, "테스트를 시작하지 못했어요: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun stopCrumbsFull() {
        try {
            val intent = Intent(this, OverlayService::class.java).apply {
                action = OverlayService.ACTION_CRUMBS_FULL_STOP
            }
            startService(intent)
            Toast.makeText(this, "풀자동을 즉시 멈췄어요.", Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            Toast.makeText(this, "중지하지 못했어요: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    // ---------------------------------------------------------------------
    // 아르바이트 자동화 (v5)
    // ---------------------------------------------------------------------

    private fun runPartTimeTest() {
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
        if (!prefs.getBoolean(Prefs.KEY_RUNNING, false)) {
            Toast.makeText(
                this,
                "먼저 '화면 인식 시작' 버튼을 눌러 주세요.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        try {
            val intent = Intent(this, OverlayService::class.java).apply {
                action = OverlayService.ACTION_PARTTIME_TEST
            }
            startService(intent)
            Toast.makeText(
                this,
                "아르바이트 1회 테스트를 시작했어요. 아르바이트 모집 포스터나 동행 쿠키 화면에서 진행해요.",
                Toast.LENGTH_LONG
            ).show()
        } catch (t: Throwable) {
            Toast.makeText(this, "테스트를 시작하지 못했어요: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    // ---------------------------------------------------------------------
    // 아레나 자동 도전 (v5)
    // ---------------------------------------------------------------------

    private fun stopArena() {
        try {
            val intent = Intent(this, OverlayService::class.java).apply {
                action = OverlayService.ACTION_ARENA_STOP
            }
            startService(intent)
            Toast.makeText(this, "아레나 자동 도전을 즉시 멈췄어요.", Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            Toast.makeText(this, "중지하지 못했어요: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    // ---------------------------------------------------------------------
    // 길드 토벌전 자동 재도전 (v7.3)
    // ---------------------------------------------------------------------

    private fun stopGuildRaid() {
        // 스위치를 끄면 서비스가 즉시 중지하고 "직전: 사유" 를 보존한다
        Prefs.setGuildRaidEnabled(prefs, false)
        updateUi()
        try {
            val intent = Intent(this, OverlayService::class.java).apply {
                action = OverlayService.ACTION_GUILD_RAID_STOP
            }
            startService(intent)
            Toast.makeText(this, "길드 토벌전 자동 재도전을 즉시 멈췄어요.", Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            Toast.makeText(this, "중지하지 못했어요: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    /** v7.7: 토벌전 판 수·평균·최고·최저·최근 + 회차별 전체 기록을 카톡 붙여넣기용 평문으로 복사 */
    private fun onGuildRaidCopyStatsClicked() {
        val count = Prefs.guildRaidScoreCount(prefs)
        if (count <= 0 || Prefs.guildRaidScoreLast(prefs) <= 0L) {
            Toast.makeText(this, getString(R.string.guild_raid_copy_empty_toast), Toast.LENGTH_SHORT).show()
            return
        }
        val text = GuildRaidBotEngine.formatStatsCopyText(
            count,
            Prefs.guildRaidScoreSum(prefs),
            Prefs.guildRaidScoreLast(prefs),
            Prefs.guildRaidScoreMax(prefs),
            Prefs.guildRaidScoreMin(prefs),
            Prefs.guildRaidScoreHistory(prefs)
        )
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("토벌전 기록", text))
            Toast.makeText(this, getString(R.string.guild_raid_copy_toast), Toast.LENGTH_LONG).show()
        } catch (t: Throwable) {
            Toast.makeText(this, "복사에 실패했어요: " + t.message, Toast.LENGTH_SHORT).show()
        }
    }

    /** v7.6: 토벌전 점수 기록(누적 판 수·평균·최근·최고)만 초기화한다. 사용자가 버튼을 눌렀을 때만 지워진다. */
    private fun resetGuildRaidScoreStats() {
        val prevCount = Prefs.guildRaidScoreCount(prefs)
        Prefs.resetGuildRaidScoreStats(prefs)
        Prefs.appendDiagLog(prefs, "토벌전", "점수 기록 초기화 (누적 " + prevCount + "판 → 0판)")
        Toast.makeText(this, getString(R.string.guild_raid_stats_reset_toast), Toast.LENGTH_SHORT).show()
        updateUi()
        // 오버레이의 토벌전 점수 줄도 바로 갱신된다 (서비스가 안 떠 있으면 스스로 정리)
        try {
            val intent = Intent(this, OverlayService::class.java).apply {
                action = OverlayService.ACTION_GUILD_RAID_REFRESH
            }
            startService(intent)
        } catch (_: Throwable) {
        }
    }

    // ---------------------------------------------------------------------
    // 쿠키 레벨 백업 · 1~40위 세팅 · 던전 자동 · 원래 레벨 복구 (v6)
    // ---------------------------------------------------------------------

    private fun runVdAction(action: String, label: String, tip: String) {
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
        if (!prefs.getBoolean(Prefs.KEY_RUNNING, false)) {
            Toast.makeText(
                this,
                "먼저 '화면 인식 시작' 버튼을 눌러 주세요.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        try {
            val intent = Intent(this, OverlayService::class.java).apply { this.action = action }
            startService(intent)
            Toast.makeText(this, label + " 시작 — " + tip, Toast.LENGTH_LONG).show()
        } catch (t: Throwable) {
            Toast.makeText(this, "시작하지 못했어요: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun stopVd() {
        try {
            val intent = Intent(this, OverlayService::class.java).apply {
                action = OverlayService.ACTION_CRUMBLE_STOP
            }
            startService(intent)
            Toast.makeText(this, "쿠키 레벨·던전 작업을 즉시 멈췄어요.", Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            Toast.makeText(this, "중지하지 못했어요: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun rebuildBossRulesView(rules: List<BossRule>) {
        llBossRules.removeAllViews()
        tvBossRulesEmpty.visibility = if (rules.isEmpty()) View.VISIBLE else View.GONE
        for ((i, r) in rules.withIndex()) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL

            val tv = TextView(this)
            tv.text = "${r.keyword}  →  프리셋 ${r.preset}"
            tv.setTextColor(0xFFF8FAFC.toInt())
            tv.textSize = 14f
            tv.setPadding(0, dp(4), 0, dp(4))
            row.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val del = Button(this)
            del.text = "삭제"
            del.textSize = 13f
            del.minWidth = 0
            del.setPadding(0, 0, 0, 0)
            del.setOnClickListener { removeBossRule(i) }
            row.addView(del, LinearLayout.LayoutParams(dp(68), dp(44)))

            llBossRules.addView(
                row,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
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

        // ---- v7.7: 권한 설정 1단계 배지 ----
        if (overlayOk) {
            tvStep1Badge.text = getString(R.string.perm_badge_done)
            tvStep1Badge.setTextColor(0xFF4ADE80.toInt())
        } else {
            tvStep1Badge.text = getString(R.string.perm_badge_need)
            tvStep1Badge.setTextColor(0xFFF87171.toInt())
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
        // ---- v7.7: 권한 설정 2단계 · 3단계 배지 ----
        // 안드로이드가 '제한된 설정 허용' 완료 여부를 직접 알려 주지 않으므로,
        // 접근성(3단계)까지 켜졌으면 2단계도 완료로 본다. 꺼져 있으면 안내 확인.
        if (accEnabled) {
            tvStep2Badge.text = getString(R.string.perm_badge_done)
            tvStep2Badge.setTextColor(0xFF4ADE80.toInt())
        } else {
            tvStep2Badge.text = getString(R.string.perm_badge_guide)
            tvStep2Badge.setTextColor(0xFFFBBF24.toInt())
        }
        if (accEnabled) {
            tvStep3Badge.text = getString(R.string.perm_badge_done)
            tvStep3Badge.setTextColor(0xFF4ADE80.toInt())
        } else {
            tvStep3Badge.text = getString(R.string.perm_badge_need)
            tvStep3Badge.setTextColor(0xFFF87171.toInt())
        }
        switchBossAuto.setOnCheckedChangeListener(null)
        switchBossAuto.isChecked = Prefs.isBossAutoMoveEnabled(prefs)
        switchBossAuto.setOnCheckedChangeListener(bossSwitchListener)
        tvBossMs.text = "이동 시간: " + Prefs.formatBossMoveSeconds(Prefs.bossMoveMs(prefs))

        // ---- 보스별 프리셋 자동 전환 카드 ----
        switchBossPresetAuto.setOnCheckedChangeListener(null)
        switchBossPresetAuto.isChecked = Prefs.isBossPresetAutoEnabled(prefs)
        switchBossPresetAuto.setOnCheckedChangeListener(bossPresetSwitchListener)

        val lastBoss = Prefs.lastBossName(prefs)
        tvLastBossName.text = if (lastBoss.isEmpty()) {
            getString(R.string.boss_preset_last_none)
        } else {
            "최근 감지 보스: $lastBoss"
        }

        val rules = Prefs.getBossRules(prefs)
        val signature = rules.joinToString("|") { it.keyword + "=" + it.preset }
        if (signature != lastRulesSignature) {
            lastRulesSignature = signature
            rebuildBossRulesView(rules)
        }

        // ---- 부스러기 쟁탈전 자동 수거 카드 ----
        switchCrumbsAuto.setOnCheckedChangeListener(null)
        switchCrumbsAuto.isChecked = Prefs.isCrumbsAutoCollectEnabled(prefs)
        switchCrumbsAuto.setOnCheckedChangeListener(crumbsSwitchListener)

        updatingCrumbsUi = true
        val intervalIdx = Prefs.CRUMBS_INTERVAL_CHOICES.indexOf(Prefs.crumbsIntervalMin(prefs))
        if (intervalIdx >= 0 && spCrumbsInterval.selectedItemPosition != intervalIdx) {
            spCrumbsInterval.setSelection(intervalIdx)
        }
        updatingCrumbsUi = false

        tvLastCrumbsCollect.text = "최근 수거: " + Prefs.lastCrumbsCollect(prefs)

        // ---- 부스러기 쟁탈전 밤새 풀자동 (v4) 카드 ----
        switchCrumbsFullAuto.setOnCheckedChangeListener(null)
        switchCrumbsFullAuto.isChecked = Prefs.isCrumbsFullAutoEnabled(prefs)
        switchCrumbsFullAuto.setOnCheckedChangeListener(crumbsFullSwitchListener)

        switchCrumbsAutoHire.setOnCheckedChangeListener(null)
        switchCrumbsAutoHire.isChecked = Prefs.isCrumbsAutoHireEnabled(prefs)
        switchCrumbsAutoHire.setOnCheckedChangeListener(crumbsAutoHireListener)

        switchCrumbsAutoUnlock.setOnCheckedChangeListener(null)
        switchCrumbsAutoUnlock.isChecked = Prefs.isCrumbsAutoUnlockEnabled(prefs)
        switchCrumbsAutoUnlock.setOnCheckedChangeListener(crumbsAutoUnlockListener)

        switchCrumbsAutoReplace.setOnCheckedChangeListener(null)
        switchCrumbsAutoReplace.isChecked = Prefs.isCrumbsAutoReplaceEnabled(prefs)
        switchCrumbsAutoReplace.setOnCheckedChangeListener(crumbsAutoReplaceListener)

        switchCrumbsAutoRefresh.setOnCheckedChangeListener(null)
        switchCrumbsAutoRefresh.isChecked = Prefs.isCrumbsAutoRefreshEnabled(prefs)
        switchCrumbsAutoRefresh.setOnCheckedChangeListener(crumbsAutoRefreshListener)

        switchCrumbsChainPt.setOnCheckedChangeListener(null)
        switchCrumbsChainPt.isChecked = Prefs.isCrumbsChainPartTimeEnabled(prefs)
        switchCrumbsChainPt.setOnCheckedChangeListener(crumbsChainPtListener)

        updatingFullUi = true
        val hourIdx = Prefs.CRUMBS_STRONG_HOUR_CHOICES.indexOf(Prefs.crumbsStrongHours(prefs))
        if (hourIdx >= 0 && spCrumbsStrongHours.selectedItemPosition != hourIdx) {
            spCrumbsStrongHours.setSelection(hourIdx)
        }
        updatingFullUi = false

        tvCrumbsFullStatus.text = "최근 상태: " + Prefs.crumbsFullStatus(prefs)

        // ---- 아르바이트 자동화 (v5) 카드 ----
        switchPartTimeAuto.setOnCheckedChangeListener(null)
        switchPartTimeAuto.isChecked = Prefs.isPartTimeAutoEnabled(prefs)
        switchPartTimeAuto.setOnCheckedChangeListener(partTimeSwitchListener)
        tvPartTimeStatus.text = "최근 상태: " + Prefs.partTimeStatus(prefs)

        // ---- 아레나 자동 도전 (v5) 카드 ----
        switchArenaAuto.setOnCheckedChangeListener(null)
        switchArenaAuto.isChecked = Prefs.isArenaAutoEnabled(prefs)
        switchArenaAuto.setOnCheckedChangeListener(arenaSwitchListener)

        switchArenaUseDiamond.setOnCheckedChangeListener(null)
        switchArenaUseDiamond.isChecked = Prefs.isArenaUseDiamondEnabled(prefs)
        switchArenaUseDiamond.setOnCheckedChangeListener(arenaDiamondListener)

        updatingArenaUi = true
        val arenaIdx = Prefs.ARENA_MAX_REFRESH_CHOICES.indexOf(Prefs.arenaMaxRefresh(prefs))
        if (arenaIdx >= 0 && spArenaMaxRefresh.selectedItemPosition != arenaIdx) {
            spArenaMaxRefresh.setSelection(arenaIdx)
        }
        updatingArenaUi = false

        tvArenaStatus.text = "최근 상태: " + Prefs.arenaStatus(prefs)

        // ---- 길드 토벌전 자동 재도전 (v7.3 · v7.6 점수 기록 · v7.7 회차별 기록) 카드 ----
        switchGuildRaidAuto.setOnCheckedChangeListener(null)
        switchGuildRaidAuto.isChecked = Prefs.isGuildRaidEnabled(prefs)
        switchGuildRaidAuto.setOnCheckedChangeListener(guildRaidSwitchListener)
        val grScoreCount = Prefs.guildRaidScoreCount(prefs)
        val grScoreLast = Prefs.guildRaidScoreLast(prefs)
        val grScoreSum = Prefs.guildRaidScoreSum(prefs)
        val grScoreMax = Prefs.guildRaidScoreMax(prefs)
        val grScoreMin = Prefs.guildRaidScoreMin(prefs)
        val grScoreHistory = Prefs.guildRaidScoreHistory(prefs)
        val grHasScore = grScoreCount > 0 && grScoreLast > 0L
        val grAvgText = if (grHasScore) GuildRaidBotEngine.formatScore(GuildRaidBotEngine.averageScore(grScoreSum, grScoreCount)) else "-"
        val grLastText = if (grHasScore) GuildRaidBotEngine.formatScore(grScoreLast) else "-"
        val grMaxText = if (grHasScore) GuildRaidBotEngine.formatScore(grScoreMax) else "-"
        val grMinText = if (grHasScore && grScoreMin > 0L) GuildRaidBotEngine.formatScore(grScoreMin) else "-"
        tvGuildRaidStatus.text = "최근 상태: " + Prefs.guildRaidStatus(prefs) +
            "\n" + getString(R.string.guild_raid_count_label) + ": " + Prefs.guildRaidCount(prefs) + "회" +
            "\n" + getString(R.string.guild_raid_score_count_label) + ": " + grScoreCount + "판" +
            "\n" + getString(R.string.guild_raid_score_avg_label) + ": " + grAvgText +
            "\n" + getString(R.string.guild_raid_score_max_label) + ": " + grMaxText +
            "\n" + getString(R.string.guild_raid_score_min_label) + ": " + grMinText +
            "\n" + getString(R.string.guild_raid_score_last_label) + ": " + grLastText
        tvGuildRaidHistory.text = GuildRaidBotEngine.formatHistoryText(grScoreHistory)
        svGuildRaidHistory.post { svGuildRaidHistory.fullScroll(View.FOCUS_UP) }

        // ---- 쿠키 레벨 백업 · 1~40위 세팅 · 던전 자동 · 원래 레벨 복구 (v6) 카드 ----
        switchCrumbleDungeonAuto.setOnCheckedChangeListener(null)
        switchCrumbleDungeonAuto.isChecked = Prefs.isCrumbleDungeonAutoEnabled(prefs)
        switchCrumbleDungeonAuto.setOnCheckedChangeListener(crumbleDungeonSwitchListener)
        val backupCnt = Prefs.cookieRankBackupCount(prefs)
        tvCookieRankStatus.text = "최근 상태: " + Prefs.cookieRankStatus(prefs) +
            "\n백업된 쿠키: " + backupCnt + "명"

        // ---- 기기 화면 비율 프로필 (v7) ----
        updatingDeviceUi = true
        val deviceIdx = ScreenProfile.selectionIndex(Prefs.deviceProfile(prefs))
        if (spDeviceProfile.selectedItemPosition != deviceIdx) {
            spDeviceProfile.setSelection(deviceIdx)
        }
        updatingDeviceUi = false
        val screen = currentScreenSize()
        tvDeviceProfileInfo.text = ScreenProfile.describe(
            Prefs.deviceProfile(prefs), screen.x.toFloat(), screen.y.toFloat()
        )

        // ---- 진단 로그 (v7.2) ----
        val diagText = Prefs.diagLog(prefs).ifEmpty { "(아직 기록 없음)" }
        if (diagText != lastDiagText) {
            lastDiagText = diagText
            tvDiagLog.text = diagText
            svDiagLog.post { svDiagLog.fullScroll(View.FOCUS_DOWN) }
        }
    }

    /** v7.2: 진단 로그를 클립보드로 복사 (대화창에 붙여넣기로 보내기용) */
    private fun onDiagCopyClicked() {
        val log = Prefs.diagLog(prefs)
        if (log.isBlank()) {
            Toast.makeText(this, "복사할 진단 로그가 아직 없어요.", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("진단 로그", log))
            Toast.makeText(this, "진단 로그 " + log.lines().size + "줄을 복사했어요. 붙여넣기로 보내 주세요.", Toast.LENGTH_LONG).show()
        } catch (t: Throwable) {
            Toast.makeText(this, "복사에 실패했어요: " + t.message, Toast.LENGTH_SHORT).show()
        }
    }

    /** v7.2: 진단 로그 비우기 */
    private fun onDiagClearClicked() {
        Prefs.clearDiagLog(prefs)
        lastDiagText = ""
        updateUi()
        Toast.makeText(this, "진단 로그를 지웠어요.", Toast.LENGTH_SHORT).show()
    }

    /** 지금 앱 창이 올라가 있는 화면 크기 (세로 모드면 세로×가로) */
    @Suppress("DEPRECATION")
    private fun currentScreenSize(): Point {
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
}
