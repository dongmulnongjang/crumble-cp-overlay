package com.chunseongjun.crumbleoverlay

import java.util.Locale

/**
 * 쿠키 레벨 백업 · 공격력 1~40위 세팅 · 크럼블 던전 자동 · 원래 레벨 복구 (v6)의 순수 판단 로직.
 *
 *  - 40위까지의 공식 쿠키 이름 목록(확정)과 OCR 이름 퍼지 매칭
 *    (공백·'맛'·'쿠키' 접미사를 떼고 비교하되, '딸기크레페' vs '딸기쇼트케이크' 같은
 *     다른 쿠키끼리 섞이지 않게 접미사 제거는 전체 이름에만 적용하고
 *     별칭은 이름 안에 그대로 들어 있을 때만 맞춘다.)
 *  - 백업 스냅샷 JSON(쿠키이름 → 원래레벨) 직렬화/역직렬화 (Android API 없이 순수 Kotlin)
 *  - 한 쿠키의 다음 목표 레벨 계산: 5레벨 단위로 올리며 "이전 순위 공격력 미만"을 지키고,
 *    넘어서면(오버슈트) 직전 좋은 레벨로 되돌린 뒤 1레벨씩 미세조정. 최대 140레벨.
 *  - 쿠키 상세 화면 OCR 글자에서 레벨("Level 140/140") · 공격력("30.27M") · 스테퍼 숫자 읽기
 *  - 크럼블 던전 화면 분류(메뉴 / 입장 / 결과 / 기타)와 열쇠 수("5/5") 읽기
 *  - 레벨 초기화 확인 팝업 문구 판별
 *
 * Android API 에 의존하지 않아 단위 테스트(CookieRankEngineTest)와 verify.py 미러로 검증한다.
 * ※ 닉네임·계정값은 전혀 쓰지 않는다. 공식 쿠키 이름·화면 글자·숫자만 다룬다.
 */
object CookieRankEngine {

    const val MAX_LEVEL = 140
    const val RANK_COUNT = 40
    const val STEP_COARSE = 5
    const val STEP_FINE = 1
    const val DUNGEON_MAX_KEYS = 5

    /** 공식 쿠키 한 마리: 순위 · 공식 이름 · OCR 별칭(약칭/흔한 표기) */
    data class CookieEntry(val rank: Int, val name: String, val aliases: List<String>)

    /** 1~40위 확정 공식 쿠키 목록 (사용자 확인, 2026-12-20) */
    val COOKIES: List<CookieEntry> = listOf(
        CookieEntry(1, "바삭튼튼 소아과 의사 우유맛 쿠키", listOf("우유")),
        CookieEntry(2, "브라이트시커 쿠키", listOf("시커")),
        CookieEntry(3, "피겨여왕맛 쿠키", listOf("피겨")),
        CookieEntry(4, "케인", listOf("케인")),
        CookieEntry(5, "전갈맛 쿠키", listOf("전갈")),
        CookieEntry(6, "바람궁수 쿠키", listOf("바람궁수", "바궁")),
        CookieEntry(7, "폼니", listOf("폼니")),
        CookieEntry(8, "잭스", listOf("잭스")),
        CookieEntry(9, "갱글", listOf("갱글")),
        CookieEntry(10, "주블", listOf("주블")),
        CookieEntry(11, "뱀파이어맛 쿠키", listOf("뱀파이어", "뱀파")),
        CookieEntry(12, "에스프레소맛 쿠키", listOf("에스프레소", "예소")),
        CookieEntry(13, "딸기크레페맛 쿠키", listOf("딸기크레페", "딸크")),
        CookieEntry(14, "슈크림맛 쿠키", listOf("슈크림")),
        CookieEntry(15, "트위즐젤리맛 쿠키", listOf("트위즐젤리", "트위즐")),
        CookieEntry(16, "밀키웨이맛 쿠키", listOf("밀키웨이", "밀키")),
        CookieEntry(17, "다크초코 쿠키", listOf("다크초코")),
        CookieEntry(18, "이름모를 케이크 들개", listOf("케이크들개", "들개")),
        CookieEntry(19, "메론소다맛 쿠키", listOf("메론소다", "메론")),
        CookieEntry(20, "시나몬맛 쿠키", listOf("시나몬")),
        CookieEntry(21, "베이글 샌드위치 에일리언 도넛", listOf("에일리언도넛", "베이글샌드위치", "베이글")),
        CookieEntry(22, "달토끼맛 쿠키", listOf("달토끼")),
        CookieEntry(23, "호밀맛 쿠키", listOf("호밀")),
        CookieEntry(24, "팝콘맛 쿠키", listOf("팝콘")),
        CookieEntry(25, "와사비맛 쿠키", listOf("와사비")),
        CookieEntry(26, "팬케이크맛 쿠키", listOf("팬케이크")),
        CookieEntry(27, "정글전사맛 쿠키", listOf("정글전사", "정전")),
        CookieEntry(28, "위치베리맛 쿠키", listOf("위치베리", "위치")),
        CookieEntry(29, "오이맛 쿠키", listOf("오이")),
        CookieEntry(30, "탐험가맛 쿠키", listOf("탐험가")),
        CookieEntry(31, "설탕노움", listOf("설탕노움", "노움")),
        CookieEntry(32, "치어리더맛 쿠키", listOf("치어리더")),
        CookieEntry(33, "치즈케이크맛 쿠키", listOf("치즈케이크")),
        CookieEntry(34, "브로콜리맛 쿠키", listOf("브로콜리")),
        CookieEntry(35, "닥터뼈다귀쿠키", listOf("닥터뼈다귀", "뼈다귀")),
        CookieEntry(36, "마카롱맛 쿠키", listOf("마카롱")),
        CookieEntry(37, "샤르도네맛 쿠키", listOf("샤르도네", "샤르")),
        CookieEntry(38, "피노누아맛 쿠키", listOf("피노누아", "피노")),
        CookieEntry(39, "달빛술사 쿠키", listOf("달빛술사")),
        CookieEntry(40, "석류맛 쿠키", listOf("석류"))
    )

