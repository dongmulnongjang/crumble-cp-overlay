package com.chunseongjun.crumbleoverlay

import java.util.Locale

/**
 * 아르바이트 자동화(v5)의 순수 판단 로직.
 * 화면 OCR·픽셀 비율로 읽어 온 값만 받아서 "지금 어떤 화면인지 / 어떤 요건을 골라보기 필터로 찾을지 /
 * 어느 버튼을 꺼야 하는지 / 몇 명 더 골라야 하는지"를 정한다.
 * Android API 에 의존하지 않아 단위 테스트와 verify.py 미러로 검증한다.
 *
 * ※ 닉네임·계정값은 전혀 쓰지 않는다. 화면 위치(OCR 박스)와 색 비율로만 판단한다.
 */
object PartTimeBotEngine {

    /** 지금 화면 종류 */
    enum class Screen {
        POSTER,     // 아르바이트 모집 포스터 (동행쿠키 고르기 버튼)
        SELECT,     // 동행 쿠키 선택 화면 (자격 요건 / 그리드 / 아르바이트 시작)
        FILTER,     // 골라보기 필터 팝업 (희귀도·속성·역할·모두 선택)
        PLAYING,    // 의뢰중...
        RESULT,     // CLEAR / SUPER CLEAR / LUCKY DAY BONUS (화면을 탭하세요)
        MAP,        // 부스러기 쟁탈전 의뢰 지도
        OTHER
    }

    /** 필터 팝업 분류 */
    enum class Category { ELEMENT, RARITY, ROLE, UNKNOWN }

    const val MAX_SLOTS = 3
    const val GRID_COLS = 5
    const val GRID_ROWS = 5
    /** v7.8: 의뢰 지도 정찰 슬롯 수 (정찰 현황 N/4) */
    const val SCOUT_SLOTS = 4

    /** v7.8: 의뢰 지도에서 아르바이트 자동화가 다음에 할 일 */
    enum class MapAction {
        OPEN_PARTTIME,  // 갈색 다이아 '정찰 완료!' 배지(아르바이트) 먼저 탭
        SEND_SCOUTS,    // 빈 정찰 슬롯 있음 → Auto → 아르바이트 정찰 일괄 보내기
        WAIT_SCOUTING,  // 정찰 4/4 · 사용중 · 남은 시간 타이머 → 정찰 진행 중 대기
        CHECK_AGAIN     // 정찰 현황 판독 불가 → 잠시 뒤 재확인
    }

    /**
     * v7.8: 의뢰 지도에서의 다음 행동 결정.
     *  - 지도에 완료된 아르바이트 배지(정찰 완료!)가 1개 이상이면 정찰 보내기보다 먼저 아르바이트를 한다.
     *  - 정찰 현황 N/4 에서 N < 4 이면 빈 슬롯에 정찰을 보낸다.
     *  - N == 4 (또는 판독 불가라도 사용중·타이머 표시가 보이면) 이면 정찰 진행 중으로 기다린다.
     */
    fun planMapAction(scout: Int?, readyPartTime: Int, busyHint: Boolean): MapAction = when {
        readyPartTime > 0 -> MapAction.OPEN_PARTTIME
        scout != null && scout < SCOUT_SLOTS -> MapAction.SEND_SCOUTS
        scout != null -> MapAction.WAIT_SCOUTING
        busyHint -> MapAction.WAIT_SCOUTING
        else -> MapAction.CHECK_AGAIN
    }

    /** 희귀도 버튼 id (2줄: TSSR·SP·SSR·SR / R·U·C) */
    val RARITY_IDS = listOf("TSSR", "SP", "SSR", "SR", "R", "U", "C")
    /** 속성 버튼 id (불·물·풀·빛·어둠) */
    val ELEMENT_IDS = listOf("FIRE", "WATER", "GRASS", "LIGHT", "DARK")
    /** 역할 버튼 id (방어·근거리·원거리·지원) */
    val ROLE_IDS = listOf("DEFENSE", "MELEE", "RANGED", "SUPPORT")

