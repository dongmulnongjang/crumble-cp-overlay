package com.chunseongjun.crumbleoverlay

/**
 * CrumbsBotEngine(순수 Kotlin, Android 의존 없음) 단위 테스트.
 * 실행: scratch/crumble-overlay/run_engine_tests.sh  (kotlinc + JVM)
 * 또는 Android Studio 에서 이 파일을 test 소스로 실행.
 * ※ 닉네임(계정명)은 어디에도 쓰지 않는다 — 상대/내 투력은 "위 줄 / 아래 줄" 위치(OCR 박스)로만 구분한다.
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

private fun near(a: Double?, b: Double, eps: Double = 1e-6): Boolean = a != null && Math.abs(a - b) <= eps

fun main() {
    val E = CrumbsBotEngine

    // ---- 1. 투력 읽기 (K / M / B / G / T, 공백·콤마·여러 줄) ----
    t("parsePower: 101.02M", near(E.parsePower("101.02M"), 101.02e6))
    t("parsePower: 289.19M", near(E.parsePower("289.19M"), 289.19e6))
    t("parsePower: 350K", near(E.parsePower("350K"), 350e3))
    t("parsePower: 1.2B", near(E.parsePower("1.2B"), 1.2e9))
    t("parsePower: 3.4G (= 3.4B, CpParser G=1e9)", near(E.parsePower("3.4G"), 3.4e9))
    t("parsePower: 1T", near(E.parsePower("1T"), 1e12))
    t("parsePower: 숫자·단위 사이 공백 '289.19 M'", near(E.parsePower("289.19 M"), 289.19e6))
    t("parsePower: 소문자 '289.19m'", near(E.parsePower("289.19m"), 289.19e6))
    t("parsePower: 콤마 소수 '289,19M'", near(E.parsePower("289,19M"), 289.19e6))
    t("parsePower: 상대 줄 전체(적 닉네임 + 101.02M + P 882) → 가장 큰 단위 숫자", near(E.parsePower("적닉네임\n101.02M\nP 882"), 101.02e6))
    t("parsePower: 내 줄 전체(내 닉네임 + 289.19M + P 2,000) → P 2,000 무시", near(E.parsePower("내닉네임\n289.19M\nP 2,000"), 289.19e6))
    t("parsePower: 단위 없는 콤마 숫자 '12,345'", near(E.parsePower("12,345"), 12345.0))
    t("parsePower: 4자리 미만 단위 없는 숫자(P 882)는 투력 아님", E.parsePower("P 882") == null)
    t("parsePower: 빈 글자 → null", E.parsePower("") == null && E.parsePower("   ") == null)
    t("parsePower: 글자만 → null", E.parsePower("적닉네임") == null)

    // ---- 2. 누적 보상 시간 ----
    t("parseAccumulatedHours: 1시간 누적 보상 → 1", near(E.parseAccumulatedHours("1시간 누적 보상"), 1.0))
    t("parseAccumulatedHours: 4시간 누적 보상 + 숫자들 → 4", near(E.parseAccumulatedHours("4시간 누적 보상\n112 618 183 19 137"), 4.0))
    t("parseAccumulatedHours: 12시간누적(붙여쓰기) → 12", near(E.parseAccumulatedHours("12시간누적 보상"), 12.0))
    t("parseAccumulatedHours: 누적 6시간(어순 반대) → 6", near(E.parseAccumulatedHours("누적 6시간 보상"), 6.0))
    t("parseAccumulatedHours: 30분 누적 → 0.5", near(E.parseAccumulatedHours("30분 누적 보상"), 0.5))
    t("parseAccumulatedHours: 시간 글자 없음 → null", E.parseAccumulatedHours("남은 보상량 79%\n공격 성공 보상\n정령 획득 확률!\n적이 점령 중!") == null)
    t("parseAccumulatedHours: 빈 글자 → null", E.parseAccumulatedHours("") == null)

    // ---- 3. 등급 / 레벨 / % / 시간당 보상 ----
    t("tier 순서: C(1) < U(2) < R(3) < SR(4) < SSR(5)",
        E.TIER_C == 1 && E.TIER_U == 2 && E.TIER_R == 3 && E.TIER_SR == 4 && E.TIER_SSR == 5 &&
            E.tierOf("C") == 1 && E.tierOf("U") == 2 && E.tierOf("R") == 3 && E.tierOf("SR") == 4 && E.tierOf("SSR") == 5)
    t("parseTier: '지금 점령 중인 포탈\\nR\\nLv.16' → R(3)", E.parseTier("지금 점령 중인 포탈\nR\nLv.16") == 3)
    t("parseTier: '새로 얻은 포탈\\nU\\nLv.18' → U(2)", E.parseTier("새로 얻은 포탈\nU\nLv.18") == 2)
    t("parseTier: 'SSR\\nLv.20' → SSR(5)", E.parseTier("SSR\nLv.20") == 5)
    t("parseTier: 'SR Lv.9' → SR(4)", E.parseTier("SR Lv.9") == 4)
    t("parseTier: 'C Lv.17' → C(1)", E.parseTier("C Lv.17") == 1)
    t("parseTier: 'R Lv.16' (붙여쓰기 'RLv.16') → R(3)", E.parseTier("RLv.16") == 3)
    t("parseTier: 등급 글자 없음 → null", E.parseTier("Lv.16 50%") == null)
    t("parseLevel: Lv.16 / LV. 20 / lv.5", E.parseLevel("Lv.16") == 16 && E.parseLevel("LV. 20") == 20 && E.parseLevel("lv.5") == 5)
    t("parsePercent: 50% / 79% / 0% / 100%", E.parsePercent("남은 보상량\n50%") == 50 && E.parsePercent("79%") == 79 && E.parsePercent("0%") == 0 && E.parsePercent("100%") == 100)
    t("parsePercent: % 없음 → null", E.parsePercent("남은 보상량") == null)
    t("parseHourlyReward: 왼쪽 '187\\n40' → 187", E.parseHourlyReward("187\n40") == 187)
    t("parseHourlyReward: 왼쪽 '187\\nP 40' → 187 (P 줄 무시)", E.parseHourlyReward("187\nP 40") == 187)
    t("parseHourlyReward: 'P 40\\n187' 도 187 (P 줄 무시)", E.parseHourlyReward("P 40\n187") == 187)
    t("parseHourlyReward: '188(+1)\\n30(-10)' → 188", E.parseHourlyReward("188(+1)\n30(-10)") == 188)
    t("parseHourlyReward: '1,234(+12)' → 1234", E.parseHourlyReward("1,234(+12)\n30(-10)") == 1234)
    t("parseHourlyReward: '30(-10)' 만 → 30", E.parseHourlyReward("30(-10)") == 30)
    t("parseHourlyReward: 빈 글자 → null", E.parseHourlyReward("") == null)

    // ---- 4. 카드 읽기 ----
    val left = E.parseCard("지금 점령 중인 포탈\nR\nLv.16\n남은 보상량\n50%", "187\n40")
    val right = E.parseCard("새로 얻은 포탈\nU\nLv.18\n남은 보상량\n79%", "188(+1)\n30(-10)")
    t("parseCard 왼쪽: R Lv.16 50% 187", left == CrumbsBotEngine.CardInfo(3, 16, 50, 187))
    t("parseCard 오른쪽: U Lv.18 79% 188", right == CrumbsBotEngine.CardInfo(2, 18, 79, 188))
    t("parseCard: 등급 못 읽으면 null", E.parseCard("Lv.16\n50%", "187") == null)
    t("parseCard: % 못 읽으면 null", E.parseCard("R Lv.16", "187") == null)
    t("parseCard: 시간당 보상 못 읽으면 hourly=null 유지", E.parseCard("R Lv.16 50%", "") == CrumbsBotEngine.CardInfo(3, 16, 50, null))

    // ---- 5. 슬롯 4/4 읽기 · 가장 약한 슬롯 ----
    val slots1 = E.parseSlots("점령 중인 포탈 4/4\nR\nLv.16\n50%\nU\nLv.17\n88%\nU\nLv.16\n92%\nSSR\nLv.20\n17%")
    val slotsWant = listOf(
        CrumbsBotEngine.PortalInfo(3, 16, 50),
        CrumbsBotEngine.PortalInfo(2, 17, 88),
        CrumbsBotEngine.PortalInfo(2, 16, 92),
        CrumbsBotEngine.PortalInfo(5, 20, 17)
    )
    t("parseSlots: 방금 얻은 예시 4개", slots1 == slotsWant)
    t("parseSlots: 세로 읽기(등급→레벨→%)도 4개", E.parseSlots("R U U SSR\nLv.16 Lv.17 Lv.16 Lv.20\n50% 88% 92% 17%") == slotsWant)
    t("parseSlots: 한 줄 'R Lv.16 50% U Lv.17 88% U Lv.16 92% SSR Lv.20 17%'", E.parseSlots("R Lv.16 50% U Lv.17 88% U Lv.16 92% SSR Lv.20 17%") == slotsWant)
    t("parseSlots: 빈 글자 → 빈 목록", E.parseSlots("").isEmpty())
    t("weakestSlotIndex: R16 50 / U17 88 / U16 92 / SSR20 17 → 2번째(U Lv.17 88%)", E.weakestSlotIndex(slotsWant) == 1)
    t("weakestSlotIndex: 같은 등급이면 남은 % 낮은 쪽이 약함",
        E.weakestSlotIndex(listOf(CrumbsBotEngine.PortalInfo(2, 20, 80), CrumbsBotEngine.PortalInfo(2, 5, 30))) == 1)
    t("weakestSlotIndex: 등급이 다르면 등급 낮은 쪽이 약함",
        E.weakestSlotIndex(listOf(CrumbsBotEngine.PortalInfo(3, 16, 10), CrumbsBotEngine.PortalInfo(2, 1, 99))) == 1)
    t("weakestSlotIndex: 같으면 레벨 낮은 쪽",
        E.weakestSlotIndex(listOf(CrumbsBotEngine.PortalInfo(2, 20, 50), CrumbsBotEngine.PortalInfo(2, 7, 50))) == 1)
    val leftParsed = left ?: CrumbsBotEngine.CardInfo(0, 0, 0, null)
    t("slotMatchesCard: 왼쪽 카드와 같은 슬롯", E.slotMatchesCard(slotsWant[0], leftParsed) && !E.slotMatchesCard(slotsWant[1], leftParsed))

    // ---- 6. 공격 판단 ----
    t("shouldAttack: 나 289.19M >= 적 101.02M · 1시간 → 공격", E.shouldAttack(289.19e6, 101.02e6, 1.0, 4))
    t("shouldAttack: 나 101.02M < 적 289.19M · 1시간 < 4시간 → 공격 안 함", !E.shouldAttack(101.02e6, 289.19e6, 1.0, 4))
    t("shouldAttack: 적이 세도 4시간 == 기준 4 → 공격", E.shouldAttack(289.19e6, 500e6, 4.0, 4))
    t("shouldAttack: 3.9시간 < 기준 4 → 공격 안 함", !E.shouldAttack(289.19e6, 500e6, 3.9, 4))
    t("shouldAttack: 기준 6시간 경계 (5.9 no / 6 yes)", !E.shouldAttack(1e6, 9e6, 5.9, 6) && E.shouldAttack(1e6, 9e6, 6.0, 6))
    t("shouldAttack: 기준 8시간 경계 (7.9 no / 8 yes)", !E.shouldAttack(1e6, 9e6, 7.9, 8) && E.shouldAttack(1e6, 9e6, 8.0, 8))
    t("shouldAttack: 기준 0(공격 안 함) → 적이 세면 999시간도 안 함", !E.shouldAttack(1e6, 9e6, 999.0, 0))
    t("shouldAttack: 기준 0 이어도 내가 세면 공격", E.shouldAttack(9e6, 1e6, 1.0, 0))
    t("shouldAttack: 누적 시간 글자 없음(null) → 내가 확실히 세도 공격 안 함", !E.shouldAttack(900e6, 100e6, null, 4))
    t("shouldAttack: 내 투력 못 읽음 → 공격 안 함", !E.shouldAttack(null, 100e6, 5.0, 4))
    t("shouldAttack: 적 투력 못 읽음 → 공격 안 함", !E.shouldAttack(200e6, null, 5.0, 4))
    t("shouldAttack: 투력 같으면 공격", E.shouldAttack(100e6, 100e6, 1.0, 8))

    // ---- 7. 교체 / 넘어가기 (등급 C<U<R<SR<SSR) ----
    val newU = CrumbsBotEngine.CardInfo(2, 18, 79, 188)
    t("shouldReplace: 새 U vs 지금 R → U(2) < R(3) 등급이 낮아 넘어가기", !E.shouldReplace(newU, CrumbsBotEngine.CardInfo(3, 16, 50, 187)))
    t("shouldReplace: 새 R vs 지금 U → 등급이 높아 교체", E.shouldReplace(CrumbsBotEngine.CardInfo(3, 16, 50, 187), newU))
    t("shouldReplace: 같은 U · 188 > 187 → 교체", E.shouldReplace(newU, CrumbsBotEngine.CardInfo(2, 17, 88, 187)))
    t("shouldReplace: 같은 U · 187 < 188 → 넘어가기", !E.shouldReplace(CrumbsBotEngine.CardInfo(2, 17, 88, 187), newU))
    t("shouldReplace: 같은 U · 같은 188 · 79% > 50% → 교체", E.shouldReplace(newU, CrumbsBotEngine.CardInfo(2, 16, 50, 188)))
    t("shouldReplace: 같은 U · 같은 188 · 79% < 88% → 넘어가기", !E.shouldReplace(newU, CrumbsBotEngine.CardInfo(2, 16, 88, 188)))
    t("shouldReplace: 같은 U · 같은 188 · 같은 79% → 넘어가기(엄격 비교)", !E.shouldReplace(newU, CrumbsBotEngine.CardInfo(2, 16, 79, 188)))
    t("shouldReplace: R vs SSR → 등급 낮아 넘어가기", !E.shouldReplace(CrumbsBotEngine.CardInfo(3, 16, 90, 300), CrumbsBotEngine.CardInfo(5, 20, 17, 50)))
    t("shouldReplace: SR vs R → 교체", E.shouldReplace(CrumbsBotEngine.CardInfo(4, 1, 1, 1), CrumbsBotEngine.CardInfo(3, 99, 99, 999)))
    t("shouldReplace: SSR vs SR → 교체", E.shouldReplace(CrumbsBotEngine.CardInfo(5, 1, 1, 1), CrumbsBotEngine.CardInfo(4, 99, 99, 999)))
    t("shouldReplace: C vs U → 교체, U vs C → 넘어가기", E.shouldReplace(CrumbsBotEngine.CardInfo(2, 1, 1, 1), CrumbsBotEngine.CardInfo(1, 9, 9, 99)) && !E.shouldReplace(CrumbsBotEngine.CardInfo(1, 1, 1, 1), CrumbsBotEngine.CardInfo(2, 9, 9, 99)))
    t("shouldReplace: 시간당 보상 못 읽으면 남은 % 비교(79>50 교체)", E.shouldReplace(CrumbsBotEngine.CardInfo(2, 18, 79, null), CrumbsBotEngine.CardInfo(2, 16, 50, null)))
    t("shouldReplace: 시간당 보상 못 읽고 %도 같으면 넘어가기", !E.shouldReplace(CrumbsBotEngine.CardInfo(2, 18, 50, null), CrumbsBotEngine.CardInfo(2, 16, 50, null)))
    t("shouldReplace: 한쪽만 시간당 보상 있으면 넘어가기(비교 불가)", !E.shouldReplace(CrumbsBotEngine.CardInfo(2, 18, 50, 200), CrumbsBotEngine.CardInfo(2, 16, 50, null)))
    t("shouldReplace: 시간당 보상 못 읽고 남은 % 낮으면 넘어가기", !E.shouldReplace(CrumbsBotEngine.CardInfo(2, 18, 40, null), CrumbsBotEngine.CardInfo(2, 16, 50, null)))

    // ---- 8. 화면 분류 ----
    t("classify: 의뢰 지도 → MAP", E.classifyScreen("부스러기 쟁탈전\n의뢰 지도\n11시간 28분 10초 후 갱신 가능\nAuto\n가방\n보상\n미션\n내 점령 포탈 4/4\n정찰 현황 1/4") == CrumbsBotEngine.Screen.MAP)
    t("classify: 공격 준비 패널 → PREP", E.classifyScreen("Lv.18 포탈\n적닉네임님이 점령 중!\n공격 성공 보상 93 520\n정령 획득 확률! P +18\n남은 보상량 79%\n1시간 누적 보상 112 618 183 19 137\n적닉네임 101.02M P 882\n내닉네임 289.19M P 2,000\n공격하기 8/10\n변경하기\n자동 편성") == CrumbsBotEngine.Screen.PREP)
    t("classify: 곰젤리 고용실 → HIRE", E.classifyScreen("곰젤리 고용실\n최대 고용 수 : 50/50\n엘리트 곰젤리\n고용하기\n2M 48K/20") == CrumbsBotEngine.Screen.HIRE)
    t("classify: 봉인 포탈 패널 → LOCKED_PANEL", E.classifyScreen("부스러기 쟁탈전\n의뢰 지도\nLv.16 봉인 포탈\n점령한 지 43분 49초\n남은 보상량 · 21시간 13분 남음\n92%\n봉인 풀기\n정령 포기") == CrumbsBotEngine.Screen.LOCKED_PANEL)
    t("classify: 봉인 해제 팝업 → UNLOCK_POPUP", E.classifyScreen("봉인 해제\n얼마나 탈탈지는 누를 때마다 달라요 · 100%가 되면 정령!\n남은 봉인 게이지\n100%\n봉인 풀기\n20") == CrumbsBotEngine.Screen.UNLOCK_POPUP)
    t("classify: 보상 받기 패널 → PORTAL_PANEL", E.classifyScreen("부스러기 쟁탈전\n의뢰 지도\nLv.16 포탈\n점령한 지 43분 57초\n남은 보상량 · 21시간 13분 남음\n92%\n보상 받기\n정령 포기") == CrumbsBotEngine.Screen.PORTAL_PANEL)
    t("classify: 포탈 공격 성공! → SUCCESS_PANEL", E.classifyScreen("포탈 공격 성공!\n지금 점령 중인 포탈\nR Lv.16 50%\n187\n40\n새로 얻은 포탈\nU Lv.18 79%\n188(+1)\n30(-10)\n점령 중인 포탈 4/4\nR Lv.16 50% U Lv.17 88% U Lv.16 92% SSR Lv.20 17%\n약탈 보상 112 받기\n남은 시간: 2분 54초\n넘어가기\n교체하기") == CrumbsBotEngine.Screen.SUCCESS_PANEL)
    t("classify: 넘어갈까요? → CONFIRM_POPUP", E.classifyScreen("넘어가면 포탈이 정령되지 않으며, 누적된 보상이 있을 경우 20%만 수령합니다.\n넘어갈까요?\n넘어가기") == CrumbsBotEngine.Screen.CONFIRM_POPUP)
    t("classify: 교체할까요? → CONFIRM_POPUP", E.classifyScreen("교체하면 지금 점령 중인 포탈이 사라집니다. 교체할까요?") == CrumbsBotEngine.Screen.CONFIRM_POPUP)
    t("classify: 보상 획득! → REWARD_POPUP", E.classifyScreen("보상 획득!\n37 206 61 6 45") == CrumbsBotEngine.Screen.REWARD_POPUP)
    t("classify: 채굴 성공! → COLLECT_POPUP", E.classifyScreen("채굴 성공!\n점령한 포탈 1곳에서 보상을 획득했어요.\n획득한 보상") == CrumbsBotEngine.Screen.COLLECT_POPUP)
    t("classify: 자동 진행 설정 → AUTO_MODAL", E.classifyScreen("자동 진행 설정\n빈 정찰 슬롯을 모두 포탈 정찰에 보냅니다\n현재 조건이 맞지 않습니다.\n빈 정찰 슬롯을 모두 알바 정찰에 보냅니다\n아르바이트 정찰 일괄 보내기") == CrumbsBotEngine.Screen.AUTO_MODAL)
    t("classify: WIN → BATTLE_RESULT", E.classifyScreen("WIN\n현재 점수 2,000\n공격 보상\n93 520\n퇴근한 곰젤리 1\n화면을 탭하세요\n통계") == CrumbsBotEngine.Screen.BATTLE_RESULT)
    t("classify: VS 화면 → OTHER", E.classifyScreen("내가 공격합니다\nVS\n내닉네임 289.19M\n적닉네임 101.02M") == CrumbsBotEngine.Screen.OTHER)
    t("classify: 빈 글자 → OTHER", E.classifyScreen("") == CrumbsBotEngine.Screen.OTHER)
    t("classify: 뒤에 지도 제목이 섞여도 SUCCESS_PANEL 우선", E.classifyScreen("부스러기 쟁탈전 의뢰 지도\n포탈 공격 성공!\n새로 얻은 포탈") == CrumbsBotEngine.Screen.SUCCESS_PANEL)
    // ---- 8-b. v7.1 실기기(S23 Ultra) 의뢰 지도 인식 ----
    // 상단 "부스러기 쟁탈전" 제목 OCR 이 빠져도 지도 HUD/버튼 글자로 MAP 을 알아본다
    t("classify v7.1: 상단 제목 없이 내 점령 포탈 + 정찰 현황 → MAP",
        E.classifyScreen("3급지 여유로운 소도시\n내 점령 포탈 4/4\n정찰 현황 0/4\nAuto") == CrumbsBotEngine.Screen.MAP)
    t("classify v7.1: 의뢰 지도 + 랜드마크 만 있어도 → MAP",
        E.classifyScreen("의뢰 지도\n랜드마크") == CrumbsBotEngine.Screen.MAP)
    t("classify v7.1: 의뢰 지도 + 사무실/교환소 → MAP",
        E.classifyScreen("의뢰 지도\n사무실\n교환소") == CrumbsBotEngine.Screen.MAP)
    t("classify v7.1: 의뢰 지도 + 갱신 가능 → MAP",
        E.classifyScreen("의뢰 지도\n8시간 46분 59초 후 갱신 가능") == CrumbsBotEngine.Screen.MAP)
    t("classify v7.1: 의뢰 지도 + 정찰 완료 배지 → MAP",
        E.classifyScreen("의뢰 지도\n정찰 완료!") == CrumbsBotEngine.Screen.MAP)
    t("classify v7.1: 쟁탈전 + 공격 가능 배지 (제목 일부만 읽힘) → MAP",
        E.classifyScreen("쟁탈전\n공격 가능!") == CrumbsBotEngine.Screen.MAP)
    t("classify v7.1: 실제 S23 스크린샷 글자(제목 놓침) → MAP",
        E.classifyScreen("이면 18단 · 79.7% (피해 15%)\n3급지 여유로운 소도시\n상급 지역으로 이동!\n정찰 완료!\n내 점령 포탈 4/4\n정찰 현황 0/4\nAuto\n가방\n보상\n미션\n8시간 46분 59초 후 갱신 가능\n사무실\n교환소\n랜드마크\n의뢰 지도") == CrumbsBotEngine.Screen.MAP)
    t("classify v7.1: 의뢰 지도 글자가 없으면 랜드마크/사무실/교환소 만으로는 OTHER",
        E.classifyScreen("랜드마크\n사무실\n교환소") == CrumbsBotEngine.Screen.OTHER)
    t("classify v7.1: 상점 교환소 → OTHER", E.classifyScreen("상점\n교환소\n미션") == CrumbsBotEngine.Screen.OTHER)
    t("classify v7.1: 알약 글자만 → OTHER", E.classifyScreen("이면 18단 · 79.7% (피해 15%)") == CrumbsBotEngine.Screen.OTHER)
    t("classify v7.1: 지도 글자여도 공격하기 패널이면 PREP 우선",
        E.classifyScreen("의뢰 지도\n내 점령 포탈 4/4\n공격하기 8/10") == CrumbsBotEngine.Screen.PREP)

    // ---- 9. 지도 HUD / 배지 / 고용 / 티켓 ----
    t("parseScoutCount: 정찰 현황 1/4 → 1", E.parseScoutCount("정찰 현황 1/4 (i)") == 1)
    t("parseScoutCount: 0/4 → 0, 4/4 → 4", E.parseScoutCount("정찰 현황 0/4") == 0 && E.parseScoutCount("정찰 현황 4/4") == 4)
    t("parseScoutCount: 내 점령 포탈 4/4 는 정찰 아님 → null", E.parseScoutCount("내 점령 포탈 4/4") == null)
    t("isMapRefreshReady: '11시간 28분 10초 후 갱신 가능' → false", !E.isMapRefreshReady("11시간 28분 10초 후 갱신 가능"))
    t("isMapRefreshReady: '지금 갱신 가능!' / '갱신 가능' → true", E.isMapRefreshReady("지금 갱신 가능!") && E.isMapRefreshReady("갱신 가능"))
    t("isMapRefreshReady: 갱신 글자 없음 → false", !E.isMapRefreshReady("Auto 가방 보상 미션"))
    t("isMapRefreshReady: '3분 후 갱신' → false", !E.isMapRefreshReady("3분 후 갱신"))
    t("isAttackableBadgeText: '공격 가능!' → true", E.isAttackableBadgeText("공격 가능!") && E.isAttackableBadgeText("공격가능"))
    t("isAttackableBadgeText: '점령 완료!' / '정령 완료!' → false", !E.isAttackableBadgeText("점령 완료!") && !E.isAttackableBadgeText("정령 완료!"))
    t("isAttackableBadgeText: 빈 글자 → false", !E.isAttackableBadgeText(""))
    t("isHireMaxed: '최대 고용 수 : 50/50' → true", E.isHireMaxed("곰젤리 고용실\n최대 고용 수 : 50/50"))
    t("isHireMaxed: '최대 고용 수 : 10/50' → false", !E.isHireMaxed("최대 고용 수 : 10/50"))
    t("isHireMaxed: '더 이상 고용할 수 없습니다.' → true", E.isHireMaxed("더 이상 고용할 수 없습니다."))
    t("isHireMaxed: 고용실 아님 → false", !E.isHireMaxed("Lv.18 포탈\n공격하기 8/10"))
    t("parseUnlockPercent: 100% / 17% / 0%", E.parseUnlockPercent("100%") == 100 && E.parseUnlockPercent("17%") == 17 && E.parseUnlockPercent("0%") == 0)
    t("parseUnlockPercent: % 없음 → null", E.parseUnlockPercent("남은 봉인 게이지") == null)
    t("parseTickets: '공격하기\\n8/10' → 8, 11/10 → 11, 0/10 → 0", E.parseTickets("공격하기\n8/10") == 8 && E.parseTickets("11/10") == 11 && E.parseTickets("0/10") == 0)
    t("parseTickets: 횟수 없음 → null", E.parseTickets("공격하기") == null)

    // ---- 10. 문구 포맷 ----
    t("describeTier: 1..5 → C/U/R/SR/SSR", E.describeTier(1) == "C" && E.describeTier(2) == "U" && E.describeTier(3) == "R" && E.describeTier(4) == "SR" && E.describeTier(5) == "SSR")
    t("describeCard: 'U Lv.18 79% 188/h'", E.describeCard(newU) == "U Lv.18 79% 188/h")
    t("describeCard: 분당 보상 없음", E.describeCard(CrumbsBotEngine.CardInfo(3, 16, 50, null)) == "R Lv.16 50%")
    t("formatHours: 1.0 → '1시간', 0.5 → '0.5시간'", E.formatHours(1.0) == "1시간" && E.formatHours(0.5) == "0.5시간")


    // ---- 11. v7.2 배지 후보 판정 (실기기 실측) ----
    // 1000325737: 공격 가능! 배지 54×21 (채움 0.46 · 글자 0.045) / 48×18 (채움 0.54 · 글자 0.049)
    t("badge v7.2: 실기기 공격 가능! 54×21 fill 0.46 → 통과",
        E.badgeAccepted(54, 21, 955, 0.46, 0.045))
    t("badge v7.2: 실기기 공격 가능! 48×18 fill 0.54 → 통과",
        E.badgeAccepted(48, 18, 955, 0.54, 0.049))
    // 1000325850: 같은 배지가 셀 경계로 부풀면 48×24 fill 0.392 였다 → v7.1 기준 0.40 에서 탈락
    t("badge v7.2: 셀 부풀림으로 채움 0.392 여도 기준 0.30 이면 통과",
        E.badgeAccepted(48, 24, 955, 0.392, 0.035))
    t("badge v7.2: 흰 글자 빽빽한 정찰 완료 45×21 fill 0.476 도 통과 (글자로 거름)",
        E.badgeAccepted(45, 21, 955, 0.476, 0.038))
    t("badge v7.2: 채움 0.29 → 탈락 (채움부족)", E.badgeRejectReason(48, 24, 955, 0.29, 0.05) == "채움부족")
    t("badge v7.2: 빈 주황 막대 48×12 글자 0.0 → 탈락", E.badgeRejectReason(48, 12, 955, 0.66, 0.0) != "")
    t("badge v7.2: 노란 알약 111×42 는 모양은 통과 (글자 OCR '정찰 완료'로 걸러짐)", E.badgeAccepted(111, 42, 955, 0.64, 0.15))
    t("badge v7.2: 더 큰 노란 알약 150×45 → 폭큼 탈락", E.badgeRejectReason(150, 45, 955, 0.64, 0.15) == "폭큼")
    t("badge v7.2: 상급 지역 배너 275×88 → 폭큼/높이큼 탈락", E.badgeRejectReason(275, 88, 955, 0.8, 0.05) != "")
    t("badge v7.2: 비율 1.5 (45×30) → 비율작음", E.badgeRejectReason(45, 30, 955, 0.5, 0.05) == "비율작음")
    t("badge v7.2: 높이 44 (0.046W 경계 초과) → 높이큼", E.badgeRejectReason(48, 44, 955, 0.5, 0.05) == "높이큼")
    t("badge v7.2: 기준값 0.30 / 0.012", E.BADGE_MIN_FILL == 0.30 && E.BADGE_MIN_CREAM == 0.012)
    t("describeBadgeScan: 주황픽셀·덩어리·통과·탈락 정리",
        E.describeBadgeScan(1234, 7, 2, mapOf("채움부족" to 3, "높이큼" to 2)).contains("통과=2") &&
            E.describeBadgeScan(1234, 7, 2, mapOf("채움부족" to 3, "높이큼" to 2)).contains("채움부족=3"))
    t("sanitizeDiagSnippet: 줄바꿈 공백으로 · 24자 컷",
        E.sanitizeDiagSnippet("부스러기 쟁탈전\n의뢰 지도\n정찰 완료!") == "부스러기 쟁탈전 의뢰 지도 정찰 완료!" &&
            E.sanitizeDiagSnippet("가".repeat(30)).length == 25)
    t("sanitizeDiagSnippet: 빈 글자 → (빈글자)", E.sanitizeDiagSnippet("  \n ") == "(빈글자)")


    // ---- 12. v7.4 정찰 현황 OCR 보강 · '정찰 완료!' 배지 · 배지 두 종류 ----
    t("scout v7.4: '정찰 현황 O/4' (0을 O로 읽음) → 0", E.parseScoutCount("정찰 현황 O/4") == 0)
    t("scout v7.4: '정찰 현황 O/4 (i)' → 0", E.parseScoutCount("정찰 현황 O/4 (i)") == 0)
    t("scout v7.4: 실기기 로그 글자(정찰 완료 + 타이머 + Auto + 점령 + 정찰 현황 0/4) → 0",
        E.parseScoutCount("정찰 완료 1시간 15분 46초 후 갱신 가능 QAuto\n내 점령 포탈 4/4\n정찰 현황 0/4 ⓘ") == 0)
    t("scout v7.4: '정찰 현황 l/4' (1을 l로) → 1 · '정찰 현황 Q/4' → 0",
        E.parseScoutCount("정찰 현황 l/4") == 1 && E.parseScoutCount("정찰 현황 Q/4") == 0)
    t("scout v7.4: '현황 0/4' 만 읽혀도 0", E.parseScoutCount("현황 0/4") == 0)
    t("scout v7.4: 정찰 글자 없이 점령 포탈 4/4 만 → null", E.parseScoutCount("내 점령 포탈 4/4") == null)
    t("scout v7.4: 숫자 없음 → null", E.parseScoutCount("정찰 현황 ?/?") == null)
    t("scout v7.4: 정찰 완료! 만 있고 현황 숫자 없으면 null (타이머 숫자와 섞이지 않음)",
        E.parseScoutCount("정찰 완료! 1시간 15분 46초 후 갱신 가능") == null)
    t("isScoutDoneBadgeText: '정찰 완료!' / '정찰 완료' / '정찰완료!' → true",
        E.isScoutDoneBadgeText("정찰 완료!") && E.isScoutDoneBadgeText("정찰 완료") && E.isScoutDoneBadgeText("정찰완료!"))
    t("isScoutDoneBadgeText: '점령 완료!' / '정령 완료!' → false",
        !E.isScoutDoneBadgeText("점령 완료!") && !E.isScoutDoneBadgeText("정령 완료!"))
    t("isScoutDoneBadgeText: '공격 가능!' / 빈 글자 → false",
        !E.isScoutDoneBadgeText("공격 가능!") && !E.isScoutDoneBadgeText(""))
    t("isScoutDoneBadgeText: '정찰' 만 살아남은 '정찰 완룡' → true", E.isScoutDoneBadgeText("정찰 완룡"))
    t("badgeKind v7.4: 5890 R20 포탈 작은 배지 44×15 f0.65 c0.07 → ATTACK",
        E.badgeKind(44, 15, 955, 0.645, 0.068) == E.BADGE_KIND_ATTACK)
    t("badgeKind v7.4: 5890/5898 U17 포탈 작은 배지 43×14 · 44×15 → ATTACK",
        E.badgeKind(43, 14, 955, 0.666, 0.083) == E.BADGE_KIND_ATTACK &&
            E.badgeKind(44, 15, 955, 0.674, 0.042) == E.BADGE_KIND_ATTACK)
    t("badgeKind v7.4: 5890/5898 갈색 다이아 알약 132×33 · 111×39 · 120×43 · 120×47 → DIAMOND",
        E.badgeKind(132, 33, 955, 0.683, 0.16) == E.BADGE_KIND_DIAMOND &&
            E.badgeKind(111, 39, 955, 0.62, 0.156) == E.BADGE_KIND_DIAMOND &&
            E.badgeKind(120, 43, 955, 0.681, 0.169) == E.BADGE_KIND_DIAMOND &&
            E.badgeKind(120, 47, 955, 0.628, 0.225) == E.BADGE_KIND_DIAMOND)
    t("badgeKind v7.4: 작은 배지와 알약 사이 폭 58×20·66×14 → ATTACK",
        E.badgeKind(58, 20, 955, 0.566, 0.053) == E.BADGE_KIND_ATTACK &&
            E.badgeKind(66, 14, 955, 0.65, 0.1) == E.BADGE_KIND_ATTACK)
    t("badgeKind v7.4: 상급 지역 배너 275×88 · 채움 0.29 · 글자 0.0 → -1",
        E.badgeKind(275, 88, 955, 0.8, 0.05) == -1 && E.badgeKind(48, 24, 955, 0.29, 0.05) == -1 &&
            E.badgeKind(48, 18, 955, 0.6, 0.0) == -1)
    t("badgeKind v7.4: 높이 44(0.046W 초과) 작은 배지 → -1", E.badgeKind(48, 44, 955, 0.5, 0.05) == -1)


    // ---- 13. v7.5 정찰 현황 '/' 빠진 패턴 · PREP 패널 전체 읽기 · 돈 아이콘 픽셀 ----
    t("scout v7.5: '정찰 현황 O4' ('/' 빠짐) → 0", E.parseScoutCount("정찰 현황 O4") == 0)
    t("scout v7.5: '정찰 현황 04' · 'I4' → 0 · 1", E.parseScoutCount("정찰 현황 04") == 0 && E.parseScoutCount("정찰 현황 I4") == 1)
    t("scout v7.5: '정찰 현황 14' · '24' · '34' · '44' → 1 · 2 · 3 · 4",
        E.parseScoutCount("정찰 현황 14") == 1 && E.parseScoutCount("정찰 현황 24") == 2 &&
            E.parseScoutCount("정찰 현황 34") == 3 && E.parseScoutCount("정찰 현황 44") == 4)
    t("scout v7.5: 실기기 로그 '19분 53초 후 갱신 가능 QAuto 정찰 현황 O4 0…' → 0",
        E.parseScoutCount("19분 53초 후 갱신 가능 QAuto 정찰 현황 O4 0…") == 0)
    t("scout v7.5: '정찰 현황 O' ('4' 잘림) → 0/4 로 추정", E.parseScoutCount("정찰 현황 O") == 0)
    t("scout v7.5: (?<!\\d) 가드 — '정찰 현황 49' · '정찰 현황 12' → null",
        E.parseScoutCount("정찰 현황 49") == null && E.parseScoutCount("정찰 현황 12") == null)
    t("scout v7.5: '정찰 완료! 1시간 15분 46초 후 갱신 가능' 은 여전히 null (단독 숫자 오인 없음)",
        E.parseScoutCount("정찰 완료! 1시간 15분 46초 후 갱신 가능") == null)
    t("parseAccumulatedHours v7.5: '4시간 20분 누적 보상' → 4.33시간", near(E.parseAccumulatedHours("4시간 20분 누적 보상"), 4.0 + 20.0 / 60.0, 1e-6))
    t("parseAccumulatedHours v7.5: '누적 0시간' → 0", near(E.parseAccumulatedHours("누적 0시간"), 0.0))
    val prepFull = "공격 성공 보상 93 520\n정령 획득 확률! +18\n3급지 여유로운 소도시\n남은 보상량 79%\n" +
        "1시간 누적 보상 112 618 183 19 137\nST4RK\n별의 가능성을 넘어선\n적닉네임\n101.02M\n882\n50/50\nLv.45\n" +
        "프리셋 1\n동물농장\n친구는 많을수록 좋은\n내닉네임\n289.19M\n2,000\nx50\nLv.45\n공격하기\n8/10\n편성하기"
    val pi = E.parsePrepPanel(prepFull)
    t("parsePrepPanel v7.5: 누적 1시간 · 상대 101.02M · 나 289.19M · 티켓 8",
        near(pi.hours, 1.0) && near(pi.enemyPower, 101.02e6) && near(pi.myPower, 289.19e6) && pi.tickets == 8)
    t("parsePrepPanel v7.5: 50/50 을 건너뛰고 8/10 을 티켓으로", E.parseTickets("50/50\n8/10") == 8 && E.parseTickets("50/50") == null)
    val d1 = E.decidePrep(pi, 4, true)
    t("decidePrep v7.5: 상대 101.02M <= 나 289.19M · 1시간 · 자동고용 ON → ATTACK + 곰젤리 최대 고용",
        d1.action == CrumbsBotEngine.PrepAction.ATTACK && d1.hire)
    val d2 = E.decidePrep(CrumbsBotEngine.PrepInfo(4.0, 500e6, 289.19e6, 8), 4, true)
    t("decidePrep v7.5: 상대 500M > 나 289.19M 이지만 누적 4시간 >= 기준 4시간 → ATTACK + 고용",
        d2.action == CrumbsBotEngine.PrepAction.ATTACK && d2.hire)
    t("decidePrep v7.5: 누적 3.9시간 < 4시간 && 상대가 셈 → SKIP",
        E.decidePrep(CrumbsBotEngine.PrepInfo(3.9, 500e6, 289.19e6, 8), 4, true).action == CrumbsBotEngine.PrepAction.SKIP)
    t("decidePrep v7.5: 누적 없음(null) → NO_HOURS · 티켓 0 → NO_TICKET",
        E.decidePrep(CrumbsBotEngine.PrepInfo(null, 101.02e6, 289.19e6, 8), 4, true).action == CrumbsBotEngine.PrepAction.NO_HOURS &&
            E.decidePrep(CrumbsBotEngine.PrepInfo(4.0, 101.02e6, 289.19e6, 0), 4, true).action == CrumbsBotEngine.PrepAction.NO_TICKET)
    t("decidePrep v7.5: 자동고용 OFF → ATTACK + hire=false",
        !E.decidePrep(pi, 4, false).hire && E.decidePrep(pi, 4, false).action == CrumbsBotEngine.PrepAction.ATTACK)
    t("money v7.5: 지폐 픽셀 — 5890 (97,156,91) · 5898 (101,178,147) true / 'Lv.16' (239,232,46) · 병아리 (250,224,119) false",
        E.isMoneyBankPixel(97, 156, 91) && E.isMoneyBankPixel(101, 178, 147) &&
            !E.isMoneyBankPixel(239, 232, 46) && !E.isMoneyBankPixel(250, 224, 119))
    t("money v7.5: 동전 픽셀 — (235,197,77) · (246,208,43) true / 병아리 (250,235,120) false",
        E.isMoneyGoldPixel(235, 197, 77) && E.isMoneyGoldPixel(246, 208, 43) && !E.isMoneyGoldPixel(250, 235, 120))
    t("money v7.5: 최소 픽셀 — 955W 60 · 1440W 136 · 0 60",
        E.moneyMinPixels(955) == 60 && E.moneyMinPixels(1440) == 136 && E.moneyMinPixels(0) == 60)
    t("classify v7.5: '3급지 여유…' 만 있어도 의뢰 지도 → MAP",
        E.classifyScreen("3급지 여유즈고 96\nAuto\n가방") == CrumbsBotEngine.Screen.MAP)
    t("classify v7.5: '3급지 여유…' + 공격하기 → 여전히 PREP (지도보다 패널 우선)",
        E.classifyScreen("3급지 여유로운 소도시\n공격 성공 보상\n1시간 누적 보상\n101.02M\n289.19M\n공격하기 8/10") == CrumbsBotEngine.Screen.PREP)


    // ---- 14. v7.6 다이아 보호 티켓 가드 · 내 포탈(곰젤리 곡괭이) 핀 가드 ----
    t("decidePrep v7.6: 티켓 0/10 → NO_TICKET (상대 약함·누적 4시간·자동고용 ON 이어도 절대 ATTACK 아님)",
        E.decidePrep(CrumbsBotEngine.PrepInfo(4.0, 101.02e6, 289.19e6, 0), 4, true) == CrumbsBotEngine.PrepDecision(CrumbsBotEngine.PrepAction.NO_TICKET, false))
    t("decidePrep v7.6: 티켓을 못 읽음(null) → TICKET_UNREAD (절대 ATTACK 금지) · 모든 조건 조합",
        listOf(0.0, 1.0, 4.0, 12.0, null).all { h ->
            listOf(101.02e6 to 289.19e6, 500e6 to 289.19e6, null to 289.19e6).all { (en, my) ->
                val d = E.decidePrep(CrumbsBotEngine.PrepInfo(h, en, my, null), 4, true)
                d.action == CrumbsBotEngine.PrepAction.TICKET_UNREAD && !d.hire
            }
        })
    t("decidePrep v7.6: 다이아 소모 문구(diamondWarn=true) → DIAMOND_GUARD (ATTACK 아님)",
        E.decidePrep(CrumbsBotEngine.PrepInfo(4.0, 101.02e6, 289.19e6, 8, true), 4, true).action == CrumbsBotEngine.PrepAction.DIAMOND_GUARD)
    t("decidePrep v7.6: 티켓 8/10 · 정상 조건이면 그대로 ATTACK",
        E.decidePrep(CrumbsBotEngine.PrepInfo(1.0, 101.02e6, 289.19e6, 8, false), 4, true) == CrumbsBotEngine.PrepDecision(CrumbsBotEngine.PrepAction.ATTACK, true))
    t("parseTickets v7.6: '0/10' → 0 · '10/10' → 10", E.parseTickets("공격하기\n0/10") == 0 && E.parseTickets("10/10") == 10)
    t("hasDiamondCostWarning v7.6: 다이아·크리스탈·재화부족·추가공격·충전·구매 → true",
        listOf("다이아 5개를 사용하여 추가 공격하시겠습니까?", "크리스탈이 부족합니다", "재화 부족",
            "추가 공격", "충전하시겠습니까", "다이아 구매").all { E.hasDiamondCostWarning(it) })
    t("hasDiamondCostWarning v7.6: 정상 PREP 패널 글자 → false",
        !E.hasDiamondCostWarning("1시간 누적 보상\n101.02M\n289.19M\n공격하기\n8/10\n곰젤리 고용") && !E.hasDiamondCostWarning(""))
    t("hasDiamondConfirmPopup v7.6: 다이아·구매·부족·충전 확인 팝업 → true",
        listOf("다이아 30개를 사용하여 공격하시겠습니까?", "구매하시겠습니까?", "재화가 부족합니다", "충전하시겠습니까?").all { E.hasDiamondConfirmPopup(it) })
    t("hasDiamondConfirmPopup v7.6: 전투 중 글자 → false",
        !E.hasDiamondConfirmPopup("지나치게 무거워진 피날레\nSKIP\n게임에 접속했습니다\nLv.140") && !E.hasDiamondConfirmPopup(""))
    t("isOwnMiningPin v7.6: 실측 곰젤리(내 포탈) 핀 — 노랑 0.031/흑색 0.021 · 0.013/0.003 · 0.012/0.002 → true",
        E.isOwnMiningPin(0.031, 0.021) && E.isOwnMiningPin(0.013, 0.003) && E.isOwnMiningPin(0.012, 0.002))
    t("isOwnMiningPin v7.6: 실측 남의 프사 포탈 배지 위 — 0.011/0.217 · 0.032/0.103 · 0.048/0.175 · 0.000/0.034 · 0.000/0.030 → false",
        !E.isOwnMiningPin(0.011, 0.217) && !E.isOwnMiningPin(0.032, 0.103) && !E.isOwnMiningPin(0.048, 0.175) &&
            !E.isOwnMiningPin(0.000, 0.034) && !E.isOwnMiningPin(0.000, 0.030))
    t("isOwnMiningPin v7.6: 실측 알바 알약 위 — 0.000/0.000 · 0.002/0.000 · 0.001/0.017 → false (알바 배지 안 건넌다)",
        !E.isOwnMiningPin(0.000, 0.000) && !E.isOwnMiningPin(0.002, 0.000) && !E.isOwnMiningPin(0.001, 0.017))
    t("isOwnMiningPin v7.6: 기준값 — dark 0.028 · lemon 0.003",
        E.OWN_PIN_DARK_MAX == 0.028 && E.OWN_PIN_LEMON_MIN == 0.003 && E.isOwnMiningPin(0.003, 0.0279) && !E.isOwnMiningPin(0.0029, 0.0))

    // ---- 15. v7.8 정찰 진행 중(모든 슬롯 사용중) 판별 ----
    t("classifyScreen v7.8: LD 실기기 모달 그대로 — '자동 진행 설정' + '모든 정찰 슬롯이 사용중입니다' → AUTO_MODAL",
        E.classifyScreen("자동 진행 설정\n포탈 정찰\n모든 정찰 슬롯이 사용중입니다.\n정찰이 끝나면 다시 보낼 수 있어요.\n아르바이트 정찰\n모든 정찰 슬롯이 사용중입니다.\n정찰이 끝나면 다시 보낼 수 있어요.") == CrumbsBotEngine.Screen.AUTO_MODAL)
    t("classifyScreen v7.8: 제목을 놓쳐도 '모든 정찰 슬롯이 사용중입니다' 만으로 AUTO_MODAL",
        E.classifyScreen("모든 정찰 슬롯이 사용중입니다.\n정찰이 끝나면 다시 보낼 수 있어요.") == CrumbsBotEngine.Screen.AUTO_MODAL)
    t("classifyScreen v7.8: '정찰 슬롯이 사용중' 변형도 AUTO_MODAL",
        E.classifyScreen("정찰 슬롯이 사용중 입니다") == CrumbsBotEngine.Screen.AUTO_MODAL)
    t("classifyScreen v7.8: 평소 지도(N/4 · 급지 · 여유)는 그대로 MAP",
        E.classifyScreen("정찰 현황 4/4\n3급지 여유로운 소도시\n내 점령 포탈 4/4") == CrumbsBotEngine.Screen.MAP &&
            E.classifyScreen("정찰 현황 0/4\n1시간 11분 19초 후 갱신 가능") == CrumbsBotEngine.Screen.MAP)
    t("isAutoModalScoutBusy v7.8: 실기기 모달 문구 → true (두 칸 모두)",
        E.isAutoModalScoutBusy("모든 정찰 슬롯이 사용중입니다.\n정찰이 끝나면 다시 보낼 수 있어요.") &&
            E.isAutoModalScoutBusy("자동 진행 설정\n모든 정찰 슬롯이 사용중입니다\n정찰이 끝나면 다시 보낼 수 있어요"))
    t("isAutoModalScoutBusy v7.8: 보낼 수 있는 평소 모달 → false",
        !E.isAutoModalScoutBusy("자동 진행 설정\n빈 정찰 슬롯을 모두 포탈 정찰에 보냅니다\n현재 조건이 맞지 않습니다.\n빈 정찰 슬롯을 모두 알바 정찰에 보냅니다\n아르바이트 정찰 일괄 보내기") &&
            !E.isAutoModalScoutBusy("아르바이트 정찰 일괄 보내기") && !E.isAutoModalScoutBusy(""))
    t("hasScoutInProgressHint v7.8: 지도 util 글자만으로는 false (갱신 타이머는 분·초 단위)",
        !E.hasScoutInProgressHint("1시간 11분 19초 후 갱신 가능\nQAuto\nL 점령 포탈 4/4\n정찰 현황 4/4") &&
            !E.hasScoutInProgressHint("내 점령 포탈 4/4\n정찰 현황 0/4 ⓘ") && !E.hasScoutInProgressHint(""))
    t("hasScoutInProgressHint v7.8: 초록 타이머 '9:44' · '6:12' · '5:0' · '사용중' → true",
        E.hasScoutInProgressHint("9:44") && E.hasScoutInProgressHint("정찰 타이머 6:12") &&
            E.hasScoutInProgressHint("5:0") && E.hasScoutInProgressHint("모든 정찰 슬롯이 사용중입니다"))
    t("hasScoutInProgressHint v7.8: '시:분:초' 표시 '17:55:18' 은 M:SS 타이머 아님 → false",
        !E.hasScoutInProgressHint("상급 지역으로 이동! 17:55:18") && !E.hasScoutInProgressHint("17:55:18"))

    println()
    println("CrumbsBotEngine tests: passed=$passed failed=$failed")
    if (failed > 0) System.exit(1)
}