    /** 한 쿠키에 대해 다음에 할 일 */
    enum class StepAction {
        RAISE,          // 지금 레벨에서 deltaLevels 만큼 올린다
        RESET_TO_FINE,  // Lv.1 로 초기화한 뒤 targetLevel 까지 올려 두고 1레벨씩 미세조정
        RESET_FINAL,    // Lv.1 로 초기화한 뒤 targetLevel 로 확정 (더 이상 안 올림)
        DONE,           // 지금 레벨이 이미 최종
        UNREADABLE      // 공격력을 읽지 못함
    }

    data class StepPlan(
        val action: StepAction,
        val deltaLevels: Int,
        val targetLevel: Int,
        val nextStep: Int,
        val finalLevel: Int,
        val note: String
    )

    /** 크럼블 던전 화면 종류 */
    enum class DungeonScreen { MENU, ENTRY, RESULT, OTHER }

    private val WS = Regex("\\s+")
    private val PUNCT = Regex("[^0-9A-Za-z가-힣]")

    fun flatten(text: String): String = text.replace(WS, "")

    // ---------------------------------------------------------------------
    // 이름 정규화 · 퍼지 매칭
    // ---------------------------------------------------------------------

    /**
     * 비교용 이름: 공백·문장부호를 지우고 소문자로 만든 뒤,
     * 끝에 붙은 '쿠키' 와 그 앞의 '맛' 접미사를 뗀다.
     *   "딸기크레페맛 쿠키" → "딸기크레페"
     *   "바삭튼튼 소아과 의사 우유맛 쿠키" → "바삭튼튼소아과의사우유"
     *   "케인" → "케인"
     */
    fun normalizeName(raw: String): String {
        var s = raw.lowercase(Locale.ROOT)
        s = s.replace(PUNCT, "")
        if (s.endsWith("쿠키") && s.length > 2) s = s.substring(0, s.length - 2)
        if (s.endsWith("맛") && s.length > 2) s = s.substring(0, s.length - 1)
        return s
    }

    // ---------------------------------------------------------------------
    // OCR 이름 정제 (v7.4)
    //  - 실기기 로그(2026-12-20 12:06): raw name = "SP )빛속성 지원 킹어 쿠키"
    //    (등급 SP 배지 + 속성 "빛속성" + 역할 "지원" 이 이름 OCR 에 같이 섞임) → 이름 "킹어 쿠키" 만 남긴다.
    //  - 띄어쓰기로 나뉜 배지 토큰(등급 TSSR/SSR/SR/SP/R/U/C · 속성 …속성 · 역할 지원/방어/근거리/원거리/돌격/사수)과
    //    기호만 있는 토큰을 뺀다. 이름 안의 글자(달빛술사·우유맛 등)는 건드리지 않는다.
    //  - OCR 이 띄어쓰기를 놓친 경우("SP빛속성지원킹어 쿠키")에는 앞에서부터 배지 단어를 떼어 낸다.
    // ---------------------------------------------------------------------
    private val NAME_BADGE_TOKENS = listOf(
        "TSSR", "SSR", "SR", "SP", "TSR", "R", "U", "C",
        "빛속성", "어둠속성", "불속성", "물속성", "풀속성",
        "지원형", "방어형", "근거리형", "원거리형",
        "지원", "방어", "근거리", "원거리", "돌격", "사수"
    )

