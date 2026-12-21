package com.chunseongjun.crumbleoverlay

/**
 * HudBands / HudShiftTracker(순수 Kotlin, Android 의존 없음) 단위 테스트 — v8.0.
 * 실행: scratch/crumble-overlay/run_engine_tests.sh  (kotlinc + JVM)
 *
 * 실측 기준:
 *  - 폰 955×2048 스크린샷(2026-12-19 1000325496): 밴드 y 0.1675..0.2251W / 0.5058..0.5623W, 글자 끝 x 0.541W
 *  - LD플레이어 2026-12-21 스크린샷: 게임 화면 폭 W=468px (x 49..517 · 컷아웃/상태바 없음)
 *      전투력 "2T 183G 992M 838K": 글자 x 133..264 (0.284..0.564W) · y 47..57 (0.100..0.122W)
 *      단계   "차원의 이면 26단계 반복 중…": 글자 x 171..294 (0.365..0.628W) · y 202..213 (0.432..0.455W)
 *      왼쪽 순위 배지 "349th" 끝: x 124 (0.265W)
 *  - 갤탭 S7 FE 화면 사진(2026-12-22, 1536×2048 → 논리 1280×2048, W=1280): 화면 왼쪽 x≈78 · 폭 ≈1485px(비 1.16)
 *      전투력 "2T 329G 495M 562K": 글자 x 0.282..0.513W · y 0.092..0.109W (배지 350th 끝 0.226W · 축복 배지 시작 0.737W)
 *      단계   "차원의 이면 26단계 반복 중…": 글자 x 0.416..0.621W · y 0.394..0.412W (알약 배경 0.388..0.415W)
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

private fun boxNear(b: DoubleArray, x0: Double, y0: Double, x1: Double, y1: Double): Boolean =
    b.size == 4 && near(b[0], x0) && near(b[1], y0) && near(b[2], x1) && near(b[3], y1)

/** 밴드(비율)를 픽셀로 바꾼 (left, top, right, bottom) — OverlayService.toInt() 와 같은 내림 */
private fun px(b: DoubleArray, w: Int): IntArray =
    intArrayOf((b[0] * w).toInt(), (b[1] * w).toInt(), (b[2] * w).toInt(), (b[3] * w).toInt())

/** 박스가 글자 사각형을 여유(margin px) 있게 덮는가 */
private fun covers(box: IntArray, x0: Int, y0: Int, x1: Int, y1: Int, margin: Int = 1): Boolean =
    box[0] <= x0 - margin && box[1] <= y0 - margin && box[2] >= x1 + margin && box[3] >= y1 + margin

