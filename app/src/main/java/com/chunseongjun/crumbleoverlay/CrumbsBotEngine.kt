package com.chunseongjun.crumbleoverlay

import java.util.Locale

/**
 * 부스러기 쟁탈전 밤새 풀자동(v4)의 순수 판단 로직.
 * 화면 OCR 이 읽어 온 글자만 받아서 "지금 어떤 화면인지 / 공격할지 / 교체할지"를 정한다.
 * Android API 에 의존하지 않아 verify.py 에서 같은 규칙을 미러로 검증할 수 있다.
 */
object CrumbsBotEngine {

    // 포탈 등급: C < U < R < SR < SSR  (숫자가 클수록 좋음)
    const val TIER_C = 1
    const val TIER_U = 2
    const val TIER_R = 3
    const val TIER_SR = 4
    const val TIER_SSR = 5

    // 강한 상대 공격 기준(시간) 선택 목록. 0 = "공격 안 함"(나보다 셀 때는 절대 공격하지 않음)
    val STRONG_HOUR_CHOICES = intArrayOf(4, 6, 8, 0)
    const val STRONG_HOUR_NEVER = 0
    const val DEFAULT_STRONG_HOURS = 4

    /** 지금 화면 종류 */
    enum class Screen {
        MAP,            // 의뢰 지도 (아무 패널/팝업 없음)
        PREP,           // 공격 준비 패널 (공격하기 / 누적 보상 / 상대·내 투력)
        HIRE,           // 곰젤리 고용실 모달
        LOCKED_PANEL,   // 봉인 포탈 패널 (봉인 풀기)
        UNLOCK_POPUP,   // 봉인 해제 팝업 (남은 봉인 게이지)
        PORTAL_PANEL,   // 내 포탈 패널 (보상 받기 / 정령 포기)
        SUCCESS_PANEL,  // 포탈 공격 성공! (지금 점령 중인 포탈 vs 새로 얻은 포탈)
        CONFIRM_POPUP,  // 넘어갈까요? / 교체할까요? 확인 팝업
        REWARD_POPUP,   // 보상 획득! 팝업
        COLLECT_POPUP,  // 채굴 성공! 팝업 (v3 수거)
        AUTO_MODAL,     // 자동 진행 설정 (정찰 보내기)
        BATTLE_RESULT,  // WIN / LOSE / 화면을 탭하세요
        OTHER
    }

    data class PortalInfo(val tier: Int, val level: Int, val remainPct: Int)
    data class CardInfo(val tier: Int, val level: Int, val remainPct: Int, val hourly: Int?)

    private val WS = Regex("\\s+")

    /** 공백을 모두 지운 글자 (한국어 OCR 줄바꿈/띄어쓰기 흔들림 방지) */
    fun flatten(text: String): String = text.replace(WS, "")

    fun containsAny(text: String, vararg keywords: String): Boolean {
        val flat = flatten(text)
        for (k in keywords) {
            if (k.isNotEmpty() && flat.contains(k)) return true
        }
        return false
    }

    /**
     * OCR 글자 전체로 화면 종류 판별.
     * 패널/팝업 뒤에 깔린 지도 글자가 섞여도 되도록 팝업·패널 표식을 먼저 본다.
     */
    fun classifyScreen(text: String): Screen {
        val flat = flatten(text)
        val up = flat.uppercase(Locale.ROOT)
        if (flat.contains("봉인해제")) return Screen.UNLOCK_POPUP
        if (flat.contains("곰젤리고용실") || flat.contains("최대고용수")) return Screen.HIRE
        if (flat.contains("포탈공격성공") || flat.contains("새로얻은포탈")) return Screen.SUCCESS_PANEL
        if (flat.contains("넘어갈까요") || flat.contains("정령되지않으며") ||
            (flat.contains("교체") && (flat.contains("할까요") || flat.contains("하시겠")))
        ) return Screen.CONFIRM_POPUP
        if (flat.contains("보상획득")) return Screen.REWARD_POPUP
        if (flat.contains("채굴성공")) return Screen.COLLECT_POPUP
        // v7.8: 실기기 LD플레이어 스크린샷(2026-12-20 22:57) — 정찰을 막 보낸 뒤(정찰 4/4) 자동 진행 설정 모달에
        //   "모든 정찰 슬롯이 사용중입니다. 정찰이 끝나면 다시 보낼 수 있어요." 만 크게 보인다.
        //   제목 글자를 놓쳐도 '사용중입니다' 문구로 AUTO_MODAL 임을 알아본다.
        if (flat.contains("자동진행설정") || flat.contains("아르바이트정찰") || flat.contains("알바정찰") ||
            flat.contains("모든정찰슬롯") || flat.contains("정찰슬롯이사용중") || flat.contains("사용중입니다")
        ) {
            return Screen.AUTO_MODAL
        }
        if (flat.contains("공격하기") || flat.contains("공격성공보상") || flat.contains("누적보상")) {
            return Screen.PREP
        }
        if (flat.contains("봉인풀기") || flat.contains("봉인포탈")) return Screen.LOCKED_PANEL
        if (flat.contains("보상받기") || flat.contains("정령포기")) return Screen.PORTAL_PANEL
        if (up.contains("WIN") || up.contains("LOSE") || flat.contains("화면을탭하세요") ||
            flat.contains("패배")
        ) return Screen.BATTLE_RESULT
        // 의뢰 지도 (v7.1 · 실기기 확인 반영)
        //   실제 폰 스크린샷에서는 맨 위 "부스러기 쟁탈전" 이 굵은 장식 글씨라 OCR 이 이 줄을 놓치거나
        //   잘못 읽을 때가 있다. 그래서 지도에만 있는 글자(하단 HUD "내 점령 포탈 · 정찰 현황 · 갱신 가능",
        //   아래 버튼 줄 "사무실 · 교환소 · 랜드마크 · 의뢰 지도", 지도 배지 "정찰 완료 · 공격 가능")로도
        //   의뢰 지도임을 알아본다. (다른 화면 표식은 위에서 모두 먼저 걸러진 뒤에 온다)
        val mapHud = flat.contains("내점령") || flat.contains("정찰현황") || flat.contains("랜드마크") ||
            flat.contains("사무실") || flat.contains("교환소") || flat.contains("갱신가능") ||
            flat.contains("정찰완료") || flat.contains("공격가능") ||
            // v7.5: 상단 제목이 접힌 오버레이 알약('이면 2단 · CP 인식 중…')에 가려도
            //   지역 이름('3급지 여유로운 소도시') 글자로 넉넉히 의뢰 지도임을 알아본다
            flat.contains("급지") || flat.contains("여유")
        if (flat.contains("부스러기") && (flat.contains("의뢰지도") || flat.contains("쟁탈전"))) {
            return Screen.MAP
        }
        if (flat.contains("쟁탈전") && mapHud) return Screen.MAP
        if (flat.contains("의뢰지도") && mapHud) return Screen.MAP
        if (flat.contains("내점령포탈") && flat.contains("정찰현황")) return Screen.MAP
        // v7.5: 상단 제목이 접힌 오버레이 알약('이면 2단 · CP 인식 중…')에 가려도
        //   지역 이름(3급지/여유) · 갱신 가능 · 내 점령 · 정찰 현황 글자만으로 의뢰 지도임을 넉넉히 알아본다
        if (flat.contains("급지") || flat.contains("여유") || flat.contains("갱신가능") ||
            flat.contains("내점령") || flat.contains("정찰현황")) return Screen.MAP
        return Screen.OTHER
    }