    /** OCR 이 읽은 이름을 저장·표시용으로 다듬는다 (줄바꿈 → 공백 한 칸, 배지 접두사·기호 제거). */
    fun cleanRawName(raw: String): String {
        val s = raw.replace(WS, " ").trim()
        if (s.isEmpty()) return ""
        val kept = ArrayList<String>()
        for (tok in s.split(" ")) {
            val t = tok.trim { !it.isLetterOrDigit() }
            if (t.isEmpty()) continue
            val up = t.uppercase(Locale.ROOT)
            if (NAME_BADGE_TOKENS.contains(up)) continue
            if (t.endsWith("속성") && t.length <= 4) continue
            kept.add(t)
        }
        var out = kept.joinToString(" ").trim { !it.isLetterOrDigit() && it != ' ' }.trim()
        if (out.isEmpty()) out = s.trim { !it.isLetterOrDigit() && it != ' ' }
        var guard = 0
        while (guard++ < 8) {
            var cut = false
            for (w in NAME_BADGE_TOKENS) {
                if (out.length <= w.length) continue
                if (!out.startsWith(w, ignoreCase = true)) continue
                val rest = out.substring(w.length).trim { !it.isLetterOrDigit() && it != ' ' }.trim()
                if (rest.length >= 2) {
                    out = rest
                    cut = true
                    break
                }
            }
            if (!cut) break
        }
        return out.trim { !it.isLetterOrDigit() && it != ' ' }.trim()
    }

    /**
     * v7.1: 쿠키 상세 패널 전체를 한 번에 OCR 한 글자에서 쿠키 이름을 고른다 (폴백용).
     *  1) 전체 글자에서 공식 쿠키 이름과 바로 맞는 것을 먼저 찾고(matchCookie),
     *  2) 없으면 "쿠키"가 들어간 줄(이름 배년)을 골라 다듬는다.
     */
    fun pickCookieName(text: String): String {
        val m = matchCookie(text)
        if (m != null) return m.name
        for (line in text.lines()) {
            val s = cleanRawName(line)
            if (s.length >= 2 && s.contains("쿠키")) return s
        }
        return ""
    }

    /** 두 글자 묶음(bigram) Dice 유사도 0.0~1.0 (OCR 한두 글자 오차 흡수용). */
    fun bigramDice(a: String, b: String): Double {
        if (a.length < 2 || b.length < 2) return if (a == b) 1.0 else 0.0
        val ma = HashMap<String, Int>()
        for (i in 0 until a.length - 1) {
            val g = a.substring(i, i + 2)
            ma[g] = (ma[g] ?: 0) + 1
        }
        var hit = 0
        for (i in 0 until b.length - 1) {
            val g = b.substring(i, i + 2)
            val c = ma[g] ?: 0
            if (c > 0) {
                hit++
                ma[g] = c - 1
            }
        }
        return 2.0 * hit / ((a.length - 1) + (b.length - 1))
    }