    private val ELEMENT_WORDS = listOf(
        "어둠" to "DARK",
        "빛" to "LIGHT",
        "불" to "FIRE",
        "물" to "WATER",
        "풀" to "GRASS"
    )
    // "돌격" 은 근거리(근거리/돌격), "사수" 는 원거리(원거리/사수)
    private val ROLE_WORDS = listOf(
        "지원" to "SUPPORT",
        "방어" to "DEFENSE",
        "근거리" to "MELEE",
        "돌격" to "MELEE",
        "원거리" to "RANGED",
        "사수" to "RANGED"
    )
    private val RARITY_TOKEN = Regex("(?<![A-Z])(TSSR|SSR|SR|SP|R|U|C)(?![A-Z])")

    private val WS = Regex("\\s+")

    fun flatten(text: String): String = text.replace(WS, "")

    // ---------------------------------------------------------------------
    // 화면 분류
    // ---------------------------------------------------------------------

    /**
     * 골라보기 필터 팝업 글자인가? (v7.2)
     *  - 같은 팝업이 쿠키 목록·동행 쿠키 화면 둘 다에서 열린다.
     *  - "모두 선택" · "보고 싶은 항목만 골라 볼 수 있어요." · "정렬 방식" 중 하나면 필터.
     *  - 제목 글씨를 OCR 이 놓치면 "희귀도" + ("시너지" 또는 "모두 선택") 조합으로도 알아본다.
     */
    fun isFilterPopup(text: String): Boolean {
        val flat = flatten(text)
        if (flat.contains("모두선택") || flat.contains("보고싶은항목만") || flat.contains("정렬방식")) return true
        if (flat.contains("희귀도") && (flat.contains("시너지") || flat.contains("모두선택") || flat.contains("정렬"))) return true
        return false
    }

    fun classifyScreen(text: String): Screen {
        val flat = flatten(text)
        val up = flat.uppercase(Locale.ROOT)
        if (isFilterPopup(flat)) {
            return Screen.FILTER
        }
        if (flat.contains("아르바이트모집") || flat.contains("동행쿠키고르기")) return Screen.POSTER
        // v7.5: 실기기 로그(13:01:25)의 OCR 변형 — "1 의로 L용 아르바이트 모집 한정판 굿즈"
        //   ("아르바이트 모집" 글자를 놓치고 "한정판 굿즈" · "의로 L용" 만 남아도 포스터로 인정)
        if (flat.contains("한정판굿즈") || (flat.contains("한정판") && flat.contains("모집")) ||
            up.contains("의로L용")
        ) return Screen.POSTER
        if (flat.contains("동행쿠키") && (flat.contains("자격요건") || flat.contains("아르바이트시작"))) {
            return Screen.SELECT
        }
        // v7.1: 실기기에서 접힌 알약이 왼쪽 위 "동행 쿠키" 제목을 가려도 나머지 글자로 SELECT 를 알아본다
        if (flat.contains("자격요건") &&
            (flat.contains("아르바이트시작") || flat.contains("수퍼클리어") || flat.contains("슈퍼클리어") || flat.contains("골라보기"))
        ) {
            return Screen.SELECT
        }
        if ((flat.contains("수퍼클리어") || flat.contains("슈퍼클리어")) && flat.contains("아르바이트시작")) {
            return Screen.SELECT
        }
        // v7.2: "자격 요건" 글자마저 놓쳤을 때 — 아래 버튼 "아르바이트 시작" + "골라보기" 조합
        if (flat.contains("골라보기") && flat.contains("아르바이트시작")) {
            return Screen.SELECT
        }
        if (flat.contains("의뢰중")) return Screen.PLAYING
        if (up.contains("CLEAR") || flat.contains("LUCKYDAY") || flat.contains("축하합니다") ||
            (flat.contains("보상") && flat.contains("탭하세요"))
        ) {
            return Screen.RESULT
        }
        // 의뢰 지도 (v7.1): 상단 "부스러기 쟁탈전" 장식 제목 OCR 이 흔들려도 지도 HUD/버튼 글자로 알아본다
        // v7.5: 접힌 오버레이 알약('이면 2단 · CP 인식 중…')이 제목을 가려도 지역 이름(3급지 여유…)으로 알아본다
        val mapHud = flat.contains("내점령") || flat.contains("정찰현황") || flat.contains("랜드마크") ||
            flat.contains("사무실") || flat.contains("교환소") || flat.contains("갱신가능") ||
            flat.contains("정찰완료") || flat.contains("공격가능") ||
            flat.contains("급지") || flat.contains("여유")
        if (flat.contains("부스러기") && (flat.contains("의뢰지도") || flat.contains("쟁탈전"))) {
            return Screen.MAP
        }
        if (flat.contains("쟁탈전") && mapHud) return Screen.MAP
        if (flat.contains("의뢰지도") && mapHud) return Screen.MAP
        if (flat.contains("내점령포탈") && flat.contains("정찰현황")) return Screen.MAP
        // v7.5: 제목이 접힌 알약에 가려도 지역 이름(3급지/여유) · 갱신 가능 · 내 점령 · 정찰 현황 으로 의뢰 지도
        if (flat.contains("급지") || flat.contains("여유") || flat.contains("갱신가능") ||
            flat.contains("내점령") || flat.contains("정찰현황")) return Screen.MAP
        return Screen.OTHER
    }

