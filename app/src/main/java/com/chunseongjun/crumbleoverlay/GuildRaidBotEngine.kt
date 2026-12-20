package com.chunseongjun.crumbleoverlay

import java.util.Locale

/**
 * 길드 토벌전 자동 재도전(v7.3)의 순수 판단 로직.
 *
 *  흐름 (실측 영상 69초 · 420×902 프레임 1fps · 끝 구간 320×687 4fps):
 *    ① 길드 토벌전 입장(로비) 화면: "길드 토벌전 / 개인 랭킹 / 길드 랭킹 / 도전하기!" → 도전하기! 탭
 *    ② 전투(약 60초): "START!" 배너 뒤 자동 전투 → 2.0초 간격으로 화면 판별하며 조용히 대기 (v7.4: 2.5→2.0초)
 *    ③ "BATTLE OVER!" 결과 화면(최종 점수 카운트 애니메이션) → 약 0.6초 기다렸다가 (v7.4: 1.1→0.6초, X 버튼은 e_03 에서 이미 보임)
 *       아래 가운데 주황 X 탭 → 0.45초 뒤 (v7.4: 0.9→0.45초) 길드 토벌전 로비 복귀 확인 → 다시 도전하기! …
 *
 *  - 판단은 화면 글자(고정 UI 문구)와 화면 위치(OCR 박스·탭 비율)로만 한다.
 *    닉네임·계정값·길드원 이름은 전혀 쓰지 않는다.
 *  - Android API 에 의존하지 않아 단위 테스트(GuildRaidBotEngineTest.kt)와
 *    verify.py 미러로 검증한다.
 */
object GuildRaidBotEngine {

    /** 지금 화면 종류 */
    enum class Screen {
        LOBBY,      // 길드 토벌전 입장 화면 (길드 토벌전 · 개인/길드 랭킹 · 도전하기!)
        RESULT,     // BATTLE OVER! 결과 화면 (최종 점수 · 길드 순위 · 길드 점수 · 기여도)
        BATTLE,     // 전투 화면 (START! / Loading)
        OTHER
    }

    /** 도전하기! 탭 뒤에도 로비가 그대로일 때 다음 동작 */
    enum class LobbyRepeat { RETRY_PROBE, RETAP_CHALLENGE, STOP }

    /** 결과 화면 X 를 닫은 뒤 화면별 다음 동작 */
    enum class AfterClose { TAP_CHALLENGE, RETRY_CLOSE, RETRY_PROBE, STOP_NO_BUTTON, STOP_CLOSE_FAILED, STOP_MISSED }

    // ---------------------------------------------------------------------
    // 실측 좌표 (화면 폭 W 기준 비율 · 아래쪽 UI 는 y = H − k·W)
    //
    //  * 로비 "도전하기!" 주황 버튼 (420×902 f_01 · 320×687 e_10/e_12 실측)
    //      f_01: x 145..272 px (0.345..0.648W) · y 768..812 (아래 0.319..0.214W)
    //            주황 픽셀 4,938개 · 중심 = (0.4964W, 아래 0.2667W)
    //      e_10: x 113..207 px (0.353..0.647W) · y 586..619 (아래 0.316..0.213W)
    //            중심 = (0.5000W, 아래 0.2641W)
    //      → 탭 중심 (0.496W, 아래 0.267W)
    //  * 결과 "주황 X" 닫기 버튼 (320×687 e_03~e_07 실측)
    //      붉은 주황 버튼 x 137..180 px (0.428..0.566W) · y 646..686 (아래 0.128..0W)
    //      노란 X 중심 = (0.494W, 아래 0.0436..0.0787W)
    //      기존 SW_CLOSE(0.496W, 아래 0.0712W) 그대로 → 아래 0.0712W 의 y 가 버튼 안
    //      (e_03 646..686 · e_06 656..686 · 노란 X 661.8~673.1 px 모두 포함)
    // ---------------------------------------------------------------------
    const val CHALLENGE_X = 0.496f
    const val CHALLENGE_FROM_BOTTOM = 0.267f
    const val CLOSE_X = 0.496f
    const val CLOSE_FROM_BOTTOM = 0.0712f