    // ---------------------------------------------------------------------
    // 숫자·등급 읽기
    // ---------------------------------------------------------------------

    private fun unitMultiplier(unit: Char): Double = when (unit) {
        'K' -> 1e3
        'M' -> 1e6
        'B', 'G' -> 1e9
        'T' -> 1e12
        'P' -> 1e15
        'E' -> 1e18
        else -> 1.0
    }

    /**
     * "289.19M", "101.02M", "1.2B", "350K", "12,345" 같은 투력 글자 → 숫자.
     * 상대/내 투력 박스에는 "P 882" 처럼 작은 포인트 숫자도 함께 있으므로
     * 단위가 붙은 값 중 가장 큰 것을 고른다. 단위가 하나도 없으면 큰 순수 숫자(4자리 이상)만 받는다.
     */
    fun parsePower(text: String): Double? {
        if (text.isBlank()) return null
        val up = text.uppercase(Locale.ROOT)
        val joined = up.replace(Regex("(\\d)\\s+([KMBTGPE])"), "$1$2")
        val withUnit = Regex("(\\d{1,4}(?:[.,]\\d{1,3})?)\\s*([KMBTGPE])").findAll(joined).mapNotNull { m ->
            val raw = m.groupValues[1].replace(',', '.')
            val num = raw.toDoubleOrNull() ?: return@mapNotNull null
            val mult = unitMultiplier(m.groupValues[2][0])
            if (mult <= 1.0) null else num * mult
        }.toList()
        if (withUnit.isNotEmpty()) return withUnit.maxOrNull()
        val plain = Regex("(\\d{1,3}(?:,\\d{3})+|\\d{4,})").findAll(joined).mapNotNull { m ->
            m.groupValues[1].replace(",", "").toDoubleOrNull()
        }.toList()
        return plain.maxOrNull()
    }

    /** "1시간 누적 보상" → 1.0 (시간). "30분 누적"은 0.5. 시간 글자가 없으면 null (= 공격 안 함) */
    fun parseAccumulatedHours(text: String): Double? {
        val flat = flatten(text).uppercase(Locale.ROOT)
        // v7.5: "4시간 20분 누적" 처럼 분까지 붙은 표기 → 4.33시간
        Regex("(\\d{1,2})시간(\\d{1,2})분누적").find(flat)?.let { hm ->
            val h = hm.groupValues[1].toDoubleOrNull()
            val mm = hm.groupValues[2].toDoubleOrNull()
            if (h != null && mm != null) return h + mm / 60.0
        }
        Regex("누적[^0-9]{0,4}(\\d{1,2})시간(\\d{1,2})분").find(flat)?.let { hm ->
            val h = hm.groupValues[1].toDoubleOrNull()
            val mm = hm.groupValues[2].toDoubleOrNull()
            if (h != null && mm != null) return h + mm / 60.0
        }
        val m = Regex("(\\d{1,2})시간누적").find(flat) ?: Regex("누적[^0-9]{0,4}(\\d{1,2})시간").find(flat)
        if (m != null) {
            val h = m.groupValues[1].toDoubleOrNull()
            if (h != null) return h
        }
        val mm = Regex("(\\d{1,3})분누적").find(flat)
        if (mm != null) {
            val v = mm.groupValues[1].toDoubleOrNull() ?: return null
            return v / 60.0
        }
        return null
    }

