package com.chunseongjun.crumbleoverlay

/**
 * GuildRaidBotEngine(순수 Kotlin, Android 의존 없음) 단위 테스트 (v7.3).
 * 실행: scratch/crumble-overlay/run_engine_tests.sh  (kotlinc + JVM)
 *
 * 실측 근거: 종료 구간 4fps 프레임 320×687 (e_03~e_07) · 1fps 프레임 420×902 (f_01/f_05/f_06/f_68)
 * ※ 닉네임·계정값은 전혀 쓰지 않는다 — 화면 글자(고정 UI 문구)와 위치(탭 비율)로만 판단한다.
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

private fun near(a: Double, b: Double, eps: Double = 1e-6): Boolean = Math.abs(a - b) <= eps

fun main() {
    val G = GuildRaidBotEngine
    val LOBBY = GuildRaidBotEngine.Screen.LOBBY
    val RESULT = GuildRaidBotEngine.Screen.RESULT
    val BATTLE = GuildRaidBotEngine.Screen.BATTLE
    val OTHER = GuildRaidBotEngine.Screen.OTHER

    // ---- 실측 화면 글자 (영상 프레임에서 읽히는 그대로) ----
    val lobbyText = "길드 토벌전\n지니차게 무거워진 피니타!\n8,200\n202.62K\n개인 랭킹\n13th\n길드 랭킹\n하늘\n전지장조\n동물농장\n프리셋 1\n편성하기\n전투력 220.5G\nLv.140\n도전하기!\n자동 편성\n시즌 종료까지 1일 0시간 32분 남음\n교환소\n약점\n보상\n랭킹"
    val resultText = "BATTLE OVER!\n최종 점수\n351,771,605,174,741\n길드 순위\n3rd\n길드 점수\n4P 328T\n기여도\n이번 시즌 기여도를 이미 획득했습니다.\n길드 정보"
    val battleStartText = "지니차게 무거워진 피니타!\nSTART!\nLv.140\n137th\n136th\n135th\n134th"
    val battleMidText = "지니차게 무거워진 피니타!\n253,915,793,606,850\n23,300\n3M 674M"

    // ---- 1. 화면 분류 ----\n
    t("classify: 로비(길드 토벌전 + 개인/길드 랭킹 + 도전하기!) → LOBBY", G.classifyScreen(lobbyText) == LOBBY)
    t("classify: 로비(제목 + 도전하기! 만) → LOBBY", G.classifyScreen("길드 토벌전\n도전하기!") == LOBBY)
    t("classify: 로비(개인 랭킹 + 길드 랭킹 + 도전하기!) → LOBBY", G.classifyScreen("개인 랭킹\n길드 랭킹\n도전하기!") == LOBBY)
    t("classify: 로비(제목 + 길드 랭킹, 도전하기! 글자 놓침) → LOBBY", G.classifyScreen("길드 토벌전\n길드 랭킹\n개인 랭킹") == LOBBY)
    t("classify: '길드 토벌전' 제목만 → OTHER (도전하기/랭킹 없음)", G.classifyScreen("길드 토벌전") == OTHER)
    t("classify: '도전하기!' 만 → OTHER (아레나·던전과 구분)", G.classifyScreen("도전하기!\n3/5") == OTHER)
    t("classify: BATTLE OVER! 결과 화면 → RESULT", G.classifyScreen(resultText) == RESULT)
    t("classify: 결과 카운트 중(283,674,032,325,099) → RESULT",
        G.classifyScreen("BATTLE OVER!\n최종 점수\n283,674,032,325,099\n길드 순위\n3rd") == RESULT)
    t("classify: BATTLE OVER 글자 없이 '최종 점수'만 → RESULT", G.classifyScreen("최종 점수\n351,771,605,174,741") == RESULT)
    t("classify: '길드 순위'만 → RESULT", G.classifyScreen("길드 순위\n3rd") == RESULT)
    t("classify: '길드 점수'만 → RESULT", G.classifyScreen("길드 점수\n4P 328T") == RESULT)
    t("classify: '기여도'만 → RESULT", G.classifyScreen("기여도\n이번 시즌 기여도를 이미 획득했습니다.") == RESULT)
    t("classify: 'BATTLE OVER' 공백 변형(BATTLEOVER) → RESULT", G.classifyScreen("BATTLEOVER!\n351,771,605,174,741") == RESULT)
    t("classify: 전투 시작(START! 배너) → BATTLE", G.classifyScreen(battleStartText) == BATTLE)
    t("classify: 전투 중(피해 숫자만) → OTHER (대기 중 계속 폴링)", G.classifyScreen(battleMidText) == OTHER)
    t("classify: Loading 화면 → BATTLE", G.classifyScreen("지니차게 무거워진 피니타!\nLoading") == BATTLE)
    t("classify: 빈 글자 → OTHER", G.classifyScreen("") == OTHER)
    t("classify: 크럼블 던전(도전하기 + 3/5) → OTHER (로비 오탐 금지)",
        G.classifyScreen("크럼블 던전\n도전하기\n3/5") == OTHER)
    t("classify: 크럼블 던전에 길드 랭킹 글자가 섞여도 → OTHER",
        G.classifyScreen("크럼블 던전\n길드 랭킹\n도전하기\n3/5") == OTHER)
    t("classify: 의뢰 지도(부스러기 쟁탈전) + 도전하기 → OTHER",
        G.classifyScreen("부스러기 쟁탈전\n의뢰 지도\n도전하기") == OTHER)
    t("classify: 의뢰 지도 + 길드 토벌전 글자가 섞여도 → OTHER",
        G.classifyScreen("의뢰 지도\n길드 토벌전\n도전하기") == OTHER)
    t("classify: 아레나(도전하기 + 다음 상대) → OTHER (로비 오탐 금지)",
        G.classifyScreen("아레나\n도전하기\n다음 상대\n85/6") == OTHER)
    t("classify: 아레나(도전하기 + 새로고침 + 도전 상대) → OTHER",
        G.classifyScreen("도전하기\n새로고침\n도전 상대\n방어 기록") == OTHER)
    t("classify: 아레나에 길드 랭킹 글자가 섞여도 → OTHER",
        G.classifyScreen("도전하기\n다음 상대\n길드 랭킹\n개인 랭킹") == OTHER)

    // ---- 2. 안전 가드 ----\n
    t("hasChallengeButton: '도전하기!' → true", G.hasChallengeButton("도전하기!"))
    t("hasChallengeButton: '도전 하기!' (공백) → true", G.hasChallengeButton("도전 하기!"))
    t("hasChallengeButton: 크럼블 던전 글자만 → false", !G.hasChallengeButton("크럼블 던전\n3/5"))
    t("hasChallengeButton: 빈 글자 → false", !G.hasChallengeButton(""))
    t("hasLobbyMarkers: 길드 토벌전 → true", G.hasLobbyMarkers("길드 토벌전"))
    t("hasLobbyMarkers: 개인 랭킹 → true", G.hasLobbyMarkers("개인 랭킹"))
    t("hasLobbyMarkers: 길드 랭킹 → true", G.hasLobbyMarkers("길드 랭킹"))
    t("hasLobbyMarkers: 아레나 문구만 → false", !G.hasLobbyMarkers("도전하기\n다음 상대"))
    t("hasResultMarkers: BATTLE OVER / 최종 점수 / 길드 순위 / 길드 점수 / 기여도 모두 true",
        G.hasResultMarkers("BATTLE OVER!") && G.hasResultMarkers("최종 점수") && G.hasResultMarkers("길드 순위") &&
            G.hasResultMarkers("길드 점수") && G.hasResultMarkers("기여도"))
    t("hasResultMarkers: 로비 글자 → false", !G.hasResultMarkers(lobbyText))
    t("hasBattleMarkers: START! → true", G.hasBattleMarkers("START!"))
    t("hasBattleMarkers: 로비 글자 → false", !G.hasBattleMarkers(lobbyText))
    t("isOtherMode: 크럼블 던전 → true", G.isOtherMode("크럼블 던전"))
    t("isOtherMode: 의뢰 지도 → true", G.isOtherMode("의뢰 지도"))
    t("isOtherMode: 아레나 새로고침 → true", G.isOtherMode("새로고침"))
    t("isOtherMode: 길드 토벌전 로비 → false", !G.isOtherMode(lobbyText))

    // ---- 3. 시즌 종료 · 도전 불가 팝업 ----\n
    val b1 = G.blockedReason("시즌이 종료되어 도전할 수 없습니다")
    t("blockedReason: '시즌이 종료되어 도전할 수 없습니다' → 시즌 사유", b1 != null && b1.contains("시즌"))
    val b2 = G.blockedReason("남은 도전 횟수가 부족합니다")
    t("blockedReason: '남은 도전 횟수가 부족합니다' → 횟수 사유", b2 != null && b2.contains("횟수"))
    t("blockedReason: '도전 불가' → 사유 있음", G.blockedReason("도전 불가") != null)
    t("blockedReason: '기간이 종료되었습니다' → 사유 있음", G.blockedReason("기간이 종료되었습니다") != null)
    t("blockedReason: 로비 카운트다운 '시즌 종료까지 1일 0시간 32분 남음' → null (정상)",
        G.blockedReason("길드 토벌전\n도전하기!\n시즌 종료까지 1일 0시간 32분 남음") == null)
    t("blockedReason: 결과 화면 '이번 시즌 기여도를 이미 획득했습니다' → null (정상)",
        G.blockedReason(resultText) == null)
    t("blockedReason: 정상 로비 → null", G.blockedReason(lobbyText) == null)

    // ---- 4. 시즌 남은 시간 읽기 ----\n
    t("parseSeasonRemaining: '시즌 종료까지 1일 0시간 32분 남음' → '1일 0시간 32분'",
        G.parseSeasonRemaining(lobbyText) == "1일 0시간 32분")
    t("parseSeasonRemaining: '시즌 종료까지 0일 5시간 3분 남음' → '0일 5시간 3분'",
        G.parseSeasonRemaining("시즌 종료까지 0일 5시간 3분 남음") == "0일 5시간 3분")
    t("parseSeasonRemaining: 없음 → null", G.parseSeasonRemaining(lobbyText.replace("시즌", "시즌아님")) == null)

    // ---- 5. 실측 좌표 · 타이밍 상수 ----\n
    t("상수: CHALLENGE_X 0.496 · CHALLENGE_FROM_BOTTOM 0.267",
        near(G.CHALLENGE_X.toDouble(), 0.496) && near(G.CHALLENGE_FROM_BOTTOM.toDouble(), 0.267))
    t("상수: CLOSE_X 0.496 · CLOSE_FROM_BOTTOM 0.0712 (SW_CLOSE 와 같은 버튼·같은 좌표)",
        near(G.CLOSE_X.toDouble(), 0.496) && near(G.CLOSE_FROM_BOTTOM.toDouble(), 0.0712))
    t("상수 v7.4: AFTER_TAP 1200 · BATTLE_POLL 2000 · RESULT_SETTLE 600 · AFTER_CLOSE 450",
        G.AFTER_TAP_MS == 1200L && G.BATTLE_POLL_MS == 2000L && G.RESULT_SETTLE_MS == 600L && G.AFTER_CLOSE_MS == 450L)
    t("상수 v7.4: BATTLE_MAX_POLLS 50 → 최대 100초 유지 (50×2.0초)",
        G.BATTLE_MAX_POLLS == 50 && G.maxBattleWaitSeconds() == 100)
    t("battleTimeout: 49 → false · 50 → true", !G.battleTimeout(49) && G.battleTimeout(50))
    t("battleSeconds: 8 폴 = 16초 · 50 폴 = 100초", G.battleSeconds(8) == 16 && G.battleSeconds(50) == 100)
    t("상수: MAX_CLOSE_RETRIES 2 · MAX_CHALLENGE_TAPS 2",
        G.MAX_CLOSE_RETRIES == 2 && G.MAX_CHALLENGE_TAPS == 2)
    t("상수: TICK 5000 · INTERVAL 15000", G.TICK_MS == 5000L && G.INTERVAL_MS == 15000L)

    // ---- 6. 도전하기! 탭 뒤 로비가 그대로일 때 ----\n
    t("decideLobbyRepeat: 첫 로비 → RETRY_PROBE",
        G.decideLobbyRepeat(0, 1) == GuildRaidBotEngine.LobbyRepeat.RETRY_PROBE)
    t("decideLobbyRepeat: 재확인에도 로비, 탭 1회 → RETAP_CHALLENGE",
        G.decideLobbyRepeat(1, 1) == GuildRaidBotEngine.LobbyRepeat.RETAP_CHALLENGE)
    t("decideLobbyRepeat: 재확인에도 로비, 탭 2회(최대) → STOP",
        G.decideLobbyRepeat(1, 2) == GuildRaidBotEngine.LobbyRepeat.STOP)
    t("decideLobbyRepeat: 탭 2회 뒤 첫 로비 → RETRY_PROBE (한 번 더 확인)",
        G.decideLobbyRepeat(0, 2) == GuildRaidBotEngine.LobbyRepeat.RETRY_PROBE)

    // ---- 7. 결과 X 닫은 뒤 화면별 다음 동작 ----\n
    t("decideAfterClose: 로비 + 도전하기! → TAP_CHALLENGE (자동 재도전)",
        G.decideAfterClose(LOBBY, 0, 0, true) == GuildRaidBotEngine.AfterClose.TAP_CHALLENGE)
    t("decideAfterClose: 로비인데 도전하기! 못 읽음(0회) → RETRY_PROBE",
        G.decideAfterClose(LOBBY, 0, 0, false) == GuildRaidBotEngine.AfterClose.RETRY_PROBE)
    t("decideAfterClose: 로비인데 도전하기! 계속 없음(2회) → STOP_NO_BUTTON",
        G.decideAfterClose(LOBBY, 0, 2, false) == GuildRaidBotEngine.AfterClose.STOP_NO_BUTTON)
    t("decideAfterClose: 결과 화면 그대로(0회) → RETRY_CLOSE",
        G.decideAfterClose(RESULT, 0, 0, false) == GuildRaidBotEngine.AfterClose.RETRY_CLOSE)
    t("decideAfterClose: 결과 화면 그대로(1회) → RETRY_CLOSE",
        G.decideAfterClose(RESULT, 1, 0, false) == GuildRaidBotEngine.AfterClose.RETRY_CLOSE)
    t("decideAfterClose: 결과 화면 그대로(2회) → STOP_CLOSE_FAILED",
        G.decideAfterClose(RESULT, 2, 0, false) == GuildRaidBotEngine.AfterClose.STOP_CLOSE_FAILED)
    t("decideAfterClose: 전환 화면(OTHER, 0회) → RETRY_PROBE",
        G.decideAfterClose(OTHER, 0, 0, false) == GuildRaidBotEngine.AfterClose.RETRY_PROBE)
    t("decideAfterClose: 전환 화면(BATTLE, 0회) → RETRY_PROBE",
        G.decideAfterClose(BATTLE, 0, 0, false) == GuildRaidBotEngine.AfterClose.RETRY_PROBE)
    t("decideAfterClose: 전환 화면 계속(3회) → STOP_MISSED",
        G.decideAfterClose(OTHER, 0, 3, false) == GuildRaidBotEngine.AfterClose.STOP_MISSED)

    // ---- 8. 상태 줄 형식 (기존 statusTailMessage "· HH:mm 메시지" 와 호환) ----\n
    val status = G.formatStatusLine(3, "10:05", "도전하기! 탭 → 전투 시작 기다리는 중")
    t("formatStatusLine: '완료 3회 · 10:05 도전하기! 탭 → 전투 시작 기다리는 중'",
        status == "완료 3회 · 10:05 도전하기! 탭 → 전투 시작 기다리는 중")
    val m = Regex("·\\s*\\d{1,2}:\\d{2}\\s+(.*)$").find(status)
    t("formatStatusLine: 상태 꼬리 메시지 추출 = '도전하기! 탭 → 전투 시작 기다리는 중'",
        m != null && m.groupValues[1] == "도전하기! 탭 → 전투 시작 기다리는 중")

    // ---- 9. 한 판 전체 흐름 (실측 글자 순서대로) ----\n
    t("흐름: 로비 → LOBBY · 도전하기! 있음", G.classifyScreen(lobbyText) == LOBBY && G.hasChallengeButton(lobbyText))
    t("흐름: 도전하기! 탭 뒤 START! → BATTLE", G.classifyScreen(battleStartText) == BATTLE)
    t("흐름: 전투 중 피해 숫자 화면 → OTHER (계속 대기)", G.classifyScreen(battleMidText) == OTHER)
    t("흐름: BATTLE OVER! 카운트 중 → RESULT", G.classifyScreen("BATTLE OVER!\n최종 점수\n283,674,032,325,099") == RESULT)
    t("흐름: 결과 화면 → RESULT · 차단 사유 없음", G.classifyScreen(resultText) == RESULT && G.blockedReason(resultText) == null)
    t("흐름: X 닫은 뒤 로비 복귀 → LOBBY + 도전하기! → TAP_CHALLENGE",
        G.classifyScreen(lobbyText) == LOBBY &&
            G.decideAfterClose(G.classifyScreen(lobbyText), 0, 0, G.hasChallengeButton(lobbyText)) == GuildRaidBotEngine.AfterClose.TAP_CHALLENGE)

    // ---- 10. v7.6 결과 점수 읽기 · 누적 통계 (실기기 로그 13:43:13 · 13:44:20 · 영상 e_04) ----
    t("score v7.6: 실기기 로그 '352,475,570' → 352475570", G.parseResultScore("지나치게 무거워진 피날레 길드 순위 352,475,570") == 352475570L)
    t("score v7.6: 실기기 로그 '370,950,820' (30자 잘림 없이) → 370950820", G.parseResultScore("길드 순위 370,950,820") == 370950820L)
    t("score v7.6: 점수 크롭 ocr '351,771,605,174,741' → 351771605174741", G.parseResultScore("351,771,605,174,741") == 351771605174741L)
    t("score v7.6: 예시 '1,234,567,890' → 1234567890", G.parseResultScore("1,234,567,890") == 1234567890L)
    t("score v7.6: 줄바꿈·공백 섞인 결과 글자", G.parseResultScore("최종 점수\n  352,475,570\n길드 순위 3rd") == 352475570L)
    t("score v7.6: OCR 0→O · 1→I 보정 '352,475,57O' · '37O,95O,82O'",
        G.parseResultScore("352,475,57O") == 352475570L && G.parseResultScore("37O,95O,82O") == 370950820L)
    t("score v7.6: '길드 순위 3rd' · 'Lv.140' · '79%' · '4P 328T' · '0.000' 은 점수 아님 → null",
        G.parseResultScore("길드 순위 3rd\nLv.140\n남은 보상량 79%\n4P 328T\n0.000") == null)
    t("score v7.6: 날짜·작은 콤마 숫자 '2026-12-20 1,234 12,345' → null (7자리 미만)",
        G.parseResultScore("2026-12-20\n1,234\n12,345") == null)
    t("score v7.6: 콤마 2개 미만 '12,345,67' (마지막 2자리) → null", G.parseResultScore("12,345,67") == null)
    t("score v7.6: 콤마가 통째로 빠진 9자리 '352475570' → 352475570", G.parseResultScore("352475570") == 352475570L)
    t("score v7.6: 여러 개면 가장 큰 값 (최종 점수)",
        G.parseResultScore("1,234,567\n352,475,570\n2,000,000") == 352475570L)
    t("score v7.6: 빈 글자 → null", G.parseResultScore("") == null && G.parseResultScore("   ") == null)
    t("score v7.6: formatScore 352475570 → '352,475,570' · 351771605174741 → '351,771,605,174,741'",
        G.formatScore(352475570L) == "352,475,570" && G.formatScore(351771605174741L) == "351,771,605,174,741")
    t("score v7.6: averageScore (352475570 + 370950820) / 2 → 361,713,195 · 0판 → 0",
        G.averageScore(352475570L + 370950820L, 2) == 361713195L && G.averageScore(0L, 0) == 0L)
    t("score v7.6: averageScore 반올림 (1+2)/2 → 2", G.averageScore(3L, 2) == 2L)
    t("score v7.6: formatStatsSummary 2판 → '2판 · 평균 361,713,195 · 최근 370,950,820'",
        G.formatStatsSummary(2, 352475570L + 370950820L, 370950820L) == "2판 · 평균 361,713,195 · 최근 370,950,820")
    t("score v7.6: formatStatsSummary 점수 읽기 전 → '0판 · 점수 대기 중' · '3판 · 점수 대기 중'",
        G.formatStatsSummary(0, 0L, 0L) == "0판 · 점수 대기 중" && G.formatStatsSummary(3, 0L, 0L) == "3판 · 점수 대기 중")
    t("score v7.6: 점수 크롭 상수 — x 0.02~0.98W · y 0.93~1.05W (최종 점수 숫자 0.953~1.019W 덮음 · 길드 순위 1.17W 아래는 제외)",
        near(G.SCORE_X0.toDouble(), 0.02) && near(G.SCORE_X1.toDouble(), 0.98) &&
            near(G.SCORE_Y0.toDouble(), 0.93) && near(G.SCORE_Y1.toDouble(), 1.05) &&
            G.SCORE_Y0 < 0.953 && G.SCORE_Y1 > 1.019 && G.SCORE_Y1 < 1.17 && G.RESULT_SCORE_MIN == 1_000_000L)

    // ---- 11. v7.7 회차별 점수 기록 · 최저 · 전체 목록 · 기록 복사 ----
    t("min v7.7: 첫 기록(이전 0판) → score", G.nextMinScore(0L, 0, 352475570L) == 352475570L)
    t("min v7.7: 더 작은 점수 → 최저 갱신", G.nextMinScore(352475570L, 1, 340000000L) == 340000000L)
    t("min v7.7: 더 큰 점수 → 최저 유지", G.nextMinScore(352475570L, 2, 370950820L) == 352475570L)
    t("min v7.7: 같은 점수 → 그대로 · 0 이하 무시",
        G.nextMinScore(352475570L, 2, 352475570L) == 352475570L && G.nextMinScore(352475570L, 2, 0L) == 352475570L)
    t("min v7.7: 판 수 0 인데 이전 최저가 남아 있으면 score 로 초기화",
        G.nextMinScore(100L, 0, 352475570L) == 352475570L)

    val tA = 1797747480000L // 2026-12-20 15:18 KST
    val tB = 1797747600000L // 15:20
    val tC = 1797747720000L // 15:22
    t("history v7.7: 빈 문자열 → 빈 목록 · formatHistoryText → '아직 기록된 점수가 없어요.'",
        G.parseHistory("").isEmpty() && G.parseHistory("\n  \n").isEmpty() &&
            G.formatHistoryText(emptyList()) == "아직 기록된 점수가 없어요.")
    t("history v7.7: 'epoch:score' 줄 파싱 · 오래된 것부터 순서 유지",
        G.parseHistory("$tA:340000000\n$tB:352475570\n$tC:370950820") ==
            listOf(
                GuildRaidBotEngine.ScoreEntry(tA, 340000000L),
                GuildRaidBotEngine.ScoreEntry(tB, 352475570L),
                GuildRaidBotEngine.ScoreEntry(tC, 370950820L)
            ))
    t("history v7.7: 깨진 줄·음수·0점·콜론 없는 줄·공백/CRLF 는 건너뛰고 안전 파싱",
        G.parseHistory("garbage\n12345\n$tA:\n:500\n$tA:0\n$tA:-5\n  $tB:352475570 \r\n\n$tC : 370950820") ==
            listOf(
                GuildRaidBotEngine.ScoreEntry(tB, 352475570L),
                GuildRaidBotEngine.ScoreEntry(tC, 370950820L)
            ))
    t("history v7.7: encodeHistory → parseHistory 왕복 동일",
        G.parseHistory(G.encodeHistory(G.parseHistory("$tA:340000000\n$tB:352475570"))) ==
            listOf(GuildRaidBotEngine.ScoreEntry(tA, 340000000L), GuildRaidBotEngine.ScoreEntry(tB, 352475570L)))
    t("history v7.7: appendHistory 1건 추가",
        G.appendHistory("$tA:340000000", GuildRaidBotEngine.ScoreEntry(tB, 352475570L)) ==
            "$tA:340000000\n$tB:352475570")
    t("history v7.7: appendHistory 205건 → 최신 200건만 (HISTORY_MAX 200 · 가장 오래된 5건 버림)",
        G.HISTORY_MAX == 200 && run {
            var raw = ""
            for (i in 1..205) raw = G.appendHistory(raw, GuildRaidBotEngine.ScoreEntry(1000L + i, 100000000L + i))
            val h = G.parseHistory(raw)
            h.size == 200 && h.first().score == 100000006L && h.last().score == 100000205L &&
                raw.lines().size == 200
        })
    t("history v7.7: parseHistory 250줄 → 최신 200건 · encodeHistory 300건 → 200줄",
        run {
            val many = (1..250).joinToString("\n") { "${1000 + it}:${100000000 + it}" }
            val p = G.parseHistory(many)
            val e = G.encodeHistory((1..300).map { GuildRaidBotEngine.ScoreEntry(1000L + it, 100000000L + it) })
            p.size == 200 && p.first().score == 100000051L &&
                e.lines().size == 200 && e.lines().first() == "1101:100000101" && e.lines().last() == "1300:100000300"
        })
    t("history v7.7: v7.6 데이터(기록 키 없음 = 빈 문자열) → 빈 목록 · formatHistoryText 안내",
        G.parseHistory("").isEmpty() && G.formatHistoryText(G.parseHistory("")) == "아직 기록된 점수가 없어요.")
    t("time v7.7: formatTimeHHmm KST — 15:18 / 15:20 / 15:22 · 자정 넘김",
        G.formatTimeHHmm(tA) == "15:18" && G.formatTimeHHmm(tB) == "15:20" && G.formatTimeHHmm(tC) == "15:22" &&
            G.formatTimeHHmm(86_400_000L - 30 * 60_000L) == "08:30")
    val hist3 = listOf(
        GuildRaidBotEngine.ScoreEntry(tA, 340000000L),
        GuildRaidBotEngine.ScoreEntry(tB, 352475570L),
        GuildRaidBotEngine.ScoreEntry(tC, 370950820L)
    )
    t("formatHistoryText v7.7: 최신이 맨 위 · 회차 번호는 오래된 것부터 #1",
        G.formatHistoryText(hist3) ==
            "#3  370,950,820  (15:22)\n#2  352,475,570  (15:20)\n#1  340,000,000  (15:18)")
    t("formatHistoryText v7.7: 1건이면 '#1  352,475,570  (15:20)'",
        G.formatHistoryText(listOf(GuildRaidBotEngine.ScoreEntry(tB, 352475570L))) == "#1  352,475,570  (15:20)")
    val copy3 = G.formatStatsCopyText(3, 340000000L + 352475570L + 370950820L, 370950820L, 370950820L, 340000000L, hist3)
    t("formatStatsCopyText v7.7: 판 수·평균·최고·최저·최근 + 회차별 전체 기록 (평문 · ** 없음)",
        copy3 == "길드 토벌전 기록\n판 수: 3판\n평균: 354,475,463\n최고: 370,950,820\n최저: 340,000,000\n최근: 370,950,820\n\n회차별 기록\n#3  370,950,820  (15:22)\n#2  352,475,570  (15:20)\n#1  340,000,000  (15:18)" &&
            "**" !in copy3)
    t("formatStatsCopyText v7.7: 기록 없음(0판) → '아직 기록된 점수가 없어요.'",
        G.formatStatsCopyText(0, 0L, 0L, 0L, 0L, emptyList()) == "아직 기록된 점수가 없어요.")
    t("formatStatsCopyText v7.7: v7.6 이전 데이터(판 수는 있고 기록 목록만 없음) → 통계는 그대로 · 회차별 기록 안내",
        run {
            val s = G.formatStatsCopyText(2, 352475570L + 370950820L, 370950820L, 370950820L, 0L, emptyList())
            s.contains("판 수: 2판") && s.contains("평균: 361,713,195") && s.contains("최고: 370,950,820") &&
                s.contains("최저: -") && s.contains("최근: 370,950,820") && s.contains("v7.7 이전 기록")
        })
    t("reset v7.7: 초기화 후 상태(빈 기록) — 표시 문구와 복사 문구 모두 빈 기록 안내",
        G.formatHistoryText(G.parseHistory(G.encodeHistory(emptyList()))) == "아직 기록된 점수가 없어요." &&
            G.formatStatsCopyText(0, 0L, 0L, 0L, 0L, emptyList()) == "아직 기록된 점수가 없어요." &&
            G.encodeHistory(emptyList()) == "")
    t("speed v7.7: 기존 토벌전 속도 상수 무변경 (AFTER_TAP 1200 · BATTLE_POLL 2000 · RESULT_SETTLE 600 · AFTER_CLOSE 450)",
        G.AFTER_TAP_MS == 1200L && G.BATTLE_POLL_MS == 2000L && G.RESULT_SETTLE_MS == 600L && G.AFTER_CLOSE_MS == 450L)

    println()
    println("GuildRaidBotEngine tests: passed=$passed failed=$failed")
    if (failed > 0) {
        throw RuntimeException("GuildRaidBotEngine tests failed: $failed")
    }
}