    // ---------------------------------------------------------------------
    // v7.6: 결과 화면 최종 점수 크롭 (영상 프레임 e_03~e_06 320×687 실측)
    //   "최종 점수" 라벨: y 279..291 px = 0.872..0.909W (위에서부터)
    //   점수 큰 숫자 351,771,605,174,741: x 35..283 px = 0.109..0.884W
    //                                     y 305..326 px = 0.953..1.019W
    //   "길드 순위" 줄은 y 375.. = 1.17W 아래 → 크롭(0.93~1.05W)에 들어오지 않는다
    //   → 라벨·길드 순위/점수·기여도(작은 숫자) 없이 최종 점수만 읽는다
    // ---------------------------------------------------------------------
    const val SCORE_X0 = 0.02
    const val SCORE_X1 = 0.98
    const val SCORE_Y0 = 0.93
    const val SCORE_Y1 = 1.05
    const val RESULT_SCORE_MIN = 1_000_000L

    // ---------------------------------------------------------------------
    // 타이밍(ms) · 안전 한도
    // ---------------------------------------------------------------------
    const val TICK_MS = 5000L
    const val INTERVAL_MS = 15000L
    const val AFTER_TAP_MS = 1200L        // 도전하기! 탭 → 전투 시작(START!)·로딩
    const val BATTLE_POLL_MS = 2000L      // 전투 중 2.0초 간격 화면 판별 (v7.4: 2.5→2.0초)
    const val BATTLE_MAX_POLLS = 50       // 50 × 2.0초 = 100초 (최대 대기 시간 유지)
    const val RESULT_SETTLE_MS = 600L     // BATTLE OVER! 인식 → X 버튼 표시 보장 (v7.4: 1.1→0.6초 · e_03 에서 이미 보임)
    const val AFTER_CLOSE_MS = 450L       // X 탭 → 길드 토벌전 로비 복귀 확인 (v7.4: 0.9→0.45초)
    const val CLOSE_RETRY_MS = 700L       // 결과 화면이 그대로일 때 다시 X 탭까지
    const val START_MISS_MS = 800L        // 화면이 아직 안 잡힐 때 다시 판별
    const val CLOSE_MISS_MS = 700L        // 로비/전환 화면 확인 재대기
    const val MAX_CLOSE_RETRIES = 2
    const val MAX_CHALLENGE_TAPS = 2      // 로비가 그대로일 때 도전하기! 재탭 포함 최대 탭 수
    const val MAX_START_RETRIES = 2
    const val MAX_LOBBY_MISSES = 2        // 결과 닫은 뒤 로비는 맞는데 도전하기! 글자가 안 읽힐 때 재확인
    const val MAX_AFTER_CLOSE_MISSES = 3

    private val WS = Regex("\\s+")

    /** 공백 제거 (줄바꿈·공백이 섞여도 같은 문구로 비교) */
    fun flatten(text: String): String = text.replace(WS, "")

    /** "도전하기" 버튼 글자가 읽혔는가 (안전 가드 · 시즌 종료/도전 불가 화면 구분) */
    fun hasChallengeButton(text: String): Boolean = flatten(text).contains("도전하기")

    /** 길드 토벌전 화면에만 있는 문구가 읽혔는가 */
    fun hasLobbyMarkers(text: String): Boolean {
        val flat = flatten(text)
        return flat.contains("길드토벌전") || flat.contains("길드랭킹") || flat.contains("개인랭킹")
    }

    /** BATTLE OVER! 결과 화면 문구가 읽혔는가 */
    fun hasResultMarkers(text: String): Boolean {
        val flat = flatten(text)
        val up = flat.uppercase(Locale.ROOT)
        return up.contains("BATTLEOVER") || flat.contains("최종점수") || flat.contains("길드순위") ||
            flat.contains("길드점수") || flat.contains("기여도")
    }

    /** 전투 화면 문구 (START! 배너 · Loading) */
    fun hasBattleMarkers(text: String): Boolean {
        val flat = flatten(text)
        val up = flat.uppercase(Locale.ROOT)
        return up.contains("START") || up.contains("LOADING") || flat.contains("로딩")
    }

