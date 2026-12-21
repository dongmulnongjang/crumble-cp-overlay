package com.chunseongjun.crumbleoverlay

/**
 * 전투 HUD OCR 밴드와 상단 HUD 위치 보정 (v8.0 · 순수 Kotlin, Android 의존 없음).
 *
 * 쿠키런: 크럼블의 전투 HUD(전투력 · 차원의 이면 N단계 · 보스 배지/HP/이름)는 화면 위쪽에 붙어
 * 있고, 화면 폭 W 에 맞춰 커진다. 그런데 폰에서는 카메라 컷아웃/상태바 자리를 피해 게임 화면이
 * 조금 아래에서 시작하므로 상단 HUD 가 그만큼(≈ 0.085W) 아래로 내려와 있다.
 * LD플레이어처럼 위쪽 컷아웃/상태바가 없는 화면에서는 상단 HUD 가 폭의 8.5% 만큼 **위로** 올라간다.
 *
 * 세 가지 HUD 배치가 있다:
 *  - 폰(컷아웃 있음, 9:19.3 — shift = 0.0)
 *      전투력   x 0.275..0.660  y 0.1675..0.2251 W  (955×2048 실측 · v8.0: CP_X1 0.660)
 *      단계(일반) x 0.330..0.670  y 0.5058..0.5623 W
 *      단계(보스) x 0.385..0.605  y 0.410..0.452 W   (보스 HP 바 아래)
 *      보스 배지 x 0.205..0.280  y 0.327..0.400 W / HP 바 x 0.283..0.800  y 0.372..0.396 W
 *      보스 이름 x 0.276..0.509  y 0.333..0.372 W
 *  - 컷아웃 없음(LD플레이어 등, shift = -0.085)
 *      2026-12-21 LD플레이어 스크린샷 실측 (게임 화면 폭 468px, 컷아웃/상태바 없음):
 *        전투력 "2T 183G 992M 838K": 글자 x 0.284..0.564W · y 0.100..0.122W
 *          (왼쪽 순위 배지 "349th" 끝은 x 0.265W → CP_X0 0.275 로 안 들어온다)
 *          → x 0.275..0.660W · y 0.072..0.140W  (v8.0: CP_X1 0.600 → 0.660)
 *        단계 "차원의 이면 26단계 반복 중…": 글자 x 0.365..0.628W · y 0.432..0.455W
 *          → x 0.310..0.690W · y 0.410..0.478W
 *      보스 HUD(배지·HP 바·이름)와 보스 전용 단계 밴드(STB)는 폰 박스를 shiftW 만큼 y 로만 옮긴다.
 *  - 태블릿(갤탭 S7 FE 10:16 — v8.0 신규, `tablet=true`)
 *      2026-12-22 갤탭 실제 화면 사진(1536×2048) 실측 → 10:16 논리좌표(1280×2048 기준) 비율:
 *        전투력 "2T 329G 495M 562K": 글자 x 0.282..0.513W · y 0.092..0.109W
 *          (순위 배지 "350th" 끝 x 0.226W · 검 아이콘 0.257..0.277W · 글자 시작 0.282W)
 *          → x 0.256..0.660W · y 0.070..0.140W
 *        단계 "차원의 이면 26단계 반복 중…": 글자 x 0.416..0.621W · y 0.394..0.412W
 *          (알약 배경 x 0.352..0.631W · y 0.388..0.415W · 위 버튼 "차원 보스 소환" 끝 y 0.373W)
 *          → x 0.330..0.665W · y 0.376..0.436W
 *      태블릿은 폰/LD 와 달리 세로 UI 가 압축돼 있다(10:16). 그래서 LD 단계 밴드(y 0.410..0.478)가
 *      태블릿 단계 알약(y 0.393..0.410)을 아래에서 잘라 "단계 인식 중… / 컷: -" 가 됐다.
 *      태블릿은 위쪽 컷아웃/상태바가 없으므로 보스 HUD 는 shiftW = SHIFT_NO_CUTOUT(-0.085) 만큼
 *      y 로만 옮긴 폰 실측 박스를 쓴다 (태블릿 보스 화면 실측은 아직 없음 · 추정값).
 *
 * v7.9: CP_X1 을 0.555 → 0.600 으로 넓혔다. "2T 183G 992M 838K" 처럼 2T + 세 자리 G/M/K 가
 *   이어지면 글자가 0.564W 까지 차서 마지막 K 가 0.555 밴드 밖으로 잘렸다.
 * v8.0: CP_X1 을 0.600 → 0.660 으로 더 넓혔다 (10T·999T 처럼 자릿수가 긴 전투력도 0.62W 안쪽).
 *   축복 배지(폰 0.703W · LD 0.705W · 갤탭 0.737W)보다 0.04W 이상 왼쪽에서 끝나 안 겹친다.
 *   태블릿 전용 밴드(CP_TAB_* · ST_TAB_*) 추가.
 */
object HudBands {

