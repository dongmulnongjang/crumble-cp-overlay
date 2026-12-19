package com.chunseongjun.crumbleoverlay

import android.content.Context
import android.content.SharedPreferences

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
}