    /**
     * 길드 토벌전이 아닌 다른 기능 화면의 문구인가 — 로비 오탐 방지.
     *  - 크럼블 던전(입장 화면에도 "도전하기" 가 있다!) · 의뢰 지도 · 부스러기 쟁탈전
     *  - 아레나(도전하기 + 다음 상대 / 새로고침 / 방어 기록 / 도전 상대)
     */
    fun isOtherMode(text: String): Boolean {
        val flat = flatten(text)
        if (flat.contains("크럼블던전") || flat.contains("의뢰지도") || flat.contains("부스러기쟁탈전")) return true
        if (flat.contains("다음상대") || flat.contains("새로고침") || flat.contains("방어기록") ||
            flat.contains("도전상대")
        ) return true
        return false
    }

    /**
     * 화면 글자 → 화면 종류.
     *  - RESULT: BATTLE OVER / 최종 점수 / 길드 순위 / 길드 점수 / 기여도
     *  - LOBBY: (길드 토벌전 + (도전하기 또는 길드/개인 랭킹)) 또는 ((길드 랭킹 또는 개인 랭킹) + 도전하기)
     *           단, 크럼블 던전·의뢰 지도·아레나 문구가 섞여 있으면 LOBBY 가 아니다.
     *  - BATTLE: START! / Loading
     *  - OTHER
     */
    fun classifyScreen(text: String): Screen {
        val flat = flatten(text)
        if (flat.isEmpty()) return Screen.OTHER
        if (hasResultMarkers(text)) return Screen.RESULT
        if (!isOtherMode(text)) {
            val title = flat.contains("길드토벌전")
            val ranking = flat.contains("길드랭킹") || flat.contains("개인랭킹")
            val challenge = flat.contains("도전하기")
            if (title && (challenge || ranking)) return Screen.LOBBY
            if (ranking && challenge) return Screen.LOBBY
        }
        if (hasBattleMarkers(text)) return Screen.BATTLE
        return Screen.OTHER
    }

    /**
     * 시즌 종료·도전 불가 팝업/안내 문구면 사유를, 아니면 null.
     *  ※ 로비의 "시즌 종료까지 1일 0시간 32분 남음" 은 정상 카운트다운이라 걸리지 않는다
     *    ("시즌종료까지" 는 아래 목록의 어느 문구와도 다르다).
     */
    fun blockedReason(text: String): String? {
        val flat = flatten(text)
        val keys = listOf(
            "도전할수없", "도전불가", "참여할수없", "도전을할수없", "시즌이종료", "시즌이끝났",
            "종료된시즌", "기간이종료", "기간이끝났", "이용할수없", "남은도전횟수", "도전횟수를모두",
            "도전기회를모두", "도전횟수가부족", "횟수를초과", "더이상도전"
        )
        for (k in keys) {
            if (flat.contains(k)) {
                return when {
                    flat.contains("시즌") || flat.contains("기간") -> "시즌이 종료되어 도전할 수 없어요 · 자동 중지"
                    flat.contains("횟수") || flat.contains("기회") || flat.contains("초과") || flat.contains("부족") ->
                        "도전 횟수를 모두 사용했어요 · 자동 중지"
                    else -> "도전할 수 없는 상태예요 · 자동 중지"
                }
            }
        }
        return null
    }

    /** "시즌 종료까지 1일 0시간 32분 남음" → "1일 0시간 32분" (없으면 null) */
    fun parseSeasonRemaining(text: String): String? {
        val flat = flatten(text)
        if (!flat.contains("시즌종료까지")) return null
        val m = Regex("(\\d+)일(\\d+)시간(\\d+)분").find(flat) ?: return null
        return m.groupValues[1] + "일 " + m.groupValues[2] + "시간 " + m.groupValues[3] + "분"
    }