    // ---------------------------------------------------------------------
    // 자격 요건 읽기
    // ---------------------------------------------------------------------

    data class Requirement(
        val raw: String,
        val category: Category,
        val values: List<String>,
        val requiredCount: Int
    ) {
        fun describe(): String {
            val names = values.joinToString("/") { valueLabel(it) }
            return names + " " + requiredCount + "명"
        }
    }

    fun valueLabel(id: String): String = when (id) {
        "DARK" -> "어둠"
        "LIGHT" -> "빛"
        "FIRE" -> "불"
        "WATER" -> "물"
        "GRASS" -> "풀"
        "DEFENSE" -> "방어"
        "MELEE" -> "근거리"
        "RANGED" -> "원거리"
        "SUPPORT" -> "지원"
        "TSSR" -> "TSSR"
        "SP" -> "SP"
        "SSR" -> "SSR"
        "SR" -> "SR"
        "R" -> "R"
        "U" -> "U"
        "C" -> "C"
        else -> id
    }

    /**
     * "어둠속성 쿠키 2명 포함" → ELEMENT [DARK] 2명
     * "빛속성 쿠키 포함"       → ELEMENT [LIGHT] 1명
     * "지원형 쿠키 포함"       → ROLE [SUPPORT] 1명
     * "SSR/TSSR 쿠키 포함"     → RARITY [SSR, TSSR] 1명
     * 해석할 수 없으면 category = UNKNOWN.
     */
    fun parseRequirement(raw: String): Requirement? {
        val flat = flatten(raw)
        if (flat.isEmpty()) return null
        val countRaw = Regex("(\\d{1,2})\\s*명").find(flat)?.groupValues?.get(1)?.toIntOrNull()
        val count = (countRaw ?: 1).coerceIn(1, MAX_SLOTS)
        // 속성
        val elems = ArrayList<String>()
        for ((word, id) in ELEMENT_WORDS) {
            if (flat.contains(word) && !elems.contains(id)) elems.add(id)
        }
        if (elems.isNotEmpty()) {
            return Requirement(raw, Category.ELEMENT, elems, count)
        }
        // 역할
        val roles = ArrayList<String>()
        for ((word, id) in ROLE_WORDS) {
            if (flat.contains(word) && !roles.contains(id)) roles.add(id)
        }
        if (roles.isNotEmpty()) {
            return Requirement(raw, Category.ROLE, roles, count)
        }
        // 희귀도 ("SSR/TSSR" 처럼 붙어 있어도 토큰 단위로 찾는다)
        val up = flat.uppercase(Locale.ROOT).replace(" ", "")
        val rarities = ArrayList<String>()
        for (m in RARITY_TOKEN.findAll(up)) {
            val tok = m.groupValues[1]
            if (!rarities.contains(tok)) rarities.add(tok)
        }
        if (rarities.isNotEmpty()) {
            return Requirement(raw, Category.RARITY, rarities, count)
        }
        return Requirement(raw, Category.UNKNOWN, emptyList(), count)
    }

