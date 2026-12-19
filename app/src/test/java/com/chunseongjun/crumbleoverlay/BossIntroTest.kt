package com.chunseongjun.crumbleoverlay

/**
 * BossBanner(순수 Kotlin, Android 의존 없음) 단위 테스트 — v7.1 보스 인트로 "BOSS" 배너 판별.
 *  - 실측 색(실기기 스크린샷 1000325861, 955×2048)으로 색 판정·임계값·기하 계산을 검증한다.
 *  - 같은 임계값을 verify.py 가 실제 스크린샷 픽셀에 돌려 검증한다.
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

fun main() {
    val B = BossBanner

    // ---- 1. 색 판정 (실측 색) ----
    t("isLetterOrange: BOSS 글씨 채움 (255,100,51) → true", B.isLetterOrange(255, 100, 51))
    t("isLetterOrange: BOSS 글씨 채움 (240,96,48) → true", B.isLetterOrange(240, 96, 48))
    t("isLetterOrange: 노란 점 (252,211,0) → false", !B.isLetterOrange(252, 211, 0))
    t("isLetterOrange: 주황 띠 (243,134,33) → false", !B.isLetterOrange(243, 134, 33))
    t("isLetterOrange: 가챠 금색 (255,215,0) → false", !B.isLetterOrange(255, 215, 0))
    t("isLetterOrange: 흰색/검정 → false", !B.isLetterOrange(255, 255, 255) && !B.isLetterOrange(0, 0, 0))
    t("isLetterOrange: 경계 r=225,g=80,b=20 → true / r=224 → false",
        B.isLetterOrange(225, 80, 20) && !B.isLetterOrange(224, 100, 50))
    t("isRibbonOrange: 띠 실측 (243,134,33) / (241,122,6) / (255,147,36) → true",
        B.isRibbonOrange(243, 134, 33) && B.isRibbonOrange(241, 122, 6) && B.isRibbonOrange(255, 147, 36))
    t("isRibbonOrange: 어두운 주황 (140,85,20) → false", !B.isRibbonOrange(140, 85, 20))
    t("isRibbonOrange: 노란 점 (252,211,0) → false", !B.isRibbonOrange(252, 211, 0))
    t("isRibbonOrange: 흰색 (255,255,255) → false", !B.isRibbonOrange(255, 255, 255))

    // ---- 2. 판정 임계값 (실측값으로) ----
    t("isIntroBanner: 실측 인트로 (글자 0.173 · 띠 0.77) → true", B.isIntroBanner(0.173, 0.77))
    t("isIntroBanner: 경계 (0.05, 0.40) → true", B.isIntroBanner(0.05, 0.40))
    t("isIntroBanner: 글자 0.049 → false", !B.isIntroBanner(0.049, 0.77))
    t("isIntroBanner: 띠 0.399 → false", !B.isIntroBanner(0.173, 0.399))
    t("isIntroBanner: 전투 중 HUD (0.001, 0.00) → false", !B.isIntroBanner(0.001, 0.00))
    t("isIntroBanner: 일반 화면 (0.000, 0.054) → false", !B.isIntroBanner(0.000, 0.054))
    t("isIntroBanner: 소환 연출 (0.001, 0.60) → false (띠만으로는 안 됨)", !B.isIntroBanner(0.001, 0.60))
    t("isIntroBanner: 의뢰 지도 (0.001, 0.10) → false", !B.isIntroBanner(0.001, 0.10))
    t("isIntroBanner: 아레나 (0.002, 0.019) → false", !B.isIntroBanner(0.002, 0.019))

    // ---- 3. 기하 (955×2048 실기기 스크린샷) ----
    val ib = B.introBoxPx(955, 2048)
    t("introBoxPx(955,2048): [171, 860, 783, 1085]", ib.contentEquals(intArrayOf(171, 860, 783, 1085)))
    t("introBox 가 BOSS 글씨 실측 영역 (x 180..770 · y 900..1030) 을 덮음",
        ib[0] <= 180 && ib[2] >= 770 && ib[1] <= 900 && ib[3] >= 1030)
    val rb = B.ribbonBandPx(955, 2048)
    t("ribbonBandPx(955,2048): [0, 778, 955, 1228]", rb.contentEquals(intArrayOf(0, 778, 955, 1228)))
    t("띠 밴드가 왼쪽 아래(1050..1100) ~ 오른쪽 위(851..941) 띠를 모두 품음",
        rb[1] <= 851 && rb[3] >= 1100)
    val nb = B.introNameBoxPx(955)
    t("introNameBoxPx(955): [315, 1021, 592, 1146]", nb.contentEquals(intArrayOf(315, 1021, 592, 1146)))
    t("이름 박스가 실측 알약 글자 (402..551 × 1095..1116) 를 덮음",
        nb[0] <= 402 && nb[2] >= 551 && nb[1] <= 1095 && nb[3] >= 1116)

    // ---- 4. 다른 화면 비율 (세로가 짧은 태블릿 1280×2048) 에서도 배너는 화면 높이 기준 가운데 ----
    val ibTab = B.introBoxPx(1280, 2048)
    t("introBoxPx(1280,2048): y 는 화면 높이 기준 그대로 860..1085", ibTab[1] == 860 && ibTab[3] == 1085)
    t("introBoxPx(1280,2048): x 는 폭 기준 230..1049", ibTab[0] == 230 && ibTab[2] == 1049)

    println()
    println("BossIntro tests: passed=$passed failed=$failed")
    if (failed > 0) System.exit(1)
}