    // ---------------------------------------------------------------------
    // v7.6: 결과 화면 최종 점수 읽기 (길드 토벌전 한 판 점수 기록·평균용)
    //   실기기 로그(13:43:13 · 13:44:20): ocr=… 길드 순위 352,475,57… / 370,950,82…
    //   → 큰 콤마 포함 정수(콤마 2개 이상 = 7자리 이상)만 점수로 본다.
    //     "길드 순위 3rd" · "Lv.140" · 날짜 · 퍼센트 · "4P 328T" 같은 작은 숫자는 걸러진다.
    //   OCR 이 0 을 O/o/Q/D, 1 을 I/l/| 로 읽는 경우를 숫자로 보정한다.
    // ---------------------------------------------------------------------
    private val SCORE_GROUP_RX = Regex("(?<![A-Za-z0-9,])([0-9OoQDIl|]{1,3}(?:,[0-9OoQDIl|]{3}){2,})(?![A-Za-z0-9,])")
    private val SCORE_PLAIN_RX = Regex("(?<![A-Za-z0-9,])([0-9OoQDIl|]{7,})(?![A-Za-z0-9,])")

    /** 점수 글자 토큰(콤마·OCR 혼동 글자 포함) → Long. 실패하면 null */
    private fun scoreTokenToLong(tok: String): Long? {
        val sb = StringBuilder()
        for (ch in tok) {
            when (ch) {
                ',' -> {}
                'O', 'o', 'Q', 'D' -> sb.append('0')
                'I', 'l', '|' -> sb.append('1')
                else -> if (ch.isDigit()) sb.append(ch) else return null
            }
        }
        return sb.toString().toLongOrNull()
    }

    /**
     * RESULT 화면 OCR 글자(점수 크롭 또는 전체 텍스트) → 최종 점수(Long).
     *  - 1) 콤마로 3자리씩 묶인 7자리 이상 정수(예: 352,475,570 · 351,771,605,174,741)
     *  - 2) 콤마가 통째로 빠진 경우에만 콤마 없는 7자리 이상 정수
     *  - 여러 개가 보이면 가장 큰 값(결과 화면에서 최종 점수가 가장 크다)
     *  - 1,000,000 미만이거나 없으면 null
     */
    fun parseResultScore(text: String): Long? {
        if (text.isBlank()) return null
        // 줄바꿈은 숫자 경계로 남기고, 한 줄 안의 공백·탭만 지운다 (줄이 합쳐져 숫자가 붙는 것 방지)
        val lines = ArrayList<String>()
        for (raw in text.split('\n')) {
            val line = raw.replace(Regex("[ \t]+"), "")
            if (line.isNotEmpty()) lines.add(line)
        }
        val grouped = ArrayList<Long>()
        for (line in lines) {
            for (m in SCORE_GROUP_RX.findAll(line)) {
                val v = scoreTokenToLong(m.groupValues[1]) ?: continue
                if (v >= RESULT_SCORE_MIN) grouped.add(v)
            }
        }
        if (grouped.isNotEmpty()) return grouped.maxOrNull()
        val plain = ArrayList<Long>()
        for (line in lines) {
            for (m in SCORE_PLAIN_RX.findAll(line)) {
                val v = scoreTokenToLong(m.groupValues[1]) ?: continue
                if (v >= RESULT_SCORE_MIN) plain.add(v)
            }
        }
        return plain.maxOrNull()
    }

    /** 점수 포맷: 352475570 → "352,475,570" */
    fun formatScore(v: Long): String = String.format(Locale.US, "%,d", v)

    /** 누적 합·판 수 → 평균 점수 (판 수 0 이면 0, 반올림) */
    fun averageScore(sum: Long, count: Int): Long =
        if (count <= 0) 0L else Math.round(sum.toDouble() / count.toDouble())

    /** 오버레이 한 줄 요약: "3판 · 평균 361,713,195 · 최근 370,950,820" (점수 읽기 전: "N판 · 점수 대기 중") */
    fun formatStatsSummary(count: Int, sum: Long, last: Long): String {
        val n = count.coerceAtLeast(0)
        if (n <= 0 || last <= 0L) return n.toString() + "판 · 점수 대기 중"
        return n.toString() + "판 · 평균 " + formatScore(averageScore(sum, n)) + " · 최근 " + formatScore(last)
    }

    // ---------------------------------------------------------------------
    // v7.7: 토벌전 회차별 점수 기록 (최저 · 전체 목록 · 기록 복사)
    //   저장 형식: 한 줄에 "epochMillis:score" (오래된 것부터), 최대 HISTORY_MAX(200)건.
    //   v7.6 누적 데이터(합·판 수·최근·최고)는 그대로 두고, 이 키는 따로 쌓이므로 안전하다.
    // ---------------------------------------------------------------------
    const val HISTORY_MAX = 200
    const val HISTORY_EMPTY_TEXT = "아직 기록된 점수가 없어요."