    /** 폰(컷아웃·상태바 영역 있음) 기준 — v1~v8 과 100% 같음 */
    const val SHIFT_PHONE = 0.0
    /** LD플레이어 등 위쪽 컷아웃/상태바가 없는 화면 — 상단 HUD 가 폭의 8.5% 위로 올라간다 */
    const val SHIFT_NO_CUTOUT = -0.085

    // ---- 폰(컷아웃) 밴드: 955×2048 실측 (화면 폭 W 비율, 위에서부터) ----
    const val CP_X0 = 0.275
    const val CP_Y0 = 0.1675
    const val CP_X1 = 0.660     // v7.9: 0.555 → 0.600 · v8.0: 0.600 → 0.660 (긴 전투력 끝 K 잘림 방지)
    const val CP_Y1 = 0.2251
    const val ST_X0 = 0.330
    const val ST_Y0 = 0.5058
    const val ST_X1 = 0.670
    const val ST_Y1 = 0.5623
    const val STB_X0 = 0.385
    const val STB_Y0 = 0.410
    const val STB_X1 = 0.605
    const val STB_Y1 = 0.452

    // ---- 컷아웃 없음(LD플레이어) 밴드: 2026-12-21 LD 스크린샷 실측 ----
    const val CP_LD_X0 = 0.275
    const val CP_LD_Y0 = 0.072
    const val CP_LD_X1 = 0.660   // v8.0: 0.600 → 0.660
    const val CP_LD_Y1 = 0.140
    const val ST_LD_X0 = 0.310
    const val ST_LD_Y0 = 0.410
    const val ST_LD_X1 = 0.690
    const val ST_LD_Y1 = 0.478

    // ---- 태블릿(갤탭 S7 FE 10:16) 밴드: 2026-12-22 갤탭 화면 사진 실측 (v8.0) ----
    const val CP_TAB_X0 = 0.256
    const val CP_TAB_Y0 = 0.070
    const val CP_TAB_X1 = 0.660
    const val CP_TAB_Y1 = 0.140
    const val ST_TAB_X0 = 0.330
    const val ST_TAB_Y0 = 0.376
    const val ST_TAB_X1 = 0.665
    const val ST_TAB_Y1 = 0.436

    // ---- 보스 HUD 박스: 폰 실측 (x 는 그대로, y 는 shiftW 만큼 같이 움직인다) ----
    const val BOSS_NAME_X0 = 0.276
    const val BOSS_NAME_Y0 = 0.333
    const val BOSS_NAME_X1 = 0.509
    const val BOSS_NAME_Y1 = 0.372
    const val BOSS_ICON_X0 = 0.205
    const val BOSS_ICON_Y0 = 0.327
    const val BOSS_ICON_X1 = 0.280
    const val BOSS_ICON_Y1 = 0.400
    const val BOSS_HP_X0 = 0.283
    const val BOSS_HP_Y0 = 0.372
    const val BOSS_HP_X1 = 0.800
    const val BOSS_HP_Y1 = 0.396

    /** 0.0 에서 멀리(≤ -0.04) 있으면 컷아웃 없는 화면(위로 올라간 HUD)으로 본다 */
    fun isNoCutout(shiftW: Double): Boolean = shiftW <= -0.04

    /** 아무 값이나 SHIFT_PHONE(0.0) 또는 SHIFT_NO_CUTOUT(-0.085) 로 맞춘다 */
    fun normalizeShift(shiftW: Double): Double = if (isNoCutout(shiftW)) SHIFT_NO_CUTOUT else SHIFT_PHONE

    /** 반대 위치 — 0.0 ↔ -0.085 */
    fun otherShift(shiftW: Double): Double = if (isNoCutout(shiftW)) SHIFT_PHONE else SHIFT_NO_CUTOUT

    /** 전투력 밴드 (x0, y0, x1, y1) — 화면 폭 W 비율. tablet=true 면 갤탭 전용 밴드 */
    fun cpBand(shiftW: Double, tablet: Boolean = false): DoubleArray {
        if (tablet) return doubleArrayOf(CP_TAB_X0, CP_TAB_Y0, CP_TAB_X1, CP_TAB_Y1)
        val s = normalizeShift(shiftW)
        if (s == SHIFT_NO_CUTOUT) return doubleArrayOf(CP_LD_X0, CP_LD_Y0, CP_LD_X1, CP_LD_Y1)
        return doubleArrayOf(CP_X0, CP_Y0, CP_X1, CP_Y1)
    }

    /**
     * 단계 밴드 (x0, y0, x1, y1) — bossHud=true 면 보스 HP 바 아래의 보스 전용 밴드(STB).
     * tablet=true 면(일반 단계) 갤탭 전용 밴드. 태블릿 보스 HUD 는 아직 실측이 없어 STB 를 shift 로만 옮긴다.
     */
    fun stageBand(shiftW: Double, bossHud: Boolean, tablet: Boolean = false): DoubleArray {
        val s = normalizeShift(shiftW)
        if (bossHud) return doubleArrayOf(STB_X0, STB_Y0 + s, STB_X1, STB_Y1 + s)
        if (tablet) return doubleArrayOf(ST_TAB_X0, ST_TAB_Y0, ST_TAB_X1, ST_TAB_Y1)
        if (s == SHIFT_NO_CUTOUT) return doubleArrayOf(ST_LD_X0, ST_LD_Y0, ST_LD_X1, ST_LD_Y1)
        return doubleArrayOf(ST_X0, ST_Y0, ST_X1, ST_Y1)
    }

