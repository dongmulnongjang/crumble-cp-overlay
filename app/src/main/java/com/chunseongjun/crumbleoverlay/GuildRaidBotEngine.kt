package com.chunseongjun.crumbleoverlay

import java.util.Locale

/**
 * 길드 토벌전 자동 재도전(v7.3)의 순수 판단 로직.
 *
 *  흐름 (실측 영상 69초 · 420×902 프레임 1fps · 끝 구간 320×687 4fps):
 *    ① 길드 토벌전 입장(로비) 화면: "길드 토벌전 / 개인 랭킹 / 길드 랭킹 / 도전하기!" → 도전하기! 탭
 *    ② 전투(약 60초): "START!" 배너 뒤 자동 전투 → 2.0초 간격으로 화면 판별하며 조용히 대기 (v7.4: 2.5→2.0초)
 *    ③ "BATTLE OVER!" 결과 화면(최종 점수 카운트 애니메이션) → 약 0.6초 기다렸다가 (v7.4: 1.1→0.6초, X 버튼은 e_03 에서 이미 보임)
 *       아래 가운데 주황 X 탭 → 0.45초 뒤 (v7.4: 0.9→0.45초) 길드 토벌전 로비 복귀 확인 → 다시 도전하기! …
 *
 *  - 판단은 화면 글자(고정 UI 문구)와 화면 위치(OCR 박스·탭 비율)로만 한다.
 *    닉네임·계정값·길드원 이름은 전혀 쓰지 않는다.
 *  - Android API 에 의존하지 않아 단위 테스트(GuildRaidBotEngineTest.kt)와
 *    verify.py 미러로 검증한다.
 */
object GuildRaidBotEngine {

    /** 지금 화면 종류 */
    enum class Screen {
        LOBBY,      // 길드 토벌전 입장 화면 (길드 토벌전 · 개인/길드 랭킹 · 도전하기!)
        RESULT,     // BATTLE OVER! 결과 화면 (최종 점수 · 길드 순위 · 길드 점수 · 기여도)
        BATTLE,     // 전투 화면 (START! / Loading)
        OTHER
    }

    /** 도전하기! 탭 뒤에도 로비가 그대로일 때 다음 동작 */
    enum class LobbyRepeat { RETRY_PROBE, RETAP_CHALLENGE, STOP }

    /** 결과 화면 X 를 닫은 뒤 화면별 다음 동작 */
    enum class AfterClose { TAP_CHALLENGE, RETRY_CLOSE, RETRY_PROBE, STOP_NO_BUTTON, STOP_CLOSE_FAILED, STOP_MISSED }

    // ---------------------------------------------------------------------
    // 실측 좌표 (화면 폭 W 기준 비율 · 아래쪽 UI 는 y = H − k·W)
    //
    //  * 로비 "도전하기!" 주황 버튼 (420×902 f_01 · 320×687 e_10/e_12 실측)
    //      f_01: x 145..272 px (0.345..0.648W) · y 768..812 (아래 0.319..0.214W)
    //            주황 픽셀 4,938개 · 중심 = (0.4964W, 아래 0.2667W)
    //      e_10: x 113..207 px (0.353..0.647W) · y 586..619 (아래 0.316..0.213W)
    //            중심 = (0.5000W, 아래 0.2641W)
    //      → 탭 중심 (0.496W, 아래 0.267W)
    //  * 결과 "주황 X" 닫기 버튼 (320×687 e_03~e_07 실측)
    //      붉은 주황 버튼 x 137..180 px (0.428..0.566W) · y 646..686 (아래 0.128..0W)
    //      노란 X 중심 = (0.494W, 아래 0.0436..0.0787W)
    //      기존 SW_CLOSE(0.496W, 아래 0.0712W) 그대로 → 아래 0.0712W 의 y 가 버튼 안
    //      (e_03 646..686 · e_06 656..686 · 노란 X 661.8~673.1 px 모두 포함)
    // ---------------------------------------------------------------------
    const val CHALLENGE_X = 0.496f
    const val CHALLENGE_FROM_BOTTOM = 0.267f
    const val CLOSE_X = 0.496f
    const val CLOSE_FROM_BOTTOM = 0.0712f