    fun parsePercent(text: String): Int? {
        val m = Regex("(\\d{1,3})\\s*%").find(text) ?: return null
        val v = m.groupValues[1].toIntOrNull() ?: return null
        return v.coerceIn(0, 100)
    }

    fun parseLevel(text: String): Int? {
        val m = Regex("[Ll]\\s*[Vv]\\.?\\s*(\\d{1,2})").find(text) ?: return null
        return m.groupValues[1].toIntOrNull()
    }

    fun tierOf(token: String): Int? = when (token.uppercase(Locale.ROOT)) {
        "SSR" -> TIER_SSR
        "SR" -> TIER_SR
        "R" -> TIER_R
        "U" -> TIER_U
        "C" -> TIER_C
        else -> null
    }

    /**
     * 카드/슬롯 OCR 글자에서 등급(C/U/R/SR/SSR) 찾기.
     * "Lv" 앞쪽 글자(등급 배지 자리)를 먼저 보고, 없으면 전체에서 SSR→SR→R→U→C 순으로 찾는다.
     */
    fun parseTier(text: String): Int? {
        val up = flatten(text).uppercase(Locale.ROOT)
        val lvAt = up.indexOf("LV")
        val head = if (lvAt >= 0) up.substring(0, lvAt) else up
        for (token in listOf("SSR", "SR", "R", "U", "C")) {
            if (head.contains(token)) return tierOf(token)
        }
        for (token in listOf("SSR", "SR", "R", "U", "C")) {
            if (up.contains(token)) return tierOf(token)
        }
        return null
    }

    /**
     * 시간당 보상 숫자 ("187" / "188(+1)") 읽기.
     * 아래 "P 40" / "30(-10)" 줄(포인트)은 건너뛴다.
     */
    fun parseHourlyReward(text: String): Int? {
        if (text.isBlank()) return null
        val flat = flatten(text)
        // 증감 표시가 붙은 줄: "188(+1)" → 188
        val withDelta = Regex("(\\d[\\d,]*)\\([+-]?\\d+\\)").find(flat)
        if (withDelta != null) {
            return withDelta.groupValues[1].replace(",", "").toIntOrNull()
        }
        for (rawLine in text.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            // "P 40" 처럼 P 포인트 줄은 보상 숫자가 아니다
            if (Regex("^[PpⓅ]\\s*\\d").containsMatchIn(line)) continue
            if (Regex("[Ll][Vv]").containsMatchIn(line)) continue
            if (line.contains("%")) continue
            val m = Regex("(\\d[\\d,]*)").find(line) ?: continue
            val v = m.groupValues[1].replace(",", "").toIntOrNull()
            if (v != null) return v
        }
        return null
    }

    /** 카드 위 칸(등급·Lv·남은 보상량) + 아래 칸(시간당 보상) OCR → CardInfo */
    fun parseCard(topText: String, midText: String): CardInfo? {
        val tier = parseTier(topText) ?: return null
        val level = parseLevel(topText) ?: 0
        val pct = parsePercent(topText) ?: return null
        val hourly = parseHourlyReward(midText)
        return CardInfo(tier, level, pct, hourly)
    }

    /**
     * "점령 중인 포탈 4/4" 줄의 슬롯 4개 읽기.
     * "R Lv.16 50% U Lv.17 88% U Lv.16 92% SSR Lv.20 17%" → [PortalInfo x4]
     */
    fun parseSlots(text: String): List<PortalInfo> {
        if (text.isBlank()) return emptyList()
        val flat = flatten(text)
        val strict = Regex("(SSR|SR|R|U|C)[^0-9]{0,8}?L[Vv]\\.?(\\d{1,2})[^0-9%]{0,12}?(\\d{1,3})%")
        val out = ArrayList<PortalInfo>()
        for (m in strict.findAll(flat)) {
            val tier = tierOf(m.groupValues[1]) ?: continue
            val level = m.groupValues[2].toIntOrNull() ?: continue
            val pct = m.groupValues[3].toIntOrNull()?.coerceIn(0, 100) ?: continue
            out.add(PortalInfo(tier, level, pct))
        }
        if (out.size >= 4) return out.take(4)
        // 보조: OCR 이 배지들 → Lv들 → %들 순서로 따로 읽었을 때
        val tiers = Regex("SSR|SR|R|U|C").findAll(flat).mapNotNull { tierOf(it.value) }.toList()
        val levels = Regex("L[Vv]\\.?(\\d{1,2})").findAll(flat).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
        val pcts = Regex("(\\d{1,3})%").findAll(flat).mapNotNull {
            it.groupValues[1].toIntOrNull()?.coerceIn(0, 100)
        }.toList()
        val n = minOf(tiers.size, levels.size, pcts.size)
        if (n >= 4) return (0 until 4).map { PortalInfo(tiers[it], levels[it], pcts[it]) }
        return out
    }

