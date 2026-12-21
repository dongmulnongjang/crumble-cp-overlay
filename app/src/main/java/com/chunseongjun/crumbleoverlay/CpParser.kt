package com.chunseongjun.crumbleoverlay

import java.util.Locale
import kotlin.math.roundToLong

/**
 * OCR이 읽은 글자에서 전투력(CP)과 차원의 이면 단계를 뽑아내는 순수 함수 모음.
 * Android 클래스에 의존하지 않아 계산 로직만 따로 검증할 수 있다.
 */
object CpParser {

    // "1T", "260M", "264K", "1.5T", "7.4억" 같은 숫자+단위 토큰
    // v7.9: 단위 바로 뒤에 영문자가 오면 단위가 아니다 — 순위 배지 "349th"(정규화 "349TH")가 밴드에 섞여도
    //        349T(349조) 로 잘못 읽지 않게 한다. (LD플레이어 전투력 옆 순위 배지 실측)
    private val UNIT_TOKEN = Regex("(\\d{1,4}(?:\\.\\d{1,3})?)\\s*(K|M|B|G|T|P|E|만|억|조)(?![A-Z])")
    // 단위가 없는 "1,017,260,264,000" 같은 순수 숫자
    private val PLAIN_NUMBER = Regex("\\d[\\d,]{2,}")
    // 단위 토큰 뒤에 붙는 1,000 미만 나머지 (예: "1T 292G 165M 704K 800"의 800)
    private val TAIL_NUMBER = Regex("^\\s*(\\d{1,3})\\s*$")
    // "17단계", "17 단계"
    private val STAGE_TOKEN = Regex("(\\d{1,3})\\s*단\\s*계")
    // OCR이 '계'를 놓친 경우의 보조 패턴: "17단"
    private val STAGE_FALLBACK = Regex("(\\d{1,3})\\s*단")

    private fun unitMultiplier(unit: String): Double = when (unit) {
        "K" -> 1e3
        "M" -> 1e6
        "B", "G" -> 1e9
        "T", "조" -> 1e12
        "P" -> 1e15
        "E" -> 1e18
        "만" -> 1e4
        "억" -> 1e8
        else -> 1.0
    }

    /**
     * OCR이 자주 헷갈리는 글자를 보정한다.
     * l/I/|/!/i -> 1, O/o -> 0, 소문자 단위 -> 대문자
     */
    private fun normalize(text: String): String {
        val sb = StringBuilder(text.length)
        for (raw in text) {
            val fixed = when (raw) {
                'l', 'I', '|', '!', 'i' -> '1'
                'O', 'o' -> '0'
                else -> raw
            }
            sb.append(if (fixed in 'a'..'z') fixed.uppercaseChar() else fixed)
        }
        return sb.toString()
    }

    /**
     * "1T 17G 260M 264K" -> 1017260264000
     * 단위 토큰이 없으면 콤마가 들어간 순수 숫자("1,017,260,264,000")도 받는다.
     * v8.0: 마지막 단위를 놓친 꼬리 숫자 — "2T 329G 495M 562"(갤탭 실측, 끝 K 누락)처럼
     *   K 보다 큰 단위(M·G·T)로 끝난 뒤 단위 없는 1~3자리 숫자가 붙으면 같은 자릿수의 다음 묶음
     *   (M 뒤 → K, G 뒤 → M, T 뒤 → G)으로 본다. K 까지 읽힌 꼬리("…704K 800")는 그대로 800.
     * 읽을 수 없으면 null.
     */
    fun parseCp(text: String): Double? {
        if (text.isBlank()) return null
        val norm = normalize(text)

        var total = 0.0
        var unitTokens = 0
        var lastEnd = -1
        var lastUnitMult = 1.0
        for (match in UNIT_TOKEN.findAll(norm)) {
            val num = match.groupValues[1].toDoubleOrNull() ?: continue
            val mult = unitMultiplier(match.groupValues[2])
            if (mult <= 1.0) continue
            total += num * mult
            unitTokens++
            lastEnd = match.range.last + 1
            lastUnitMult = mult
        }
        if (unitTokens > 0) {
            if (lastEnd in 0 until norm.length) {
                val tail = TAIL_NUMBER.find(norm.substring(lastEnd))
                if (tail != null) {
                    val tailVal = tail.groupValues[1].toDoubleOrNull() ?: 0.0
                    total += if (lastUnitMult > 1e3) tailVal * (lastUnitMult / 1e3) else tailVal
                }
            }
            val rounded = total.roundToLong()
            return if (rounded >= 1000L) rounded.toDouble() else null
        }

        val plain = PLAIN_NUMBER.find(norm)?.value?.replace(",", "") ?: return null
        val value = plain.toDoubleOrNull() ?: return null
        return if (value >= 1000.0) value else null
    }

    /**
     * "차원의 이면 17단계 반복 중…" -> 17
     * 1~100 범위를 벗어나거나 단계 글이 없으면 null.
     */
    fun parseRiftStage(text: String): Int? {
        if (text.isBlank()) return null
        val match = STAGE_TOKEN.find(text) ?: STAGE_FALLBACK.find(text) ?: return null
        val n = match.groupValues[1].toIntOrNull() ?: return null
        return if (n in 1..100) n else null
    }

    /**
     * 1017260264000 -> "1T 17G 260M 264K" (게임 표기와 같은 방식)
     */
    fun formatPower(value: Long): String {
        if (value <= 0L) return "0"
        val units = arrayOf(
            1_000_000_000_000L to "T",
            1_000_000_000L to "G",
            1_000_000L to "M",
            1_000L to "K"
        )
        var rem = value
        val sb = StringBuilder()
        for ((unit, name) in units) {
            val q = rem / unit
            if (q > 0L) {
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append(q).append(name)
                rem %= unit
            }
        }
        if (sb.isEmpty()) return String.format(Locale.US, "%,d", value)
        if (rem > 0L) {
            sb.append(' ')
            sb.append(rem)
        }
        return sb.toString()
    }

    fun formatNumber(value: Long): String = String.format(Locale.US, "%,d", value)

    fun formatPercent1(value: Double): String = String.format(Locale.US, "%.1f", value)
}