    /** "자격 요건 1/2" → Header(satisfied=1, total=2) */
    data class Header(val satisfied: Int, val total: Int)

    // ---------------------------------------------------------------------
    // v7.6: SELECT 화면 전체 OCR 글자에서 자격 요건 문장 찾기 (머리글 박스 폴백)
    //   실기기 로그(13:40:49): 전체 OCR 에는 "동행 쿠키 방어형 쿠키 포함 Lv.140 …" 이 정확히
    //   찍혔는데, 작은 머리글 박스(ptHeaderBox)만 빈 글자로 나와 멈췄다.
    //   → 줄마다 요건 낱말(역할·속성·희귀도)을 찾아 그 자리부터 18자까지 잘라 Requirement 로 해석한다.
    //   ※ "쿠키"·"포함"·"이상"·"명" 중 하나가 꼭 있어야 요건 줄로 본다 (쿠키 타일 "Lv.140" ·
    //      화면 제목 "동행 쿠키" · 버튼 글자는 걸러진다).
    // ---------------------------------------------------------------------
    private val REQ_KEY_RX = Regex(
        "방어형|근거리형|원거리형|지원형|돌격형|사수형|방어|근거리|원거리|지원|돌격|사수|" +
            "(?:어둠|[불물풀빛])\\s*속성|" +
            "(?<![A-Z])(?:TSSR|SSR|SR|SP|R|U|C)(?![A-Z])(?:\\s*/\\s*(?:TSSR|SSR|SR|SP|R|U|C)(?![A-Z]))*"
    )
    private val REQ_LV_RX = Regex("[Ll]\\s*[Vv]")
    private val REQ_TRAIL_WORDS = listOf("쿠키", "포함", "이상", "명")

    fun parseRequirementLines(text: String): List<Requirement> {
        if (text.isBlank()) return emptyList()
        val out = ArrayList<Requirement>()
        val seen = HashSet<String>()
        for (raw in text.split('\n')) {
            if (raw.isBlank()) continue
            val line = raw.replace(WS, " ")
            for (m in REQ_KEY_RX.findAll(line)) {
                val start = m.range.first
                var seg = line.substring(start, minOf(line.length, start + 18))
                val lv = REQ_LV_RX.find(seg)
                if (lv != null && lv.range.first > 0) seg = seg.substring(0, lv.range.first)
                val flatSeg = flatten(seg)
                if (flatSeg.isEmpty()) continue
                if (!REQ_TRAIL_WORDS.any { flatSeg.contains(it) }) continue
                val req = parseRequirement(seg) ?: continue
                if (req.category == Category.UNKNOWN || req.values.isEmpty()) continue
                val key = req.category.name + ":" + req.values.joinToString("/") + ":" + req.requiredCount
                if (seen.add(key)) out.add(req)
            }
        }
        return out
    }

