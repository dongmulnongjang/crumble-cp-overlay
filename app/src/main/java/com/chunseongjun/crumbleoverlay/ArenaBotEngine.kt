package com.chunseongjun.crumbleoverlay

import java.util.Locale

/**
 * 아레나 자동 도전(v5)의 순수 판단 로직.
 *  - 상대 전투력이 나보다 높으면 글자색이 빨강/주황으로 바뀐다 (실측: 빨강 글자 픽셀 0.16 vs 흰 글자 0.00).
 *  - 그런 상대가 나오면 "다음 상대"(무료) / "새로고침"(다이아) 으로 넘기고,
 *    나보다 약하거나 같으면 "도전하기" 로 공격한다.
 *  - 도전 티켓이 0 이 되면 깨끗하게 멈춘다.
 * Android API 에 의존하지 않아 단위 테스트와 verify.py 미러로 검증한다.
 * ※ 닉네임·계정값은 전혀 쓰지 않는다. 화면 위치(OCR 박스)와 색 비율로만 판단한다.
 */
object ArenaBotEngine {

    /** 지금 화면 종류 */
    enum class Screen {
        ARENA,      // 도전 상대 화면 (도전하기 + 다음 상대/새로고침)
        CONFIRM,    // 크리스탈 사용 확인 팝업 (취소 / 확인)
        RESULT,     // WIN / LOSE 결과 화면 (다음 상대 도전)
        BATTLE,     // 전투 화면 (VS)
        OTHER
    }

    /** 상대 전투력 글자색 */
    enum class OpponentColor { RED, WHITE, UNKNOWN }

    /** 오른쪽 초록 버튼 종류 */
    enum class RefreshKind { FREE, PAID, UNKNOWN }

    /** 오른쪽 버튼을 눌러도 되는지 */
    enum class RefreshDecision { TAP_FREE, TAP_PAID, STOP_LIMIT, STOP_DIAMOND_OFF }

    // 실측 임계값 (420x902 영상 프레임 · 숫자 줄만 담은 0.515~0.675W × 0.413~0.453W 박스 · 아이콘·닉네임 제외)
    //   빨간 글자(451.98M): red 0.183~0.189, white 0.000
    //   흰 글자(246.28M/70M): red 0.000, white 0.084~0.160
    const val STRONG_RED_THRESHOLD = 0.08
    const val NORMAL_WHITE_THRESHOLD = 0.05

    const val MAX_CHALLENGES = 100
    const val BATTLE_MAX_POLLS = 30

    private val WS = Regex("\\s+")

    fun flatten(text: String): String = text.replace(WS, "")

    fun classifyScreen(text: String): Screen {
        val flat = flatten(text)
        val up = flat.uppercase(Locale.ROOT)
        // 확인 팝업: "300 크리스탈을 사용하여 도전 상대를 새로고침 하시겠습니까?" + 취소/확인
        if (flat.contains("크리스탈") || (flat.contains("사용하여") && flat.contains("새로고침하시겠습니까"))) {
            return Screen.CONFIRM
        }
        // 결과 화면: WIN / LOSE 큰 글자 + 현재 점수/순위 + 다음 상대 도전 + "2초 후 다음 상대에게 도전합니다"
        if (up.contains("WIN") || up.contains("LOSE") || flat.contains("다음상대도전") ||
            flat.contains("현재점수") || flat.contains("현재순위")
        ) {
            return Screen.RESULT
        }
        // 도전 상대 화면: 도전하기 + (다음 상대 / 새로고침 / 방어 기록 / 도전 상대)
        if (flat.contains("도전하기") &&
            (flat.contains("다음상대") || flat.contains("새로고침") || flat.contains("방어기록") ||
                flat.contains("도전상대"))
        ) {
            return Screen.ARENA
        }
        // 전투 화면: "시즌 N 아레나" + 연속 도전 / VS
        if (flat.contains("연속도전") || (flat.contains("아레나") && up.contains("VS"))) {
            return Screen.BATTLE
        }
        return Screen.OTHER
    }

    // ---------------------------------------------------------------------
    // 숫자·색·버튼 읽기
    // ---------------------------------------------------------------------