    /** 회차별 점수 1건 (epochMillis · score) */
    data class ScoreEntry(val timestampMs: Long, val score: Long)

    /** 타임스탬프(ms) → 한국 시간 "HH:mm" (기기 시간대와 무관하게 KST 고정) */
    fun formatTimeHHmm(timestampMs: Long): String {
        val kst = ((timestampMs % 86_400_000L) + 86_400_000L + 9 * 3_600_000L) % 86_400_000L
        val h = (kst / 3_600_000L).toInt()
        val m = ((kst % 3_600_000L) / 60_000L).toInt()
        return String.format(Locale.US, "%02d:%02d", h, m)
    }

    /** 새 최저 점수: 첫 기록(이전 판 수 0 · 이전 최저 0 이하)이면 score, 아니면 더 작은 값 */
    fun nextMinScore(prevMin: Long, prevCount: Int, score: Long): Long {
        if (score <= 0L) return prevMin
        if (prevCount <= 0 || prevMin <= 0L) return score
        return Math.min(prevMin, score)
    }

    /** "epoch:score" 줄 목록 → ScoreEntry 목록 (깨진 줄·0 이하 점수는 건너뛰고 최신 HISTORY_MAX건) */
    fun parseHistory(raw: String): List<ScoreEntry> {
        val out = ArrayList<ScoreEntry>()
        if (raw.isEmpty()) return out
        for (line in raw.split('\n')) {
            val s = line.trim()
            if (s.isEmpty()) continue
            val idx = s.indexOf(':')
            if (idx <= 0 || idx >= s.length - 1) continue
            val ts = s.substring(0, idx).trim().toLongOrNull() ?: continue
            val sc = s.substring(idx + 1).trim().toLongOrNull() ?: continue
            if (ts < 0L || sc <= 0L) continue
            out.add(ScoreEntry(ts, sc))
        }
        if (out.size > HISTORY_MAX) return out.subList(out.size - HISTORY_MAX, out.size).toList()
        return out
    }

    /** ScoreEntry 목록 → 저장 문자열 (최신 HISTORY_MAX건만, 오래된 것부터) */
    fun encodeHistory(entries: List<ScoreEntry>): String {
        if (entries.isEmpty()) return ""
        val kept = if (entries.size > HISTORY_MAX) {
            entries.subList(entries.size - HISTORY_MAX, entries.size)
        } else {
            entries
        }
        val sb = StringBuilder()
        for (e in kept) {
            if (e.score <= 0L || e.timestampMs < 0L) continue
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(e.timestampMs).append(':').append(e.score)
        }
        return sb.toString()
    }

    /** 기존 저장 문자열에 새 기록 1건을 더하고 최신 HISTORY_MAX건만 남긴다 */
    fun appendHistory(raw: String, entry: ScoreEntry): String {
        val list = ArrayList(parseHistory(raw))
        if (entry.score > 0L && entry.timestampMs >= 0L) list.add(entry)
        return encodeHistory(list)
    }

    /**
     * 화면 표시용 회차별 점수 목록 — 최신이 맨 위, 회차 번호는 오래된 것부터 #1.
     *  예) "#3  370,950,820  (15:22)\n#2  352,475,570  (15:20)\n#1  340,000,000  (15:18)"
     *  기록이 없으면 "아직 기록된 점수가 없어요."
     */
    fun formatHistoryText(entries: List<ScoreEntry>): String {
        if (entries.isEmpty()) return HISTORY_EMPTY_TEXT
        val sb = StringBuilder()
        for (i in entries.indices.reversed()) {
            val e = entries[i]
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append('#').append(i + 1).append("  ")
                .append(formatScore(e.score)).append("  (").append(formatTimeHHmm(e.timestampMs)).append(')')
        }
        return sb.toString()
    }