    fun parseHeader(text: String): Header? {
        // 머리글은 한 줄("자격 요건 0/3")이다. 요건 줄 카운터("0/1")가 같이 잡혀도 머리글을 먼저 찾는다.
        val headRx = Regex("자격요건[^0-9]{0,4}(\\d{1,2})/(\\d{1,2})(?:$|[^0-9/])")
        for (raw in text.lines()) {
            val line = raw.replace(WS, "")
            if (line.isEmpty()) continue
            val m = headRx.find(line) ?: continue
            val a = m.groupValues[1].toIntOrNull() ?: continue
            val b = m.groupValues[2].toIntOrNull() ?: continue
            if (b <= 0) continue
            return Header(a.coerceIn(0, b), b)
        }
        // "자격요건" 글자를 통째로 못 읽었을 때는 숫자 짝이 (줄 기준으로) 하나뿐일 때만 받는다
        val anyRx = Regex("(\\d{1,2})/(\\d{1,2})(?:$|[^0-9/])")
        var found: Header? = null
        var pairs = 0
        for (raw in text.lines()) {
            val line = raw.replace(WS, "")
            if (line.isEmpty()) continue
            val m = anyRx.find(line) ?: continue
            pairs++
            val a = m.groupValues[1].toIntOrNull() ?: continue
            val b = m.groupValues[2].toIntOrNull() ?: continue
            if (b > 0) found = Header(a.coerceIn(0, b), b)
        }
        return if (pairs == 1) found else null
    }

    /** 요건 줄 카운터 "1/2" → ReqCounter(have=1, need=2) */
    data class ReqCounter(val have: Int, val need: Int)

    fun parseCounter(text: String): ReqCounter? {
        val flat = flatten(text)
        val m = Regex("(\\d{1,2})\\s*/\\s*(\\d{1,2})").find(flat) ?: return null
        val a = m.groupValues[1].toIntOrNull() ?: return null
        val b = m.groupValues[2].toIntOrNull() ?: return null
        if (b <= 0) return null
        return ReqCounter(a.coerceIn(0, b), b)
    }

    /**
     * 요건 줄 세로 중심 (위에서부터 W 비율).
     * 요건 줄 묶음은 화면 가운데(0.730W) 기준으로 위아래로 줄어든다. 줄 간격 0.085W.
     *   n=3 → 0.645 / 0.730 / 0.815   n=2 → 0.6875 / 0.7725   n=1 → 0.730
     */
    fun rowCenterW(n: Int, index: Int): Double = 0.730 + (index - (n - 1) / 2.0) * 0.085

    /**
     * 요건 줄이 이미 만족됐는지 (✓ 체크 / 글자 색).
     *  - 만족: 오른쪽 ✓ 아이콘 밝은 픽셀 비율 >= 0.012 (실측 0.046~0.102), 글자는 청록(흰 글자 0.0)
     *  - 미만족: ✓ 자리 0.000, 글자는 흰색 (흰 픽셀 비율 0.13~0.22)
     */
    fun isRowSatisfied(checkBright: Double, titleWhite: Double): Boolean? = when {
        checkBright >= 0.012 -> true
        titleWhite >= 0.06 -> false
        else -> null
    }

    // ---------------------------------------------------------------------
    // 수퍼 클리어 확률 (선택한 쿠키 수)
    // ---------------------------------------------------------------------

    data class SuperClear(val picked: Int, val percent: Double)

    /** "수퍼 클리어 확률 x10 10.00%" → SuperClear(picked=1, percent=10.0) */
    fun parseSuperClear(text: String): SuperClear? {
        val flat = flatten(text)
        if (flat.isEmpty()) return null
        // 전체 화면 OCR 글자에서도 찾을 수 있게 "클리어" 바로 뒤 구간을 먼저 본다
        val at = flat.indexOf("클리어")
        val area = if (at >= 0) flat.substring(at, minOf(flat.length, at + 24)) else flat
        val m = Regex("[xX×]\\s*(\\d{1,2})").find(area) ?: return null
        val x = m.groupValues[1].toIntOrNull() ?: return null
        val pct = Regex("(\\d{1,3}(?:\\.\\d{1,2})?)\\s*%").find(area)?.groupValues?.get(1)
            ?.toDoubleOrNull() ?: -1.0
        return SuperClear((x / 10).coerceIn(0, MAX_SLOTS), pct)
    }

    // ---------------------------------------------------------------------
    // 골라보기 필터
    // ---------------------------------------------------------------------