    // ---------------------------------------------------------------------
    // 타이밍(ms) · 안전 한도
    // ---------------------------------------------------------------------
    const val TICK_MS = 5000L
    const val INTERVAL_MS = 15000L
    const val AFTER_TAP_MS = 1200L        // 도전하기! 탭 → 전투 시작(START!)·로딩
    const val BATTLE_POLL_MS = 2000L      // 전투 중 2.0초 간격 화면 판별 (v7.4: 2.5→2.0초)
    const val BATTLE_MAX_POLLS = 50       // 50 × 2.0초 = 100초 (최대 대기 시간 유지)
    const val RESULT_SETTLE_MS = 600L     // BATTLE OVER! 인식 → X 버튼 표시 보장 (v7.4: 1.1→0.6초 · e_03 에서 이미 보임)
    const val AFTER_CLOSE_MS = 450L       // X 탭 → 길드 토벌전 로비 복귀 확인 (v7.4: 0.9→0.45초)
    const val CLOSE_RETRY_MS = 700L       // 결과 화면이 그대로일 때 다시 X 탭까지
    const val START_MISS_MS = 800L        // 화면이 아직 안 잡힐 때 다시 판별
    const val CLOSE_MISS_MS = 700L        // 로비/전환 화면 확인 재대기
    const val MAX_CLOSE_RETRIES = 2
    const val MAX_CHALLENGE_TAPS = 2      // 로비가 그대로일 때 도전하기! 재탭 포함 최대 탭 수
    const val MAX_START_RETRIES = 2
    const val MAX_LOBBY_MISSES = 2        // 결과 닫은 뒤 로비는 맞는데 도전하기! 글자가 안 읽힐 때 재확인
    const val MAX_AFTER_CLOSE_MISSES = 3

    private val WS = Regex("\\s+")

    /** 공백 제거 (줄바꿈·공백이 섞여도 같은 문구로 비교) */
    fun flatten(text: String): String = text.replace(WS, "")

    /** "도전하기" 버튼 글자가 읽혔는가 (안전 가드 · 시즌 종료/도전 불가 화면 구분) */
    fun hasChallengeButton(text: String): Boolean = flatten(text).contains("도전하기")

    /** 길드 토벌전 화면에만 있는 문구가 읽혔는가 */
    fun hasLobbyMarkers(text: String): Boolean {
        val flat = flatten(text)
        return flat.contains("길드토벌전") || flat.contains("길드랭킹") || flat.contains("개인랭킹")
    }

    /** BATTLE OVER! 결과 화면 문구가 읽혔는가 */
    fun hasResultMarkers(text: String): Boolean {
        val flat = flatten(text)
        val up = flat.uppercase(Locale.ROOT)
        return up.contains("BATTLEOVER") || flat.contains("최종점수") || flat.contains("길드순위") ||
            flat.contains("길드점수") || flat.contains("기여도")
    }

    /** 전투 화면 문구 (START! 배너 · Loading) */
    fun hasBattleMarkers(text: String): Boolean {
        val flat = flatten(text)
        val up = flat.uppercase(Locale.ROOT)
        return up.contains("START") || up.contains("LOADING") || flat.contains("로딩")
    }

    /**
     * 길드 토벌전이 아닌 다른 기능 화면의 문구인가 — 로비 오탐 방지.
     *  - 크럼블 던전(입장 화면에도 "도전하기" 가 있다!) · 의뢰 지도 · 부스러기 쟁탈전
     *  - 아레나(도전하기 + 다음 상대 / 새로고침 / 방어 기록 / 도전 상대)
     */
    fun isOtherMode(text: String): Boolean {
        val flat = flatten(text)
        if (flat.contains("크럼블던전") || flat.contains("의뢰지도") || flat.contains("부스러기쟁탈전")) return true
        if (flat.contains("다음상대") || flat.contains("새로고침") || flat.contains("방어기록") ||
            flat.contains("도전상대")
        ) return true
        return false
    }

    /**
     * 화면 글자 → 화면 종류.
     *  - RESULT: BATTLE OVER / 최종 점수 / 길드 순위 / 길드 점수 / 기여도
     *  - LOBBY: (길드 토벌전 + (도전하기 또는 길드/개인 랭킹)) 또는 ((길드 랭킹 또는 개인 랭킹) + 도전하기)
     *           단, 크럼블 던전·의뢰 지도·아레나 문구가 섞여 있으면 LOBBY 가 아니다.
     *  - BATTLE: START! / Loading
     *  - OTHER
     */
    fun classifyScreen(text: String): Screen {
        val flat = flatten(text)
        if (flat.isEmpty()) return Screen.OTHER
        if (hasResultMarkers(text)) return Screen.RESULT
        if (!isOtherMode(text)) {
            val title = flat.contains("길드토벌전")
            val ranking = flat.contains("길드랭킹") || flat.contains("개인랭킹")
            val challenge = flat.contains("도전하기")
            if (title && (challenge || ranking)) return Screen.LOBBY
            if (ranking && challenge) return Screen.LOBBY
        }
        if (hasBattleMarkers(text)) return Screen.BATTLE
        return Screen.OTHER
    }