    /**
     * OCR 이름 → 공식 쿠키(1~40위) 찾기. 못 찾으면 null.
     *  1) 정규화한 이름이 공식 이름과 정확히 같음 → 최우선
     *  2) 공식 이름이 OCR 이름 안에 들어 있음 (긴 이름 4자 이상)
     *  3) OCR 이름이 공식 이름 안에 들어 있음 (OCR 이 앞부분을 놓친 경우)
     *  4) 별칭(우유·시커·딸기크레페 …)이 OCR 이름 안에 그대로 들어 있음
     *     ※ '딸기' 같은 짧은 조각은 별칭으로 두지 않아 '딸기쇼트케이크' 와 섞이지 않는다.
     *  5) bigram 유사도 0.62 이상 (글자 하나 정도 틀린 OCR)
     */
    fun matchCookie(raw: String): CookieEntry? {
        val norm = normalizeName(raw)
        if (norm.length < 2) return null
        var best: CookieEntry? = null
        var bestScore = 0.0
        for (e in COOKIES) {
            val full = normalizeName(e.name)
            var score = 0.0
            if (norm == full) {
                score = 1000.0
            } else if (full.length >= 4 && norm.contains(full)) {
                score = 950.0
            } else if (norm.length >= 4 && full.contains(norm)) {
                score = 900.0
            } else {
                for (alias in e.aliases) {
                    val na = normalizeName(alias)
                    if (na.length < 2) continue
                    // 짧은 별칭(우유·메론 등)은 OCR 이름 전체가 그 별칭과 같을 때만 인정한다.
                    // 다른 쿠키 이름의 앞부분(예: 메론빵 쿠키)과 섞이지 않게 하려는 것.
                    if (norm == na) {
                        score = maxOf(score, 700.0 + na.length * 10.0)
                    } else if (na.length >= 3 && norm.contains(na)) {
                        score = maxOf(score, 700.0 + na.length * 10.0)
                    }
                }
                val sim = bigramDice(norm, full)
                if (sim >= 0.62) score = maxOf(score, 500.0 + sim * 100.0)
            }
            if (score > bestScore) {
                bestScore = score
                best = e
            }
        }
        return if (bestScore >= 500.0) best else null
    }

    /** OCR 이름 → 1~40 순위 (못 찾으면 null) */
    fun rankOf(raw: String): Int? = matchCookie(raw)?.rank

    fun nameByRank(rank: Int): String? = COOKIES.firstOrNull { it.rank == rank }?.name

    // ---------------------------------------------------------------------
    // OCR 숫자 읽기
    // ---------------------------------------------------------------------

    /**
     * OCR 숫자 토큰 → 정수. OCR 이 큰 '1' 을 I·l·| 로 읽은 경우를 1 로, O·o·Q·D 를 0 으로 보정한다 (v7.4).
     *  예) "Level I/140" · "Level l/140" → 1
     */
    private fun parseIntToken(tok: String): Int? {
        if (tok.isEmpty()) return null
        val sb = StringBuilder()
        for (ch in tok) {
            when (ch) {
                'I', 'l', '|' -> sb.append('1')
                'O', 'o', 'Q', 'D' -> sb.append('0')
                else -> if (ch.isDigit()) sb.append(ch) else return null
            }
        }
        return sb.toString().toIntOrNull()
    }

    /**
     * "Level 140/140" · "Level 1 /140" · "1/140" · "Lv.140" · "Lv 140/140" · "레벨 140" → 현재 레벨(1..200).
     * 못 읽으면 null. (v7.1: "Lv." · "Lv " · "레벨" 표기 인정 / v7.4: "Level I/140" · "Level l/140" · "Leve1 1/140" 보정)
     */
    fun parseLevel(text: String): Int? {
        val flat = flatten(text)
        if (flat.isEmpty()) return null
        val m = Regex("(?i)(?:level|lv|레벨)\\.?([0-9Il|]{1,3})(?:/([0-9]{2,3}))?").find(flat)
        if (m != null) {
            val v = parseIntToken(m.groupValues[1])
            if (v != null && v in 1..200) return v
        }
        // v7.4: OCR 이 "Level" 의 l 을 1 로 읽은 "Leve1 1/140"
        val m1 = Regex("(?i)leve[l1]\\.?([0-9Il|]{1,3})(?:/([0-9]{2,3}))?").find(flat)
        if (m1 != null) {
            val v = parseIntToken(m1.groupValues[1])
            if (v != null && v in 1..200) return v
        }
        val m2 = Regex("(?<![A-Za-z가-힣])([0-9Il|]{1,3})/([0-9]{2,3})").find(flat)
        if (m2 != null) {
            val v = parseIntToken(m2.groupValues[1])
            if (v != null && v in 1..200) return v
        }
        val m3 = Regex("(?i)(?:level|lv|레벨)\\.?([0-9Il|]{1,3})").find(flat)
        if (m3 != null) {
            val v = parseIntToken(m3.groupValues[1])
            if (v != null && v in 1..200) return v
        }
        return null
    }