    /** 4개 슬롯 중 가장 약한 슬롯(등급 낮음 → 남은 보상 % 낮음 → 레벨 낮음 순). 0부터 시작하는 인덱스. */
    fun weakestSlotIndex(slots: List<PortalInfo>): Int? {
        if (slots.isEmpty()) return null
        var best = 0
        for (i in slots.indices) {
            val a = slots[i]
            val b = slots[best]
            val worse = when {
                a.tier != b.tier -> a.tier < b.tier
                a.remainPct != b.remainPct -> a.remainPct < b.remainPct
                a.level != b.level -> a.level < b.level
                else -> false
            }
            if (worse) best = i
        }
        return best
    }

    fun slotMatchesCard(slot: PortalInfo, card: CardInfo): Boolean =
        slot.tier == card.tier && slot.level == card.level && slot.remainPct == card.remainPct

    // ---------------------------------------------------------------------
    // 공격 / 교체 판단
    // ---------------------------------------------------------------------

    /**
     * 공격할지 정한다.
     *  - 누적 보상 시간 글자가 없으면(hours == null) → 절대 공격하지 않는다.
     *  - 내 투력 >= 상대 투력 → 공격.
     *  - 상대가 더 셀 때 → 누적 시간이 기준(minStrongHours) 이상일 때만 공격.
     *    (기준 0 = "공격 안 함" → 상대가 더 세면 공격하지 않음)
     */
    fun shouldAttack(myPower: Double?, enemyPower: Double?, hours: Double?, minStrongHours: Int): Boolean {
        if (hours == null) return false
        if (myPower == null || enemyPower == null) return false
        if (myPower >= enemyPower) return true
        if (minStrongHours <= STRONG_HOUR_NEVER) return false
        return hours >= minStrongHours
    }

    /**
     * "포탈 공격 성공!" 에서 새 포탈로 교체할지.
     * 엄격히 더 좋을 때만 교체: 등급 높음 → 같은 등급에서 시간당 보상 높음 → 같으면 남은 보상 % 높음.
     * 시간당 보상을 못 읽었을 때는 남은 보상 % 가 더 높을 때만 교체하고(같으면 넘어가기),
     * 한쪽만 시간당 보상을 읽었으면 비교할 수 없으므로 넘어가기.
     */
    fun shouldReplace(newPortal: CardInfo, current: CardInfo): Boolean {
        if (newPortal.tier != current.tier) return newPortal.tier > current.tier
        val nh = newPortal.hourly
        val ch = current.hourly
        if (nh != null && ch != null) {
            if (nh != ch) return nh > ch
            return newPortal.remainPct > current.remainPct
        }
        if (newPortal.hourly == null && current.hourly == null) {
            return newPortal.remainPct > current.remainPct
        }
        return false
    }

    // ---------------------------------------------------------------------
    // 지도 HUD 읽기
    // ---------------------------------------------------------------------

    /** OCR 숫자 토큰 → 정수. O/o/Q/D → 0, I/l/| → 1 보정 (v7.4: 큰 노란 '0' 을 O 로 읽는 경우) */
    private fun digitToken(tok: String): Int? {
        if (tok.isEmpty()) return null
        val sb = StringBuilder()
        for (ch in tok) {
            when (ch) {
                'O', 'o', 'Q', 'D' -> sb.append('0')
                'I', 'l', '|' -> sb.append('1')
                else -> if (ch.isDigit()) sb.append(ch) else return null
            }
        }
        return sb.toString().toIntOrNull()
    }

    /**
     * "정찰 현황 1/4" → 1. 못 읽으면 null
     * v7.4: 실기기 로그(`정찰=?/4`) 대응 — ① '0/4' 의 0 을 O/o/Q/D 로 읽어도 숫자로 보정,
     *   ② '정찰' 글자를 놓치고 '현황 0/4' 만 읽혀도 인정, ③ '정찰 완료!' 배지 글자가 앞에 섞여도 무시.
     * v7.5: '/' 가 빠진 '정찰 현황 O4 · 04 · I4 · 14 · 24 · 34 · 44' 와
     *   숫자가 잘린 '정찰 현황 O' 까지 안전하게 읽는다 ((?<!\d) 가드 — 큰 숫자의 일부를 0 으로 보지 않는다).
     */
    fun parseScoutCount(text: String): Int? {
        if (text.isBlank()) return null
        val flat = flatten(text)
        val tok = "[0-9OoQDIl|]"
        val num = "($tok{1,2})/($tok{1,2})"
        val m = Regex("정찰[^0-9OoQDIl|]{0,6}?" + num).find(flat)
            ?: Regex("현황[^0-9OoQDIl|]{0,6}?" + num).find(flat)
        if (m != null) {
            val cur = digitToken(m.groupValues[1])
            val max = digitToken(m.groupValues[2])
            if (cur != null && max != null) return if (max > 0) cur.coerceIn(0, max) else cur
        }
        // v7.5: '/' 가 빠진 '정찰 현황 O4' · '04' · 'I4' · '14' · '24' · '34' · '44'
        //   (?<!\d 가드) 앞 글자가 숫자가 아니여야 — 큰 숫자의 끝자리를 새 숫자로 보지 않는다
        val noSlash = Regex("(?:정찰)?현황[^0-9OoQDIl|]{0,6}?(?<![0-9OoQDIl|])($tok)\\s*4").find(flat)
        if (noSlash != null) {
            val cur = digitToken(noSlash.groupValues[1])
            if (cur != null && cur in 0..4) return cur
        }
        // v7.5: '정찰 현황 O' — '4' 가 잘려 숫자가 'O'(=0) 하나만 남은 경우 0/4 로 추정
        val single = Regex("(?:정찰)?현황[^0-9OoQDIl|]{0,6}?(?<![0-9OoQDIl|])($tok)(?![0-9OoQDIl|])").find(flat)
        if (single != null) {
            val v = digitToken(single.groupValues[1])
            if (v != null && v in 0..4) return v
        }
        return null
    }