    /**
     * '기록 복사' 버튼 → 카톡에 붙여넣기 좋은 평문 (마크다운 기호 없음).
     *  판 수 · 평균 · 최고 · 최저 · 최근 + 회차별 전체 기록.
     */
    fun formatStatsCopyText(
        count: Int,
        sum: Long,
        last: Long,
        max: Long,
        min: Long,
        entries: List<ScoreEntry>
    ): String {
        val n = count.coerceAtLeast(0)
        if (n <= 0 || last <= 0L) return HISTORY_EMPTY_TEXT
        val sb = StringBuilder()
        sb.append("길드 토벌전 기록\n")
        sb.append("판 수: ").append(n).append("판\n")
        sb.append("평균: ").append(formatScore(averageScore(sum, n))).append('\n')
        sb.append("최고: ").append(formatScore(max)).append('\n')
        sb.append("최저: ").append(if (min > 0L) formatScore(min) else "-").append('\n')
        sb.append("최근: ").append(formatScore(last)).append('\n')
        if (entries.isNotEmpty()) {
            sb.append('\n').append("회차별 기록\n")
            sb.append(formatHistoryText(entries))
        } else {
            sb.append('\n').append("회차별 기록: v7.7 이전 기록이라 저장되어 있지 않아요.")
        }
        return sb.toString()
    }

    /**
     * 도전하기! 탭 뒤 BATTLE_WAIT 에서 로비가 그대로 보였을 때 다음 동작.
     *  - 한 번은 화면 전환 지연일 수 있으니 다시 확인(RETRY_PROBE)
     *  - 그래도 로비면 최대 MAX_CHALLENGE_TAPS 까지 도전하기! 재탭(RETAP_CHALLENGE)
     *  - 그 뒤에도 로비면 STOP
     */
    fun decideLobbyRepeat(lobbyMisses: Int, tapsDone: Int): LobbyRepeat = when {
        lobbyMisses < 1 -> LobbyRepeat.RETRY_PROBE
        tapsDone < MAX_CHALLENGE_TAPS -> LobbyRepeat.RETAP_CHALLENGE
        else -> LobbyRepeat.STOP
    }

    /**
     * 결과 화면 X 를 닫은 뒤(AFTER_CLOSE) 화면별 다음 동작.
     *  - LOBBY + 도전하기! → TAP_CHALLENGE (자동 재도전)
     *  - LOBBY 인데 도전하기! 글자가 안 읽힘 → 한두 번 더 확인, 계속 없으면 STOP_NO_BUTTON
     *  - RESULT 가 그대로 → 최대 MAX_CLOSE_RETRIES 번 다시 X 탭
     *  - 전환 중(BATTLE/OTHER) → 최대 MAX_AFTER_CLOSE_MISSES 번 더 확인
     */
    fun decideAfterClose(
        screen: Screen,
        closeRetries: Int,
        misses: Int,
        hasButton: Boolean
    ): AfterClose = when (screen) {
        Screen.LOBBY -> when {
            hasButton -> AfterClose.TAP_CHALLENGE
            misses < MAX_LOBBY_MISSES -> AfterClose.RETRY_PROBE
            else -> AfterClose.STOP_NO_BUTTON
        }
        Screen.RESULT -> if (closeRetries < MAX_CLOSE_RETRIES) AfterClose.RETRY_CLOSE else AfterClose.STOP_CLOSE_FAILED
        else -> if (misses < MAX_AFTER_CLOSE_MISSES) AfterClose.RETRY_PROBE else AfterClose.STOP_MISSED
    }

    /** 전투 대기 폴링이 한도에 도달했는가 */
    fun battleTimeout(polls: Int): Boolean = polls >= BATTLE_MAX_POLLS

    /** 폴링 횟수 → 지난 시간(초) */
    fun battleSeconds(polls: Int): Int = (polls * BATTLE_POLL_MS / 1000L).toInt()

    /** 전투 대기 최대 시간(초) */
    fun maxBattleWaitSeconds(): Int = (BATTLE_MAX_POLLS * BATTLE_POLL_MS / 1000L).toInt()

    /** 상태 줄: "완료 N회 · HH:mm 메시지" (statusTailMessage 의 "· HH:mm 메시지" 형식 유지) */
    fun formatStatusLine(count: Int, time: String, message: String): String =
        "완료 " + count + "회 · " + time + " " + message
}