    /**
     * v7.4: 쿠키 상세 Level 글씨 이진화 기준 (실측 1000325894 · 955×2048).
     *  - 글씨: 흰색 '1' (250,255,250) 과 밝은 하늘색 'Level'·'/140' (3,193,193)
     *  - 배경: 어두운 청록 (0,110,128) · (0,84,103) — 최대 B 146
     *  → G·B 가 모두 165 이상이면 글씨(밝은 하늘색·흰색), 아니면 배경.
     */
    fun isLevelTextPixel(r: Int, g: Int, b: Int): Boolean =
        (g >= 165 && b >= 165) || (r >= 170 && g >= 170 && b >= 170)

    /** v7.4: 백업에서 한 마리를 못 읽어 건너뛸 때, 연속 몇 마리 실패하면 안전 중단할지 */
    const val BACKUP_MAX_FAIL_STREAK = 3

    fun shouldStopBackupAfterFailures(failStreak: Int): Boolean = failStreak >= BACKUP_MAX_FAIL_STREAK

    /**
     * "30.27M" · "15.33M" · "87.82G" · "1.2B" · "350K" · "12,345" 같은 글자 → 숫자.
     * 단위가 붙은 값 중 가장 큰 것을 고른다 (G·B = 10^9).
     */
    fun parsePower(text: String): Double? {
        if (text.isBlank()) return null
        val up = text.uppercase(Locale.ROOT)
        val joined = up.replace(Regex("(\\d)\\s+([KMBTGPE])"), "$1$2")
        val withUnit = Regex("(\\d{1,4}(?:[.,]\\d{1,3})?)\\s*([KMBTGPE])").findAll(joined).mapNotNull { m ->
            val raw = m.groupValues[1].replace(',', '.')
            val num = raw.toDoubleOrNull() ?: return@mapNotNull null
            val mult = when (m.groupValues[2][0]) {
                'K' -> 1e3
                'M' -> 1e6
                'B', 'G' -> 1e9
                'T' -> 1e12
                'P' -> 1e15
                'E' -> 1e18
                else -> 1.0
            }
            if (mult <= 1.0) null else num * mult
        }.toList()
        if (withUnit.isNotEmpty()) return withUnit.maxOrNull()
        return Regex("(\\d{1,4}(?:[.,]\\d{1,3})?)").find(joined)?.groupValues?.get(1)
            ?.replace(',', '.')?.toDoubleOrNull()
    }

    /** 쿠키 상세 화면의 공격력(검 아이콘 줄) OCR 글자 → 숫자 */
    fun parseAttack(text: String): Double? = parsePower(text)

    /**
     * 스테퍼 숫자 칸 OCR 글자 → 숫자(1..140).
     * 반투명 스테퍼 뒤로 비치는 방어력 글자("8.3M")의 숫자 조각은 소수점/단위에 붙어 있어 건너뛴다.
     */
    fun parseStepperNumber(text: String): Int? {
        val flat = flatten(text).uppercase(Locale.ROOT)
        if (flat.isEmpty()) return null
        val tokens = Regex("(?<![0-9.])(\\d{1,3})(?![0-9.]|[KMBTGPE])").findAll(flat)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .filter { it in 1..MAX_LEVEL }
            .toList()
        if (tokens.isEmpty()) return null
        // 단독 정수가 하나면 그것, 여러 개면 가장 큰 값(보통 스테퍼 숫자가 가장 큼)
        return tokens.maxOrNull()
    }

    fun formatPower(value: Double?): String {
        if (value == null) return "?"
        val v = value
        return when {
            v >= 1e12 -> String.format(Locale.US, "%.2fT", v / 1e12)
            v >= 1e9 -> String.format(Locale.US, "%.2fG", v / 1e9)
            v >= 1e6 -> String.format(Locale.US, "%.2fM", v / 1e6)
            v >= 1e3 -> String.format(Locale.US, "%.2fK", v / 1e3)
            else -> String.format(Locale.US, "%.0f", v)
        }
    }

    // ---------------------------------------------------------------------
    // 다음 목표 레벨 계산 (5레벨 단위 → 1레벨 미세조정, 최대 140)
    // ---------------------------------------------------------------------