    /** 왼쪽 아래 갱신 타이머가 "지금 갱신 가능" 상태인가? ("11시간 28분 10초 후 갱신 가능" 이면 false) */
    fun isMapRefreshReady(text: String): Boolean {
        val flat = flatten(text)
        if (!flat.contains("갱신")) return false
        if (flat.contains("후")) return false
        if (Regex("\\d+\\s*(초|분|시간)").containsMatchIn(text)) return false
        return flat.contains("가능") || flat.contains("갱신")
    }

    /** 공격 가능 배지 OCR 글자가 "공격 가능!" 인가? ("점령 완료!" / "정령 완료!" 는 false) */
    fun isAttackableBadgeText(text: String): Boolean {
        val flat = flatten(text)
        if (flat.contains("완료")) return false
        return flat.contains("공격") || flat.contains("가능")
    }

    /**
     * v7.4: "정찰 완료!" 배지 OCR 글자인가?
     *  - 상대 포탈 위 작은 주황 배지 (쟁탈전 공격 대상) 와 갈색 다이아 큰 주황 알약 (아르바이트) 둘 다
     *  - 내 포탈의 "점령 완료!" · "정령 완료!" 는 제외
     */
    fun isScoutDoneBadgeText(text: String): Boolean {
        val flat = flatten(text)
        if (flat.isEmpty()) return false
        if (flat.contains("점령") || flat.contains("정령")) return false
        if (flat.contains("정찰")) return true
        return flat.contains("완료")
    }

    /**
     * v7.8: 자동 진행 설정 모달이 "모든 정찰 슬롯이 사용중입니다" 상태인가?
     *  - LD플레이어 실기기 스크린샷(2026-12-20 22:57): 정찰 4/4 를 막 보낸 직후 모달 양쪽 칸에
     *    "모든 정찰 슬롯이 사용중입니다. 정찰이 끝나면 다시 보낼 수 있어요." 가 뜨고 보내기 버튼이 비활성.
     *  - 이 상태에서 보내기를 눌러도 아무 일도 없으므로 6시 X 로 닫고 "정찰 진행 중"으로 기다린다.
     */
    fun isAutoModalScoutBusy(text: String): Boolean {
        val flat = flatten(text)
        if (flat.isEmpty()) return false
        if (flat.contains("모든정찰슬롯이사용중")) return true
        if (flat.contains("정찰슬롯이사용중")) return true
        if (flat.contains("정찰이끝나면") && flat.contains("사용중")) return true
        return flat.contains("사용중입니다") && flat.contains("정찰")
    }

    /**
     * v7.8: 지도 OCR 글자에 "정찰 진행 중" 표시(사용중 · 남은 시간 M:SS 타이머)가 있는가?
     *  - 실기기 LD플레이어 스크린샷(22:57): 지도 위 갈색 다이아 4곳에 초록색 "⏱ 9:44 · 6:12 · 5:25 · 5:0x" 알약.
     *  - "17:55:18" 같은 시:분:초 표시는 M:SS 타이머로 보지 않는다.
     */
    fun hasScoutInProgressHint(text: String): Boolean {
        if (text.isBlank()) return false
        val flat = flatten(text)
        if (flat.contains("사용중") || flat.contains("정찰중")) return true
        return Regex("(?<![0-9:])([0-9]{1,2}):([0-9]{1,2})(?![0-9:])").containsMatchIn(text)
    }

    // ---------------------------------------------------------------------
    // "공격 가능!" 배지 후보 검사 (v7.2)
    //  - 실기기(S23 Ultra · 955×2048 스크린샷) 실측:
    //      공격 가능 배지 52×20 ~ 59×24 px = 폭 0.055~0.062W · 높이 0.021~0.025W · 비율 2.4~2.8
    //      주황 채움 비율 0.42~0.54 (박스 안에 흰 글자가 빽빽해 채움이 낮음) · 흰 글자 0.03~0.10
    //      정찰 완료! 큰 노란 알약 111~175×42~45 px (폭 0.116~0.183W) 은 글자 OCR 로 걸러진다.
    //  - v7.1 의 채움 기준 0.40 은 셀 격자(1/240W)에 맞춰 상자를 부풀리면 0.39 로 떨어져
    //    진짜 배지가 탈락했다. v7.2 는 픽셀 경계로 상자를 다시 좁히고 기준을 0.30 으로 낮춘다.
    // ---------------------------------------------------------------------
    const val BADGE_MIN_W = 0.035
    const val BADGE_MAX_W = 0.135
    const val BADGE_MIN_H = 0.014
    const val BADGE_MAX_H = 0.046
    const val BADGE_MIN_ASPECT = 1.8
    const val BADGE_MAX_ASPECT = 5.5
    const val BADGE_MIN_FILL = 0.30
    const val BADGE_MIN_CREAM = 0.012