    /**
     * "85/6" · "0/6" 같은 도전 티켓 표시 → (보유 티켓, 최대).
     *  - 슬래시가 있는 "N/M" 형식만 인정한다 (슬래시가 빠진 "85" 는 null).
     *  - 분모(최대)는 1..9 만 인정한다 (날짜 "9/24" 같은 오탐 방지).
     *  - v7.1 실기기 확인: 이 게임 아레나 버튼은 실제로 "85/6" · "95/6" 처럼 6을 넘는 보유 티켓을
     *    보여 준다(도전할 때마다 1씩 줄어듬). 그래서 분자가 분모보다 커도 정상 값으로 읽는다.
     */
    fun parseTicketsPair(text: String): Pair<Int, Int>? {
        val flat = flatten(text)
        val m = Regex("(\\d{1,3})\\s*/\\s*(\\d{1,2})").find(flat) ?: return null
        val cur = m.groupValues[1].toIntOrNull() ?: return null
        val max = m.groupValues[2].toIntOrNull() ?: return null
        if (max !in 1..9) return null
        return cur to max
    }

    /** "85/6" → 85 (남은 도전 티켓). 형식이 아니면 null. */
    fun parseTickets(text: String): Int? = parseTicketsPair(text)?.first

    /** 상태 줄 표시용: "85/6" → "85/6". 형식이 아니면 null. */
    fun formatTickets(text: String): String? = parseTicketsPair(text)?.let { it.first.toString() + "/" + it.second }

    /** 상대 전투력 글자 박스의 빨강/흰 픽셀 비율 → 색 분류 */
    fun opponentColor(redRatio: Double, whiteRatio: Double): OpponentColor = when {
        redRatio >= STRONG_RED_THRESHOLD -> OpponentColor.RED
        whiteRatio >= NORMAL_WHITE_THRESHOLD -> OpponentColor.WHITE
        else -> OpponentColor.UNKNOWN
    }

    /**
     * 상대가 나보다 센가? (true = 공격 금지 · 새로고침, false = 공격 가능, null = 판단 불가)
     *  1차: 글자색(빨강이면 무조건 강함).
     *  2차(이중 확인): OCR 로 읽은 상대/내 투력 비교. 색이 흰색이어도 적 투력이 더 크면 강한 상대로 본다.
     */
    fun isOpponentStronger(color: OpponentColor, enemyPower: Double?, myPower: Double?): Boolean? {
        if (color == OpponentColor.RED) return true
        if (enemyPower != null && myPower != null && enemyPower > myPower) return true
        if (color == OpponentColor.WHITE) return false
        if (enemyPower != null && myPower != null) return enemyPower > myPower
        return null
    }

    /** 오른쪽 초록 버튼 글자: "다음 상대"(무료) / "새로고침"(다이아) */
    fun classifyRefreshButton(text: String): RefreshKind {
        val flat = flatten(text).uppercase(Locale.ROOT)
        if (flat.contains("다음상대")) return RefreshKind.FREE
        if (flat.contains("새로고침")) return RefreshKind.PAID
        return RefreshKind.UNKNOWN
    }

    /**
     * 상대가 셀 때 오른쪽 버튼을 눌러도 되는지.
     *  - 무료("다음 상대") → 언제나 탭.
     *  - 유료("새로고침") / 판별 불가 → "다이아 사용 허용" 이 켜져 있고,
     *    한도(maxDiamondRefreshes, 0=무제한)를 넘지 않았을 때만 탭.
     */
    fun decideRefresh(
        useDiamond: Boolean,
        maxDiamondRefreshes: Int,
        paidDone: Int,
        kind: RefreshKind
    ): RefreshDecision {
        if (kind == RefreshKind.FREE) return RefreshDecision.TAP_FREE
        if (!useDiamond) return RefreshDecision.STOP_DIAMOND_OFF
        if (maxDiamondRefreshes > 0 && paidDone >= maxDiamondRefreshes) return RefreshDecision.STOP_LIMIT
        return RefreshDecision.TAP_PAID
    }

    /** 결과 화면 OCR 글자 → "WIN" / "LOSE" / null */
    fun parseResult(text: String): String? {
        val up = flatten(text).uppercase(Locale.ROOT)
        if (up.contains("WIN")) return "WIN"
        if (up.contains("LOSE")) return "LOSE"
        return null
    }

    /** 도전 티켓이 다 떨어졌는가 ("0/6" → true) */
    fun isTicketsEmpty(tickets: Int?): Boolean = tickets != null && tickets <= 0

    fun limitLabel(maxDiamondRefreshes: Int): String =
        if (maxDiamondRefreshes <= 0) "무제한" else maxDiamondRefreshes.toString() + "회"
}