    /** 보스 배지(빨간 악마 아이콘) 박스 — y 만 shiftW 만큼 이동 */
    fun bossIconBand(shiftW: Double): DoubleArray {
        val s = normalizeShift(shiftW)
        return doubleArrayOf(BOSS_ICON_X0, BOSS_ICON_Y0 + s, BOSS_ICON_X1, BOSS_ICON_Y1 + s)
    }

    /** 보스 HP 바(분홍 채움) 박스 — y 만 shiftW 만큼 이동 */
    fun bossHpBand(shiftW: Double): DoubleArray {
        val s = normalizeShift(shiftW)
        return doubleArrayOf(BOSS_HP_X0, BOSS_HP_Y0 + s, BOSS_HP_X1, BOSS_HP_Y1 + s)
    }

    /** 보스 이름 OCR 박스 — y 만 shiftW 만큼 이동 */
    fun bossNameBand(shiftW: Double): DoubleArray {
        val s = normalizeShift(shiftW)
        return doubleArrayOf(BOSS_NAME_X0, BOSS_NAME_Y0 + s, BOSS_NAME_X1, BOSS_NAME_Y1 + s)
    }
}

/**
 * 상단 HUD 밴드 위치(폰 0.0 / 컷아웃 없음 -0.085W)를 스스로 찾아 기억한다. (순수 Kotlin)
 *
 *  - 처음에는 폰(0.0) 밴드로 읽는다. 못 읽으면 반대 밴드(-0.085)를 한 번 더 시도하고,
 *    반대 밴드에서 **한 번이라도** 읽히면 그 위치로 바꾸고 '확정'한다.
 *  - 확정 뒤에는 반대 밴드를 아예 시도하지 않는다 → LD플레이어에서도 추가 OCR 이 0.
 *  - 확정 뒤에도 MISSES_BEFORE_REPROBE 프레임 연속으로 못 읽으면 다시 탐색한다
 *    (기기 설정이 바뀌었거나 저장된 위치가 틀렸을 때 스스로 고쳐지게).
 *  - 미확정 상태에서는 모든 프레임에 반대 밴드를 시도하지 않고 첫 실패와 그 뒤 PROBE_EVERY_MISSES 번째
 *    실패마다만 시도한다 (전투 화면이 아닐 때 OCR 이 두 배로 늘지 않게).
 *  - 태블릿(갤탭 10:16)은 v8.0 부터 HudBands 의 태블릿 전용 밴드를 쓰므로 이 트래커를 쓰지 않는다
 *    (OverlayService 가 태블릿이면 shiftW = SHIFT_NO_CUTOUT 고정 · 반대 밴드 탐색 끔).
 *
 * captureFrame(작업 스레드)과 OCR 콜백(메인 스레드)이 함께 쓰므로 모든 메서드는 synchronized.
 */
class HudShiftTracker(shiftW: Double = HudBands.SHIFT_PHONE, confirmed: Boolean = false) {

    private var shift = HudBands.normalizeShift(shiftW)
    private var done = confirmed
    private var misses = 0

    @Synchronized fun shiftW(): Double = shift

    @Synchronized fun isConfirmed(): Boolean = done

    @Synchronized fun failedStreak(): Int = misses

    /** 지금 위치의 반대 밴드 (0.0 ↔ -0.085) */
    @Synchronized fun altShiftW(): Double = HudBands.otherShift(shift)

    /** 이번 프레임에 반대 밴드까지 시도할지 */
    @Synchronized fun shouldProbeAlt(): Boolean = !done && misses % PROBE_EVERY_MISSES == 0

    /**
     * 이번 프레임에서 밴드 위치 shiftUsed 로 전투력 또는 단계를 읽었다.
     * @return 밴드 위치가 바뀌었으면 true (호출한 쪽에서 저장·로그)
     */
    @Synchronized fun onHit(shiftUsed: Double): Boolean {
        val target = HudBands.normalizeShift(shiftUsed)
        val switched = target != shift
        shift = target
        done = true
        misses = 0
        return switched
    }

    /** 이번 프레임은 현재 밴드(와 시도한 반대 밴드) 모두 못 읽었다 */
    @Synchronized fun onMiss() {
        misses++
        if (done && misses >= MISSES_BEFORE_REPROBE) {
            done = false
            misses = 0
        }
    }

    companion object {
        /** 미확정일 때 반대 밴드를 시도하는 실패 간격 (프레임 수) */
        const val PROBE_EVERY_MISSES = 4
        /** 확정 뒤에도 이만큼 연속으로 못 읽으면 다시 탐색 */
        const val MISSES_BEFORE_REPROBE = 12
    }
}