    /** 배지 후보 상자가 기준을 통과하면 빈 문자열, 아니면 탈락 사유 한 단어. */
    fun badgeRejectReason(bw: Int, bh: Int, w: Int, fill: Double, cream: Double): String {
        if (w <= 0 || bw <= 0 || bh <= 0) return "크기0"
        if (bw < BADGE_MIN_W * w) return "폭작음"
        if (bw > BADGE_MAX_W * w) return "폭큼"
        if (bh < BADGE_MIN_H * w) return "높이작음"
        if (bh > BADGE_MAX_H * w) return "높이큼"
        val aspect = bw.toDouble() / bh.toDouble()
        if (aspect < BADGE_MIN_ASPECT) return "비율작음"
        if (aspect > BADGE_MAX_ASPECT) return "비율큼"
        if (fill < BADGE_MIN_FILL) return "채움부족"
        if (cream < BADGE_MIN_CREAM) return "글자부족"
        return ""
    }

    fun badgeAccepted(bw: Int, bh: Int, w: Int, fill: Double, cream: Double): Boolean =
        badgeRejectReason(bw, bh, w, fill, cream).isEmpty()

    // ---------------------------------------------------------------------
    // v7.6: 배지 바로 위 핀 영역이 "노란 곰젤리(내 포탈 · 곡괭이질 중)" 인지
    //   실기기 로그(12:59:37): 알바 배지로 잡힌 후보를 탭하니 내 포탈 상세창(PORTAL_PANEL)이 열렸다.
    //   실측(1000325850/5854/5737/5890/5898):
    //     · 남의 프사 포탈 배지 위 핀 영역 → 어두운 초상화 프레임(V<=0.42) 0.03~0.22 · 노랑(H 50~70°, S>=.55, V>=.75) 0.00~0.03
    //     · 곰젤리(내 포탈) 핀 영역 → 어두운 프레임 0.00~0.02 · 채도 높은 노랑(곰젤리·보석) 0.01~0.03
    //     · 알바 알약(갈색 다이아) 위는 빈 배경 → 노랑 0.00
    //   → 어두운 초상화 프레임이 거의 없고(dark < 0.028) 채도 높은 노랑이 보이면(lemon >= 0.003) 내 포탈로 본다.
    // ---------------------------------------------------------------------
    const val OWN_PIN_DARK_MAX = 0.028
    const val OWN_PIN_LEMON_MIN = 0.003
    const val OWN_PIN_HUE_MIN = 50.0
    const val OWN_PIN_HUE_MAX = 70.0
    const val OWN_PIN_MIN_S = 0.55
    const val OWN_PIN_MIN_V = 0.75
    const val OWN_PIN_DARK_MAX_V = 0.42

    fun isOwnMiningPin(lemonRatio: Double, darkRatio: Double): Boolean =
        darkRatio < OWN_PIN_DARK_MAX && lemonRatio >= OWN_PIN_LEMON_MIN

    // ---------------------------------------------------------------------
    // v7.6: 쟁탈전 다이아 보호 — 공격 10/10 소진 뒤의 다이아 소모 공격을 하지 않는다
    //   - PREP 티켓 0/10 → NO_TICKET · 티켓을 못 읽음 → TICKET_UNREAD (절대 ATTACK 금지)
    //   - 공격하기 버튼 근처/패널에 다이아 소모 문구 → DIAMOND_GUARD
    //   - 공격하기 탭 뒤 확인 팝업(다이아·구매·부족·충전) → 확인을 누르지 않고 닫기
    // ---------------------------------------------------------------------

    /** 패널 OCR 글자에 다이아/크리스탈 소모·구매·충전 문구가 있는가? */
    fun hasDiamondCostWarning(text: String): Boolean {
        val flat = flatten(text)
        if (flat.isEmpty()) return false
        val keys = listOf("다이아", "크리스탈", "재화부족", "재화가부족", "추가공격", "충전", "구매")
        for (k in keys) if (flat.contains(k)) return true
        return false
    }

    /** 공격하기 탭 뒤에 뜤 확인 팝업에 다이아 소모·구매·부족·충전이 보이는가? */
    fun hasDiamondConfirmPopup(text: String): Boolean {
        val flat = flatten(text)
        if (flat.isEmpty()) return false
        val keys = listOf("다이아", "구매", "부족", "충전")
        for (k in keys) if (flat.contains(k)) return true
        return false
    }

    // ---------------------------------------------------------------------
    // v7.4: 배지 두 종류 구분 (실기기 955×2048 실측: 1000325890 · 1000325898)
    //  ① 공격 대상 — 상대 포탈 위 작은 주황 배지 "공격 가능!" · "정찰 완료!"
    //       43~52 × 14~20 px = 폭 0.045~0.055W · 높이 0.015~0.021W
    //       (노란 곰돌이 핀 = 내/빈 포탈에는 배지가 아예 없어서 후보에 안 들어옴)
    //  ② 아르바이트 대상 — 갈색 다이아 오른쪽 큰 주황 알약 "정찰 완료!"
    //       110~133 × 33~47 px = 폭 0.115~0.139W · 높이 0.035~0.050W
    //  → 폭 0.080W 미만이면 ①(공격 우선), 0.080~0.200W 면 ②(아르바이트 · 나중 순위)
    // ---------------------------------------------------------------------
    const val BADGE_KIND_ATTACK = 0
    const val BADGE_KIND_DIAMOND = 1
    const val BADGE_DIAMOND_MIN_W = 0.080
    const val BADGE_DIAMOND_MAX_W = 0.200
    const val BADGE_DIAMOND_MIN_H = 0.028
    const val BADGE_DIAMOND_MAX_H = 0.060