    /**
     * "모두 선택" 을 누른 뒤(전체 선택 상태) 이 요건만 남기려고 꺼야 하는 버튼 id 들.
     * 예: 어둠 → [FIRE, WATER, GRASS, LIGHT] / SSR·TSSR → [SP, SR, R, U, C] / 지원 → [DEFENSE, MELEE, RANGED]
     * 해석할 수 없는 요건이면 빈 목록(= 필터로 찾지 않음).
     */
    fun filterDeselectIds(req: Requirement): List<String> {
        if (req.values.isEmpty()) return emptyList()
        val keep = req.values.toSet()
        return when (req.category) {
            Category.ELEMENT -> ELEMENT_IDS.filter { it !in keep }
            Category.RARITY -> RARITY_IDS.filter { it !in keep }
            Category.ROLE -> ROLE_IDS.filter { it !in keep }
            Category.UNKNOWN -> emptyList()
        }
    }

    // ---------------------------------------------------------------------
    // 그리드 타일 고르기
    // ---------------------------------------------------------------------

    /** 선택한 쿠키 타일은 어두워지고 "편성중" 글자가 붙는다. */
    fun isPickedTileText(text: String): Boolean {
        val flat = flatten(text)
        return flat.contains("편성중") || flat.contains("편성")
    }

    /** 밝은 "편성중" 글자(흰색)가 있는지 — OCR 이 글자를 못 읽어도 흰 글자 비율로 보조 판정 */
    fun isPickedTileByPixels(whiteFrac: Double): Boolean = whiteFrac >= 0.030

    /** 아래쪽 오른쪽 "아르바이트 시작" 버튼이 주황(활성)인지 (실측: 활성 0.29~0.51, 비활성 0.00) */
    fun isStartEnabled(orangeRatio: Double): Boolean = orangeRatio >= 0.20

    // ---------------------------------------------------------------------
    // 다음에 무엇을 할지
    // ---------------------------------------------------------------------

    enum class PlanKind { ALL_SATISFIED, PICK_FOR_ROW, UNREADABLE }

    data class SelectPlan(
        val kind: PlanKind,
        val rowIndex: Int,
        val requirement: Requirement?,
        val need: Int
    )

    /**
     * 요건 줄 상태(만족/미만족) + 카운터 + 지금까지 고른 수 → 다음 행동.
     *  - 만족한 줄은 건너뛴다.
     *  - 처음 만난 미만족 줄이 이번에 필터로 찾을 요건이다.
     *  - need = 카운터 (need-have), 카운터를 못 읽었으면 요건 인원수, 남은 자리(3-picked) 이하로 제한.
     */
    fun planSelect(
        reqs: List<Requirement?>,
        statuses: List<Boolean?>,
        counters: List<ReqCounter?>,
        pickedSlots: Int
    ): SelectPlan {
        if (reqs.isEmpty()) return SelectPlan(PlanKind.UNREADABLE, -1, null, 0)
        val left = (MAX_SLOTS - pickedSlots).coerceAtLeast(0)
        for (i in reqs.indices) {
            val st = statuses.getOrNull(i)
            if (st == true) continue
            val req = reqs[i]
            if (req == null || req.category == Category.UNKNOWN || req.values.isEmpty()) {
                return SelectPlan(PlanKind.UNREADABLE, i, req, 0)
            }
            val cnt = counters.getOrNull(i)
            var need = if (cnt != null) cnt.need - cnt.have else req.requiredCount
            if (need <= 0) need = 1
            if (left <= 0) {
                return SelectPlan(PlanKind.PICK_FOR_ROW, i, req, 0)
            }
            return SelectPlan(PlanKind.PICK_FOR_ROW, i, req, need.coerceAtMost(left))
        }
        return SelectPlan(PlanKind.ALL_SATISFIED, -1, null, 0)
    }

    /** 남은 자리를 채울 때 고를 쿠키 수 (요건이 다 됐는데 시작 버튼이 비활성일 때) */
    fun fillCount(pickedSlots: Int): Int = (MAX_SLOTS - pickedSlots).coerceIn(0, MAX_SLOTS)
}
