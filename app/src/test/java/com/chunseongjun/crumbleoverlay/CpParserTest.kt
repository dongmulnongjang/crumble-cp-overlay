package com.chunseongjun.crumbleoverlay

/**
 * CpParser(순수 Kotlin, Android 의존 없음) 단위 테스트 — v8.0.
 * 실행: scratch/crumble-overlay/run_engine_tests.sh  (kotlinc + JVM)
 *
 * 실측 입력:
 *  - 갤탭 S7 FE 화면 사진(2026-12-22, 1536×2048): 전투력 "2T 329G 495M 562K" · 단계 "차원의 이면 26단계 반복 중…"
 *    · 앱 읽기 실측 "2T 329G 495M 562" (끝 K 누락 → v8.0 부터 562K 로 복구)
 *  - LD플레이어 스크린샷(2026-12-21, 게임 화면 폭 468px): 전투력 "2T 183G 992M 838K" · 단계 "차원의 이면 26단계 반복 중…"
 *  - 폰 스크린샷(955×2048): 전투력 "1T 17G 260M 264K" · 단계 "차원의 이면 17단계 반복 중..."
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

private fun near(a: Double?, b: Double, eps: Double = 0.5): Boolean = a != null && Math.abs(a - b) <= eps

fun main() {
    val P = CpParser

    // ---- 1. LD플레이어 실측 전투력 "2T 183G 992M 838K" ----
    t("parseCp(\"2T 183G 992M 838K\") = 2,183,992,838,000 (LD 실측)",
        near(P.parseCp("2T 183G 992M 838K"), 2_183_992_838_000.0))
    t("parseCp(\"2T 183G 992M 838K\") 는 2.183992838e12",
        P.parseCp("2T 183G 992M 838K") == 2_183_992_838_000.0)
    t("parseCp 소문자 \"2t 183g 992m 838k\" 도 같은 값",
        near(P.parseCp("2t 183g 992m 838k"), 2_183_992_838_000.0))
    t("parseCp 공백 없음 \"2T183G992M838K\" 도 같은 값",
        near(P.parseCp("2T183G992M838K"), 2_183_992_838_000.0))
    t("parseCp 앞에 Lv.331·누렁이 글자가 섞여도 같은 값",
        near(P.parseCp("Lv.331 누렁이 2T 183G 992M 838K"), 2_183_992_838_000.0))
    t("formatPower(2,183,992,838,000) = \"2T 183G 992M 838K\"",
        P.formatPower(2_183_992_838_000L) == "2T 183G 992M 838K")

    // ---- 2. 폰 실측 전투력 (v1~ 회귀 없음) ----
    t("parseCp(\"1T 17G 260M 264K\") = 1,017,260,264,000 (폰 실측)",
        P.parseCp("1T 17G 260M 264K") == 1_017_260_264_000.0)
    t("parseCp(\"1T 17G 260M 264K\") ≥ 1000 (유효)",
        (P.parseCp("1T 17G 260M 264K") ?: 0.0) >= 1000.0)
    t("parseCp 콤마 숫자 \"1,017,260,264,000\" = 1,017,260,264,000",
        P.parseCp("1,017,260,264,000") == 1_017_260_264_000.0)

    // ---- 3. LD 옆 순위 배지(\"349th\") 오탐 방지 (v7.9) ----
    t("parseCp(\"349th\") 는 null — 349T(349조) 로 읽지 않는다",
        P.parseCp("349th") == null)
    t("parseCp(\"264th\") 는 null",
        P.parseCp("264th") == null)
    t("parseCp(\"349th 2T 183G 992M 838K\") = 2,183,992,838,000 — 배지가 섞여도 CP 만 읽는다",
        near(P.parseCp("349th 2T 183G 992M 838K"), 2_183_992_838_000.0))
    t("parseCp(\"838Kx\") = null — 단위 뒤 영문자는 단위 토큰이 아니고, 남은 숫자 838 은 1000 미만",
        P.parseCp("838Kx") == null)

    // ---- 4. 읽을 수 없는 글자 ----
    t("parseCp(\"\") = null", P.parseCp("") == null)
    t("parseCp(\"차원의 힘 Lv.17\") = null (전투력 아님)",
        P.parseCp("차원의 힘 Lv.17") == null)
    t("parseCp(\"12\") = null (1000 미만 숫자)",
        P.parseCp("12") == null)
    t("parseCp(\"123\") = null (단위 없음 · 1000 미만)",
        P.parseCp("123") == null)
    t("parseCp(\"992M 838K\") = 992,838,000 (두 토큰)",
        near(P.parseCp("992M 838K"), 992_838_000.0))

    // ---- 5. LD플레이어 실측 단계 "차원의 이면 26단계 반복 중…" ----
    t("parseRiftStage(\"차원의 이면 26단계 반복 중…\") = 26",
        P.parseRiftStage("차원의 이면 26단계 반복 중…") == 26)
    t("parseRiftStage(\"차원의 이면 26단계 반복 중...\") = 26 (마침표 3개)",
        P.parseRiftStage("차원의 이면 26단계 반복 중...") == 26)
    t("parseRiftStage(\"차원의 이면 26단계\") = 26 (반복 문구 없이)",
        P.parseRiftStage("차원의 이면 26단계") == 26)
    t("parseRiftStage(\"차원의 이연 26단계 반복 중…\") = 26 (OCR 이연 오인식)",
        P.parseRiftStage("차원의 이연 26단계 반복 중…") == 26)
    t("parseRiftStage(\"차원의 이면 26단\") = 26 ('계' 놓침 폴백)",
        P.parseRiftStage("차원의 이면 26단") == 26)
    t("parseRiftStage(\"차원의 이면 17단계 반복 중...\") = 17 (폰 실측)",
        P.parseRiftStage("차원의 이면 17단계 반복 중...") == 17)
    t("parseRiftStage(\"차원의 힘 Lv.17\") = null (단계 문구 아님)",
        P.parseRiftStage("차원의 힘 Lv.17") == null)
    t("parseRiftStage(\"101단계\") = null (1~100 밖)",
        P.parseRiftStage("101단계") == null)
    t("parseRiftStage(\"0단계\") = null (1~100 밖)",
        P.parseRiftStage("0단계") == null)
    t("parseRiftStage(\"\") = null", P.parseRiftStage("") == null)

    // ---- 6. 갤탭 실측 전투력 "2T 329G 495M 562K" · 끝 단위(K) 누락 복구 (v8.0) ----
    t("parseCp(\"2T 329G 495M 562K\") = 2,329,495,562,000 (갤탭 실측 v8.0)",
        P.parseCp("2T 329G 495M 562K") == 2_329_495_562_000.0)
    t("parseCp(\"2T 329G 495M 562\") = 2,329,495,562,000 — 끝 K 누락 → 562K 로 복구",
        P.parseCp("2T 329G 495M 562") == 2_329_495_562_000.0)
    t("끝 K 가 빠져도 같은 값: parseCp(\"2T 329G 495M 562K\") == parseCp(\"2T 329G 495M 562\")",
        P.parseCp("2T 329G 495M 562K") == P.parseCp("2T 329G 495M 562"))
    t("parseCp(\"2T 183G 992M 838\") = 2,183,992,838,000 — LD 실측 끝 K 누락도 복구",
        P.parseCp("2T 183G 992M 838") == 2_183_992_838_000.0)
    t("parseCp(\"992M 838\") = 992,838,000 — M 뒤 꼬리는 838K",
        P.parseCp("992M 838") == 992_838_000.0)
    t("parseCp(\"1T 292G 165M 704K 800\") = 1,292,165,704,800 — K 뒤 꼬리 800 은 그대로 더한다",
        P.parseCp("1T 292G 165M 704K 800") == 1_292_165_704_800.0)
    t("parseCp(\"1T 17G 260M 264K\") 는 꼬리 없이 그대로 1,017,260,264,000 (폰 회귀 없음)",
        P.parseCp("1T 17G 260M 264K") == 1_017_260_264_000.0)
    t("parseCp(\"10T 329G 495M 562K\") = 10,329,495,562,000 (두 자리 T)",
        P.parseCp("10T 329G 495M 562K") == 10_329_495_562_000.0)
    t("parseCp(\"999T 999G 999M 999K\") = 999,999,999,999,000 (최대 자릿수)",
        P.parseCp("999T 999G 999M 999K") == 999_999_999_999_000.0)
    t("parseCp(\"999T 999G 999M 999\") = 999,999,999,999,000 — 끝 K 누락도 최대 자릿수 그대로",
        P.parseCp("999T 999G 999M 999") == 999_999_999_999_000.0)
    t("parseCp(\"999T 999G 999M 999K\") 는 Long 범위 안 (9.999e14 < 9.22e18)",
        (P.parseCp("999T 999G 999M 999K") ?: 0.0) < 9.0e18)
    t("formatPower(2,329,495,562,000) = \"2T 329G 495M 562K\"",
        P.formatPower(2_329_495_562_000L) == "2T 329G 495M 562K")
    t("formatPower(999,999,999,999,000) = \"999T 999G 999M 999K\"",
        P.formatPower(999_999_999_999_000L) == "999T 999G 999M 999K")
    t("parseCp(\"350th 2T 329G 495M 562K\") = 2,329,495,562,000 — 갤탭 순위 배지 350th 무시",
        P.parseCp("350th 2T 329G 495M 562K") == 2_329_495_562_000.0)
    t("parseCp(\"Lv.331 누렁이 2T 329G 495M 562K\") = 2,329,495,562,000 — 위 줄 글자가 섞여도",
        P.parseCp("Lv.331 누렁이 2T 329G 495M 562K") == 2_329_495_562_000.0)
    t("parseRiftStage(\"차원의 이면 26단계 반복 중…\") = 26 (갤탭 실측 단계)",
        P.parseRiftStage("차원의 이면 26단계 반복 중…") == 26)

    println()
    println("CpParser tests: passed=$passed failed=$failed")
    if (failed > 0) {
        throw RuntimeException("CpParser tests failed: $failed")
    }
}
