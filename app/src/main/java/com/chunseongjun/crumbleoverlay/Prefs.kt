package com.chunseongjun.crumbleoverlay

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 보스별 프리셋 규칙 한 개: 보스 이름에 keyword 가 들어 있으면 preset(1~7) 로 바꾼다. */
data class BossRule(val keyword: String, val preset: Int)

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

    // ---- 보스별 프리셋 자동 전환 (선택 기능 · 기본 OFF) ----
    const val KEY_BOSS_PRESET_AUTO = "boss_preset_auto_enabled" // 보스 이름에 맞는 프리셋으로 자동 전환 (기본 false)
    const val KEY_BOSS_PRESET_RULES = "boss_preset_rules"       // [{"keyword":"늑대","preset":2}, ...] JSON 배열
    const val KEY_LAST_BOSS_NAME = "last_boss_name"             // 마지막으로 OCR 로 읽은 보스 이름

    // ---- 부스러기 쟁탈전 자동 수거 (선택 기능 · 기본 OFF) ----
    const val KEY_CRUMBS_AUTO_COLLECT = "crumbs_auto_collect_enabled" // 일정 시간마다 의뢰 지도 4곳 수거 (기본 false)
    const val KEY_CRUMBS_INTERVAL_MIN = "crumbs_interval_min"         // 수거 간격(분): 1 / 5 / 10 / 20 / 30 / 60
    const val KEY_LAST_CRUMBS_COLLECT = "last_crumbs_collect"         // 마지막 수거 상태 문자열 (예: "23:12 · 1분 수거 터치 완료 (돈→받기→6시X)")
    // v7.8: 예전 설치에 저장된 간격(10/30분)을 한 번만 1분으로 맞추기 위한 표식
    const val KEY_CRUMBS_INTERVAL_V2 = "crumbs_interval_v2_migrated"

    // v7.8: 쟁탈전 수거를 "1분마다 돈→보상 받기→6시 X 터치" 만 하는 방식으로 바꿔 기본 간격을 1분으로
    const val DEFAULT_CRUMBS_INTERVAL_MIN = 1
    const val DEFAULT_CRUMBS_INTERVAL_MS = 1 * 60 * 1000L
    val CRUMBS_INTERVAL_CHOICES = intArrayOf(1, 5, 10, 20, 30, 60)

    // ---- 부스러기 쟁탈전 밤새 풀자동 (v4 · 기본 OFF) ----
    const val KEY_CRUMBS_FULL_AUTO = "crumbs_full_auto_enabled"   // 밤새 풀자동 마스터 스위치 (기본 false)
    const val KEY_CRUMBS_STRONG_HOURS = "crumbs_strong_hours"     // 강한 상대 공격 기준(시간): 4/6/8, 0 = 공격 안 함
    const val KEY_CRUMBS_AUTO_HIRE = "crumbs_auto_hire"           // 공격 전 곰젤리 최대 고용 (기본 true)
    const val KEY_CRUMBS_AUTO_UNLOCK = "crumbs_auto_unlock"       // 자물쇠 봉인 포탈 자동 해제 (기본 true)
    const val KEY_CRUMBS_AUTO_REPLACE = "crumbs_auto_replace"     // 승리 시 더 좋은 포탈 자동 교체 (기본 true)
    const val KEY_CRUMBS_AUTO_REFRESH = "crumbs_auto_refresh"     // 12시간 새로고침 & 자동 정찰 (기본 true)
    const val KEY_CRUMBS_FULL_STATUS = "crumbs_full_status"       // 최근 풀자동 상태 문자열
    // ---- v7.4: 풀자동 시 아르바이트 연계 (공격할 포탈이 없으면 정찰 보내기 → 갈색 다이아 '정찰 완료!' 탭 → 아르바이트) · 기본 ON ----
    const val KEY_CRUMBS_CHAIN_PT = "crumbs_chain_parttime_enabled"

    const val DEFAULT_CRUMBS_STRONG_HOURS = 4
    val CRUMBS_STRONG_HOUR_CHOICES = intArrayOf(4, 6, 8, 0)
    const val DEFAULT_CRUMBS_FULL_STATUS = "대기 중"

    // ---- 아르바이트 자동화 (v5 · 기본 OFF) ----
    const val KEY_PARTTIME_AUTO = "parttime_auto_enabled"     // 아르바이트 자동화 마스터 스위치 (기본 false)
    const val KEY_PARTTIME_STATUS = "parttime_status"         // 최근 아르바이트 상태 문자열

    // ---- 아레나 자동 도전 (v5 · 기본 OFF) ----
    const val KEY_ARENA_AUTO = "arena_auto_enabled"           // 아레나 자동 도전 마스터 스위치 (기본 false)
    const val KEY_ARENA_USE_DIAMOND = "arena_use_diamond"     // 새로고침 다이아 사용 허용 (기본 true)
    const val KEY_ARENA_MAX_REFRESH = "arena_max_refresh"     // 최대 새로고침 안전 한도: 20/50/100/0(무제한)
    const val KEY_ARENA_STATUS = "arena_status"               // 최근 아레나 상태 문자열

    const val DEFAULT_ARENA_MAX_REFRESH = 50
    val ARENA_MAX_REFRESH_CHOICES = intArrayOf(20, 50, 100, 0)
    const val DEFAULT_PARTTIME_STATUS = "대기 중"
    const val DEFAULT_ARENA_STATUS = "대기 중"

    // ---- 쿠키 레벨 백업 · 1~40위 세팅 · 크럼블 던전 자동 · 원래대로 복구 (v6 · 기본 OFF) ----
    const val KEY_COOKIE_RANK_BACKUP = "cookie_rank_backup_json"       // {"쿠키이름":원래레벨,...} JSON
    const val KEY_COOKIE_RANK_STATUS = "cookie_rank_status"           // 최근 상태 문자열
    const val KEY_CRUMBLE_DUNGEON_AUTO = "crumble_dungeon_auto_enabled" // 던전 열쇠 0/5까지 자동 (기본 false)
    const val DEFAULT_COOKIE_RANK_STATUS = "대기 중"

    // ---- 기기 화면 비율 프로필 (v7 · 기본 auto) ----
    const val KEY_DEVICE_PROFILE = "device_profile" // "auto" | "phone" | "tablet_10_16"

    // ---- 상단 HUD 위치 보정 (v7.9) ----
    //   폰(컷아웃 있음) = 0.0 / LD플레이어처럼 컷아웃·상태바 없는 화면 = -0.085 (화면 폭 W 비율)
    const val KEY_HUD_SHIFT_W = "hud_shift_w"               // HudBands.SHIFT_PHONE | SHIFT_NO_CUTOUT
    const val KEY_HUD_SHIFT_CONFIRMED = "hud_shift_confirmed" // 한 번이라도 읽혀서 위치를 확정했는지

    // ---- 진단 로그 (v7.2 · 최근 동작·멈춤 이유를 앱 화면에서 보고 복사) ----
    const val KEY_DIAG_LOG = "diag_log"                 // 최근 실행 로그 (줄바꿈 문자열, 최대 DIAG_LOG_MAX_LINES줄)
    const val DIAG_LOG_MAX_LINES = 150

    // ---- 길드 토벌전 자동 재도전 (v7.3 · 기본 OFF) ----
    const val KEY_GUILD_RAID_AUTO = "guild_raid_auto_enabled"   // 길드 토벌전 자동 재도전 마스터 스위치 (기본 false)
    const val KEY_GUILD_RAID_STATUS = "guild_raid_status"       // 최근 토벌전 상태 문자열
    const val KEY_GUILD_RAID_COUNT = "guild_raid_count"         // 완료 횟수 (스위치를 켤 때 0부터 다시 셈)
    // ---- v7.6: 토벌전 점수 기록 (영구 누적 — 사용자가 '기록 초기화' 를 누를 때만 0) ----
    const val KEY_GUILD_RAID_SCORE_SUM = "guild_raid_score_sum"       // 누적 점수 합 (Long)
    const val KEY_GUILD_RAID_SCORE_COUNT = "guild_raid_score_count"   // 점수를 기록한 판 수 (Int)
    const val KEY_GUILD_RAID_SCORE_LAST = "guild_raid_score_last"     // 최근 점수 (Long)
    const val KEY_GUILD_RAID_SCORE_MAX = "guild_raid_score_max"       // 최고 점수 (Long)
    // ---- v7.7: 최저 점수 + 회차별 전체 기록 (최대 200건, 한 줄에 epochMillis:score) ----
    const val KEY_GUILD_RAID_SCORE_MIN = "guild_raid_score_min"         // 최저 점수 (Long, 0 = 아직 없음)
    const val KEY_GUILD_RAID_SCORE_HISTORY = "guild_raid_score_history" // 회차별 기록 (오래된 것부터, 최대 200건)
    const val DEFAULT_GUILD_RAID_STATUS = "대기 중"

    const val DEFAULT_BOSS_MOVE_MS = 2000L
    const val MIN_BOSS_MOVE_MS = 500L
    const val MAX_BOSS_MOVE_MS = 4000L
    const val STEP_BOSS_MOVE_MS = 500L

    const val PRESET_MIN = 1
    const val PRESET_MAX = 7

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

    // ---------------------------------------------------------------------
    // 보스별 프리셋 자동 전환
    // ---------------------------------------------------------------------

    /** 보스별 프리셋 자동 전환이 켜져 있는가? (기본 꺼짐) */
    fun isBossPresetAutoEnabled(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_BOSS_PRESET_AUTO, false)

    /** 마지막으로 OCR 로 읽은 보스 이름. 아직 없으면 빈 문자열. */
    fun lastBossName(p: SharedPreferences): String =
        p.getString(KEY_LAST_BOSS_NAME, "") ?: ""

    fun setLastBossName(p: SharedPreferences, name: String) {
        p.edit().putString(KEY_LAST_BOSS_NAME, name).apply()
    }

    /**
     * OCR 로 읽은 보스 이름을 다듬는다.
     *  - 줄바꿈/연속 공백 → 공백 한 칸
     *  - 앞뒤의 군더더기 문장부호·기호 제거 (예: "• 초코크림 늑대 망치공주 •" → "초코크림 늑대 망치공주")
     */
    fun cleanBossName(raw: String): String {
        val s = raw.replace(Regex("\\s+"), " ").trim()
        return s.trim { !it.isLetterOrDigit() }
    }

    /** 비교용 열쇠: 공백을 모두 지우고 소문자로 (예: "초코크림 늑대" == "초코크림늑대"). */
    fun normalizeBossKey(s: String): String =
        s.replace(Regex("\\s+"), "").lowercase(Locale.ROOT)

    /** 저장된 규칙 목록을 읽는다. JSON 이 깨져 있으면 빈 목록. */
    fun getBossRules(p: SharedPreferences): List<BossRule> {
        val raw = p.getString(KEY_BOSS_PRESET_RULES, "[]") ?: "[]"
        val out = ArrayList<BossRule>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val keyword = cleanBossName(o.optString("keyword", ""))
                val preset = o.optInt("preset", 0)
                if (keyword.isNotEmpty() && preset in PRESET_MIN..PRESET_MAX) {
                    out.add(BossRule(keyword, preset))
                }
            }
        } catch (_: Throwable) {
            // 깨진 JSON 은 무시하고 빈 목록으로 동작
        }
        return out
    }

    /** 규칙 목록을 [{"keyword":"...","preset":N}, ...] JSON 으로 저장한다. */
    fun saveBossRules(p: SharedPreferences, rules: List<BossRule>) {
        val arr = JSONArray()
        for (r in rules) {
            val keyword = cleanBossName(r.keyword)
            if (keyword.isEmpty()) continue
            val o = JSONObject()
            o.put("keyword", keyword)
            o.put("preset", r.preset.coerceIn(PRESET_MIN, PRESET_MAX))
            arr.put(o)
        }
        p.edit().putString(KEY_BOSS_PRESET_RULES, arr.toString()).apply()
    }

    /**
     * OCR 로 읽은 보스 이름에 맞는 프리셋(1..7)을 찾는다. 맞는 규칙이 없으면 null.
     *  - 공백을 모두 지워 비교하므로 "초코크림 늑대" / "초코크림늑대" 둘 다 같은 규칙으로 잡힌다.
     *  - 규칙 keyword 가 보스 이름의 일부(substring)이면 일치. 예) "늑대" → "초코크림 늑대 망치공주"
     *  - 먼저 등록한 규칙이 우선한다.
     */
    fun findPresetForBoss(bossName: String, rules: List<BossRule>): Int? {
        val boss = normalizeBossKey(bossName)
        if (boss.isEmpty()) return null
        for (r in rules) {
            val kw = normalizeBossKey(r.keyword)
            if (kw.isEmpty()) continue
            if (boss.contains(kw)) return r.preset.coerceIn(PRESET_MIN, PRESET_MAX)
        }
        return null
    }

    /** 저장된 규칙에서 바로 찾는 편의 함수. */
    fun findPresetForBoss(p: SharedPreferences, bossName: String): Int? =
        findPresetForBoss(bossName, getBossRules(p))

    // ---------------------------------------------------------------------
    // 부스러기 쟁탈전 자동 수거
    // ---------------------------------------------------------------------

    /** 부스러기 쟁탈전 자동 수거가 켜져 있는가? (기본 꺼짐) */
    fun isCrumbsAutoCollectEnabled(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_CRUMBS_AUTO_COLLECT, false)

    /** v7.8: 예전 설치에 남아 있던 간격(10/30분 등)을 한 번만 1분으로 맞춘다. (그 뒤 사용자가 바꾸면 그대로 유지) */
    fun migrateCrumbsIntervalV2(p: SharedPreferences) {
        try {
            if (p.getBoolean(KEY_CRUMBS_INTERVAL_V2, false)) return
            p.edit().putInt(KEY_CRUMBS_INTERVAL_MIN, DEFAULT_CRUMBS_INTERVAL_MIN)
                .putBoolean(KEY_CRUMBS_INTERVAL_V2, true).apply()
        } catch (_: Throwable) {
        }
    }

    /** 수거 간격(분). 목록(1/5/10/20/30/60)에 없는 값이면 기본 1분. */
    fun crumbsIntervalMin(p: SharedPreferences): Int {
        migrateCrumbsIntervalV2(p)
        val v = p.getInt(KEY_CRUMBS_INTERVAL_MIN, DEFAULT_CRUMBS_INTERVAL_MIN)
        return if (CRUMBS_INTERVAL_CHOICES.contains(v)) v else DEFAULT_CRUMBS_INTERVAL_MIN
    }

    fun setCrumbsIntervalMin(p: SharedPreferences, minutes: Int) {
        val v = if (CRUMBS_INTERVAL_CHOICES.contains(minutes)) minutes else DEFAULT_CRUMBS_INTERVAL_MIN
        p.edit().putInt(KEY_CRUMBS_INTERVAL_MIN, v).apply()
    }

    /** 수거 간격(ms). */
    fun crumbsIntervalMs(p: SharedPreferences): Long =
        crumbsIntervalMin(p) * 60_000L

    /** 마지막 수거 상태 문자열. 아직 없으면 "없음". */
    fun lastCrumbsCollect(p: SharedPreferences): String =
        p.getString(KEY_LAST_CRUMBS_COLLECT, "없음") ?: "없음"

    fun setLastCrumbsCollect(p: SharedPreferences, text: String) {
        p.edit().putString(KEY_LAST_CRUMBS_COLLECT, text).apply()
    }

    // ---------------------------------------------------------------------
    // 부스러기 쟁탈전 밤새 풀자동 (v4)
    // ---------------------------------------------------------------------

    /** 밤새 풀자동 마스터 스위치 (기본 OFF) */
    fun isCrumbsFullAutoEnabled(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_CRUMBS_FULL_AUTO, false)

    /** 강한 상대 공격 기준(시간). 목록(4/6/8/0)에 없는 값이면 기본 4시간. 0 = 공격 안 함 */
    fun crumbsStrongHours(p: SharedPreferences): Int {
        val v = p.getInt(KEY_CRUMBS_STRONG_HOURS, DEFAULT_CRUMBS_STRONG_HOURS)
        return if (CRUMBS_STRONG_HOUR_CHOICES.contains(v)) v else DEFAULT_CRUMBS_STRONG_HOURS
    }

    fun setCrumbsStrongHours(p: SharedPreferences, hours: Int) {
        val v = if (CRUMBS_STRONG_HOUR_CHOICES.contains(hours)) hours else DEFAULT_CRUMBS_STRONG_HOURS
        p.edit().putInt(KEY_CRUMBS_STRONG_HOURS, v).apply()
    }

    /** 공격 전 곰젤리 최대 고용 (기본 ON) */
    fun isCrumbsAutoHireEnabled(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_CRUMBS_AUTO_HIRE, true)

    /** 자물쇠 봉인 포탈 자동 해제 (기본 ON) */
    fun isCrumbsAutoUnlockEnabled(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_CRUMBS_AUTO_UNLOCK, true)

    /** 승리 시 더 좋은 포탈 자동 교체 (기본 ON) */
    fun isCrumbsAutoReplaceEnabled(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_CRUMBS_AUTO_REPLACE, true)

    /** 12시간 새로고침 & 자동 정찰 (기본 ON) */
    fun isCrumbsAutoRefreshEnabled(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_CRUMBS_AUTO_REFRESH, true)

    /** v7.4: 풀자동 시 아르바이트 연계 (기본 ON) — 공격할 포탈이 없으면 정찰 보내기 → 갈색 다이아 '정찰 완료!' → 아르바이트 자동 진행 */
    fun isCrumbsChainPartTimeEnabled(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_CRUMBS_CHAIN_PT, true)

    fun setCrumbsChainPartTimeEnabled(p: SharedPreferences, enabled: Boolean) {
        p.edit().putBoolean(KEY_CRUMBS_CHAIN_PT, enabled).apply()
    }

    /** 최근 풀자동 상태 문자열 */
    fun crumbsFullStatus(p: SharedPreferences): String =
        p.getString(KEY_CRUMBS_FULL_STATUS, DEFAULT_CRUMBS_FULL_STATUS) ?: DEFAULT_CRUMBS_FULL_STATUS

    fun setCrumbsFullStatus(p: SharedPreferences, text: String) {
        p.edit().putString(KEY_CRUMBS_FULL_STATUS, text).apply()
    }

    // ---------------------------------------------------------------------
    // 아르바이트 자동화 (v5)
    // ---------------------------------------------------------------------

    /** 아르바이트 자동화 스위치 (기본 OFF) */
    fun isPartTimeAutoEnabled(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_PARTTIME_AUTO, false)

    fun partTimeStatus(p: SharedPreferences): String =
        p.getString(KEY_PARTTIME_STATUS, DEFAULT_PARTTIME_STATUS) ?: DEFAULT_PARTTIME_STATUS

    fun setPartTimeStatus(p: SharedPreferences, text: String) {
        p.edit().putString(KEY_PARTTIME_STATUS, text).apply()
    }

    // ---------------------------------------------------------------------
    // 아레나 자동 도전 (v5)
    // ---------------------------------------------------------------------

    /** 아레나 자동 도전 스위치 (기본 OFF) */
    fun isArenaAutoEnabled(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_ARENA_AUTO, false)

    /** 새로고침 다이아 사용 허용 (기본 ON — 사용자 요청) */
    fun isArenaUseDiamondEnabled(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_ARENA_USE_DIAMOND, true)

    /** 최대 새로고침 안전 한도. 목록(20/50/100/0)에 없으면 기본 50. 0 = 무제한 */
    fun arenaMaxRefresh(p: SharedPreferences): Int {
        val v = p.getInt(KEY_ARENA_MAX_REFRESH, DEFAULT_ARENA_MAX_REFRESH)
        return if (ARENA_MAX_REFRESH_CHOICES.contains(v)) v else DEFAULT_ARENA_MAX_REFRESH
    }

    fun setArenaMaxRefresh(p: SharedPreferences, value: Int) {
        val v = if (ARENA_MAX_REFRESH_CHOICES.contains(value)) value else DEFAULT_ARENA_MAX_REFRESH
        p.edit().putInt(KEY_ARENA_MAX_REFRESH, v).apply()
    }

    fun arenaStatus(p: SharedPreferences): String =
        p.getString(KEY_ARENA_STATUS, DEFAULT_ARENA_STATUS) ?: DEFAULT_ARENA_STATUS

    fun setArenaStatus(p: SharedPreferences, text: String) {
        p.edit().putString(KEY_ARENA_STATUS, text).apply()
    }

    // ---------------------------------------------------------------------
    // 쿠키 레벨 백업 · 1~40위 세팅 · 크럼블 던전 자동 · 원래대로 복구 (v6)
    // ---------------------------------------------------------------------

    /** 크럼블 던전 자동 진행 스위치 (기본 OFF) */
    fun isCrumbleDungeonAutoEnabled(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_CRUMBLE_DUNGEON_AUTO, false)

    /** 백업 스냅샷 JSON 문자열 (아직 없으면 빈 문자열) */
    fun cookieRankBackupJson(p: SharedPreferences): String =
        p.getString(KEY_COOKIE_RANK_BACKUP, "") ?: ""

    fun setCookieRankBackupJson(p: SharedPreferences, json: String) {
        p.edit().putString(KEY_COOKIE_RANK_BACKUP, json).apply()
    }

    /** 백업 스냅샷을 Map 으로 읽는다 (쿠키이름 → 원래레벨). */
    fun cookieRankBackup(p: SharedPreferences): Map<String, Int> =
        CookieRankEngine.decodeBackup(cookieRankBackupJson(p))

    /** 백업된 쿠키 수 */
    fun cookieRankBackupCount(p: SharedPreferences): Int = cookieRankBackup(p).size

    /** 백업 스냅샷을 저장한다. */
    fun saveCookieRankBackup(p: SharedPreferences, backup: Map<String, Int>) {
        setCookieRankBackupJson(p, CookieRankEngine.encodeBackup(backup))
    }

    fun cookieRankStatus(p: SharedPreferences): String =
        p.getString(KEY_COOKIE_RANK_STATUS, DEFAULT_COOKIE_RANK_STATUS) ?: DEFAULT_COOKIE_RANK_STATUS

    fun setCookieRankStatus(p: SharedPreferences, text: String) {
        p.edit().putString(KEY_COOKIE_RANK_STATUS, text).apply()
    }

    // ---------------------------------------------------------------------
    // 기기 화면 비율 프로필 (v7)
    // ---------------------------------------------------------------------

    /** 기기 프로필 선택값: "auto"(기본) | "phone" | "tablet_10_16" */
    fun deviceProfile(p: SharedPreferences): String =
        ScreenProfile.normalizeSelection(p.getString(KEY_DEVICE_PROFILE, ScreenProfile.SELECT_AUTO))

    fun setDeviceProfile(p: SharedPreferences, value: String) {
        p.edit().putString(KEY_DEVICE_PROFILE, ScreenProfile.normalizeSelection(value)).apply()
    }

    // ---------------------------------------------------------------------
    // 진단 로그 (v7.2)
    //  - 풀자동·알바·아레나·크럼블 던전이 왜 멈췄는지 앱 메인 화면에서 바로 보고 복사한다.
    //  - 개인 닉네임·계정값은 적지 않고, 화면 글자 조각과 판단 결과만 남긴다.
    // ---------------------------------------------------------------------

    private val diagLock = Any()

    /** 진단 로그 한 줄 추가 (최대 DIAG_LOG_MAX_LINES줄, 오래된 줄부터 버림). */
    fun appendDiagLog(p: SharedPreferences, tag: String, msg: String) {
        try {
            val time = SimpleDateFormat("HH:mm:ss", Locale.KOREA).format(Date())
            val clean = msg.replace(Regex("\\s+"), " ").trim().take(240)
            val line = time + " [" + tag + "] " + clean
            synchronized(diagLock) {
                val old = p.getString(KEY_DIAG_LOG, "") ?: ""
                val lines = ArrayList<String>()
                if (old.isNotEmpty()) {
                    for (s in old.split("\n")) if (s.isNotEmpty()) lines.add(s)
                }
                lines.add(line)
                while (lines.size > DIAG_LOG_MAX_LINES) lines.removeAt(0)
                p.edit().putString(KEY_DIAG_LOG, lines.joinToString("\n")).apply()
            }
        } catch (_: Throwable) {
        }
    }

    /** 저장된 진단 로그 전체 (최근 줄이 끝). */
    fun diagLog(p: SharedPreferences): String = p.getString(KEY_DIAG_LOG, "") ?: ""

    /** 진단 로그 비우기. */
    fun clearDiagLog(p: SharedPreferences) {
        try {
            synchronized(diagLock) {
                p.edit().putString(KEY_DIAG_LOG, "").apply()
            }
        } catch (_: Throwable) {
        }
    }

    // ---------------------------------------------------------------------
    // 길드 토벌전 자동 재도전 (v7.3)
    //   길드 토벌전 로비에서 도전하기! → BATTLE OVER! → X → 다시 도전하기! 반복.
    //   기본 OFF. 켜면 완료 횟수를 0부터 다시 센다.
    // ---------------------------------------------------------------------

    /** 길드 토벌전 자동 재도전 스위치 (기본 OFF) */
    fun isGuildRaidEnabled(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_GUILD_RAID_AUTO, false)

    fun setGuildRaidEnabled(p: SharedPreferences, enabled: Boolean) {
        p.edit().putBoolean(KEY_GUILD_RAID_AUTO, enabled).apply()
    }

    /** 최근 토벌전 상태 문자열 (아직 없으면 "대기 중") */
    fun guildRaidStatus(p: SharedPreferences): String =
        p.getString(KEY_GUILD_RAID_STATUS, DEFAULT_GUILD_RAID_STATUS) ?: DEFAULT_GUILD_RAID_STATUS

    fun setGuildRaidStatus(p: SharedPreferences, text: String) {
        p.edit().putString(KEY_GUILD_RAID_STATUS, text).apply()
    }

    /** 완료 횟수 (BATTLE OVER! 결과를 닫고 한 판을 마칠 때마다 +1) */
    fun guildRaidCount(p: SharedPreferences): Int = p.getInt(KEY_GUILD_RAID_COUNT, 0)

    fun setGuildRaidCount(p: SharedPreferences, count: Int) {
        p.edit().putInt(KEY_GUILD_RAID_COUNT, count.coerceAtLeast(0)).apply()
    }

    // ---------------------------------------------------------------------
    // v7.6: 길드 토벌전 점수 기록 (판 수 · 평균 · 최근 · 최고)
    //  - 단순 재실행·스위치 ON/OFF 로는 지우지 않는다. resetGuildRaidScoreStats() 만 0 으로 되돌린다.
    // ---------------------------------------------------------------------

    fun guildRaidScoreSum(p: SharedPreferences): Long = p.getLong(KEY_GUILD_RAID_SCORE_SUM, 0L)

    fun guildRaidScoreCount(p: SharedPreferences): Int = p.getInt(KEY_GUILD_RAID_SCORE_COUNT, 0).coerceAtLeast(0)

    fun guildRaidScoreLast(p: SharedPreferences): Long = p.getLong(KEY_GUILD_RAID_SCORE_LAST, 0L)

    fun guildRaidScoreMax(p: SharedPreferences): Long = p.getLong(KEY_GUILD_RAID_SCORE_MAX, 0L)

    /** v7.7: 최저 점수 (0 = 아직 기록 없음) */
    fun guildRaidScoreMin(p: SharedPreferences): Long = p.getLong(KEY_GUILD_RAID_SCORE_MIN, 0L)

    /** v7.7: 회차별 기록 저장 문자열 ("epochMillis:score" 줄, 오래된 것부터) */
    fun guildRaidScoreHistoryRaw(p: SharedPreferences): String =
        p.getString(KEY_GUILD_RAID_SCORE_HISTORY, "") ?: ""

    /** v7.7: 회차별 점수 목록 (깨진 줄은 건너뛰고 최신 200건, 오래된 것부터) */
    fun guildRaidScoreHistory(p: SharedPreferences): List<GuildRaidBotEngine.ScoreEntry> =
        GuildRaidBotEngine.parseHistory(guildRaidScoreHistoryRaw(p))

    /**
     * v7.7: 점수 하나를 누적 기록하고 새 판 수를 돌려준다.
     *  합 · 판 수 · 최근 · 최고 · 최저 · 회차별 기록을 한 번에 갱신한다 (최대 200건).
     */
    fun recordGuildRaidScore(
        p: SharedPreferences,
        score: Long,
        timestampMs: Long = System.currentTimeMillis()
    ): Int {
        if (score <= 0L) return guildRaidScoreCount(p)
        val prevCount = guildRaidScoreCount(p)
        val prevSum = guildRaidScoreSum(p)
        val prevMax = guildRaidScoreMax(p)
        val prevMin = guildRaidScoreMin(p)
        val nextCount = prevCount + 1
        val nextSum = if (prevSum > Long.MAX_VALUE - score) Long.MAX_VALUE else prevSum + score
        val nextMin = GuildRaidBotEngine.nextMinScore(prevMin, prevCount, score)
        val nextHistory = GuildRaidBotEngine.appendHistory(
            guildRaidScoreHistoryRaw(p),
            GuildRaidBotEngine.ScoreEntry(timestampMs, score)
        )
        p.edit()
            .putLong(KEY_GUILD_RAID_SCORE_SUM, nextSum)
            .putInt(KEY_GUILD_RAID_SCORE_COUNT, nextCount)
            .putLong(KEY_GUILD_RAID_SCORE_LAST, score)
            .putLong(KEY_GUILD_RAID_SCORE_MAX, Math.max(prevMax, score))
            .putLong(KEY_GUILD_RAID_SCORE_MIN, nextMin)
            .putString(KEY_GUILD_RAID_SCORE_HISTORY, nextHistory)
            .apply()
        return nextCount
    }

    /** v7.6 호환 이름 (v7.7 기록도 함께 갱신) */
    fun addGuildRaidScore(p: SharedPreferences, score: Long): Int = recordGuildRaidScore(p, score)

    /**
     * v7.7: 토벌전 점수 기록(합·판 수·최근·최고·최저·회차별 기록)을 전부 초기화한다.
     *  사용자가 '기록 초기화' 를 눌렀을 때만 불린다. 완료 횟수·상태는 그대로.
     */
    fun clearGuildRaidStats(p: SharedPreferences) {
        p.edit()
            .putLong(KEY_GUILD_RAID_SCORE_SUM, 0L)
            .putInt(KEY_GUILD_RAID_SCORE_COUNT, 0)
            .putLong(KEY_GUILD_RAID_SCORE_LAST, 0L)
            .putLong(KEY_GUILD_RAID_SCORE_MAX, 0L)
            .putLong(KEY_GUILD_RAID_SCORE_MIN, 0L)
            .putString(KEY_GUILD_RAID_SCORE_HISTORY, "")
            .apply()
    }

    /** v7.6 호환 이름 (v7.7 최저·기록까지 전부 초기화) */
    fun resetGuildRaidScoreStats(p: SharedPreferences) = clearGuildRaidStats(p)

    // ---- v7.9: 상단 HUD 밴드 위치 (폰 0.0 / 컷아웃 없음 -0.085W) ----
    fun hudShiftW(p: SharedPreferences): Double =
        HudBands.normalizeShift(p.getFloat(KEY_HUD_SHIFT_W, HudBands.SHIFT_PHONE.toFloat()).toDouble())

    fun hudShiftConfirmed(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_HUD_SHIFT_CONFIRMED, false)
}