    /**
     * v7.4: 배지 후보 분류 → BADGE_KIND_ATTACK(작은 배지 · 공격 우선) / BADGE_KIND_DIAMOND(큰 알약 · 아르바이트 나중) / -1(아님).
     *  - 비율 1.8~5.5 · 채움 0.30 · 글자 0.012 기준은 두 종류가 같다.
     *  - 작은 배지: 기존 v7.2 모양 기준(폭 0.035~0.135W · 높이 0.014~0.046W) 중 폭 0.080W 미만
     *  - 큰 알약: 폭 0.080~0.200W · 높이 0.028~0.060W
     */
    fun badgeKind(bw: Int, bh: Int, w: Int, fill: Double, cream: Double): Int {
        if (w <= 0 || bw <= 0 || bh <= 0) return -1
        if (fill < BADGE_MIN_FILL || cream < BADGE_MIN_CREAM) return -1
        val aspect = bw.toDouble() / bh.toDouble()
        if (aspect < BADGE_MIN_ASPECT || aspect > BADGE_MAX_ASPECT) return -1
        val wf = bw.toDouble() / w.toDouble()
        val hf = bh.toDouble() / w.toDouble()
        if (wf >= BADGE_DIAMOND_MIN_W) {
            if (wf > BADGE_DIAMOND_MAX_W) return -1
            if (hf < BADGE_DIAMOND_MIN_H || hf > BADGE_DIAMOND_MAX_H) return -1
            return BADGE_KIND_DIAMOND
        }
        if (wf < BADGE_MIN_W) return -1
        if (hf < BADGE_MIN_H || hf > BADGE_MAX_H) return -1
        return BADGE_KIND_ATTACK
    }

    /** 진단 로그에 남길 OCR 글자 조각: 줄바꿈·연속 공백을 한 칸으로 만들고 max 자까지 자른다. */
    fun sanitizeDiagSnippet(text: String, max: Int = 24): String {
        val flat = text.replace(Regex("\\s+"), " ").trim()
        if (flat.isEmpty()) return "(빈글자)"
        return if (flat.length <= max) flat else flat.substring(0, max) + "…"
    }

    /** 배지 스캔 결과 한 줄 요약 (진단 로그용) */
    fun describeBadgeScan(orangePx: Int, blobs: Int, passed: Int, rejected: Map<String, Int>): String {
        val rej = rejected.entries.sortedByDescending { it.value }.joinToString(" ") { it.key + "=" + it.value }
        return "배지 스캔: 주황픽셀=" + orangePx + " 덩어리=" + blobs + " 통과=" + passed +
            (if (rej.isEmpty()) "" else " · 탈락 " + rej)
    }

    /** 곰젤리 고용실 모달이 이미 최대인가? ("최대 고용 수 : 50/50" → true, "더 이상 고용할 수 없습니다" → true) */
    fun isHireMaxed(text: String): Boolean {
        val flat = flatten(text)
        if (flat.contains("더이상고용")) return true
        val m = Regex("최대고용수[^0-9]{0,3}(\\d{1,3})/(\\d{1,3})").find(flat) ?: return false
        val cur = m.groupValues[1].toIntOrNull() ?: return false
        val max = m.groupValues[2].toIntOrNull() ?: return false
        return max in 1..999 && cur >= max
    }

    /** 봉인 해제 팝업 가운데의 남은 게이지 % 글자만 읽는다. ("17%" → 17) */
    fun parseUnlockPercent(text: String): Int? {
        val m = Regex("(\\d{1,3})\\s*%").find(text) ?: return null
        val v = m.groupValues[1].toIntOrNull() ?: return null
        return v.coerceIn(0, 100)
    }

    /** 공격하기 버튼 아래 "8/10" 같은 남은 공격 횟수. 없으면 null */
    fun parseTickets(text: String): Int? {
        val flat = flatten(text)
        for (m in Regex("(\\d{1,2})/(\\d{1,2})").findAll(flat)) {
            val a = m.groupValues[1].toIntOrNull() ?: continue
            val b = m.groupValues[2].toIntOrNull() ?: continue
            // v7.5: 전체 패널 글자에서 '50/50'(곰젤리 최대 고용 수) 같은 큰 분모는 공격 티켓이 아니다
            if (b > 20) continue
            return a
        }
        return null
    }

    // ---------------------------------------------------------------------
    // v7.5: 공격 준비(PREP) 패널 전체 글자 읽기 · 판단
    //   실기기 로그(12:59:35): "공격 판단: 누적=? 나=290M 240K 상대=? 티켓=?"
    //   → 박스별 OCR 이 일부 항목을 놓쳐도 패널 전체 OCR 한 번으로 다시 채운다.
    // ---------------------------------------------------------------------

    data class PrepInfo(
        val hours: Double?,
        val enemyPower: Double?,
        val myPower: Double?,
        val tickets: Int?,
        val diamondWarn: Boolean = false
    )

