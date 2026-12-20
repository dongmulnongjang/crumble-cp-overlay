package com.chunseongjun.crumbleoverlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class NearRow(
    val stage: Int,
    val label: String,
    val ratioPct: Double?,
    val dmg: Int?,
    val current: Boolean
)

data class OverlayModel(
    val mode: String,
    val stageIndex: Int,
    val stageLabel: String,
    val fullLabel: String,
    val manual: Boolean,
    val cut: Long?,
    val cutText: String,
    val ratioPct: Double?,
    val dmg: Int?,
    val cpText: String?,
    val near: List<NearRow>,
    val set: Int,
    val bossAuto: Boolean = false,
    val bossMoveMs: Long = Prefs.DEFAULT_BOSS_MOVE_MS,
    val bossVisible: Boolean = false,
    val accessibilityReady: Boolean = false,
    val presetAuto: Boolean = false,
    val lastBossName: String = "",
    val crumbsAuto: Boolean = false,
    val crumbsLast: String = "",
    val crumbsIntervalMin: Int = Prefs.DEFAULT_CRUMBS_INTERVAL_MIN,
    val crumbsBusy: Boolean = false,
    val crumbsFull: Boolean = false,
    val crumbsFullStatus: String = "",
    val partTime: Boolean = false,
    val partTimeStatus: String = "",
    val arenaAuto: Boolean = false,
    val arenaStatus: String = "",
    val guildRaid: Boolean = false,
    val guildRaidStatus: String = "",
    val guildRaidScoreCount: Int = 0,
    val guildRaidScoreSum: Long = 0L,
    val guildRaidScoreLast: Long = 0L,
    val cookieDungeon: Boolean = false,
    val cookieStatus: String = ""
)

/**
 * 화면 위에 뜨는 반투명 알약 모양 오버레이.
 *  - 접힌 상태: "이면 17단 · 78.7% (피해 15%)" + 닫기(×)
 *  - 머리 부분을 끌면 이동, 머리 부분을 톡 누르면 펼치기/접기
 *  - 펼치면: 근처 5단계 목록 · [−] [단계] [+] · [자동 추적 복귀] · 인식 CP/컷 읽기
 */