    /**
     * 한 쿠키의 다음 행동을 정한다.
     *
     *  - 1위(prevRankAtk == null): 상한이 없으므로 최대 레벨(140)까지 한 번에 올린다.
     *  - 그 밖: 지금 공격력이 이전 순위 공격력보다 낮으면(좋음)
     *      · 5레벨 단위: min(140, 현재+5) 까지 올린다 (delta = target - current)
     *      · 1레벨 미세조정: 현재+1 로 한 레벨만 올린다
     *    지금 공격력이 이전 순위 이상이면(오버슈트)
     *      · 5레벨 단위에서 넘었고 lastGoodLevel 이 있으면 → RESET_TO_FINE(lastGoodLevel)
     *      · 1레벨 미세조정에서 넘었고 lastGoodLevel 이 있으면 → RESET_FINAL(lastGoodLevel)
     *      · Lv.1 에서도 이전 순위 이상이면 → DONE(1) (더 낮출 수 없음)
     *
     *  lastGoodLevel: 지금까지 "이전 순위 공격력 미만"이었던 마지막 레벨 (0 = 없음)
     *  stepSize: 5(기본) 또는 1(미세조정)
     */
    fun planStep(
        currentLevel: Int,
        currentAtk: Double?,
        prevRankAtk: Double?,
        lastGoodLevel: Int = 0,
        stepSize: Int = STEP_COARSE,
        maxLevel: Int = MAX_LEVEL
    ): StepPlan {
        val cap = maxLevel.coerceIn(1, MAX_LEVEL)
        val cur = currentLevel.coerceIn(1, cap)
        if (prevRankAtk == null) {
            if (cur >= cap) {
                return StepPlan(StepAction.DONE, 0, cur, 0, cur, "1위 · 최대 레벨($cap) 도달")
            }
            val delta = cap - cur
            return StepPlan(StepAction.RAISE, delta, cap, STEP_COARSE, 0, "1위 · 최대 레벨($cap)까지 " + delta + "레벨")
        }
        if (currentAtk == null) {
            return StepPlan(StepAction.UNREADABLE, 0, cur, stepSize, 0, "공격력을 읽지 못함")
        }
        val below = currentAtk < prevRankAtk
        val fine = stepSize <= STEP_FINE
        if (fine) {
            if (below) {
                if (cur >= cap) {
                    return StepPlan(StepAction.DONE, 0, cur, 0, cur, "최대 레벨($cap)에서도 이전 순위 미만")
                }
                val target = cur + 1
                return StepPlan(StepAction.RAISE, 1, target, STEP_FINE, 0, "1레벨 미세조정 ($cur→$target)")
            }
            if (lastGoodLevel >= 1 && lastGoodLevel < cur) {
                return StepPlan(
                    StepAction.RESET_FINAL, 0, lastGoodLevel, 0, lastGoodLevel,
                    "미세조정 확정 · " + lastGoodLevel + "레벨"
                )
            }
            if (cur <= 1) {
                return StepPlan(StepAction.DONE, 0, 1, 0, 1, "Lv.1에서도 이전 순위 이상 · 1레벨 유지")
            }
            val fallback = if (lastGoodLevel >= 1) lastGoodLevel else 1
            return StepPlan(
                StepAction.RESET_FINAL, 0, fallback, 0, fallback,
                "미세조정 확정 · " + fallback + "레벨"
            )
        }
        if (below) {
            val next = minOf(cap, cur + STEP_COARSE)
            if (next <= cur) {
                return StepPlan(StepAction.DONE, 0, cur, 0, cur, "최대 레벨($cap)에서도 이전 순위 미만")
            }
            return StepPlan(StepAction.RAISE, next - cur, next, STEP_COARSE, 0, "5레벨 상승 ($cur→$next)")
        }
        if (lastGoodLevel >= 1 && lastGoodLevel < cur) {
            return StepPlan(
                StepAction.RESET_TO_FINE, 0, lastGoodLevel, STEP_FINE, 0,
                "오버슈트 → " + lastGoodLevel + "레벨로 되돌린 뒤 1레벨씩 미세조정"
            )
        }
        if (cur <= 1) {
            return StepPlan(StepAction.DONE, 0, 1, 0, 1, "Lv.1에서도 이전 순위 이상 · 1레벨 유지")
        }
        return StepPlan(StepAction.RESET_TO_FINE, 0, 1, STEP_FINE, 0, "오버슈트 → Lv.1부터 1레벨씩")
    }

    // ---------------------------------------------------------------------
    // 백업 스냅샷 JSON (쿠키이름 → 원래레벨)
    // ---------------------------------------------------------------------