fun main() {
    val H = HudBands

    // ---- 1. 위치 상수와 반대 위치 ----
    t("SHIFT_PHONE = 0.0 · SHIFT_NO_CUTOUT = -0.085",
        H.SHIFT_PHONE == 0.0 && H.SHIFT_NO_CUTOUT == -0.085)
    t("normalizeShift(0.0) = 0.0 · (-0.085) = -0.085", H.normalizeShift(0.0) == 0.0 && H.normalizeShift(-0.085) == -0.085)
    t("normalizeShift: 아무 음수(≤ -0.04)는 -0.085 · 양수/0 은 0.0",
        H.normalizeShift(-0.1) == -0.085 && H.normalizeShift(-0.04) == -0.085 &&
            H.normalizeShift(0.05) == 0.0 && H.normalizeShift(0.0) == 0.0)
    t("otherShift: 0.0 ↔ -0.085", H.otherShift(0.0) == -0.085 && H.otherShift(-0.085) == 0.0 &&
        H.otherShift(0.02) == -0.085 && H.otherShift(-0.2) == 0.0)
    t("isNoCutout: 0.0 → false · -0.085 → true", !H.isNoCutout(0.0) && H.isNoCutout(-0.085))

    // ---- 2. 폰(컷아웃 있음) 밴드 — v1~v8 그대로, CP_X1 만 0.555 → 0.600 → 0.660 ----
    t("cpBand(0.0) = x 0.275..0.660 · y 0.1675..0.2251 (y 는 v1~v8 그대로)",
        boxNear(H.cpBand(0.0), 0.275, 0.1675, 0.660, 0.2251))
    t("CP_X1 0.660 > 옛 0.555·0.600 (긴 전투력 마지막 K 잘림 방지)",
        H.CP_X1 == 0.660 && H.CP_X1 > 0.600 && H.CP_X1 > 0.555)
    t("stageBand(0.0, false) = x 0.330..0.670 · y 0.5058..0.5623 (v1~v8 그대로)",
        boxNear(H.stageBand(0.0, false), 0.330, 0.5058, 0.670, 0.5623))
    t("stageBand(0.0, true) = x 0.385..0.605 · y 0.410..0.452 (보스 STB · v1~v8 그대로)",
        boxNear(H.stageBand(0.0, true), 0.385, 0.410, 0.605, 0.452))
    t("bossIconBand(0.0) = 0.205..0.280 × 0.327..0.400 (v1~v8 그대로)",
        boxNear(H.bossIconBand(0.0), 0.205, 0.327, 0.280, 0.400))
    t("bossHpBand(0.0) = 0.283..0.800 × 0.372..0.396 (v1~v8 그대로)",
        boxNear(H.bossHpBand(0.0), 0.283, 0.372, 0.800, 0.396))
    t("bossNameBand(0.0) = 0.276..0.509 × 0.333..0.372 (v1~v8 그대로)",
        boxNear(H.bossNameBand(0.0), 0.276, 0.333, 0.509, 0.372))

    // ---- 3. 컷아웃 없음(LD플레이어) 밴드 — 실측 글자를 충분히 덮는다 ----
    t("cpBand(-0.085) = x 0.275..0.660 · y 0.072..0.140",
        boxNear(H.cpBand(-0.085), 0.275, 0.072, 0.660, 0.140))
    t("stageBand(-0.085, false) = x 0.310..0.690 · y 0.410..0.478",
        boxNear(H.stageBand(-0.085, false), 0.310, 0.410, 0.690, 0.478))

    val W = 468   // LD플레이어 스크린샷의 게임 화면 폭
    val ldCp = px(H.cpBand(-0.085), W)
    t("LD 전투력 밴드 px $ldCp 가 글자 (133,47)-(264,57) 을 여유 있게 덮음 (위 여유 ${47 - ldCp[1]}px · 아래 ${ldCp[3] - 57}px)",
        covers(ldCp, 133, 47, 264, 57, 4) && 47 - ldCp[1] >= 8 && ldCp[3] - 57 >= 4)
    t("LD 전투력 밴드 왼쪽 ${ldCp[0]}px 은 순위 배지 \"349th\" 끝 124px 보다 오른쪽 (배지 안 들어옴)",
        ldCp[0] > 124)
    val ldSt = px(H.stageBand(-0.085, false), W)
    t("LD 단계 밴드 px $ldSt 가 글자 (171,202)-(294,213) 을 여유 있게 덮음",
        covers(ldSt, 171, 202, 294, 213, 4) && 202 - ldSt[1] >= 8 && ldSt[3] - 213 >= 8)

    // ---- 4. 폰 밴드는 LD 화면에서 빗나간다 (= -0.085 보정이 필요했던 이유) ----
    val phoneCp = px(H.cpBand(0.0), W)
    t("폰 전투력 밴드 px $phoneCp 는 LD 글자 y 47..57 과 겹치지 않는다",
        phoneCp[1] > 57 || phoneCp[3] < 47)
    val phoneSt = px(H.stageBand(0.0, false), W)
    t("폰 단계 밴드 px $phoneSt 는 LD 글자 y 202..213 과 겹치지 않는다",
        phoneSt[1] > 213 || phoneSt[3] < 202)
    t("옛 CP_X1 0.555 로 LD 글자(끝 264px)를 자르면 마지막이 잘린다: 0.555×468 = ${(0.555 * W).toInt()} < 264",
        (0.555 * W).toInt() < 264 && ldCp[2] >= 264)
    t("폰 실측(955×2048): 옛 CP_X1 0.555 픽셀 = ${(0.555 * 955).toInt()} · v8.0 0.660 픽셀 = ${(0.660 * 955).toInt()} (글자 끝 0.541W=517px 보다 큼)",
        (0.555 * 955).toInt() == 530 && (0.660 * 955).toInt() == 630 && 517 < 630)

    // ---- 5. 보스 HUD 박스는 y 만 shiftW 만큼 움직인다 ----
    t("bossIconBand(-0.085) = 0.205..0.280 × 0.242..0.315 (y 만 -0.085)",
        boxNear(H.bossIconBand(-0.085), 0.205, 0.242, 0.280, 0.315))
    t("bossHpBand(-0.085) = 0.283..0.800 × 0.287..0.311",
        boxNear(H.bossHpBand(-0.085), 0.283, 0.287, 0.800, 0.311))
    t("bossNameBand(-0.085) = 0.276..0.509 × 0.248..0.287",
        boxNear(H.bossNameBand(-0.085), 0.276, 0.248, 0.509, 0.287))
    t("stageBand(-0.085, true) = 보스 STB 를 y 로 -0.085: 0.385..0.605 × 0.325..0.367",
        boxNear(H.stageBand(-0.085, true), 0.385, 0.325, 0.605, 0.367))
    t("stageBand(-0.085, true) 는 LD 일반 단계 밴드(y 0.410..0.478)와 겹치지 않는다",
        H.stageBand(-0.085, true)[3] < H.ST_LD_Y0)

    // ---- 6. HudShiftTracker: 처음에는 폰 밴드, 반대 밴드에서 한 번 읽히면 그 위치로 확정 ----
    val tr = HudShiftTracker()
    t("새 트래커: shiftW 0.0 · 미확정 · 첫 프레임에 반대 밴드 시도",
        tr.shiftW() == 0.0 && !tr.isConfirmed() && tr.shouldProbeAlt() && tr.altShiftW() == -0.085)
    tr.onMiss()
    t("1번 실패: misses=1 → 반대 밴드 시도 안 함(4번째 실패마다만)",
        tr.failedStreak() == 1 && !tr.shouldProbeAlt() && !tr.isConfirmed())
    tr.onMiss(); tr.onMiss()
    t("3번 실패: 여전히 시도 안 함", tr.failedStreak() == 3 && !tr.shouldProbeAlt())
    tr.onMiss()
    t("4번 실패: 다시 반대 밴드 시도", tr.failedStreak() == 4 && tr.shouldProbeAlt())

    // LD플레이어 첫 프레임: 폰 밴드 실패 → 반대 밴드(-0.085)에서 성공 → 위치 전환·확정
    val trLd = HudShiftTracker()
    t("LD 시나리오: 첫 프레임 반대 밴드 시도 = true", trLd.shouldProbeAlt() && trLd.altShiftW() == -0.085)
    val switchedLd = trLd.onHit(-0.085)
    t("LD 시나리오: 반대 밴드 성공 → -0.085 로 전환(switched=true) · 확정",
        switchedLd && trLd.shiftW() == -0.085 && trLd.isConfirmed())
    t("LD 시나리오: 확정 뒤에는 반대 밴드를 아예 시도하지 않는다 (추가 OCR 0)",
        !trLd.shouldProbeAlt() && trLd.altShiftW() == 0.0)
    t("LD 시나리오: 확정 뒤 같은 위치로 계속 성공 → switched=false",
        !trLd.onHit(-0.085) && trLd.shiftW() == -0.085 && trLd.isConfirmed())
    t("LD 시나리오: 확정 뒤 5번 실패해도 재탐색 안 함",
        run {
            repeat(5) { trLd.onMiss() }
            trLd.isConfirmed() && !trLd.shouldProbeAlt() && trLd.failedStreak() == 5
        })
    t("LD 시나리오: 12번 연속 실패 → 확정 해제 · 다시 탐색",
        run {
            repeat(7) { trLd.onMiss() }
            !trLd.isConfirmed() && trLd.failedStreak() == 0 && trLd.shouldProbeAlt()
        })

    // 폰 시나리오: 첫 프레임에 폰 밴드에서 성공 → 0.0 확정 → 이후 추가 OCR 없음
    val trPhone = HudShiftTracker()
    val switchedPhone = trPhone.onHit(0.0)
    t("폰 시나리오: 0.0 에서 성공 → 전환 없음 · 확정 · 이후 반대 밴드 시도 없음",
        !switchedPhone && trPhone.shiftW() == 0.0 && trPhone.isConfirmed() && !trPhone.shouldProbeAlt())

    // 저장된 위치 복원
    val trSaved = HudShiftTracker(-0.085, true)
    t("저장값 복원: shiftW -0.085 · 확정 상태 · 반대 밴드 시도 없음",
        trSaved.shiftW() == -0.085 && trSaved.isConfirmed() && !trSaved.shouldProbeAlt())
    val trSaved0 = HudShiftTracker(0.0, true)
    t("저장값 복원(폰): shiftW 0.0 · 확정 · 반대 밴드 시도 없음",
        trSaved0.shiftW() == 0.0 && trSaved0.isConfirmed() && !trSaved0.shouldProbeAlt())

    // 확정 뒤 다른 위치로 읽히면 그쪽으로 다시 전환
    val trBack = HudShiftTracker(-0.085, true)
    trBack.onMiss(); trBack.onMiss(); trBack.onMiss()
    t("전환 왕복: -0.085 확정 뒤 0.0 성공 → switched=true · 0.0 확정",
        trBack.onHit(0.0) && trBack.shiftW() == 0.0 && trBack.isConfirmed() && trBack.failedStreak() == 0)

    // ---- 7. v8.0: CP_X1 0.660 확대 (폰·LD·태블릿 공통) ----
    t("CP_X1 0.660 · CP_LD_X1 0.660 (v8.0: 0.600 → 0.660)",
        H.CP_X1 == 0.660 && H.CP_LD_X1 == 0.660 && H.CP_X1 > 0.600)
    t("cpBand(0.0) = x 0.275..0.660 · y 0.1675..0.2251 (폰 y 그대로 · 오른쪽만 확대)",
        boxNear(H.cpBand(0.0), 0.275, 0.1675, 0.660, 0.2251))
    t("cpBand(-0.085) = x 0.275..0.660 · y 0.072..0.140 (LD)",
        boxNear(H.cpBand(-0.085), 0.275, 0.072, 0.660, 0.140))
    t("폰 0.660×955 = ${(0.660 * 955).toInt()}px < 축복 배지 시작 0.703W=${(0.703 * 955).toInt()}px (안 겹침)",
        (0.660 * 955).toInt() == 630 && 630 < (0.703 * 955).toInt())
    t("LD 0.660×468 = ${(0.660 * 468).toInt()}px < 축복 배지 시작 0.705W=${(0.705 * 468).toInt()}px (안 겹침)",
        (0.660 * 468).toInt() == 308 && 308 < (0.705 * 468).toInt())
    t("LD 최대 자릿수 999T 999G 999M 999K 도 0.660W 안: 0.284W + 19자×0.0175W = 0.617W < 0.660W",
        0.284 + 19 * 0.0175 < 0.660)
    t("LD 전투력 글자 끝 264px < 0.660×468=308px (여유 ${308 - 264}px)",
        264 < (0.660 * 468).toInt())
    t("폰 전투력 글자 끝 517px < 0.660×955=630px (여유 ${630 - 517}px)",
        517 < (0.660 * 955).toInt())

    // ---- 8. v8.0: 갤탭 S7 FE(10:16) 전용 밴드 ----
    t("CP_TAB = x 0.256..0.660 · y 0.070..0.140",
        boxNear(H.cpBand(0.0, true), 0.256, 0.070, 0.660, 0.140))
    t("cpBand(-0.085, tablet=true) 도 같은 태블릿 밴드 (shift 무관)",
        boxNear(H.cpBand(-0.085, true), 0.256, 0.070, 0.660, 0.140))
    t("ST_TAB = x 0.330..0.665 · y 0.376..0.436",
        boxNear(H.stageBand(0.0, false, true), 0.330, 0.376, 0.665, 0.436))
    t("stageBand(-0.085, false, tablet=true) 도 같은 태블릿 밴드",
        boxNear(H.stageBand(-0.085, false, true), 0.330, 0.376, 0.665, 0.436))
    t("태블릿 보스 단계는 STB 를 shift(-0.085) 로만 옮긴 값 그대로 (실측 전 추정 · 회귀 없음)",
        boxNear(H.stageBand(-0.085, true, true), 0.385, 0.325, 0.605, 0.367))
    t("tablet=false 는 v7.9 와 같다: cpBand(0.0, false) · stageBand(0.0, false, false)",
        boxNear(H.cpBand(0.0, false), 0.275, 0.1675, 0.660, 0.2251) &&
            boxNear(H.stageBand(0.0, false, false), 0.330, 0.5058, 0.670, 0.5623))

    val TW = 1280   // 갤탭 화면 사진 → 논리 1280×2048
    val tabCp = px(H.cpBand(-0.085, true), TW)
    t("태블릿 전투력 밴드 px $tabCp 가 글자 (361,118)-(657,139) 를 여유 있게 덮음 (좌 ${361 - tabCp[0]}px · 우 ${tabCp[2] - 657}px)",
        covers(tabCp, 361, 118, 657, 139, 8) && 361 - tabCp[0] >= 20 && tabCp[2] - 657 >= 20)
    t("태블릿 전투력 밴드 왼쪽 ${tabCp[0]}px 은 순위 배지 350th 끝 ${(0.226 * TW).toInt()}px 보다 오른쪽",
        tabCp[0] > (0.226 * TW).toInt())
    t("태블릿 전투력 밴드 오른쪽 ${tabCp[2]}px 은 축복 배지 시작 ${(0.737 * TW).toInt()}px 보다 왼쪽 (여유 ${(0.737 * TW).toInt() - tabCp[2]}px)",
        tabCp[2] < (0.737 * TW).toInt())
    t("태블릿 전투력 밴드 위쪽 ${tabCp[1]}px 은 'Lv.331 누렁이' 끝 0.067W=${(0.067 * TW).toInt()}px 보다 아래",
        tabCp[1] > (0.067 * TW).toInt())
    t("태블릿 전투력 밴드 아래쪽 ${tabCp[3]}px 은 버프 아이콘 시작 0.154W=${(0.154 * TW).toInt()}px 보다 위",
        tabCp[3] < (0.154 * TW).toInt())

    val tabSt = px(H.stageBand(-0.085, false, true), TW)
    t("태블릿 단계 밴드 px $tabSt 가 글자 (532,505)-(795,528) 를 여유 있게 덮음 (위 ${505 - tabSt[1]}px · 아래 ${tabSt[3] - 528}px)",
        covers(tabSt, 532, 505, 795, 528, 8) && 505 - tabSt[1] >= 20 && tabSt[3] - 528 >= 20)
    t("태블릿 단계 밴드 위쪽 ${tabSt[1]}px 은 '차원 보스 소환' 버튼 끝 0.373W=${(0.373 * TW).toInt()}px 아래에서 시작",
        tabSt[1] >= (0.373 * TW).toInt())
    val ldStTab = px(H.stageBand(-0.085, false, false), TW)
    t("옛 LD 단계 밴드 px $ldStTab 는 태블릿 단계 글자(505..528) 중심 516px 을 못 덮는다 (y0 ${ldStTab[1]}px ≥ 0.410W=524px) — 태블릿에서 '단계 인식 중…' 원인",
        ldStTab[1] >= 524 && !(ldStTab[1] <= 516 && ldStTab[3] >= 516))
    t("옛 LD 전투력 밴드(CP_X1 0.600 → 768px)는 태블릿 전투력 글자 끝 657px 을 이미 덮었다 — 컷:- 는 단계 미인식 때문",
        657 < (0.600 * TW).toInt() && 657 < (0.660 * TW).toInt())

    println()
    println("HudBands tests: passed=$passed failed=$failed")
    if (failed > 0) {
        throw RuntimeException("HudBands tests failed: $failed")
    }
}
