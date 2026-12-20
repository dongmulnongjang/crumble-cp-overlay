package com.chunseongjun.crumbleoverlay

/**
 * PartTimeBotEngine(순수 Kotlin, Android 의존 없음) 단위 테스트.
 * 실행: scratch/crumble-overlay/run_engine_tests.sh  (kotlinc + JVM)
 * ※ 닉네임(계정값)은 어디에도 쓰지 않는다 — 화면 위치(OCR 박스)·색 비율로만 판단한다.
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
    val E = PartTimeBotEngine

    // ---- 1. 화면 분류 ----
    t("classify: 아르바이트 모집 포스터 → POSTER",
        E.classifyScreen("아르바이트 모집\n동행 쿠키 자격 요건\n어둠속성 쿠키 2명 포함\nSSR/TSSR 쿠키 포함\n동행쿠키 고르기") == PartTimeBotEngine.Screen.POSTER)
    t("classify: 동행 쿠키 화면 (자격 요건 + 아르바이트 시작) → SELECT",
        E.classifyScreen("동행 쿠키\n수퍼 클리어 확률 x10 10.00%\n자격 요건 0/2\n어둠속성 쿠키 2명 포함\n골라보기\n아르바이트 시작") == PartTimeBotEngine.Screen.SELECT)
    t("classify: 동행 쿠키 제목 + 자격요건만 있어도 SELECT",
        E.classifyScreen("동행쿠키 자격요건 2/2") == PartTimeBotEngine.Screen.SELECT)
    t("classify: 골라보기 필터 팝업 (모두 선택) → FILTER",
        E.classifyScreen("보고 싶은 항목만 골라 볼 수 있어요\n희귀도 속성 역할 시너지\n모두 선택\n정렬 방식") == PartTimeBotEngine.Screen.FILTER)
    t("classify: 정렬 방식 글자만 있어도 FILTER",
        E.classifyScreen("정렬 방식\n희귀도 순") == PartTimeBotEngine.Screen.FILTER)
    t("classify: 의뢰중... → PLAYING", E.classifyScreen("의뢰중...") == PartTimeBotEngine.Screen.PLAYING)
    t("classify: CLEAR 결과 → RESULT",
        E.classifyScreen("CLEAR\n실험 참여 완료! 일단 돔은 말짱... 한 것 같다!\n보상\n화면을 탭하세요") == PartTimeBotEngine.Screen.RESULT)
    t("classify: SUPER CLEAR → RESULT",
        E.classifyScreen("SUPER CLEAR\n보상\n화면을 탭하세요") == PartTimeBotEngine.Screen.RESULT)
    t("classify: LUCKY DAY BONUS → RESULT", E.classifyScreen("LUCKY DAY BONUS!") == PartTimeBotEngine.Screen.RESULT)
    t("classify: 부스러기 쟁탈전 의뢰 지도 → MAP",
        E.classifyScreen("부스러기 쟁탈전\n의뢰 지도\n3급지 여유로운 소도시\n정찰 현황 4/4\nAuto") == PartTimeBotEngine.Screen.MAP)
    t("classify: 상점 화면 → OTHER", E.classifyScreen("상점\n교환소\n미션") == PartTimeBotEngine.Screen.OTHER)
    t("classify: 빈 글자 → OTHER", E.classifyScreen("") == PartTimeBotEngine.Screen.OTHER)
    // ---- 1-b. v7.1 실기기: 알약이 "동행 쿠키" 제목을 가려도 SELECT / MAP 인식 ----
    t("classify v7.1: 제목 가려져도 자격요건+수퍼클리어+골라보기+아르바이트시작 → SELECT",
        E.classifyScreen("수퍼 클리어\n확률\nx0 5.00%\n자격 요건 0/2\n방어형 쿠키 2명 포함\nSSR/TSSR 쿠키 포함\n골라보기\n돌아가기\n아르바이트 시작") == PartTimeBotEngine.Screen.SELECT)
    t("classify v7.1: 자격요건 + 골라보기 만 → SELECT", E.classifyScreen("자격 요건 1/2\n골라보기") == PartTimeBotEngine.Screen.SELECT)
    t("classify v7.1: 수퍼클리어 + 아르바이트시작 → SELECT", E.classifyScreen("수퍼 클리어\n아르바이트 시작") == PartTimeBotEngine.Screen.SELECT)
    t("classify v7.1: 제목 없이 내 점령 포탈 + 정찰 현황 → MAP",
        E.classifyScreen("내 점령 포탈 4/4\n정찰 현황 1/4\nAuto") == PartTimeBotEngine.Screen.MAP)
    t("classify v7.1: 의뢰 지도 + 랜드마크 → MAP", E.classifyScreen("의뢰 지도\n랜드마크") == PartTimeBotEngine.Screen.MAP)
    t("classify v7.1: 랜드마크/사무실만으로는 OTHER", E.classifyScreen("랜드마크\n사무실") == PartTimeBotEngine.Screen.OTHER)

    // ---- 2. 자격 요건 해석 ----
    val dark2 = E.parseRequirement("어둠속성 쿠키 2명 포함")
    t("parseRequirement: 어둠속성 쿠키 2명 포함 → ELEMENT [DARK] 2명",
        dark2 != null && dark2.category == PartTimeBotEngine.Category.ELEMENT && dark2.values == listOf("DARK") && dark2.requiredCount == 2)
    val light1 = E.parseRequirement("빛속성 쿠키 포함")
    t("parseRequirement: 빛속성 쿠키 포함 → ELEMENT [LIGHT] 1명",
        light1 != null && light1.category == PartTimeBotEngine.Category.ELEMENT && light1.values == listOf("LIGHT") && light1.requiredCount == 1)
    val support1 = E.parseRequirement("지원형 쿠키 포함")
    t("parseRequirement: 지원형 쿠키 포함 → ROLE [SUPPORT] 1명",
        support1 != null && support1.category == PartTimeBotEngine.Category.ROLE && support1.values == listOf("SUPPORT") && support1.requiredCount == 1)
    val ssr = E.parseRequirement("SSR/TSSR 쿠키 포함")
    t("parseRequirement: SSR/TSSR 쿠키 포함 → RARITY [SSR, TSSR] 1명",
        ssr != null && ssr.category == PartTimeBotEngine.Category.RARITY && ssr.values == listOf("SSR", "TSSR") && ssr.requiredCount == 1)
    val tssr = E.parseRequirement("TSSR 쿠키 1명 포함")
    t("parseRequirement: TSSR 쿠키 1명 포함 → RARITY [TSSR]",
        tssr != null && tssr.category == PartTimeBotEngine.Category.RARITY && tssr.values == listOf("TSSR"))
    val sr = E.parseRequirement("SR 쿠키 포함")
    t("parseRequirement: SR 쿠키 포함 → [SR] (SSR 안에 끌려가지 않음)",
        sr != null && sr.values == listOf("SR"))
    val sp = E.parseRequirement("SP 쿠키 포함")
    t("parseRequirement: SP 쿠키 포함 → [SP]", sp != null && sp.values == listOf("SP"))
    val rOnly = E.parseRequirement("R 등급 쿠키 포함")
    t("parseRequirement: R 등급 쿠키 포함 → [R]", rOnly != null && rOnly.values == listOf("R"))
    val uOnly = E.parseRequirement("U 쿠키 포함")
    t("parseRequirement: U 쿠키 포함 → [U]", uOnly != null && uOnly.values == listOf("U"))
    val cOnly = E.parseRequirement("C 쿠키 포함")
    t("parseRequirement: C 쿠키 포함 → [C]", cOnly != null && cOnly.values == listOf("C"))
    val def = E.parseRequirement("방어형 쿠키 2명 포함")
    t("parseRequirement: 방어형 2명 → ROLE [DEFENSE] 2",
        def != null && def.category == PartTimeBotEngine.Category.ROLE && def.values == listOf("DEFENSE") && def.requiredCount == 2)
    val melee = E.parseRequirement("근거리형 쿠키 포함")
    t("parseRequirement: 근거리형 → ROLE [MELEE]", melee != null && melee.values == listOf("MELEE"))
    val charge = E.parseRequirement("돌격형 쿠키 포함")
    t("parseRequirement: 돌격형 → ROLE [MELEE]", charge != null && charge.values == listOf("MELEE"))
    val ranged = E.parseRequirement("원거리형 쿠키 포함")
    t("parseRequirement: 원거리형 → ROLE [RANGED]", ranged != null && ranged.values == listOf("RANGED"))
    val shooter = E.parseRequirement("사수형 쿠키 포함")
    t("parseRequirement: 사수형 → ROLE [RANGED]", shooter != null && shooter.values == listOf("RANGED"))
    val fire = E.parseRequirement("불속성 쿠키 포함")
    val water = E.parseRequirement("물속성 쿠키 포함")
    val grass = E.parseRequirement("풀속성 쿠키 포함")
    t("parseRequirement: 불/물/풀 속성 → FIRE / WATER / GRASS",
        fire?.values == listOf("FIRE") && water?.values == listOf("WATER") && grass?.values == listOf("GRASS"))
    val three = E.parseRequirement("어둠속성 쿠키 9명 포함")
    t("parseRequirement: 9명 같은 값은 최대 3명으로 제한", three != null && three.requiredCount == 3)
    val unknown = E.parseRequirement("특별한 쿠키 포함")
    t("parseRequirement: 해석 불가 → UNKNOWN",
        unknown != null && unknown.category == PartTimeBotEngine.Category.UNKNOWN && unknown.values.isEmpty())
    t("parseRequirement: 빈 글자 → null", E.parseRequirement("   ") == null)
    t("parseRequirement: describe() → '어둠 2명'", dark2 != null && dark2.describe() == "어둠 2명")
    t("parseRequirement: describe() → 'SSR/TSSR 1명'", ssr != null && ssr.describe() == "SSR/TSSR 1명")
    t("parseRequirement: describe() → '지원 1명'", support1 != null && support1.describe() == "지원 1명")

    // ---- 3. 골라보기 필터: 꺼야 할 버튼 ----
    t("filterDeselectIds: 어둠 → 불·물·풀·빛을 끈다",
        dark2 != null && E.filterDeselectIds(dark2) == listOf("FIRE", "WATER", "GRASS", "LIGHT"))
    t("filterDeselectIds: 빛 → 불·물·풀·어둠을 끈다",
        light1 != null && E.filterDeselectIds(light1) == listOf("FIRE", "WATER", "GRASS", "DARK"))
    t("filterDeselectIds: SSR/TSSR → SP·SR·R·U·C 를 끈다",
        ssr != null && E.filterDeselectIds(ssr) == listOf("SP", "SR", "R", "U", "C"))
    t("filterDeselectIds: TSSR → TSSR 빼고 6개를 끈다",
        tssr != null && E.filterDeselectIds(tssr) == listOf("SP", "SSR", "SR", "R", "U", "C"))
    t("filterDeselectIds: 지원 → 방어·근거리·원거리를 끈다",
        support1 != null && E.filterDeselectIds(support1) == listOf("DEFENSE", "MELEE", "RANGED"))
    t("filterDeselectIds: 해석 불가 → 빈 목록",
        unknown != null && E.filterDeselectIds(unknown).isEmpty())
    t("filter id 목록: 희귀도 7개 / 속성 5개 / 역할 4개",
        E.RARITY_IDS.size == 7 && E.ELEMENT_IDS.size == 5 && E.ROLE_IDS.size == 4)

    // ---- 4. 머리글 · 카운터 · 줄 위치 ----
    t("parseHeader: '자격 요건 0/2' → 0/2", E.parseHeader("자격 요건 0/2") == PartTimeBotEngine.Header(0, 2))
    t("parseHeader: '자격요건 1/2' → 1/2", E.parseHeader("자격요건 1/2") == PartTimeBotEngine.Header(1, 2))
    t("parseHeader: '자격 요건 2/2' → 2/2", E.parseHeader("자격 요건 2/2") == PartTimeBotEngine.Header(2, 2))
    t("parseHeader: 머리글 + 요건 줄 카운터가 같이 와도 머리글 우선",
        E.parseHeader("자격 요건 0/3\n0/1") == PartTimeBotEngine.Header(0, 3))
    t("parseHeader: '자격요건' 없이 숫자 짝이 둘이면 → null (안전)",
        E.parseHeader("0/3\n0/1") == null)
    t("parseHeader: '자격요건' 없이 숫자 짝이 하나 → 그 값",
        E.parseHeader("0/3") == PartTimeBotEngine.Header(0, 3))
    t("parseHeader: 빈 글자 → null", E.parseHeader("") == null)
    t("parseHeader: 0/0 → null", E.parseHeader("자격 요건 0/0") == null)
    t("parseCounter: '1/2' → have 1 need 2", E.parseCounter("1/2") == PartTimeBotEngine.ReqCounter(1, 2))
    t("parseCounter: '0/1' → have 0 need 1", E.parseCounter("0/1") == PartTimeBotEngine.ReqCounter(0, 1))
    t("parseCounter: '2/2' → have 2 need 2", E.parseCounter("2/2") == PartTimeBotEngine.ReqCounter(2, 2))
    t("parseCounter: 'SSR/TSSR' → null (숫자 아님)", E.parseCounter("SSR/TSSR") == null)
    t("parseCounter: 빈 글자 → null", E.parseCounter("") == null)
    t("rowCenterW: n=3 → 0.645 / 0.730 / 0.815",
        near(E.rowCenterW(3, 0), 0.645) && near(E.rowCenterW(3, 1), 0.730) && near(E.rowCenterW(3, 2), 0.815))
    t("rowCenterW: n=2 → 0.6875 / 0.7725",
        near(E.rowCenterW(2, 0), 0.6875) && near(E.rowCenterW(2, 1), 0.7725))
    t("rowCenterW: n=1 → 0.730", near(E.rowCenterW(1, 0), 0.730))

    // ---- 5. 요건 줄 만족 판정 (실측 픽셀 비율) ----
    t("isRowSatisfied: ✓ 밝음 0.052 · 흰 글자 0.0 → 만족 (f_17 1행)",
        E.isRowSatisfied(0.052, 0.0) == true)
    t("isRowSatisfied: ✓ 밝음 0.102 · 흰 글자 0.0 → 만족 (955 2행)",
        E.isRowSatisfied(0.102, 0.0) == true)
    t("isRowSatisfied: ✓ 0.0 · 흰 글자 0.186 → 미만족 (f_12 1행)",
        E.isRowSatisfied(0.0, 0.186) == false)
    t("isRowSatisfied: ✓ 0.0 · 흰 글자 0.131 → 미만족 (f_26 1행)",
        E.isRowSatisfied(0.0, 0.131) == false)
    t("isRowSatisfied: ✓ 0.0 · 흰 글자 0.0 → 알 수 없음(null)",
        E.isRowSatisfied(0.0, 0.0) == null)
    t("isRowSatisfied: ✓ 0.012 경계 → 만족", E.isRowSatisfied(0.012, 0.0) == true)
    t("isRowSatisfied: 흰 글자 0.06 경계 → 미만족", E.isRowSatisfied(0.0, 0.06) == false)

    // ---- 6. 수퍼 클리어 확률 · 타일 · 시작 버튼 ----
    t("parseSuperClear: 'x0 5.00%' → 0명 5%", E.parseSuperClear("x0 5.00%") == PartTimeBotEngine.SuperClear(0, 5.0))
    t("parseSuperClear: 'x10 10.00%' → 1명 10%", E.parseSuperClear("x10 10.00%") == PartTimeBotEngine.SuperClear(1, 10.0))
    t("parseSuperClear: '수퍼 클리어 확률\\nx20 15.00%' → 2명",
        E.parseSuperClear("수퍼 클리어 확률\nx20 15.00%")?.picked == 2)
    t("parseSuperClear: 'x30 20.00%' → 3명", E.parseSuperClear("x30 20.00%")?.picked == 3)
    t("parseSuperClear: 빈 글자 → null", E.parseSuperClear("") == null)
    t("parseSuperClear: 확률 글자만 → null", E.parseSuperClear("수퍼 클리어 확률") == null)
    t("isPickedTileText: '편성중' → true", E.isPickedTileText("편성중"))
    t("isPickedTileText: '편성 중' (띄어쓰기) → true", E.isPickedTileText("편성 중"))
    t("isPickedTileText: 'Lv.140 어둠' → false", !E.isPickedTileText("Lv.140 어둠"))
    t("isPickedTileText: 빈 글자 → false", !E.isPickedTileText(""))
    t("isStartEnabled: 비활성 0.00 → false", !E.isStartEnabled(0.0))
    t("isStartEnabled: 활성 0.294 (f_17) → true", E.isStartEnabled(0.294))
    t("isStartEnabled: 활성 0.51 (f_30) → true", E.isStartEnabled(0.51))
    t("isStartEnabled: 0.19 → false (경계 아래)", !E.isStartEnabled(0.19))

    // ---- 7. 다음 행동 계획 ----
    val reqs2 = listOf<PartTimeBotEngine.Requirement?>(dark2, ssr)
    val allOk = E.planSelect(reqs2, listOf(true, true), listOf(null, null), 2)
    t("planSelect: 두 요건 모두 만족 → ALL_SATISFIED", allOk.kind == PartTimeBotEngine.PlanKind.ALL_SATISFIED)
    val first = E.planSelect(reqs2, listOf(false, true), listOf(PartTimeBotEngine.ReqCounter(0, 2), null), 0)
    t("planSelect: 1행 어둠 0/2 → row 0 need 2",
        first.kind == PartTimeBotEngine.PlanKind.PICK_FOR_ROW && first.rowIndex == 0 && first.need == 2)
    val afterOne = E.planSelect(reqs2, listOf(false, false), listOf(PartTimeBotEngine.ReqCounter(1, 2), null), 1)
    t("planSelect: 1행 어둠 1/2 · 2행 미만족 → row 0 need 1",
        afterOne.kind == PartTimeBotEngine.PlanKind.PICK_FOR_ROW && afterOne.rowIndex == 0 && afterOne.need == 1)
    val second = E.planSelect(reqs2, listOf(true, false), listOf(null, PartTimeBotEngine.ReqCounter(0, 1)), 1)
    t("planSelect: 1행 만족 · 2행 미만족 → row 1 need 1",
        second.kind == PartTimeBotEngine.PlanKind.PICK_FOR_ROW && second.rowIndex == 1 && second.need == 1)
    val noCounter = E.planSelect(reqs2, listOf(false, true), listOf(null, null), 0)
    t("planSelect: 카운터를 못 읽으면 요건 인원수(2) 사용",
        noCounter.kind == PartTimeBotEngine.PlanKind.PICK_FOR_ROW && noCounter.need == 2)
    val limited = E.planSelect(reqs2, listOf(false, true), listOf(PartTimeBotEngine.ReqCounter(0, 2), null), 2)
    t("planSelect: 남은 자리 1개 → need 1 로 제한",
        limited.kind == PartTimeBotEngine.PlanKind.PICK_FOR_ROW && limited.need == 1)
    val full = E.planSelect(reqs2, listOf(false, true), listOf(PartTimeBotEngine.ReqCounter(0, 2), null), 3)
    t("planSelect: 3명 다 골랐는데 미만족 → need 0 (중지)",
        full.kind == PartTimeBotEngine.PlanKind.PICK_FOR_ROW && full.need == 0)
    val bad = E.planSelect(listOf<PartTimeBotEngine.Requirement?>(unknown, ssr), listOf(false, true), listOf(null, null), 0)
    t("planSelect: 해석 불가 요건 → UNREADABLE", bad.kind == PartTimeBotEngine.PlanKind.UNREADABLE)
    val nullStatus = E.planSelect(reqs2, listOf(null, true), listOf(PartTimeBotEngine.ReqCounter(0, 2), null), 0)
    t("planSelect: 만족 여부를 모르는 줄(null)은 미만족으로 보고 시도",
        nullStatus.kind == PartTimeBotEngine.PlanKind.PICK_FOR_ROW && nullStatus.rowIndex == 0)
    val emptyPlan = E.planSelect(emptyList(), emptyList(), emptyList(), 0)
    t("planSelect: 요건이 없으면 UNREADABLE", emptyPlan.kind == PartTimeBotEngine.PlanKind.UNREADABLE)
    t("fillCount: picked 2 → 1, 3 → 0, 0 → 3",
        E.fillCount(2) == 1 && E.fillCount(3) == 0 && E.fillCount(0) == 3)


    // ---- 8. v7.2 필터 팝업 인식 · 동행 쿠키 화면 폴백 ----
    val filterText = "보고 싶은 항목만 골라 볼 수 있어요.\n희귀도\nTSSR SP SSR SR\nR U C\n속성\n역할\n시너지\n모두 선택\n정렬 방식\n희귀도 순\n전투력 순\n레벨 순"
    t("classify v7.2: 골라보기 필터 팝업 (모두 선택·정렬 방식) → FILTER", E.classifyScreen(filterText) == PartTimeBotEngine.Screen.FILTER)
    t("classify v7.2: 제목 글자 없이 희귀도+시너지 만으로 → FILTER", E.classifyScreen("희귀도\n속성\n역할\n시너지\nTSSR\nSSR") == PartTimeBotEngine.Screen.FILTER)
    t("classify v7.2: 희귀도 단독은 FILTER 아님", E.classifyScreen("희귀도\nSSR 쿠키") != PartTimeBotEngine.Screen.FILTER)
    t("classify v7.2: '자격 요건' 없이 골라보기+아르바이트시작 → SELECT",
        E.classifyScreen("동행 쿠키\n수퍼 클리어 확률 x0 5.00%\n방어형 쿠키 2명 포함\nSSR/TSSR 쿠키 포함\n골라보기\n돌아가기\n아르바이트 시작") == PartTimeBotEngine.Screen.SELECT)
    t("isFilterPopup: 1000325768 실기기 필터 글자 → true", E.isFilterPopup(filterText))
    // 1000325867 실기기 요건 글자
    val r1 = E.parseRequirement("방어형 쿠키 2명 포함")
    val r2 = E.parseRequirement("SSR/TSSR 쿠키 포함")
    t("parse v7.2: '방어형 쿠키 2명 포함' → ROLE DEFENSE 2명",
        r1 != null && r1.category == PartTimeBotEngine.Category.ROLE && r1.values == listOf("DEFENSE") && r1.requiredCount == 2)
    t("parse v7.2: 'SSR/TSSR 쿠키 포함' → RARITY SSR·TSSR 1명",
        r2 != null && r2.category == PartTimeBotEngine.Category.RARITY && r2.values.containsAll(listOf("SSR", "TSSR")) && r2.requiredCount == 1)
    t("filterDeselectIds v7.2: 방어(ROLE) → MELEE·RANGED·SUPPORT",
        E.filterDeselectIds(r1!!) == listOf("MELEE", "RANGED", "SUPPORT"))
    t("filterDeselectIds v7.2: SSR/TSSR → SP·SR·R·U·C",
        E.filterDeselectIds(r2!!) == listOf("SP", "SR", "R", "U", "C"))
    val p72 = E.planSelect(listOf(r1, r2), listOf(false, false), listOf(PartTimeBotEngine.ReqCounter(0, 2), PartTimeBotEngine.ReqCounter(0, 1)), 0)
    t("planSelect v7.2: 1000325867 두 요건 → row 0 방어 2명",
        p72.kind == PartTimeBotEngine.PlanKind.PICK_FOR_ROW && p72.rowIndex == 0 && p72.need == 2 && p72.requirement?.category == PartTimeBotEngine.Category.ROLE)

    // ---- 9. v7.5 아르바이트 모집 포스터 OCR 변형 · 지도 지역 이름 ----
    t("classify v7.5: 실기기 로그 '1 의로 L용 아르바이트 모집 한정판 굿즈' → POSTER",
        E.classifyScreen("1 의로 L용 아르바이트 모집 한정판 굿즈 …") == PartTimeBotEngine.Screen.POSTER)
    t("classify v7.5: '한정판 굿즈' + 모집 → POSTER · '의로 L용' 만 있어도 POSTER",
        E.classifyScreen("한정판 굿즈\n모집") == PartTimeBotEngine.Screen.POSTER &&
            E.classifyScreen("의로 L용") == PartTimeBotEngine.Screen.POSTER)
    t("classify v7.5: '3급지 여유…' + Auto → MAP",
        E.classifyScreen("3급지 여유로운 소도시\nAuto\n가방") == PartTimeBotEngine.Screen.MAP)
    t("classify v7.5: 포스터가 먼저 — 지도 글자가 섞여도 POSTER",
        E.classifyScreen("3급지 여유로운 소도시\n아르바이트 모집 한정판 굿즈") == PartTimeBotEngine.Screen.POSTER)


    // ---- 10. v7.6 자격 요건 머리글 빈 글자 폴백 · '방어형 쿠키 포함' 완전 파싱 ----
    val defExact = E.parseRequirement("방어형 쿠키 포함")
    t("parseRequirement v7.6: '방어형 쿠키 포함' → ROLE [DEFENSE] 1명",
        defExact != null && defExact.category == PartTimeBotEngine.Category.ROLE && defExact.values == listOf("DEFENSE") && defExact.requiredCount == 1)
    t("parseRequirement v7.6: '방어형 쿠키 1명 이상' → ROLE [DEFENSE] 1명",
        E.parseRequirement("방어형 쿠키 1명 이상")?.let { it.category == PartTimeBotEngine.Category.ROLE && it.values == listOf("DEFENSE") && it.requiredCount == 1 } == true)
    t("parseRequirement v7.6: 속성 5종 + '포함' 변형",
        listOf("불속성 쿠키 포함" to "FIRE", "물속성 쿠키 포함" to "WATER", "풀속성 쿠키 포함" to "GRASS",
            "빛속성 쿠키 포함" to "LIGHT", "어둠속성 쿠키 포함" to "DARK").all { (tx, id) ->
            val r = E.parseRequirement(tx); r != null && r.category == PartTimeBotEngine.Category.ELEMENT && r.values == listOf(id)
        })
    t("parseRequirement v7.6: 역할 4종 ('방어형/근거리형/원거리형/지원형 쿠키') + '쿠키' 만 있는 변형",
        listOf("방어형 쿠키" to "DEFENSE", "근거리형 쿠키" to "MELEE", "원거리형 쿠키" to "RANGED", "지원형 쿠키" to "SUPPORT").all { (tx, id) ->
            val r = E.parseRequirement(tx); r != null && r.category == PartTimeBotEngine.Category.ROLE && r.values == listOf(id)
        })
    t("parseRequirement v7.6: 희귀도 TSSR/SP/SSR/SR/R/U/C + '이상' 변형",
        listOf("TSSR" to "TSSR", "SP" to "SP", "SSR" to "SSR", "SR" to "SR", "R" to "R", "U" to "U", "C" to "C").all { (tok, id) ->
            val r = E.parseRequirement(tok + " 쿠키 이상"); r != null && r.category == PartTimeBotEngine.Category.RARITY && r.values == listOf(id)
        })
    t("parseRequirement v7.6: 'SSR/TSSR 쿠키 1명 이상' → SSR·TSSR 1명",
        E.parseRequirement("SSR/TSSR 쿠키 1명 이상")?.values == listOf("SSR", "TSSR"))
    val selLog = "동행 쿠키\n방어형 쿠키 포함\nLv.140\nLv.140\n골라보기\n아르바이트 시작\n수퍼 클리어 확률 x0 5.00%"
    val lines1 = E.parseRequirementLines(selLog)
    t("parseRequirementLines v7.6: 실기기 로그 전체 OCR → 방어형 1건만",
        lines1.size == 1 && lines1[0].category == PartTimeBotEngine.Category.ROLE && lines1[0].values == listOf("DEFENSE"))
    val merged1 = E.parseRequirementLines("동행 쿠키 방어형 쿠키 포함 Lv.140 LV140")
    t("parseRequirementLines v7.6: 한 줄로 붙어 읽힌 '동행 쿠키 방어형 쿠키 포함 Lv.140' → 방어형 1건",
        merged1.size == 1 && merged1[0].values == listOf("DEFENSE"))
    val lines3 = E.parseRequirementLines("자격 요건 0/3\n빛속성 쿠키 포함\n지원형 쿠키 포함\nSSR/TSSR 쿠키 포함\nLv.120")
    t("parseRequirementLines v7.6: 요건 3줄 → 빛·지원·SSR/TSSR 순서",
        lines3.size == 3 && lines3[0].values == listOf("LIGHT") && lines3[1].values == listOf("SUPPORT") &&
            lines3[2].values == listOf("SSR", "TSSR"))
    t("parseRequirementLines v7.6: 어둠 2명 포함 → DARK 2명",
        E.parseRequirementLines("어둠속성 쿠키 2명 포함")?.let { it.size == 1 && it[0].category == PartTimeBotEngine.Category.ELEMENT && it[0].requiredCount == 2 } == true)
    t("parseRequirementLines v7.6: 제목·버튼·타일(Lv.140)·수퍼클리어만 있으면 빈 목록",
        E.parseRequirementLines("동행 쿠키\n수퍼 클리어 확률 x0 5.00%\nLv.140 LV140\n골라보기\n돌아가기\n아르바이트 시작").isEmpty())
    t("parseRequirementLines v7.6: 빈 글자 → 빈 목록", E.parseRequirementLines("").isEmpty())
    t("parseHeader v7.6: 전체 OCR 에 '자격 요건 0/1' + '방어형 쿠키 포함' → 머리글 0/1",
        E.parseHeader("동행 쿠키\n자격 요건 0/1\n방어형 쿠키 포함") == PartTimeBotEngine.Header(0, 1))

    // ---- v7.8 의뢰 지도 다음 행동 (아르바이트 배지 우선 · 정찰 진행 중 구분) ----
    t("planMapAction v7.8: 완료된 아르바이트 배지 1개 이상 → 정찰 0/4 이어도 OPEN_PARTTIME 먼저",
        E.planMapAction(0, 1, false) == PartTimeBotEngine.MapAction.OPEN_PARTTIME &&
            E.planMapAction(2, 3, true) == PartTimeBotEngine.MapAction.OPEN_PARTTIME &&
            E.planMapAction(null, 1, false) == PartTimeBotEngine.MapAction.OPEN_PARTTIME)
    t("planMapAction v7.8: 배지 없음 · 정찰 0~3/4 → SEND_SCOUTS",
        listOf(0, 1, 2, 3).all { E.planMapAction(it, 0, false) == PartTimeBotEngine.MapAction.SEND_SCOUTS })
    t("planMapAction v7.8: 배지 없음 · 정찰 4/4 → WAIT_SCOUTING ('정찰 진행 중' · 슬롯 없음 아님)",
        E.planMapAction(4, 0, false) == PartTimeBotEngine.MapAction.WAIT_SCOUTING &&
            E.planMapAction(4, 0, true) == PartTimeBotEngine.MapAction.WAIT_SCOUTING)
    t("planMapAction v7.8: 정찰 현황 판독 불가라도 사용중·타이머 힌트 있으면 WAIT_SCOUTING",
        E.planMapAction(null, 0, true) == PartTimeBotEngine.MapAction.WAIT_SCOUTING)
    t("planMapAction v7.8: 판독 불가 · 힌트 없음 → CHECK_AGAIN (잠시 뒤 재확인)",
        E.planMapAction(null, 0, false) == PartTimeBotEngine.MapAction.CHECK_AGAIN)
    t("planMapAction v7.8: SCOUT_SLOTS = 4", E.SCOUT_SLOTS == 4)

    println()
    println("PartTimeBotEngine tests: passed=$passed failed=$failed")
    if (failed > 0) {
        throw RuntimeException("PartTimeBotEngine tests failed: $failed")
    }
}