    fun encodeBackup(backup: Map<String, Int>): String {
        val sb = StringBuilder("{")
        var first = true
        for ((k, v) in backup) {
            if (k.isEmpty()) continue
            if (!first) sb.append(',')
            first = false
            sb.append('"').append(escapeJson(k)).append("\":").append(v.coerceIn(1, MAX_LEVEL))
        }
        sb.append('}')
        return sb.toString()
    }

    private fun escapeJson(s: String): String {
        val sb = StringBuilder()
        for (ch in s) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) sb.append(String.format(Locale.US, "\\u%04x", ch.code)) else sb.append(ch)
            }
        }
        return sb.toString()
    }

    /** encodeBackup 으로 만든 JSON 문자열을 Map 으로 되돌린다. 깨진 값은 건너뛴다. */
    fun decodeBackup(json: String): Map<String, Int> {
        val out = LinkedHashMap<String, Int>()
        if (json.isBlank()) return out
        var i = 0
        val n = json.length
        while (i < n) {
            while (i < n && json[i] != '"') i++
            if (i >= n) break
            i++
            val key = StringBuilder()
            while (i < n && json[i] != '"') {
                if (json[i] == '\\' && i + 1 < n) {
                    i++
                    when (json[i]) {
                        'n' -> key.append('\n')
                        'r' -> key.append('\r')
                        't' -> key.append('\t')
                        'u' -> {
                            if (i + 4 < n) {
                                val code = json.substring(i + 1, i + 5).toIntOrNull(16)
                                if (code != null) {
                                    key.append(code.toChar())
                                    i += 4
                                }
                            }
                        }
                        else -> key.append(json[i])
                    }
                } else {
                    key.append(json[i])
                }
                i++
            }
            i++ // 닫는 따옴표
            while (i < n && (json[i] == ':' || json[i] == ' ' || json[i] == ',' || json[i] == '\n' ||
                    json[i] == '\r' || json[i] == '\t')) {
                i++
            }
            val start = i
            if (i < n && json[i] == '-') i++
            while (i < n && json[i].isDigit()) i++
            val num = json.substring(start, i).toIntOrNull()
            if (key.isNotEmpty() && num != null && num in 1..MAX_LEVEL) {
                out[key.toString()] = num
            }
        }
        return out
    }

    fun isValidBackup(backup: Map<String, Int>): Boolean =
        backup.isNotEmpty() && backup.values.all { it in 1..MAX_LEVEL }

    /** 백업에서 이 OCR 이름의 원래 레벨을 찾는다 (공식 이름 우선, 없으면 정규화 이름 비교). */
    fun backupLevelFor(backup: Map<String, Int>, ocrName: String): Int? {
        val entry = matchCookie(ocrName)
        if (entry != null) {
            val exact = backup[entry.name]
            if (exact != null) return exact
        }
        val cleaned = cleanRawName(ocrName)
        backup[cleaned]?.let { return it }
        val norm = normalizeName(cleaned)
        if (norm.isEmpty()) return null
        for ((k, v) in backup) {
            if (normalizeName(k) == norm) return v
        }
        return null
    }

    // ---------------------------------------------------------------------
    // 이름 중복(같은 쿠키 다시 등장) 판단 (v7.2)
    //  - v7.1 까지는 이미 본 이름이 한 번이라도 나오면 즉시 백업/복구를 끝냈다.
    //    그래서 52번째 쿠키에서 OCR 이 한 번 흔들리거나 > 화살표 탭이 한 번 씹혀도
    //    "51마리 백업 완료"로 끝나 버렸다.
    //  - v7.2:
    //      · 같은 이름이 "연속"으로 나오면 > 를 다시 눌러 보고, 3회 연속이면 마지막 쿠키로 본다.
    //      · 다른 이름이 이미 본 이름으로 다시 나오면(한 바퀴 돈 경우) 2회까지 > 재시도 뒤 종료.
    //  - 짧은 이름(정규화 후 2자 이하: 케인·폼니·잭스·갱글·주블)은 OCR 오독 가능성이 커서
    //    로그에 따로 표시한다.
    // ---------------------------------------------------------------------
    const val DUP_STREAK_MAX = 3
    const val DUP_OTHER_MAX = 2

    enum class BackupDupAction { NEW, RETRY_NEXT, FINISH }

    data class BackupDupDecision(
        val action: BackupDupAction,
        val reason: String,
        val dupStreak: Int,
        val dupOther: Int
    )

    /**
     * 이름 하나를 방문한 뒤 어떻게 할지 정한다.
     *  - visited == false → NEW (새 쿠키)
     *  - visited && isConsecutive → 같은 이름 연속 횟수를 늘리고, 3회면 FINISH
     *  - visited && !isConsecutive → 다른 중복 횟수를 늘리고, 2회면 FINISH
     */
    fun decideBackupVisit(visited: Boolean, isConsecutive: Boolean, dupStreak: Int, dupOther: Int): BackupDupDecision {
        if (!visited) return BackupDupDecision(BackupDupAction.NEW, "새 쿠키", 0, 0)
        if (isConsecutive) {
            val s = dupStreak + 1
            if (s >= DUP_STREAK_MAX) {
                return BackupDupDecision(
                    BackupDupAction.FINISH,
                    "같은 이름 연속 " + s + "회 → 마지막 쿠키로 판단",
                    s,
                    dupOther
                )
            }
            return BackupDupDecision(
                BackupDupAction.RETRY_NEXT,
                "> 다시 시도 (같은 이름 연속 " + s + "/" + DUP_STREAK_MAX + ")",
                s,
                dupOther
            )
        }
        val o = dupOther + 1
        if (o >= DUP_OTHER_MAX) {
            return BackupDupDecision(
                BackupDupAction.FINISH,
                "이미 본 다른 이름 " + o + "회 → 목록 한 바퀴 돈 것으로 판단",
                dupStreak,
                o
            )
        }
        return BackupDupDecision(
            BackupDupAction.RETRY_NEXT,
            "> 다시 시도 (다른 중복 " + o + "/" + DUP_OTHER_MAX + ")",
            dupStreak,
            o
        )
    }

    /** 정규화한 이름이 짧아 OCR 오독·충돌 위험이 큰가? (2자 이하) */
    fun isShortNorm(norm: String): Boolean = norm.isNotEmpty() && norm.length <= 2

    // ---------------------------------------------------------------------
    // 크럼블 던전 · 레벨 초기화 팝업
    // ---------------------------------------------------------------------

    /**
     * OCR 글자로 크럼블 던전 화면을 분류한다.
     *  - RESULT: "BATTLE OVER!" / "최종 점수" 결과 화면
     *  - ENTRY: "도전하기" + ("/5" 또는 "프리셋 설정" 또는 "출전합니다") 입장 화면
     *  - MENU: "크럼블 던전" 이 보이고 "도전하기" 는 없는 던전 선택 화면
     *  - OTHER: 전투 화면 등 나머지
     */
    fun classifyDungeon(text: String): DungeonScreen {
        val flat = flatten(text)
        val up = flat.uppercase(Locale.ROOT)
        if (up.contains("BATTLEOVER") || flat.contains("최종점수")) return DungeonScreen.RESULT
        if (flat.contains("도전하기") &&
            (flat.contains("/5") || flat.contains("프리셋설정") || flat.contains("출전합니다"))
        ) {
            return DungeonScreen.ENTRY
        }
        if (flat.contains("크럼블던전") && !flat.contains("도전하기")) {
            if (flat.contains("일일던전") || flat.contains("도전던전") || flat.contains("아레나") ||
                flat.contains("5/5")
            ) {
                return DungeonScreen.MENU
            }
        }
        return DungeonScreen.OTHER
    }

    /** "도전하기 5/5" · "4/5" · "0/5" → 남은 열쇠 수 (0..5). 못 읽으면 null. */
    fun parseDungeonKeys(text: String): Int? {
        val flat = flatten(text)
        if (flat.isEmpty()) return null
        val m = Regex("(\\d{1,2})/(\\d{1,2})").find(flat) ?: return null
        val cur = m.groupValues[1].toIntOrNull() ?: return null
        val max = m.groupValues[2].toIntOrNull() ?: return null
        if (max <= 0 || max > 9 || cur > max) return null
        return cur
    }

    fun isDungeonKeysEmpty(keys: Int?): Boolean = keys != null && keys <= 0

    /** 레벨 초기화 확인 팝업 글자인가? ("쿠키 레벨 초기화" / "레벨을 1로 되돌리고 ... 경험치") */
    fun isResetPopupText(text: String): Boolean {
        val flat = flatten(text)
        if (flat.isEmpty()) return false
        if (flat.contains("쿠키레벨초기화")) return true
        if (flat.contains("레벨을1로") && flat.contains("경험치")) return true
        if (flat.contains("레벨초기화") && flat.contains("초기화")) return true
        return false
    }
}
