package com.chunseongjun.crumbleoverlay

/**
 * ArenaBotEngine(순수 Kotlin, Android 의존 없음) 단위 테스트.
 * 실행: scratch/crumble-overlay/run_engine_tests.sh  (kotlinc + JVM)
 * ※ 닉네임·계정값은 전혀 쓰지 않는다 — 글자색 비율 + 화면 위치(OCR 박스)로만 판단한다.
 */
private var passed = 0
private var failed = 0

private fun t(name: String, cond: Boolean) {
    if (cond) {
        passed++
        println("  OK   $name")
    } else {
        failed++
        println("  FAIL $name")
    }
}

private fun near(a: Double?, b: Double, eps: Double = 1e-9): Boolean = a != null && Math.abs(a - b) <= eps

fun main() {
    val E = ArenaBotEngine
    val C = CrumbsBotEngine

    // ---- 1. 화면 분류 ----
    t("classify: 도전 상대 화면 (도전하기 + 새로고침) → ARENA",
        E.classifyScreen("도전하기\n85/6\n새로고침\n도전 상대\n방어 기록\n일일 결전") == ArenaBotEngine.Screen.ARENA)
    t("classify: 도전 상대 화면 (도전하기 + 다음 상대) → ARENA",
        E.classifyScreen("도전하기\n95/6\n다음 상대\n1/6") == ArenaBotEngine.Screen.ARENA)
    t("classify: 크리스탈 확인 팝업 → CONFIRM",
        E.classifyScreen("300 크리스탈을 사용하여 도전 상대를 새로고침 하시겠습니까?\n취소\n확인") == ArenaBotEngine.Screen.CONFIRM)
    t("classify: WIN 결과 화면 → RESULT",
        E.classifyScreen("WIN\n현재 점수 2,776 (+1)\n현재 순위 2nd\n보상\n다음 상대 도전\n95/6\n2초 후 다음 상대에게 도전합니다.") == ArenaBotEngine.Screen.RESULT)
    t("classify: LOSE 결과 화면 → RESULT",
        E.classifyScreen("LOSE\n현재 점수 2,770\n다음 상대 도전") == ArenaBotEngine.Screen.RESULT)
    t("classify: 전투 화면 (연속 도전 + VS) → BATTLE",
        E.classifyScreen("시즌 11 아레나\n연속 도전\nVS\n315.55M\n246.28M") == ArenaBotEngine.Screen.BATTLE)
    t("classify: 맵·상점 등 → OTHER", E.classifyScreen("부스러기 쟁탈전\n의뢰 지도") == ArenaBotEngine.Screen.OTHER)
    t("classify: 빈 글자 → OTHER", E.classifyScreen("") == ArenaBotEngine.Screen.OTHER)

    // ---- 2. 티켓 · 버튼 · 결과 ----
    t("parseTickets: '85/6' → 85", E.parseTickets("85/6") == 85)
    t("parseTickets: '95/6' → 95", E.parseTickets("95/6") == 95)
    t("parseTickets: '0/6' → 0", E.parseTickets("0/6") == 0)
    t("parseTickets: '도전하기\\n85/6' → 85", E.parseTickets("도전하기\n85/6") == 85)
    t("parseTickets: '85' (슬래시 빠짐) → null", E.parseTickets("85") == null)
    t("parseTickets: '9/24' (분모 > 9 날짜) → null", E.parseTickets("9/24") == null)
    t("parseTickets: '85/60' (분모 > 9) → null", E.parseTickets("85/60") == null)
    t("parseTicketsPair: '85/6' → (85, 6)", E.parseTicketsPair("85/6") == Pair(85, 6))
    t("formatTickets: '85/6' → '85/6' · '0/6' → '0/6'", E.formatTickets("85/6") == "85/6" && E.formatTickets("0/6") == "0/6")
    t("formatTickets: 슬래시 없음 → null", E.formatTickets("85") == null)
    t("parseTickets: 빈 글자 → null", E.parseTickets("") == null)
    t("isTicketsEmpty: 0 → true", E.isTicketsEmpty(0))
    t("isTicketsEmpty: 1 → false", !E.isTicketsEmpty(1))
    t("isTicketsEmpty: null → false (모르면 계속)", !E.isTicketsEmpty(null))
    t("classifyRefreshButton: '다음 상대' → FREE", E.classifyRefreshButton("다음 상대") == ArenaBotEngine.RefreshKind.FREE)
    t("classifyRefreshButton: '다음 상대 ▶ 5/6' → FREE", E.classifyRefreshButton("다음 상대 ▶\n5/6") == ArenaBotEngine.RefreshKind.FREE)
    t("classifyRefreshButton: '새로고침' → PAID", E.classifyRefreshButton("새로고침\n6/6") == ArenaBotEngine.RefreshKind.PAID)
    t("classifyRefreshButton: '300 새로고침' → PAID", E.classifyRefreshButton("300 새로고침") == ArenaBotEngine.RefreshKind.PAID)
    t("classifyRefreshButton: 빈 글자 → UNKNOWN", E.classifyRefreshButton("") == ArenaBotEngine.RefreshKind.UNKNOWN)
    t("parseResult: WIN → 'WIN'", E.parseResult("WIN\n현재 점수") == "WIN")
    t("parseResult: LOSE → 'LOSE'", E.parseResult("LOSE\n현재 점수") == "LOSE")
    t("parseResult: 글자 없음 → null", E.parseResult("현재 점수 2,776") == null)
    t("limitLabel: 0 → 무제한 / 50 → 50회", E.limitLabel(0) == "무제한" && E.limitLabel(50) == "50회")

    // ---- 3. 상대 전투력 글자색 (실측 비율) ----
    t("opponentColor: 빨강 0.186 / 흰 0.00 → RED (f_73 451.98M)",
        E.opponentColor(0.186, 0.0) == ArenaBotEngine.OpponentColor.RED)
    t("opponentColor: 빨강 0.00 / 흰 0.160 → WHITE (f_62 246.28M)",
        E.opponentColor(0.0, 0.160) == ArenaBotEngine.OpponentColor.WHITE)
    t("opponentColor: 빨강 0.00 / 흰 0.095 → WHITE (f_10 70M)",
        E.opponentColor(0.0, 0.095) == ArenaBotEngine.OpponentColor.WHITE)
    t("opponentColor: 둘 다 0 → UNKNOWN", E.opponentColor(0.0, 0.0) == ArenaBotEngine.OpponentColor.UNKNOWN)
    t("opponentColor: 빨강 0.08 경계 → RED", E.opponentColor(0.08, 0.0) == ArenaBotEngine.OpponentColor.RED)
    t("opponentColor: 빨강 0.079 → UNKNOWN (경계 아래)", E.opponentColor(0.079, 0.0) == ArenaBotEngine.OpponentColor.UNKNOWN)
    t("opponentColor: 흰 0.05 경계 → WHITE", E.opponentColor(0.0, 0.05) == ArenaBotEngine.OpponentColor.WHITE)
    t("opponentColor: 흰 0.049 → UNKNOWN (경계 아래)", E.opponentColor(0.0, 0.049) == ArenaBotEngine.OpponentColor.UNKNOWN)
    t("opponentColor: 빨강 0.02 · 흰 0.06 → WHITE (임계 아래 빨강은 무시)",
        E.opponentColor(0.02, 0.06) == ArenaBotEngine.OpponentColor.WHITE)
    t("임계값 상수: STRONG_RED 0.08 · NORMAL_WHITE 0.05",
        near(E.STRONG_RED_THRESHOLD, 0.08) && near(E.NORMAL_WHITE_THRESHOLD, 0.05))

    // ---- 4. 상대가 더 센가? (이중 확인) ----
    t("isOpponentStronger: 빨강 글자 → 무조건 true (투력 OCR 없어도)",
        E.isOpponentStronger(ArenaBotEngine.OpponentColor.RED, null, null) == true)
    t("isOpponentStronger: 빨강 글자 + OCR 상대가 약해도 true (색 우선)",
        E.isOpponentStronger(ArenaBotEngine.OpponentColor.RED, 10e6, 315e6) == true)
    t("isOpponentStronger: 흰 글자 + 상대 451.98M > 나 315.58M → true (이중 확인)",
        E.isOpponentStronger(ArenaBotEngine.OpponentColor.WHITE, 451.98e6, 315.58e6) == true)
    t("isOpponentStronger: 흰 글자 + 상대 246.28M < 나 315.58M → false",
        E.isOpponentStronger(ArenaBotEngine.OpponentColor.WHITE, 246.28e6, 315.58e6) == false)
    t("isOpponentStronger: 흰 글자 + 상대 70M < 나 → false",
        E.isOpponentStronger(ArenaBotEngine.OpponentColor.WHITE, 70e6, 315.58e6) == false)
    t("isOpponentStronger: 흰 글자 + OCR 못 읽음 → false (색으로 판단)",
        E.isOpponentStronger(ArenaBotEngine.OpponentColor.WHITE, null, null) == false)
    t("isOpponentStronger: UNKNOWN 색 + 상대 > 나 → true",
        E.isOpponentStronger(ArenaBotEngine.OpponentColor.UNKNOWN, 451.98e6, 315.58e6) == true)
    t("isOpponentStronger: UNKNOWN 색 + 상대 < 나 → false",
        E.isOpponentStronger(ArenaBotEngine.OpponentColor.UNKNOWN, 111.82e6, 315.58e6) == false)
    t("isOpponentStronger: UNKNOWN 색 + OCR 못 읽음 → null (안전 중지)",
        E.isOpponentStronger(ArenaBotEngine.OpponentColor.UNKNOWN, null, null) == null)
    t("isOpponentStronger: 같은 투력(315.58M = 315.58M) → false (동률은 도전)",
        E.isOpponentStronger(ArenaBotEngine.OpponentColor.WHITE, 315.58e6, 315.58e6) == false)

    // ---- 5. 새로고침 결정 (무료/다이아 · 안전 한도) ----
    t("decideRefresh: 무료 버튼 → 다이아 사용 꺼져 있어도 TAP_FREE",
        E.decideRefresh(false, 20, 20, ArenaBotEngine.RefreshKind.FREE) == ArenaBotEngine.RefreshDecision.TAP_FREE)
    t("decideRefresh: 유료 + 다이아 사용 꺼짐 → STOP_DIAMOND_OFF",
        E.decideRefresh(false, 50, 0, ArenaBotEngine.RefreshKind.PAID) == ArenaBotEngine.RefreshDecision.STOP_DIAMOND_OFF)
    t("decideRefresh: 유료 + 한도 50 · 지금까지 49 → TAP_PAID",
        E.decideRefresh(true, 50, 49, ArenaBotEngine.RefreshKind.PAID) == ArenaBotEngine.RefreshDecision.TAP_PAID)
    t("decideRefresh: 유료 + 한도 50 · 지금까지 50 → STOP_LIMIT",
        E.decideRefresh(true, 50, 50, ArenaBotEngine.RefreshKind.PAID) == ArenaBotEngine.RefreshDecision.STOP_LIMIT)
    t("decideRefresh: 유료 + 한도 20 · 20 → STOP_LIMIT",
        E.decideRefresh(true, 20, 20, ArenaBotEngine.RefreshKind.PAID) == ArenaBotEngine.RefreshDecision.STOP_LIMIT)
    t("decideRefresh: 유료 + 무제한(0) · 999 → TAP_PAID",
        E.decideRefresh(true, 0, 999, ArenaBotEngine.RefreshKind.PAID) == ArenaBotEngine.RefreshDecision.TAP_PAID)
    t("decideRefresh: 버튼 글자 판별 불가 + 다이아 허용 → TAP_PAID (한도 안)",
        E.decideRefresh(true, 50, 3, ArenaBotEngine.RefreshKind.UNKNOWN) == ArenaBotEngine.RefreshDecision.TAP_PAID)
    t("decideRefresh: 버튼 글자 판별 불가 + 다이아 사용 꺼짐 → STOP_DIAMOND_OFF",
        E.decideRefresh(false, 50, 3, ArenaBotEngine.RefreshKind.UNKNOWN) == ArenaBotEngine.RefreshDecision.STOP_DIAMOND_OFF)
    t("decideRefresh: 버튼 글자 판별 불가 + 한도 도달 → STOP_LIMIT",
        E.decideRefresh(true, 100, 100, ArenaBotEngine.RefreshKind.UNKNOWN) == ArenaBotEngine.RefreshDecision.STOP_LIMIT)

    // ---- 6. 실제 화면 글자로 끝까지 ----
    val oppStrong = "451.98M"
    val myText = "315.58M"
    val enemy = C.parsePower(oppStrong)
    val mine = C.parsePower(myText)
    t("실제 OCR: 상대 451.98M vs 나 315.58M → 상대가 셈",
        E.isOpponentStronger(E.opponentColor(0.186, 0.0), enemy, mine) == true)
    t("실제 OCR: 상대 246.28M vs 나 315.58M → 공격 가능",
        E.isOpponentStronger(E.opponentColor(0.0, 0.160), C.parsePower("246.28M"), mine) == false)
    t("상수: MAX_CHALLENGES 100 · BATTLE_MAX_POLLS 30",
        E.MAX_CHALLENGES == 100 && E.BATTLE_MAX_POLLS == 30)

    println()
    println("ArenaBotEngine tests: passed=$passed failed=$failed")
    if (failed > 0) {
        throw RuntimeException("ArenaBotEngine tests failed: $failed")
    }
}
