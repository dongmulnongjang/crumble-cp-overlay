package com.chunseongjun.crumbleoverlay

/**
 * CookieRankEngine(순수 Kotlin, Android 의존 없음) 단위 테스트.
 * 실행: scratch/crumble-overlay/run_engine_tests.sh  (kotlinc + JVM)
 * ※ 닉네임·계정값은 전혀 쓰지 않는다 — 공식 쿠키 이름·화면 글자·숫자만 다룬다.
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

private fun expectPlan(
    plan: CookieRankEngine.StepPlan,
    action: CookieRankEngine.StepAction,
    delta: Int = -1,
    target: Int = -1,
    nextStep: Int = -1
): Boolean {
    if (plan.action != action) return false
    if (delta >= 0 && plan.deltaLevels != delta) return false
    if (target >= 0 && plan.targetLevel != target) return false
    if (nextStep >= 0 && plan.nextStep != nextStep) return false
    return true
}

fun main() {
    val E = CookieRankEngine

    // ---- 1. 공식 40쿠키 목록 ----
    t("COOKIES: 40마리", E.COOKIES.size == 40)
    t("COOKIES: 순위 1..40 빠짐없이", E.COOKIES.map { it.rank } == (1..40).toList())
    t("COOKIES: 공식 이름 중복 없음", E.COOKIES.map { it.name }.toSet().size == 40)
    t("1위 = 바삭튼튼 소아과 의사 우유맛 쿠키", E.nameByRank(1) == "바삭튼튼 소아과 의사 우유맛 쿠키")
    t("2위 = 브라이트시커 쿠키", E.nameByRank(2) == "브라이트시커 쿠키")
    t("3위 = 피겨여왕맛 쿠키", E.nameByRank(3) == "피겨여왕맛 쿠키")
    t("4위 = 케인 / 5위 = 전갈맛 쿠키", E.nameByRank(4) == "케인" && E.nameByRank(5) == "전갈맛 쿠키")
    t("13위 = 딸기크레페맛 쿠키 / 31위 = 설탕노움",
        E.nameByRank(13) == "딸기크레페맛 쿠키" && E.nameByRank(31) == "설탕노움")
    t("32위 = 치어리더맛 쿠키 / 35위 = 닥터뼈다귀쿠키 / 39위 = 달빛술사 쿠키",
        E.nameByRank(32) == "치어리더맛 쿠키" && E.nameByRank(35) == "닥터뼈다귀쿠키" && E.nameByRank(39) == "달빛술사 쿠키")
    t("40위 = 석류맛 쿠키 (꼴지)", E.nameByRank(40) == "석류맛 쿠키")

    // ---- 2. 이름 매칭 ----
    t("normalizeName: '딸기크레페맛 쿠키' → '딸기크레페'", E.normalizeName("딸기크레페맛 쿠키") == "딸기크레페")
    t("normalizeName: '바삭튼튼 소아과 의사 우유맛 쿠키' → '바삭튼튼소아과의사우유'",
        E.normalizeName("바삭튼튼 소아과 의사 우유맛 쿠키") == "바삭튼튼소아과의사우유")
    t("normalizeName: '케인' → '케인'", E.normalizeName("케인") == "케인")
    var allMatched = true
    for (e in E.COOKIES) {
        if (E.matchCookie(e.name)?.rank != e.rank) allMatched = false
    }
    t("matchCookie: 공식 이름 40개 모두 정확히 자기 순위로 매칭", allMatched)
    var allNoSpace = true
    for (e in E.COOKIES) {
        val noSpace = e.name.replace(" ", "")
        if (E.matchCookie(noSpace)?.rank != e.rank) allNoSpace = false
    }
    t("matchCookie: 공백 없는 이름도 모두 매칭", allNoSpace)
    t("matchCookie: '우유맛 쿠키' → 1위 (별칭 우유)", E.rankOf("우유맛 쿠키") == 1)
    t("matchCookie: '시커' → 2위", E.rankOf("시커") == 2)
    t("matchCookie: '바삭튼튼 소아과 의사 우유맛 쿠키 / 빛속성 지원' → 1위 (역할 줄이 함께 읽혀도)",
        E.rankOf("빛속성 지원\n바삭튼튼 소아과 의사 우유맛 쿠키") == 1)
    t("matchCookie: OCR 오차 '딸기크레페맛쿠기' → 13위", E.rankOf("딸기크레페맛쿠기") == 13)
    t("matchCookie: OCR 오차 '브라이트시커쿠키' → 2위", E.rankOf("브라이트시커쿠키") == 2)
    t("matchCookie: '딸기쇼트케이크맛 쿠키' → null (딸기크레페로 오인하지 않음)",
        E.rankOf("딸기쇼트케이크맛 쿠키") == null)
    t("matchCookie: '딸기 쇼트케이크 쿠키' → null", E.rankOf("딸기 쇼트케이크 쿠키") == null)
    t("matchCookie: '치즈 타르트 쿠키' → null (치즈케이크로 오인하지 않음)", E.rankOf("치즈 타르트 쿠키") == null)
    t("matchCookie: '메론빵 쿠키' → null (메론소다로 오인하지 않음)", E.rankOf("메론빵 쿠키") == null)
    t("matchCookie: 관계없는 글자 → null", E.rankOf("의뢰 지도") == null && E.rankOf("") == null)
    t("matchCookie: '이름모를 케이크 들개' → 18위", E.rankOf("이름모를 케이크 들개") == 18)
    t("matchCookie: '베이글 샌드위치 에일리언 도넛' → 21위", E.rankOf("베이글 샌드위치 에일리언 도넛") == 21)
    t("matchCookie: '설탕노움' → 31위", E.rankOf("설탕노움") == 31)
    t("matchCookie: '달빛술사' → 39위", E.rankOf("달빛술사 쿠키") == 39)
    t("cleanRawName: 줄바꿈 → 공백 한 칸", E.cleanRawName(" 슈크림맛 쿠키 \n Lv ") == "슈크림맛 쿠키 Lv")

    // ---- 3. 레벨·공격력·스테퍼 숫자 읽기 ----
    t("parseLevel: 'Level 140/140' → 140", E.parseLevel("Level 140/140") == 140)
    t("parseLevel: 'Level 1/140' → 1", E.parseLevel("Level 1/140") == 1)
    t("parseLevel: 'Level 1 /140' → 1", E.parseLevel("Level 1 /140") == 1)
    t("parseLevel: 'Level 120/140' → 120", E.parseLevel("Level 120/140") == 120)
    t("parseLevel: '1/140' → 1 (Level 글자 놓침)", E.parseLevel("1/140") == 1)
    t("parseLevel: '레벨 22' → 22", E.parseLevel("레벨 22") == 22)
    // v7.1: 추가 표기 — Lv. / Lv / Level / 레벨
    t("parseLevel v7.1: 'Lv.140' → 140", E.parseLevel("Lv.140") == 140)
    t("parseLevel v7.1: 'Lv 140/140' → 140", E.parseLevel("Lv 140/140") == 140)
    t("parseLevel v7.1: 'Lv. 1 /140' → 1", E.parseLevel("Lv. 1 /140") == 1)
    t("parseLevel v7.1: 'Level 140/140' → 140", E.parseLevel("Level 140/140") == 140)
    t("parseLevel v7.1: '레벨 140' → 140", E.parseLevel("레벨 140") == 140)
    t("parseLevel v7.1: 'Lv.140/140 (Lv 아이콘 글자)' → 140", E.parseLevel("Lv.140/140\nLv") == 140)
    t("parseLevel v7.1: 관계없는 글자 → null", E.parseLevel("MAX") == null && E.parseLevel("") == null)
    // v7.1: 상세 패널 전체 OCR 폴백에서 이름 고르기
    t("pickCookieName v7.1: 배너 글자에서 공식 이름 찾기",
        E.pickCookieName("SSR 빛속성 지원\n바삭튼튼 소아과 의사 우유맛 쿠키\nLevel 140/140") == "바삭튼튼 소아과 의사 우유맛 쿠키")
    t("pickCookieName v7.1: OCR 이 한 글자 틀려도 공식 이름으로 맞춤",
        E.matchCookie(E.pickCookieName("SSR 빛속성 지원\n바삭튼튼 소아과 외사 우유맛 쿠키\nLevel 140/140"))?.rank == 1)
    t("pickCookieName v7.1: 모르는 이름도 '쿠키' 줄을 골라 돌려줌",
        E.pickCookieName("Level 140/140\n아주 새로운 쿠키\n공격력") == "아주 새로운 쿠키")
    t("pickCookieName v7.1: 이름 줄이 없으면 빈 글자", E.pickCookieName("Level 140/140\n87.82G") == "")
    t("parseAttack: '30.27M' → 30,270,000", near(E.parseAttack("30.27M"), 30_270_000.0))
    t("parseAttack: '15.33M' → 15,330,000", near(E.parseAttack("15.33M"), 15_330_000.0))
    t("parseAttack: '87.82G' → 87,820,000,000 (G=10^9)", near(E.parseAttack("87.82G"), 87_820_000_000.0))
    t("parseAttack: '1.2B' → 1,200,000,000 (B=10^9)", near(E.parseAttack("1.2B"), 1_200_000_000.0))
    t("parseAttack: '350K' → 350,000", near(E.parseAttack("350K"), 350_000.0))
    t("parseAttack: 빈 글자 → null", E.parseAttack("") == null)
    t("parseStepperNumber: '20' → 20", E.parseStepperNumber("20") == 20)
    t("parseStepperNumber: '8.3M\\n20' → 20 (뒤로 비치는 방어력 무시)", E.parseStepperNumber("8.3M\n20") == 20)
    t("parseStepperNumber: '120' → 120", E.parseStepperNumber("120") == 120)
    t("parseStepperNumber: '− 5 +' → 5", E.parseStepperNumber("− 5 +") == 5)
    t("parseStepperNumber: 숫자 없음 → null", E.parseStepperNumber("최대") == null)
    t("formatPower: 30270000 → '30.27M' / 87.82G → '87.82G' / null → '?'",
        E.formatPower(30_270_000.0) == "30.27M" && E.formatPower(87_820_000_000.0) == "87.82G" && E.formatPower(null) == "?")

    // ---- 4. planStep: 5레벨 단위 → 1레벨 미세조정 ----
    t("planStep: 1위(상한 없음) Lv.1 → RAISE 139 → 140",
        expectPlan(E.planStep(1, 1_000_000.0, null), CookieRankEngine.StepAction.RAISE, 139, 140, 5))
    t("planStep: 1위 Lv.140 → DONE", E.planStep(140, 30_000_000.0, null).action == CookieRankEngine.StepAction.DONE)
    t("planStep: 5레벨 단위 아래 → RAISE 5 (1→6)",
        expectPlan(E.planStep(1, 1.0e6, 10.0e6), CookieRankEngine.StepAction.RAISE, 5, 6, 5))
    t("planStep: 140 가까우면 140에서 멈춤 → RAISE 2 (138→140)",
        expectPlan(E.planStep(138, 1.0e6, 10.0e6), CookieRankEngine.StepAction.RAISE, 2, 140, 5))
    t("planStep: 최대 레벨에서도 이전 순위 미만 → DONE",
        E.planStep(140, 1.0e6, 10.0e6).action == CookieRankEngine.StepAction.DONE)
    t("planStep: 5레벨 오버슈트 + lastGood 41 → RESET_TO_FINE 41 (nextStep 1)",
        expectPlan(E.planStep(46, 12.0e6, 10.0e6, 41, 5), CookieRankEngine.StepAction.RESET_TO_FINE, 0, 41, 1))
    t("planStep: 5레벨 오버슈트 + lastGood 없음 → RESET_TO_FINE 1 (Lv.1부터)",
        expectPlan(E.planStep(6, 12.0e6, 10.0e6, 0, 5), CookieRankEngine.StepAction.RESET_TO_FINE, 0, 1, 1))
    t("planStep: 1레벨 미세조정 아래 → RAISE 1 (41→42, nextStep 1)",
        expectPlan(E.planStep(41, 9.9e6, 10.0e6, 41, 1), CookieRankEngine.StepAction.RAISE, 1, 42, 1))
    t("planStep: 1레벨 미세조정 오버슈트 → RESET_FINAL 41 (finalLevel 41)",
        expectPlan(E.planStep(42, 10.1e6, 10.0e6, 41, 1), CookieRankEngine.StepAction.RESET_FINAL, 0, 41, 0))
    t("planStep: RESET_FINAL 의 finalLevel = 41",
        E.planStep(42, 10.1e6, 10.0e6, 41, 1).finalLevel == 41)
    t("planStep: Lv.1에서도 이전 순위 이상 → DONE 1",
        expectPlan(E.planStep(1, 10.1e6, 10.0e6, 0, 5), CookieRankEngine.StepAction.DONE, 0, 1, 0))
    t("planStep: 1레벨 미세조정 중 Lv.1 오버슈트 → DONE 1",
        E.planStep(1, 10.1e6, 10.0e6, 0, 1).action == CookieRankEngine.StepAction.DONE)
    t("planStep: 공격력 못 읽음 → UNREADABLE", E.planStep(10, null, 10.0e6).action == CookieRankEngine.StepAction.UNREADABLE)
    t("planStep: 1위는 공격력 못 읽어도 최대 레벨로 → RAISE",
        E.planStep(1, null, null).action == CookieRankEngine.StepAction.RAISE)
    t("planStep: maxLevel 인자 적용 (cap 100)", E.planStep(95, 1.0e6, 10.0e6, 0, 5, 100).targetLevel == 100)
    t("planStep: 미세조정 최대 레벨에서도 미만 → DONE",
        E.planStep(140, 1.0e6, 10.0e6, 140, 1).action == CookieRankEngine.StepAction.DONE)

    // ---- 4-b. 실제 수치: 이전 순위 30.27M, 공격력 = 레벨 × 0.5M 가정 시뮬레이션 ----
    run {
        val prev = 30_270_000.0
        fun atk(lv: Int) = lv * 500_000.0
        var level = 1
        var lastGood = 0
        var step = 5
        var resets = 0
        var guard = 0
        var finalLevel = -1
        while (guard++ < 200) {
            val plan = E.planStep(level, atk(level), prev, lastGood, step)
            when (plan.action) {
                CookieRankEngine.StepAction.RAISE -> {
                    level += plan.deltaLevels
                    step = plan.nextStep
                    if (atk(level) < prev) lastGood = maxOf(lastGood, level)
                }
                CookieRankEngine.StepAction.RESET_TO_FINE -> {
                    level = plan.targetLevel
                    lastGood = plan.targetLevel
                    step = plan.nextStep
                    resets++
                }
                CookieRankEngine.StepAction.RESET_FINAL -> {
                    level = plan.targetLevel
                    finalLevel = level
                    resets++
                    break
                }
                CookieRankEngine.StepAction.DONE -> {
                    finalLevel = level
                    break
                }
                CookieRankEngine.StepAction.UNREADABLE -> break
            }
        }
        // 60 × 0.5M = 30.0M < 30.27M, 61 × 0.5M = 30.5M ≥ 30.27M → 60레벨이 최대
        t("시뮬레이션: 30.27M 아래 최대 레벨 60에 수렴 (atk 30.0M)",
            finalLevel == 60 && atk(finalLevel) < prev && atk(finalLevel + 1) >= prev)
        t("시뮬레이션: 미세조정 중 되돌리기(reset) 1회 이상 사용", resets >= 1)
    }

    // ---- 5. 백업 JSON ----
    run {
        val backup = linkedMapOf(
            "바삭튼튼 소아과 의사 우유맛 쿠키" to 140,
            "브라이트시커 쿠키" to 124,
            "딸기크레페맛 쿠키" to 1,
            "석류맛 쿠키" to 77
        )
        val json = E.encodeBackup(backup)
        val back = E.decodeBackup(json)
        t("encodeBackup/decodeBackup: 4마리 왕복 동일", back == backup)
        t("encodeBackup: JSON 형식 {\"이름\":레벨,...}", json.startsWith("{\"") && json.endsWith("}") && json.contains("\":140"))
        t("decodeBackup: 빈 문자열 → 빈 Map", E.decodeBackup("").isEmpty())
        t("decodeBackup: 깨진 JSON 건너뜀", E.decodeBackup("{\"쿠키\":\"x\",\"케인\":40,}") == mapOf("케인" to 40))
        t("decodeBackup: 범위 밖 레벨 무시", E.decodeBackup("{\"케인\":999,\"잭스\":5}") == mapOf("잭스" to 5))
        t("isValidBackup: 4마리 → true", E.isValidBackup(back))
        t("isValidBackup: 빈 Map → false", !E.isValidBackup(emptyMap()))
        t("backupLevelFor: 공식 이름으로 찾기", E.backupLevelFor(backup, "브라이트시커 쿠키") == 124)
        t("backupLevelFor: OCR 띄어쓰기 달라도 찾기", E.backupLevelFor(backup, "바삭튼튼소아과의사우유맛쿠키") == 140)
        t("backupLevelFor: 별칭 '석류맛 쿠키' → 77", E.backupLevelFor(backup, "석류맛 쿠키") == 77)
        t("backupLevelFor: 백업에 없는 이름 → null", E.backupLevelFor(backup, "케인") == null)
        t("backupLevelFor: 일반(raw) 이름 키도 찾기", E.backupLevelFor(mapOf("이름모를 케이크 들개" to 55), "이름모를 케이크 들개") == 55)
    }

    // ---- 6. 크럼블 던전 화면 분류 · 열쇠 읽기 ----
    t("classifyDungeon: 메뉴(크럼블 던전 + 일일 던전 + 도전 던전) → MENU",
        E.classifyDungeon("크럼블 던전\n쿠키 모두 모여라!\n5/5\n아레나!\n일일 던전\n도전 던전") == CookieRankEngine.DungeonScreen.MENU)
    t("classifyDungeon: 입장(도전하기 5/5 + 프리셋 설정) → ENTRY",
        E.classifyDungeon("크럼블 던전\n황금자원\n보유 중인 모든 쿠키가 출전합니다!\n도전하기\n5/5\n프리셋 설정\n일일 던전") == CookieRankEngine.DungeonScreen.ENTRY)
    t("classifyDungeon: 입장(도전하기 4/5) → ENTRY",
        E.classifyDungeon("황금자원\n도전하기\n4/5\n프리셋 설정") == CookieRankEngine.DungeonScreen.ENTRY)
    t("classifyDungeon: 결과(BATTLE OVER! + 최종 점수) → RESULT",
        E.classifyDungeon("BATTLE\nOVER!\n최종 점수\n130,357,451,597,557\n현재 순위 3rd\n남은 시간 0.000초\n일일 보상") == CookieRankEngine.DungeonScreen.RESULT)
    t("classifyDungeon: 결과(BATTLEOVER! 붙어도) → RESULT",
        E.classifyDungeon("BATTLEOVER!\n일일 보상") == CookieRankEngine.DungeonScreen.RESULT)
    t("classifyDungeon: 전투 화면(황금자원 + 데미지) → OTHER",
        E.classifyDungeon("황금자원\n677,480,081,948\n남은 쿠키 수 : 94\n몬스터 처치하기") == CookieRankEngine.DungeonScreen.OTHER)
    t("classifyDungeon: 빈 글자 → OTHER", E.classifyDungeon("") == CookieRankEngine.DungeonScreen.OTHER)
    t("parseDungeonKeys: '도전하기\\n5/5' → 5", E.parseDungeonKeys("도전하기\n5/5") == 5)
    t("parseDungeonKeys: '도전하기\\n4/5\\n프리셋 설정' → 4", E.parseDungeonKeys("도전하기\n4/5\n프리셋 설정") == 4)
    t("parseDungeonKeys: '0/5' → 0", E.parseDungeonKeys("도전하기\n0/5") == 0)
    t("parseDungeonKeys: 숫자 없음 → null", E.parseDungeonKeys("도전하기") == null)
    t("parseDungeonKeys: 범위 밖('12/5') → null", E.parseDungeonKeys("12/5") == null)
    t("isDungeonKeysEmpty: 0 → true / 1 → false / null → false",
        E.isDungeonKeysEmpty(0) && !E.isDungeonKeysEmpty(1) && !E.isDungeonKeysEmpty(null))

    // ---- 7. 레벨 초기화 팝업 ----
    t("isResetPopupText: '레벨을 1로 되돌리고 쿠키 경험치를 회수합니다. 쿠키 레벨 초기화' → true",
        E.isResetPopupText("레벨을 1로 되돌리고 쿠키 경험치를 회수합니다.\n반환되는 쿠키 경험치\n280.45M\n쿠키 레벨 초기화"))
    t("isResetPopupText: '쿠키 레벨 초기화' 만 있어도 true", E.isResetPopupText("쿠키 레벨 초기화"))
    t("isResetPopupText: 레벨업 화면 글자 → false", !E.isResetPopupText("레벨업\n12G 520M/500\nMAX"))
    t("isResetPopupText: 빈 글자 → false", !E.isResetPopupText(""))


    // ---- 8. v7.2 백업 이름 중복 판단 ----
    val d0 = E.decideBackupVisit(false, false, 0, 0)
    t("decide v7.2: 새 이름 → NEW", d0.action == CookieRankEngine.BackupDupAction.NEW && d0.dupStreak == 0)
    val d1 = E.decideBackupVisit(true, true, 0, 0)
    t("decide v7.2: 같은 이름 첫 중복 → RETRY_NEXT (streak 1)", d1.action == CookieRankEngine.BackupDupAction.RETRY_NEXT && d1.dupStreak == 1)
    val d2 = E.decideBackupVisit(true, true, 1, 0)
    t("decide v7.2: 같은 이름 2번째 중복 → RETRY_NEXT (streak 2)", d2.action == CookieRankEngine.BackupDupAction.RETRY_NEXT && d2.dupStreak == 2)
    val d3 = E.decideBackupVisit(true, true, 2, 0)
    t("decide v7.2: 같은 이름 연속 3회 → FINISH (마지막 쿠키)", d3.action == CookieRankEngine.BackupDupAction.FINISH && d3.reason.contains("연속 3회"))
    val o1 = E.decideBackupVisit(true, false, 0, 0)
    t("decide v7.2: 다른 이름 첫 중복 → RETRY_NEXT (other 1)", o1.action == CookieRankEngine.BackupDupAction.RETRY_NEXT && o1.dupOther == 1)
    val o2 = E.decideBackupVisit(true, false, 0, 1)
    t("decide v7.2: 다른 이름 2번째 중복 → FINISH (한 바퀴)", o2.action == CookieRankEngine.BackupDupAction.FINISH && o2.reason.contains("한 바퀴"))
    t("decide v7.2: 51마리 이후 52번째 OCR 한 번 흔들림 → 계속 진행",
        E.decideBackupVisit(true, true, 0, 0).action == CookieRankEngine.BackupDupAction.RETRY_NEXT)
    t("isShortNorm: '케인'/'잭스' → true, '바삭튼튼소아과의사우유' → false",
        E.isShortNorm("케인") && E.isShortNorm("잭스") && !E.isShortNorm("바삭튼튼소아과의사우유"))

    // ---- 9. v7.4 백업 이름 정제 · Level I/l 보정 · 이진화 기준 · 백업 연속 실패 중단 ----
    t("cleanRawName v7.4: 실기기 로그 'SP )빛속성 지원 킹어 쿠키' → '킹어 쿠키'",
        E.cleanRawName("SP )빛속성 지원 킹어 쿠키") == "킹어 쿠키")
    t("cleanRawName v7.4: 'SSR 빛속성 지원 바삭튼튼 소아과 의사 우유맛 쿠키' → 이름 그대로",
        E.cleanRawName("SSR 빛속성 지원 바삭튼튼 소아과 의사 우유맛 쿠키") == "바삭튼튼 소아과 의사 우유맛 쿠키")
    t("cleanRawName v7.4: 띄어쓰기 놓친 'SP빛속성지원킹어 쿠키' → '킹어 쿠키'",
        E.cleanRawName("SP빛속성지원킹어 쿠키") == "킹어 쿠키")
    t("cleanRawName v7.4: '어둠속성 근거리 케인' → '케인' · '불속성 방어 폼니' → '폼니'",
        E.cleanRawName("어둠속성 근거리 케인") == "케인" && E.cleanRawName("불속성 방어 폼니") == "폼니")
    t("cleanRawName v7.4: '킹어 쿠키' · '달빛술사 쿠키' 는 그대로",
        E.cleanRawName("킹어 쿠키") == "킹어 쿠키" && E.cleanRawName("달빛술사 쿠키") == "달빛술사 쿠키")
    t("parseLevel v7.4: 'Level I/140' → 1", E.parseLevel("Level I/140") == 1)
    t("parseLevel v7.4: 'Level l/140' → 1", E.parseLevel("Level l/140") == 1)
    t("parseLevel v7.4: 'Lv 1/140' → 1", E.parseLevel("Lv 1/140") == 1)
    t("parseLevel v7.4: 'Leve1 1/140' (Level l→1) → 1", E.parseLevel("Leve1 1/140") == 1)
    t("parseLevel v7.4: 'I/140' → 1 · 'Level 1/140 Lv' → 1",
        E.parseLevel("I/140") == 1 && E.parseLevel("Level 1/140 Lv") == 1)
    t("parseLevel v7.4: 'Level 0/140' / 'Level O/140' → null",
        E.parseLevel("Level 0/140") == null && E.parseLevel("Level O/140") == null)
    t("isLevelTextPixel v7.4: 밝은 하늘색 (3,193,193) · 횜 (250,255,250) → true",
        E.isLevelTextPixel(3, 193, 193) && E.isLevelTextPixel(250, 255, 250))
    t("isLevelTextPixel v7.4: 배경 (0,110,128) · (0,84,103) · (0,126,145) → false",
        !E.isLevelTextPixel(0, 110, 128) && !E.isLevelTextPixel(0, 84, 103) && !E.isLevelTextPixel(0, 126, 145))
    t("백업 연속 실패 v7.4: 0/1/2 → 계속 · 3 이상 → 안전 중단",
        !E.shouldStopBackupAfterFailures(0) && !E.shouldStopBackupAfterFailures(1) &&
            !E.shouldStopBackupAfterFailures(2) && E.shouldStopBackupAfterFailures(3) &&
            E.BACKUP_MAX_FAIL_STREAK == 3)


    println()
    println("CookieRankEngine tests: passed=$passed failed=$failed")
    if (failed > 0) {
        throw RuntimeException("CookieRankEngine tests failed: $failed")
    }
}
