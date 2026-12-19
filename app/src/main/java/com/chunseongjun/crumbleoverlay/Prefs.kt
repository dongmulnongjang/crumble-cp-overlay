package com.chunseongjun.crumbleoverlay

import android.content.Context
import android.content.SharedPreferences
import java.util.Locale

/**
 * 메인 화면(Activity)과 오버레이 서비스가 같은 값을 보고 쓰는 저장소.
 * 서비스가 화면에서 읽은 단계·CP를 여기에 적으면 메인 화면이 바로 표시를 갱신한다.
 */
object Prefs {
    private const val FILE = "crumble_overlay_prefs"

    const val KEY_MODE = "mode"                        // "rift" | "main"
    const val KEY_MANUAL_RIFT = "manual_stage_rift"    // -1 = 자동(OCR 단계 따라감), 1..100 = 수동
    const val KEY_MAIN_STAGE = "main_stage"            // 1..14580 (일반 스테이지 번호)
    const val KEY_LAST_RIFT_STAGE = "last_rift_stage"  // 0 = 아직 못 읽음
    const val KEY_LAST_CP = "last_cp"                  // 0 = 아직 못 읽음
    const val KEY_RUNNING = "service_running"
    const val KEY_STATUS = "status_message"
    const val KEY_BOSS_AUTO = "boss_auto_move_enabled" // 보스 등장 시 오른쪽으로 밀기 (기본 OFF)
    const val KEY_BOSS_MOVE_MS = "boss_move_ms"        // 미는 시간(ms), 기본 2000ms

    const val DEFAULT_BOSS_MOVE_MS = 2000L
    const val MIN_BOSS_MOVE_MS = 500L
    const val MAX_BOSS_MOVE_MS = 4000L
    const val STEP_BOSS_MOVE_MS = 500L

    fun get(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun mode(p: SharedPreferences): String {
        val m = p.getString(KEY_MODE, CpCalculator.MODE_RIFT)
        return if (m == CpCalculator.MODE_MAIN) CpCalculator.MODE_MAIN else CpCalculator.MODE_RIFT
    }

    fun manualRiftStage(p: SharedPreferences): Int = p.getInt(KEY_MANUAL_RIFT, -1)

    fun mainStage(p: SharedPreferences): Int = p.getInt(KEY_MAIN_STAGE, 1)

    fun lastRiftStage(p: SharedPreferences): Int = p.getInt(KEY_LAST_RIFT_STAGE, 0)

    fun lastCp(p: SharedPreferences): Long = p.getLong(KEY_LAST_CP, 0L)

    /** 보스 등장 시 오른쪽 이동 기능이 켜져 있는가? (기본 꺼짐) */
    fun isBossAutoMoveEnabled(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_BOSS_AUTO, false)

    /** 보스 등장 시 미는 시간(ms). 0.5초~4.0초 범위로 맞춘다. */
    fun bossMoveMs(p: SharedPreferences): Long =
        p.getLong(KEY_BOSS_MOVE_MS, DEFAULT_BOSS_MOVE_MS)
            .coerceIn(MIN_BOSS_MOVE_MS, MAX_BOSS_MOVE_MS)

    fun setBossMoveMs(p: SharedPreferences, ms: Long) {
        p.edit().putLong(KEY_BOSS_MOVE_MS, ms.coerceIn(MIN_BOSS_MOVE_MS, MAX_BOSS_MOVE_MS)).apply()
    }

    fun formatBossMoveSeconds(ms: Long): String =
        String.format(Locale.US, "%.1f초", ms / 1000.0)
}
