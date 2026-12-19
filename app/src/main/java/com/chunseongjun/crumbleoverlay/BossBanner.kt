package com.chunseongjun.crumbleoverlay

/**
 * 보스 등장 인트로 "BOSS" 배너 판별 (v7.1 · 순수 Kotlin, Android 의존 없음).
 *
 * 보스가 나타나는 순간 화면 가운데에 주황 대각선 띠 + 노란 점 무늬 "BOSS" 글씨 배너가 뜨고,
 * 그 아래 검은 알약에 보스 이름이 보인다. 화면 색만으로 이 배너를 바로(1프레임) 알아내
 * 보스 등장 즉시 오른쪽 이동을 실행하고, 보스 이름 OCR 도 이 인트로 화면에서 읽는다.
 *
 * 실기기 스크린샷(955×2048, 2026-12-20 `1000325861`) 실측:
 *  - BOSS 글씨: x 0.18..0.80W, y 0.425H..0.515H
 *      · 글자 채움 주황-빨강 (255,100,51 / 240,96,48) — 박스 안 비율 0.173
 *      · 노란 점 (252,211,0) — 비율 0.105 · 두꺼운 검정 외곽선 — 비율 0.35
 *  - 주황 대각선 띠: 화면 가로를 거의 다 가로지름 (왼쪽 아래 y≈0.53H → 오른쪽 위 y≈0.42H),
 *      띠 두께 ≈ 0.05W (955 기준 약 50px), 색 (243,134,33) / (241,122,6) / (255,147,36)
 *      Y 0.38H..0.60H 밴드에서 세로로 0.02W 이상 이어지는 주황 열 = 전체 열의 0.77
 *  - 대조: 전투 중 보스 HUD(1000325507) 글자주황 0.001 · 띠 0.00 / 일반 화면(1000325496) 0.000 · 0.05 /
 *      쿠키 소환 연출(1000325784) 띠 0.60 이지만 글자주황 0.001 → 두 조건을 함께 봐야 오탐이 없다.
 *  - 인트로 보스 이름 알약: 검은 박스 x 0.346..0.598W, y 1.089..1.178W ("쿨링민트맛 쿠키")
 *
 * Kotlin 단위 테스트 `BossIntroTest.kt` 와 `verify.py` 실제 스크린샷 픽셀 검증으로 확인한다.
 */
object BossBanner {

    // BOSS 글씨 박스 (x 는 화면 폭 W 비율, y 는 화면 높이 H 비율)
    const val INTRO_X0 = 0.18
    const val INTRO_X1 = 0.82
    const val INTRO_Y0 = 0.42
    const val INTRO_Y1 = 0.53

    // 대각선 띠 탐색 밴드 (y 는 화면 높이 H 비율)
    const val BAND_Y0 = 0.38
    const val BAND_Y1 = 0.60

    // 띠 두께 최소 (화면 폭 W 비율)
    const val RIBBON_MIN_RUN_FRAC_W = 0.02

    // 판정 임계값 (실측: 인트로 0.173 / 0.77 · 비인트로 최대 글자주황 0.002 · 최대 띠 0.60)
    const val MIN_LETTER_ORANGE_RATIO = 0.05
    const val MIN_RIBBON_COVERAGE = 0.40

    // 인트로 보스 이름 알약 OCR 박스 (x·y 모두 W 비율, 위에서부터)
    const val NAME_X0 = 0.33
    const val NAME_X1 = 0.62
    const val NAME_Y0 = 1.07
    const val NAME_Y1 = 1.20

    /** BOSS 글씨 채움 주황-빨강 (실측 255,100,51 · 240,96,48) */
    fun isLetterOrange(r: Int, g: Int, b: Int): Boolean =
        r >= 225 && g in 80..125 && b in 20..80

    /** 주황 대각선 띠 (실측 243,134,33 · 241,122,6 · 255,147,36) */
    fun isRibbonOrange(r: Int, g: Int, b: Int): Boolean =
        r >= 205 && g in 85..175 && b <= 75 && (r - b) >= 140

    /** 글자주황 비율 + 띠 열 비율 둘 다 넘어야 BOSS 인트로 배너 */
    fun isIntroBanner(letterOrangeRatio: Double, ribbonColumnCoverage: Double): Boolean =
        letterOrangeRatio >= MIN_LETTER_ORANGE_RATIO && ribbonColumnCoverage >= MIN_RIBBON_COVERAGE

    /** BOSS 글씨 박스 픽셀 [x0, y0, x1, y1] */
    fun introBoxPx(w: Int, h: Int): IntArray = intArrayOf(
        (INTRO_X0 * w).toInt(), (INTRO_Y0 * h).toInt(),
        (INTRO_X1 * w).toInt(), (INTRO_Y1 * h).toInt()
    )

    /** 대각선 띠 탐색 밴드 픽셀 [x0, y0, x1, y1] */
    fun ribbonBandPx(w: Int, h: Int): IntArray = intArrayOf(
        0, (BAND_Y0 * h).toInt(), w, (BAND_Y1 * h).toInt()
    )

    /** 인트로 보스 이름 알약 박스 픽셀 [x0, y0, x1, y1] (W 비율, 위에서부터) */
    fun introNameBoxPx(w: Int): IntArray = intArrayOf(
        (NAME_X0 * w).toInt(), (NAME_Y0 * w).toInt(),
        (NAME_X1 * w).toInt(), (NAME_Y1 * w).toInt()
    )
}