    /**
     * 공격 준비 패널 OCR 전체 글자에서 누적 시간 · 상대/내 투력 · 티켓을 한 번에 읽는다.
     *  - 투력: 단위(K/M/B/G/T)가 붙은 값을 읽기 순서대로 — 첫째 = 상대(위 분홍 줄), 둘째 = 나(아래 하늘 줄)
     *    (실측 프레임 1000325736: "101.02M" → "289.19M" 순서)
     *  - 티켓: "8/10" (50/50 같은 큰 분모는 건너뜀)
     */
    fun parsePrepPanel(text: String): PrepInfo {
        val hours = parseAccumulatedHours(text)
        val up = text.uppercase(Locale.ROOT).replace(Regex("(\\d)\\s+([KMBTGPE])"), "$1$2")
        val powers = Regex("(\\d{1,4}(?:[.,]\\d{1,3})?)\\s*([KMBTGPE])").findAll(up).mapNotNull { m ->
            val raw = m.groupValues[1].replace(',', '.')
            val num = raw.toDoubleOrNull() ?: return@mapNotNull null
            val mult = unitMultiplier(m.groupValues[2][0])
            if (mult <= 1.0) null else num * mult
        }.toList()
        val enemy = if (powers.size >= 2) powers[0] else null
        val mine = if (powers.size >= 2) powers[1] else null
        return PrepInfo(hours, enemy, mine, parseTickets(text))
    }

    enum class PrepAction { NO_TICKET, TICKET_UNREAD, DIAMOND_GUARD, NO_HOURS, SKIP, ATTACK }
    data class PrepDecision(val action: PrepAction, val hire: Boolean)

    /**
     * 공격 준비 결정.
     *  v7.6 다이아 보호(사용자 요청: "공격 10/10 을 다 소진하면 다이아를 소모하는데 그건 공격 안 하는것도 정해둬"):
     *   - 티켓을 못 읽었으면(tickets == null) → 절대 공격하지 않는다 (TICKET_UNREAD)
     *   - 티켓 0/10 이면(tickets <= 0) → 절대 공격하지 않는다 (NO_TICKET)
     *   - 다이아/크리스탈 소모 문구가 보이면 → 절대 공격하지 않는다 (DIAMOND_GUARD)
     *   - 누적 시간 없음 → NO_HOURS · 공격 조건 미달 → SKIP · 아니면 ATTACK(+자동 고용)
     */
    fun decidePrep(info: PrepInfo, strongHours: Int, autoHire: Boolean): PrepDecision {
        if (info.tickets == null) return PrepDecision(PrepAction.TICKET_UNREAD, false)
        if (info.tickets <= 0) return PrepDecision(PrepAction.NO_TICKET, false)
        if (info.diamondWarn) return PrepDecision(PrepAction.DIAMOND_GUARD, false)
        if (info.hours == null) return PrepDecision(PrepAction.NO_HOURS, false)
        if (!shouldAttack(info.myPower, info.enemyPower, info.hours, strongHours)) return PrepDecision(PrepAction.SKIP, false)
        return PrepDecision(PrepAction.ATTACK, autoHire)
    }

    // ---------------------------------------------------------------------
    // v7.5: 돈 아이콘(초록 지폐 + 금색 동전) 픽셀 판정 — 1회 탭 일괄 수거용
    //   실기기 955×2048 실측(1000325890 · 1000325898): 1번 슬롯 위 지폐(RGB 65..146,125..211,66..129 /
    //   82..127,135..202,102..166) + 동전(235,197,77). 노란 병아리(250,235,120) · 'Lv.16' 글씨(239,232,46) 와 구분.
    // ---------------------------------------------------------------------

    fun isMoneyBankPixel(r: Int, g: Int, b: Int): Boolean =
        g >= 130 && g <= 216 && g >= r + 40 && g >= b + 28 && r in 50..160 && b in 45..170

    fun isMoneyGoldPixel(r: Int, g: Int, b: Int): Boolean =
        r >= 205 && g >= 150 && g <= 230 && b <= 95 && (r - g) >= 18 && (r - g) <= 80

    /** 돈 아이콘 최소 픽셀 수 (955W 기준 60개 → 화면 폭 비율 제곱으로 환산, 최소 20) */
    fun moneyMinPixels(w: Int): Int {
        if (w <= 0) return 60
        val k = w.toDouble() / 955.0
        return Math.max(20, Math.round(60.0 * k * k).toInt())
    }

    // ---------------------------------------------------------------------
    // 상태 문구용 포맷
    // ---------------------------------------------------------------------

    fun describeTier(tier: Int): String = when (tier) {
        TIER_SSR -> "SSR"
        TIER_SR -> "SR"
        TIER_R -> "R"
        TIER_U -> "U"
        TIER_C -> "C"
        else -> "?"
    }

    fun describeCard(card: CardInfo): String {
        val hourly = if (card.hourly != null) " " + card.hourly + "/h" else ""
        return describeTier(card.tier) + " Lv." + card.level + " " + card.remainPct + "%" + hourly
    }

    fun formatHours(hours: Double): String {
        if (hours == Math.floor(hours)) return hours.toInt().toString() + "시간"
        return String.format(Locale.US, "%.1f시간", hours)
    }
}