class OverlayView(
    private val context: Context,
    private val windowManager: WindowManager,
    private val layoutParams: WindowManager.LayoutParams,
    private val listener: Listener
) {

    interface Listener {
        fun onClose()
        fun onStageDelta(delta: Int)
        fun onStageSelected(stage: Int)
        fun onAutoTracking()
        fun onBossMoveToggle()
        fun onBossMoveDelta(deltaMs: Long)
        fun onBossMoveTest()
        fun onBossPresetToggle()
        fun onCrumbsToggle()
        fun onCrumbsFullToggle()
        fun onPartTimeToggle()
        fun onArenaToggle()
        fun onGuildRaidToggle()
        fun onCookieDungeonToggle()
        fun onCookieStop()
    }

    private val density: Float = context.resources.displayMetrics.density
    private fun dp(value: Int): Int = (value * density).roundToInt()

    private val root = LinearLayout(context)
    private val header = LinearLayout(context)
    private val tvMain = TextView(context)
    private val tvBossBadge = TextView(context)
    private val tvClose = TextView(context)
    private val panel = LinearLayout(context)
    private val rowsBox = LinearLayout(context)
    private val tvStageCtl = TextView(context)
    private val btnAuto = TextView(context)
    private val tvReadout = TextView(context)
    private val btnBossToggle = TextView(context)
    private val btnBossTest = TextView(context)
    private val btnBossMinus = TextView(context)
    private val btnBossPlus = TextView(context)
    private val tvBossMs = TextView(context)
    private val tvBossStatus = TextView(context)
    private val btnPresetToggle = TextView(context)
    private val tvBossName = TextView(context)
    private val btnCrumbsToggle = TextView(context)
    private val tvCrumbsStatus = TextView(context)
    private val btnCrumbsFullToggle = TextView(context)
    private val tvCrumbsFullStatus = TextView(context)
    private val btnPartTimeToggle = TextView(context)
    private val tvPartTimeStatus = TextView(context)
    private val btnArenaToggle = TextView(context)
    private val tvArenaStatus = TextView(context)
    private val btnGuildRaidToggle = TextView(context)
    private val tvGuildRaidStatus = TextView(context)
    private val tvGuildRaidStats = TextView(context)
    private val btnCookieToggle = TextView(context)
    private val btnCookieStop = TextView(context)
    private val tvCookieStatus = TextView(context)

    private var expanded = false
    private var lastModel: OverlayModel? = null

    val view: View get() = root

    init {
        buildRoot()
        buildHeader()
        buildPanel()
        setupDrag()
    }

    private fun roundedBg(fill: Int, stroke: Int, radius: Int, strokeWidth: Int): GradientDrawable {
        val d = GradientDrawable()
        d.shape = GradientDrawable.RECTANGLE
        d.setColor(fill)
        d.cornerRadius = radius.toFloat()
        d.setStroke(strokeWidth, stroke)
        return d
    }

    private fun buildRoot() {
        root.orientation = LinearLayout.VERTICAL
        root.background = roundedBg(
            Color.parseColor("#E612161F"),
            Color.parseColor("#66FFFFFF"),
            dp(18),
            dp(1)
        )
        root.elevation = dp(6).toFloat()
    }

    private fun buildHeader() {
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(dp(14), dp(8), dp(4), dp(8))

        tvMain.text = "동물농장 편해져라 얍 준비 중…"
        tvMain.setTextColor(Color.WHITE)
        tvMain.textSize = 14f
        tvMain.setTypeface(Typeface.DEFAULT_BOLD)
        tvMain.maxLines = 1
        header.addView(
            tvMain,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )

        // 보스 밀착 이동 상태 배지 (헤더, 접힌 상태에서도 보인다)
        tvBossBadge.textSize = 11f
        tvBossBadge.setTypeface(Typeface.DEFAULT_BOLD)
        tvBossBadge.gravity = Gravity.CENTER
        tvBossBadge.setPadding(dp(4), dp(2), dp(4), dp(2))
        tvBossBadge.visibility = View.GONE
        header.addView(
            tvBossBadge,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        tvClose.text = "×"
        tvClose.setTextColor(Color.parseColor("#E5E7EB"))
        tvClose.textSize = 18f
        tvClose.gravity = Gravity.CENTER
        tvClose.setPadding(dp(8), dp(2), dp(10), dp(2))
        tvClose.contentDescription = "오버레이 끄기"
        tvClose.setOnClickListener { listener.onClose() }
        header.addView(
            tvClose,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        root.addView(
            header,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
    }

    private fun buildPanel() {
        panel.orientation = LinearLayout.VERTICAL
        panel.setPadding(dp(14), 0, dp(14), dp(10))
        panel.visibility = View.GONE

        val divider = View(context)
        divider.setBackgroundColor(Color.parseColor("#33FFFFFF"))
        panel.addView(
            divider,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        )

        rowsBox.orientation = LinearLayout.VERTICAL
        panel.addView(
            rowsBox,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        )

        val controls = LinearLayout(context)
        controls.orientation = LinearLayout.HORIZONTAL
        controls.gravity = Gravity.CENTER_VERTICAL
        controls.setPadding(0, dp(6), 0, 0)

        val btnMinus = makeSmallButton("−", 18f)
        btnMinus.setOnClickListener { listener.onStageDelta(-1) }
        controls.addView(btnMinus, LinearLayout.LayoutParams(dp(44), dp(36)))

        tvStageCtl.text = "17단계"
        tvStageCtl.setTextColor(Color.WHITE)
        tvStageCtl.textSize = 15f
        tvStageCtl.setTypeface(Typeface.DEFAULT_BOLD)
        tvStageCtl.gravity = Gravity.CENTER
        controls.addView(
            tvStageCtl,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )

        val btnPlus = makeSmallButton("+", 18f)
        btnPlus.setOnClickListener { listener.onStageDelta(1) }
        controls.addView(btnPlus, LinearLayout.LayoutParams(dp(44), dp(36)))

        btnAuto.text = "자동 추적 복귀"
        btnAuto.setTextColor(Color.parseColor("#93C5FD"))
        btnAuto.textSize = 12f
        btnAuto.gravity = Gravity.CENTER
        btnAuto.setPadding(dp(8), dp(2), dp(8), dp(2))
        btnAuto.background = roundedBg(
            Color.parseColor("#1E3A5F"),
            Color.parseColor("#3B82F6"),
            dp(8),
            dp(1)
        )
        btnAuto.setOnClickListener { listener.onAutoTracking() }
        btnAuto.visibility = View.GONE
        controls.addView(
            btnAuto,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(36)
            ).apply { leftMargin = dp(6) }
        )

        panel.addView(
            controls,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        buildBossSection()

        tvReadout.setTextColor(Color.parseColor("#CBD5E1"))
        tvReadout.textSize = 12f
        tvReadout.setLineSpacing(dp(2).toFloat(), 1f)
        panel.addView(
            tvReadout,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        )

        root.addView(
            panel,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
    }

    private fun makeSmallButton(label: String, sizeSp: Float): TextView {
        val tv = TextView(context)
        tv.text = label
        tv.setTextColor(Color.WHITE)
        tv.textSize = sizeSp
        tv.setTypeface(Typeface.DEFAULT_BOLD)
        tv.gravity = Gravity.CENTER
        tv.background = roundedBg(
            Color.parseColor("#2A3444"),
            Color.parseColor("#475569"),
            dp(8),
            dp(1)
        )
        return tv
    }

    /** 펼친 오버레이 안에 붙는 보스 밀착 이동 조작부.
     *  [보스 이동: ON/OFF] [테스트 밀기]
     *  [−0.5] [이동 2.0초] [+0.5]
     *  상태 한 줄 (접근성 서비스가 꺼져 있으면 경고)
     */
    private fun buildBossSection() {
        val divider = View(context)
        divider.setBackgroundColor(Color.parseColor("#33FFFFFF"))
        panel.addView(
            divider,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(8)
            }
        )

        val row = LinearLayout(context)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(6), 0, 0)

        btnBossToggle.text = "보스 이동: OFF"
        btnBossToggle.textSize = 12f
        btnBossToggle.setTypeface(Typeface.DEFAULT_BOLD)
        btnBossToggle.gravity = Gravity.CENTER
        btnBossToggle.setPadding(dp(6), dp(2), dp(6), dp(2))
        btnBossToggle.setOnClickListener { listener.onBossMoveToggle() }
        row.addView(btnBossToggle, LinearLayout.LayoutParams(0, dp(36), 1f))

        btnBossTest.text = "테스트 밀기"
        btnBossTest.setTextColor(Color.parseColor("#FDE68A"))
        btnBossTest.textSize = 12f
        btnBossTest.setTypeface(Typeface.DEFAULT_BOLD)
        btnBossTest.gravity = Gravity.CENTER
        btnBossTest.setPadding(dp(8), dp(2), dp(8), dp(2))
        btnBossTest.background = roundedBg(
            Color.parseColor("#4A3B12"),
            Color.parseColor("#D97706"),
            dp(8),
            dp(1)
        )
        btnBossTest.setOnClickListener { listener.onBossMoveTest() }
        row.addView(
            btnBossTest,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(36)
            ).apply { leftMargin = dp(6) }
        )

        panel.addView(
            row,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val durRow = LinearLayout(context)
        durRow.orientation = LinearLayout.HORIZONTAL
        durRow.gravity = Gravity.CENTER_VERTICAL
        durRow.setPadding(0, dp(4), 0, 0)

        btnBossMinus.text = "−0.5"
        btnBossMinus.setTextColor(Color.WHITE)
        btnBossMinus.textSize = 12f
        btnBossMinus.setTypeface(Typeface.DEFAULT_BOLD)
        btnBossMinus.gravity = Gravity.CENTER
        btnBossMinus.background = roundedBg(
            Color.parseColor("#2A3444"),
            Color.parseColor("#475569"),
            dp(8),
            dp(1)
        )
        btnBossMinus.setOnClickListener {
            listener.onBossMoveDelta(-Prefs.STEP_BOSS_MOVE_MS)
        }
        durRow.addView(btnBossMinus, LinearLayout.LayoutParams(dp(56), dp(32)))

        tvBossMs.setTextColor(Color.parseColor("#E2E8F0"))
        tvBossMs.textSize = 12f
        tvBossMs.gravity = Gravity.CENTER
        durRow.addView(
            tvBossMs,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )

        btnBossPlus.text = "+0.5"
        btnBossPlus.setTextColor(Color.WHITE)
        btnBossPlus.textSize = 12f
        btnBossPlus.setTypeface(Typeface.DEFAULT_BOLD)
        btnBossPlus.gravity = Gravity.CENTER
        btnBossPlus.background = roundedBg(
            Color.parseColor("#2A3444"),
            Color.parseColor("#475569"),
            dp(8),
            dp(1)
        )
        btnBossPlus.setOnClickListener {
            listener.onBossMoveDelta(Prefs.STEP_BOSS_MOVE_MS)
        }
        durRow.addView(btnBossPlus, LinearLayout.LayoutParams(dp(56), dp(32)))

        panel.addView(
            durRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        // 보스별 프리셋 자동 전환: [프리셋 자동: ON/OFF]  +  [감지 보스: …]
        val presetRow = LinearLayout(context)
        presetRow.orientation = LinearLayout.HORIZONTAL
        presetRow.gravity = Gravity.CENTER_VERTICAL
        presetRow.setPadding(0, dp(6), 0, 0)

        btnPresetToggle.text = "프리셋 자동: OFF"
        btnPresetToggle.textSize = 12f
        btnPresetToggle.setTypeface(Typeface.DEFAULT_BOLD)
        btnPresetToggle.gravity = Gravity.CENTER
        btnPresetToggle.setPadding(dp(6), dp(2), dp(6), dp(2))
        btnPresetToggle.setOnClickListener { listener.onBossPresetToggle() }
        presetRow.addView(btnPresetToggle, LinearLayout.LayoutParams(0, dp(36), 1f))

        tvBossName.text = "감지 보스: —"
        tvBossName.setTextColor(Color.parseColor("#CBD5E1"))
        tvBossName.textSize = 11f
        tvBossName.gravity = Gravity.CENTER_VERTICAL or Gravity.END
        tvBossName.maxLines = 1
        tvBossName.ellipsize = android.text.TextUtils.TruncateAt.END
        tvBossName.setPadding(dp(6), 0, 0, 0)
        presetRow.addView(tvBossName, LinearLayout.LayoutParams(0, dp(36), 1f))

        panel.addView(
            presetRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        tvBossStatus.setTextColor(Color.parseColor("#94A3B8"))
        tvBossStatus.textSize = 11f
        tvBossStatus.setPadding(0, dp(4), 0, 0)
        panel.addView(
            tvBossStatus,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        // 부스러기 쟁탈전 자동 수거: [쟁탈전 수거: ON/OFF] + 최근 수거 상태 한 줄
        val crumbsDivider = View(context)
        crumbsDivider.setBackgroundColor(Color.parseColor("#33FFFFFF"))
        panel.addView(
            crumbsDivider,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(8)
            }
        )

        val crumbsRow = LinearLayout(context)
        crumbsRow.orientation = LinearLayout.HORIZONTAL
        crumbsRow.gravity = Gravity.CENTER_VERTICAL
        crumbsRow.setPadding(0, dp(6), 0, 0)

        btnCrumbsToggle.text = "쟁탈전 수거: OFF"
        btnCrumbsToggle.textSize = 12f
        btnCrumbsToggle.setTypeface(Typeface.DEFAULT_BOLD)
        btnCrumbsToggle.gravity = Gravity.CENTER
        btnCrumbsToggle.setPadding(dp(6), dp(2), dp(6), dp(2))
        btnCrumbsToggle.setOnClickListener {
            listener.onCrumbsToggle()
            if (lastModel?.crumbsAuto == true) collapse()
        }
        crumbsRow.addView(btnCrumbsToggle, LinearLayout.LayoutParams(0, dp(36), 1f))

        panel.addView(
            crumbsRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        tvCrumbsStatus.setTextColor(Color.parseColor("#94A3B8"))
        tvCrumbsStatus.textSize = 11f
        tvCrumbsStatus.setPadding(0, dp(4), 0, 0)
        tvCrumbsStatus.maxLines = 1
        tvCrumbsStatus.ellipsize = android.text.TextUtils.TruncateAt.END
        panel.addView(
            tvCrumbsStatus,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        // 부스러기 쟁탈전 밤새 풀자동 (v4): [풀자동: ON/OFF] + 최근 상태 한 줄
        val fullDivider = View(context)
        fullDivider.setBackgroundColor(Color.parseColor("#33FFFFFF"))
        panel.addView(
            fullDivider,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(8)
            }
        )

        val fullRow = LinearLayout(context)
        fullRow.orientation = LinearLayout.HORIZONTAL
        fullRow.gravity = Gravity.CENTER_VERTICAL
        fullRow.setPadding(0, dp(6), 0, 0)

        btnCrumbsFullToggle.text = "풀자동: OFF"
        btnCrumbsFullToggle.textSize = 12f
        btnCrumbsFullToggle.setTypeface(Typeface.DEFAULT_BOLD)
        btnCrumbsFullToggle.gravity = Gravity.CENTER
        btnCrumbsFullToggle.setPadding(dp(6), dp(2), dp(6), dp(2))
        btnCrumbsFullToggle.setOnClickListener {
            listener.onCrumbsFullToggle()
            if (lastModel?.crumbsFull == true) collapse()
        }
        fullRow.addView(btnCrumbsFullToggle, LinearLayout.LayoutParams(0, dp(36), 1f))

        panel.addView(
            fullRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        tvCrumbsFullStatus.setTextColor(Color.parseColor("#94A3B8"))
        tvCrumbsFullStatus.textSize = 11f
        tvCrumbsFullStatus.setPadding(0, dp(4), 0, 0)
        tvCrumbsFullStatus.maxLines = 1
        tvCrumbsFullStatus.ellipsize = android.text.TextUtils.TruncateAt.END
        panel.addView(
            tvCrumbsFullStatus,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        // 아르바이트 자동화 (v5): [알바: ON/OFF] + 최근 상태 한 줄
        val ptDivider = View(context)
        ptDivider.setBackgroundColor(Color.parseColor("#33FFFFFF"))
        panel.addView(
            ptDivider,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(8)
            }
        )

        val ptRow = LinearLayout(context)
        ptRow.orientation = LinearLayout.HORIZONTAL
        ptRow.gravity = Gravity.CENTER_VERTICAL
        ptRow.setPadding(0, dp(6), 0, 0)

        btnPartTimeToggle.text = "알바: OFF"
        btnPartTimeToggle.textSize = 12f
        btnPartTimeToggle.setTypeface(Typeface.DEFAULT_BOLD)
        btnPartTimeToggle.gravity = Gravity.CENTER
        btnPartTimeToggle.setPadding(dp(6), dp(2), dp(6), dp(2))
        btnPartTimeToggle.setOnClickListener {
            listener.onPartTimeToggle()
            if (lastModel?.partTime == true) collapse()
        }
        ptRow.addView(btnPartTimeToggle, LinearLayout.LayoutParams(0, dp(36), 1f))

        panel.addView(
            ptRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        tvPartTimeStatus.setTextColor(Color.parseColor("#94A3B8"))
        tvPartTimeStatus.textSize = 11f
        tvPartTimeStatus.setPadding(0, dp(4), 0, 0)
        tvPartTimeStatus.maxLines = 1
        tvPartTimeStatus.ellipsize = android.text.TextUtils.TruncateAt.END
        panel.addView(
            tvPartTimeStatus,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        // 아레나 자동 도전 (v5): [아레나: ON/OFF] + 최근 상태 한 줄
        val arDivider = View(context)
        arDivider.setBackgroundColor(Color.parseColor("#33FFFFFF"))
        panel.addView(
            arDivider,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(8)
            }
        )

        val arRow = LinearLayout(context)
        arRow.orientation = LinearLayout.HORIZONTAL
        arRow.gravity = Gravity.CENTER_VERTICAL
        arRow.setPadding(0, dp(6), 0, 0)

        btnArenaToggle.text = "아레나: OFF"
        btnArenaToggle.textSize = 12f
        btnArenaToggle.setTypeface(Typeface.DEFAULT_BOLD)
        btnArenaToggle.gravity = Gravity.CENTER
        btnArenaToggle.setPadding(dp(6), dp(2), dp(6), dp(2))
        btnArenaToggle.setOnClickListener {
            listener.onArenaToggle()
            if (lastModel?.arenaAuto == true) collapse()
        }
        arRow.addView(btnArenaToggle, LinearLayout.LayoutParams(0, dp(36), 1f))

        panel.addView(
            arRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        tvArenaStatus.setTextColor(Color.parseColor("#94A3B8"))
        tvArenaStatus.textSize = 11f
        tvArenaStatus.setPadding(0, dp(4), 0, 0)
        tvArenaStatus.maxLines = 1
        tvArenaStatus.ellipsize = android.text.TextUtils.TruncateAt.END
        panel.addView(
            tvArenaStatus,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        // 길드 토벌전 자동 재도전 (v7.3): [토벌전: ON/OFF] + 최근 상태 한 줄
        val grDivider = View(context)
        grDivider.setBackgroundColor(Color.parseColor("#33FFFFFF"))
        panel.addView(
            grDivider,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(8)
            }
        )

        val grRow = LinearLayout(context)
        grRow.orientation = LinearLayout.HORIZONTAL
        grRow.gravity = Gravity.CENTER_VERTICAL
        grRow.setPadding(0, dp(6), 0, 0)

        btnGuildRaidToggle.text = "토벌전: OFF"
        btnGuildRaidToggle.textSize = 12f
        btnGuildRaidToggle.setTypeface(Typeface.DEFAULT_BOLD)
        btnGuildRaidToggle.gravity = Gravity.CENTER
        btnGuildRaidToggle.setPadding(dp(6), dp(2), dp(6), dp(2))
        btnGuildRaidToggle.setOnClickListener {
            listener.onGuildRaidToggle()
            if (lastModel?.guildRaid == true) collapse()
        }
        grRow.addView(btnGuildRaidToggle, LinearLayout.LayoutParams(0, dp(36), 1f))

        panel.addView(
            grRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        tvGuildRaidStatus.setTextColor(Color.parseColor("#94A3B8"))
        tvGuildRaidStatus.textSize = 11f
        tvGuildRaidStatus.setPadding(0, dp(4), 0, 0)
        tvGuildRaidStatus.maxLines = 1
        tvGuildRaidStatus.ellipsize = android.text.TextUtils.TruncateAt.END
        panel.addView(
            tvGuildRaidStatus,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        // v7.6: 토벌전 점수 기록 한 줄 — "N판 · 평균 X,XXX · 최근 Y,YYY" (점수 읽기 전: "N판 · 점수 대기 중")
        tvGuildRaidStats.setTextColor(Color.parseColor("#FBBF24"))
        tvGuildRaidStats.textSize = 11f
        tvGuildRaidStats.setTypeface(Typeface.DEFAULT_BOLD)
        tvGuildRaidStats.setPadding(0, dp(2), 0, 0)
        tvGuildRaidStats.maxLines = 1
        tvGuildRaidStats.ellipsize = android.text.TextUtils.TruncateAt.END
        panel.addView(
            tvGuildRaidStats,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        val vdDivider = View(context)
        vdDivider.setBackgroundColor(Color.parseColor("#33FFFFFF"))
        panel.addView(
            vdDivider,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(8)
            }
        )

        val vdRow = LinearLayout(context)
        vdRow.orientation = LinearLayout.HORIZONTAL
        vdRow.gravity = Gravity.CENTER_VERTICAL
        vdRow.setPadding(0, dp(6), 0, 0)

        btnCookieToggle.text = context.getString(R.string.vd_overlay_off)
        btnCookieToggle.textSize = 12f
        btnCookieToggle.setTypeface(Typeface.DEFAULT_BOLD)
        btnCookieToggle.gravity = Gravity.CENTER
        btnCookieToggle.setPadding(dp(6), dp(2), dp(6), dp(2))
        btnCookieToggle.setOnClickListener {
            listener.onCookieDungeonToggle()
            if (lastModel?.cookieDungeon == true) collapse()
        }
        vdRow.addView(btnCookieToggle, LinearLayout.LayoutParams(0, dp(36), 1f))

        btnCookieStop.text = context.getString(R.string.vd_overlay_stop)
        btnCookieStop.setTextColor(Color.parseColor("#FCA5A5"))
        btnCookieStop.textSize = 12f
        btnCookieStop.setTypeface(Typeface.DEFAULT_BOLD)
        btnCookieStop.gravity = Gravity.CENTER
        btnCookieStop.setPadding(dp(8), dp(2), dp(8), dp(2))
        btnCookieStop.background = roundedBg(
            Color.parseColor("#4C1D1D"),
            Color.parseColor("#EF4444"),
            dp(8),
            dp(1)
        )
        btnCookieStop.setOnClickListener { listener.onCookieStop() }
        vdRow.addView(
            btnCookieStop,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(36)
            ).apply { leftMargin = dp(6) }
        )

        panel.addView(
            vdRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        tvCookieStatus.setTextColor(Color.parseColor("#94A3B8"))
        tvCookieStatus.textSize = 11f
        tvCookieStatus.setPadding(0, dp(4), 0, 0)
        tvCookieStatus.maxLines = 1
        tvCookieStatus.ellipsize = android.text.TextUtils.TruncateAt.END
        panel.addView(
            tvCookieStatus,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupDrag() {
        var startX = 0f
        var startY = 0f
        var startLpX = 0
        var startLpY = 0
        var dragging = false

        header.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                    startLpX = layoutParams.x
                    startLpY = layoutParams.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - startX).roundToInt()
                    val dy = (event.rawY - startY).roundToInt()
                    if (!dragging && (abs(dx) > dp(6) || abs(dy) > dp(6))) dragging = true
                    if (dragging) {
                        layoutParams.x = startLpX + dx
                        layoutParams.y = startLpY + dy
                        try {
                            windowManager.updateViewLayout(root, layoutParams)
                        } catch (_: Throwable) {
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) toggleExpanded()
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
    }

    private fun toggleExpanded() {
        expanded = !expanded
        panel.visibility = if (expanded) View.VISIBLE else View.GONE
        clampIntoViewport()
    }

    /** v7.1: 봇 자동을 켜면 패널을 접어 게임 화면(OCR)을 가리지 않게 한다 — 헤더를 눌렀을 때와 같은 동작. */
    fun collapse() {
        if (!expanded) return
        expanded = false
        panel.visibility = View.GONE
        clampIntoViewport()
    }

    /** v7.1: 지금 펼쳐진 상태인가? (OverlayService 가 캡처 동안 숨길지 판단) */
    fun isExpanded(): Boolean = expanded

    private fun clampIntoViewport() {
        try {
            val dm = context.resources.displayMetrics
            val maxX = (dm.widthPixels - dp(56)).coerceAtLeast(0)
            val maxY = (dm.heightPixels - dp(56)).coerceAtLeast(0)
            layoutParams.x = layoutParams.x.coerceIn(0, maxX)
            layoutParams.y = layoutParams.y.coerceIn(0, maxY)
            windowManager.updateViewLayout(root, layoutParams)
        } catch (_: Throwable) {
        }
    }

    fun render(model: OverlayModel) {
        if (model == lastModel) return
        lastModel = model

        tvMain.text = mainText(model)
        tvMain.setTextColor(if (model.ratioPct != null) colorFor(model.ratioPct) else Color.WHITE)

        rowsBox.removeAllViews()
        if (model.near.isEmpty()) {
            val empty = TextView(context)
            empty.text = "근처 단계: —"
            empty.setTextColor(Color.parseColor("#94A3B8"))
            empty.textSize = 12f
            empty.setPadding(dp(8), dp(5), dp(8), dp(5))
            rowsBox.addView(
                empty,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        } else {
            for (row in model.near) {
                rowsBox.addView(
                    buildRowView(row),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                )
            }
        }

        tvStageCtl.text = when {
            model.stageIndex <= 0 -> "단계 인식 중…"
            model.mode == CpCalculator.MODE_MAIN -> "일반 ${model.fullLabel}"
            model.manual -> "${model.fullLabel} (수동)"
            else -> "${model.fullLabel} (자동)"
        }
        btnAuto.visibility =
            if (model.mode == CpCalculator.MODE_RIFT && model.manual) View.VISIBLE else View.GONE

        // 보스 밀착 이동 상태
        if (model.bossAuto) {
            tvBossBadge.visibility = View.VISIBLE
            when {
                !model.accessibilityReady -> {
                    tvBossBadge.text = "접근성⚠"
                    tvBossBadge.setTextColor(Color.parseColor("#FBBF24"))
                }
                model.bossVisible -> {
                    tvBossBadge.text = "보스●"
                    tvBossBadge.setTextColor(Color.parseColor("#4ADE80"))
                }
                else -> {
                    tvBossBadge.text = "보스ON"
                    tvBossBadge.setTextColor(Color.parseColor("#93C5FD"))
                }
            }
        } else {
            tvBossBadge.visibility = View.GONE
        }
        btnBossToggle.text = if (model.bossAuto) "보스 이동: ON" else "보스 이동: OFF"
        btnBossToggle.setTextColor(if (model.bossAuto) Color.WHITE else Color.parseColor("#CBD5E1"))
        btnBossToggle.background = if (model.bossAuto) {
            roundedBg(
                Color.parseColor("#14532D"),
                Color.parseColor("#22C55E"),
                dp(8),
                dp(1)
            )
        } else {
            roundedBg(
                Color.parseColor("#2A3444"),
                Color.parseColor("#475569"),
                dp(8),
                dp(1)
            )
        }
        tvBossMs.text = "이동 " + Prefs.formatBossMoveSeconds(model.bossMoveMs)
        btnPresetToggle.text = if (model.presetAuto) "프리셋 자동: ON" else "프리셋 자동: OFF"
        btnPresetToggle.setTextColor(if (model.presetAuto) Color.WHITE else Color.parseColor("#CBD5E1"))
        btnPresetToggle.background = if (model.presetAuto) {
            roundedBg(
                Color.parseColor("#14532D"),
                Color.parseColor("#22C55E"),
                dp(8),
                dp(1)
            )
        } else {
            roundedBg(
                Color.parseColor("#2A3444"),
                Color.parseColor("#475569"),
                dp(8),
                dp(1)
            )
        }
        tvBossName.text = if (model.lastBossName.isEmpty()) {
            "감지 보스: —"
        } else {
            "감지 보스: " + model.lastBossName
        }
        when {
            model.bossAuto && !model.accessibilityReady -> {
                tvBossStatus.text =
                    "⚠ 접근성 서비스가 꺼져 있어요 — 앱에서 '접근성 서비스 허용'을 켜세요"
                tvBossStatus.setTextColor(Color.parseColor("#FBBF24"))
            }
            model.bossAuto && model.bossVisible -> {
                tvBossStatus.text =
                    "보스 감지됨 · 보스 이동 ON (" + Prefs.formatBossMoveSeconds(model.bossMoveMs) + ")"
                tvBossStatus.setTextColor(Color.parseColor("#4ADE80"))
            }
            model.bossAuto -> {
                tvBossStatus.text =
                    "보스 등장을 기다리는 중 · 보스 이동 ON (" + Prefs.formatBossMoveSeconds(model.bossMoveMs) + ")"
                tvBossStatus.setTextColor(Color.parseColor("#93C5FD"))
            }
            else -> {
                tvBossStatus.text = "보스 등장 시 오른쪽 이동: 꺼짐"
                tvBossStatus.setTextColor(Color.parseColor("#94A3B8"))
            }
        }

        // 부스러기 쟁탈전 자동 수거 버튼·상태
        btnCrumbsToggle.text = if (model.crumbsAuto) "쟁탈전 수거: ON" else "쟁탈전 수거: OFF"
        btnCrumbsToggle.setTextColor(if (model.crumbsAuto) Color.WHITE else Color.parseColor("#CBD5E1"))
        btnCrumbsToggle.background = if (model.crumbsAuto) {
            roundedBg(
                Color.parseColor("#14532D"),
                Color.parseColor("#22C55E"),
                dp(8),
                dp(1)
            )
        } else {
            roundedBg(
                Color.parseColor("#2A3444"),
                Color.parseColor("#475569"),
                dp(8),
                dp(1)
            )
        }
        tvCrumbsStatus.text = when {
            model.crumbsBusy -> "쟁탈전 수거 실행 중… (의뢰 지도 확인)"
            model.crumbsLast.isEmpty() -> "최근 수거: 없음 · " + model.crumbsIntervalMin + "분마다"
            else -> "최근 수거: " + model.crumbsLast + " · " + model.crumbsIntervalMin + "분마다"
        }
        tvCrumbsStatus.setTextColor(
            when {
                model.crumbsBusy -> Color.parseColor("#93C5FD")
                model.crumbsAuto -> Color.parseColor("#CBD5E1")
                else -> Color.parseColor("#94A3B8")
            }
        )

        // 부스러기 쟁탈전 밤새 풀자동 (v4) 버튼·상태
        btnCrumbsFullToggle.text = if (model.crumbsFull) "풀자동: ON" else "풀자동: OFF"
        btnCrumbsFullToggle.setTextColor(if (model.crumbsFull) Color.WHITE else Color.parseColor("#CBD5E1"))
        btnCrumbsFullToggle.background = if (model.crumbsFull) {
            roundedBg(
                Color.parseColor("#14532D"),
                Color.parseColor("#22C55E"),
                dp(8),
                dp(1)
            )
        } else {
            roundedBg(
                Color.parseColor("#2A3444"),
                Color.parseColor("#475569"),
                dp(8),
                dp(1)
            )
        }
        tvCrumbsFullStatus.text = if (model.crumbsFullStatus.isEmpty()) {
            "최근 풀자동: 대기 중"
        } else {
            "최근 풀자동: " + model.crumbsFullStatus
        }
        tvCrumbsFullStatus.setTextColor(
            when {
                model.crumbsFull -> Color.parseColor("#CBD5E1")
                else -> Color.parseColor("#94A3B8")
            }
        )

        // 아르바이트 자동화 (v5) 버튼·상태
        btnPartTimeToggle.text = if (model.partTime) "알바: ON" else "알바: OFF"
        btnPartTimeToggle.setTextColor(if (model.partTime) Color.WHITE else Color.parseColor("#CBD5E1"))
        btnPartTimeToggle.background = if (model.partTime) {
            roundedBg(
                Color.parseColor("#14532D"),
                Color.parseColor("#22C55E"),
                dp(8),
                dp(1)
            )
        } else {
            roundedBg(
                Color.parseColor("#2A3444"),
                Color.parseColor("#475569"),
                dp(8),
                dp(1)
            )
        }
        tvPartTimeStatus.text = if (model.partTimeStatus.isEmpty()) {
            "최근 알바: 대기 중"
        } else {
            "최근 알바: " + model.partTimeStatus
        }
        tvPartTimeStatus.setTextColor(
            when {
                model.partTime -> Color.parseColor("#CBD5E1")
                else -> Color.parseColor("#94A3B8")
            }
        )

        // 아레나 자동 도전 (v5) 버튼·상태
        btnArenaToggle.text = if (model.arenaAuto) "아레나: ON" else "아레나: OFF"
        btnArenaToggle.setTextColor(if (model.arenaAuto) Color.WHITE else Color.parseColor("#CBD5E1"))
        btnArenaToggle.background = if (model.arenaAuto) {
            roundedBg(
                Color.parseColor("#14532D"),
                Color.parseColor("#22C55E"),
                dp(8),
                dp(1)
            )
        } else {
            roundedBg(
                Color.parseColor("#2A3444"),
                Color.parseColor("#475569"),
                dp(8),
                dp(1)
            )
        }
        tvArenaStatus.text = if (model.arenaStatus.isEmpty()) {
            "최근 아레나: 대기 중"
        } else {
            "최근 아레나: " + model.arenaStatus
        }
        tvArenaStatus.setTextColor(
            when {
                model.arenaAuto -> Color.parseColor("#CBD5E1")
                else -> Color.parseColor("#94A3B8")
            }
        )

        // 길드 토벌전 자동 재도전 (v7.3) 버튼·상태
        btnGuildRaidToggle.text = if (model.guildRaid) "토벌전: ON" else "토벌전: OFF"
        btnGuildRaidToggle.setTextColor(if (model.guildRaid) Color.WHITE else Color.parseColor("#CBD5E1"))
        btnGuildRaidToggle.background = if (model.guildRaid) {
            roundedBg(
                Color.parseColor("#14532D"),
                Color.parseColor("#22C55E"),
                dp(8),
                dp(1)
            )
        } else {
            roundedBg(
                Color.parseColor("#2A3444"),
                Color.parseColor("#475569"),
                dp(8),
                dp(1)
            )
        }
        tvGuildRaidStatus.text = if (model.guildRaidStatus.isEmpty()) {
            "최근 토벌전: 대기 중"
        } else {
            "최근 토벌전: " + model.guildRaidStatus
        }
        tvGuildRaidStatus.setTextColor(
            when {
                model.guildRaid -> Color.parseColor("#CBD5E1")
                else -> Color.parseColor("#94A3B8")
            }
        )
        tvGuildRaidStats.text = GuildRaidBotEngine.formatStatsSummary(
            model.guildRaidScoreCount, model.guildRaidScoreSum, model.guildRaidScoreLast
        )
        tvGuildRaidStats.setTextColor(
            when {
                model.guildRaidScoreCount > 0 && model.guildRaidScoreLast > 0 -> Color.parseColor("#FBBF24")
                else -> Color.parseColor("#94A3B8")
            }
        )

        // 쿠키 1~40위 & 레벨 복구 / 던전 자동 (v6) 토글·중지·상태
        btnCookieToggle.text = if (model.cookieDungeon) {
            context.getString(R.string.vd_overlay_on)
        } else {
            context.getString(R.string.vd_overlay_off)
        }
        btnCookieToggle.setTextColor(if (model.cookieDungeon) Color.WHITE else Color.parseColor("#CBD5E1"))
        btnCookieToggle.background = if (model.cookieDungeon) {
            roundedBg(
                Color.parseColor("#14532D"),
                Color.parseColor("#22C55E"),
                dp(8),
                dp(1)
            )
        } else {
            roundedBg(
                Color.parseColor("#2A3444"),
                Color.parseColor("#475569"),
                dp(8),
                dp(1)
            )
        }
        tvCookieStatus.text = if (model.cookieStatus.isEmpty()) {
            context.getString(R.string.vd_overlay_status_none)
        } else {
            context.getString(R.string.vd_overlay_status_prefix) + model.cookieStatus
        }
        tvCookieStatus.setTextColor(
            when {
                model.cookieDungeon -> Color.parseColor("#CBD5E1")
                else -> Color.parseColor("#94A3B8")
            }
        )

        val sb = StringBuilder()
        sb.append("인식 CP: ").append(model.cpText ?: "아직 못 읽음")
        sb.append("\n컷: ").append(model.cutText)
        if (model.ratioPct != null && model.dmg != null) {
            sb.append("  ·  ")
                .append(CpParser.formatPercent1(model.ratioPct))
                .append("%  ·  피해 ")
                .append(model.dmg)
                .append("%")
        }
        if (model.mode == CpCalculator.MODE_RIFT && model.set > 0) {
            sb.append("\n세트 ").append(model.set)
        }
        tvReadout.text = sb.toString()
    }

    private fun buildRowView(row: NearRow): TextView {
        val tv = TextView(context)
        val pctText = if (row.ratioPct != null) {
            CpParser.formatPercent1(row.ratioPct) + "%"
        } else {
            "—"
        }
        val dmgText = if (row.dmg != null) "피해 ${row.dmg}%" else "피해 —"
        tv.text = String.format(Locale.US, "%s   %s   %s", row.label, pctText, dmgText)
        tv.setTextColor(if (row.current) Color.WHITE else colorFor(row.ratioPct))
        tv.textSize = if (row.current) 14f else 13f
        tv.setTypeface(if (row.current) Typeface.DEFAULT_BOLD else Typeface.DEFAULT)
        tv.setPadding(dp(8), dp(5), dp(8), dp(5))
        if (row.current) {
            tv.background = roundedBg(
                Color.parseColor("#334155"),
                Color.parseColor("#64748B"),
                dp(8),
                dp(1)
            )
        }
        tv.setOnClickListener { listener.onStageSelected(row.stage) }
        return tv
    }

    private fun mainText(m: OverlayModel): String {
        val prefix = if (m.mode == CpCalculator.MODE_MAIN) "일반 " else "이면 "
        if (m.stageIndex <= 0) {
            return if (m.mode == CpCalculator.MODE_MAIN) "일반 스테이지" else "이면 · 단계 인식 중…"
        }
        val pct = m.ratioPct
        val dmg = m.dmg
        if (pct == null || dmg == null) {
            return prefix + m.stageLabel + " · CP 인식 중…"
        }
        return prefix + m.stageLabel + " · " + CpParser.formatPercent1(pct) + "% (피해 " + dmg + "%)"
    }

    private fun colorFor(pct: Double?): Int = when {
        pct == null -> Color.WHITE
        pct >= 100.0 -> Color.parseColor("#4ADE80")
        pct >= 75.0 -> Color.parseColor("#FBBF24")
        else -> Color.parseColor("#F87171")
    }
}