    /**
     * 시즌 종료·도전 불가 팝업/안내 문구면 사유를, 아니면 null.
     *  ※ 로비의 "시즌 종료까지 1일 0시간 32분 남음" 은 정상 카운트다운이라 걸리지 않는다
     *    ("시즌종료까지" 는 아래 목록의 어느 문구와도 다르다).
     */
    fun blockedReason(text: String): String? {
        val flat = flatten(text)
        val keys = listOf(
            "도전할수없", "도전불가", "참여할수없", "도전을할수없", "시즌이종료", "시즌이끝났",
            "종료된시즌", "기간이종료", "기간이끝났", "이용할수없", "남은도전횟수", "도전횟수를모두",
            "도전기회를모두", "도전횟수가부족", "횟수를초과", "더이상도전"
        )
        for (k in keys) {
            if (flat.contains(k)) {
                return when {
                    flat.contains("시즌") || flat.contains("기간") -> "시즌이 종료되어 도전할 수 없어요 · 자동 중지"
                    flat.contains("횟수") || flat.contains("기회") || flat.contains("초과") || flat.contains("부족") ->
                        "도전 횟수를 모두 사용했어요 · 자동 중지"
                    else -> "도전할 수 없는 상태예요 · 자동 중지"
                }
            }
        }
        return null
    }

    /** "시즌 종료까지 1일 0시간 32분 남음" → "1일 0시간 32분" (없으면 null) */
    fun parseSeasonRemaining(text: String): String? {
        val flat = flatten(text)
        if (!flat.contains("시즌종료까지")) return null
        val m = Regex("(\\d+)일(\\d+)시간(\\d+)분").find(flat) ?: return null
        return m.groupValues[1] + "일 " + m.groupValues[2] + "시간 " + m.groupValues[3] + "분"
    }

    /**
     * 도전하기! 탭 뒤 BATTLE_WAIT 에서 로비가 그대로 보였을 때 다음 동작.
     *  - 한 번은 화면 전환 지연일 수 있으니 다시 확인(RETRY_PROBE)
     *  - 그래도 로비면 최대 MAX_CHALLENGE_TAPS 까지 도전하기! 재탭(RETAP_CHALLENGE)
     *  - 그 뒤에도 로비면 STOP
     */
    fun decideLobbyRepeat(lobbyMisses: Int, tapsDone: Int): LobbyRepeat = when {
        lobbyMisses < 1 -> LobbyRepeat.RETRY_PROBE
        tapsDone < MAX_CHALLENGE_TAPS -> LobbyRepeat.RETAP_CHALLENGE
        else -> LobbyRepeat.STOP
    }

    /**
     * 결과 화면 X 를 닫은 뒤(AFTER_CLOSE) 화면별 다음 동작.
     *  - LOBBY + 도전하기! → TAP_CHALLENGE (자동 재도전)
     *  - LOBBY 인데 도전하기! 글자가 안 읽힘 → 한두 번 더 확인, 계속 없으면 STOP_NO_BUTTON
     *  - RESULT 가 그대로 → 최대 MAX_CLOSE_RETRIES 번 다시 X 탭
     *  - 전환 중(BATTLE/OTHER) → 최대 MAX_AFTER_CLOSE_MISSES 번 더 확인
     */
    fun decideAfterClose(
        screen: Screen,
        closeRetries: Int,
        misses: Int,
        hasButton: Boolean
    ): AfterClose = when (screen) {
        Screen.LOBBY -> when {
            hasButton -> AfterClose.TAP_CHALLENGE
            misses < MAX_LOBBY_MISSES -> AfterClose.RETRY_PROBE
            else -> AfterClose.STOP_NO_BUTTON
        }
        Screen.RESULT -> if (closeRetries < MAX_CLOSE_RETRIES) AfterClose.RETRY_CLOSE else AfterClose.STOP_CLOSE_FAILED
        else -> if (misses < MAX_AFTER_CLOSE_MISSES) AfterClose.RETRY_PROBE else AfterClose.STOP_MISSED
    }

    /** 전투 대기 폴링이 한도에 도달했는가 */
    fun battleTimeout(polls: Int): Boolean = polls >= BATTLE_MAX_POLLS

    /** 폴링 횟수 → 지난 시간(초) */
    fun battleSeconds(polls: Int): Int = (polls * BATTLE_POLL_MS / 1000L).toInt()

    /** 전투 대기 최대 시간(초) */
    fun maxBattleWaitSeconds(): Int = (BATTLE_MAX_POLLS * BATTLE_POLL_MS / 1000L).toInt()

    /** 상태 줄: "완료 N회 · HH:mm 메시지" (statusTailMessage 의 "· HH:mm 메시지" 형식 유지) */
    fun formatStatusLine(count: Int, time: String, message: String): String =
        "완료 " + count + "회 · " + time + " " + message
}
