package com.chunseongjun.crumbleoverlay

import java.util.Locale

/**
 * 기기 화면 비율 프로필 (v7).
 *
 * 쿠키런: 크럼블의 UI 는 화면 폭(W)에 맞춰 커지고, 위쪽 HUD 는 위에서부터·아래쪽 바는 아래에서부터
 * W 비율로 자리를 잡는다. 그래서 폰(9:19.3, H/W≈2.14)에서 잰 비율을 화면 비율이 다른 태블릿
 * (갤럭시 탭 S7 FE, 10:16, H/W=1.60)에 그대로 쓰면 위·아래 UI 가 서로 다른 곳에 그려져 어긋난다.
 *
 * v7 에서는 실측 스크린샷이 있는 태블릿 화면은 정확한 픽셀 비율로 바꾸고, 나머지는 폰 비율을 그대로
 * 쓴다(비율 추정). Android API 에 의존하지 않아 단위 테스트(ScreenProfileTest.kt)로 검증한다.
 *
 *  - 폰(PHONE): v1~v6 좌표 그대로 (955×2048 · 420×902 실측). 기본값이면 v6 와 100% 동일하다.
 *  - 태블릿(TABLET_10_16): 1280×2048 (10:16, 갤탭 S7 FE) 실측 스크린샷 2026-12-20 첨부 4장 기준.
 *      · 쿠키 상세  Screenshot_20261220_033732_CookieRun Crumble-b3ab251b… (실측)
 *      · 아레나     Screenshot_20261220_033643_CookieRun Crumble-b53f54daf9… (실측)
 *      · 의뢰 지도  Screenshot_20261220_033623_CookieRun Crumble-78802aea56… (실측)
 *      · 쿠키 목록  Screenshot_20261220_033657_CookieRun Crumble-01976b570a… (실측)
 *      · 초기화 팝업 · 롱프레스 스테퍼 · 크럼블 던전 · 골라보기 필터 팝업 · 전투 HUD(전투력·단계·보스)
 *        → 태블릿 전용 실측이 아직 없어 폰 비율 그대로 (비율 추정)
 * ※ 닉네임·계정값은 어디에도 쓰지 않는다.
 */
enum class DeviceProfile(val id: String, val label: String) {
    PHONE("phone", "폰 (S23 Ultra 등 · 9:19.3)"),
    TABLET_10_16("tablet_10_16", "태블릿 (갤탭 S7 FE · 10:16)")
}

/** 화면 픽셀 좌표 (순수 Kotlin 용 — Android Point 대신) */
data class TapXY(val x: Float, val y: Float)

object ScreenProfile {

    // MainActivity 스피너 순서와 같은 값
    const val SELECT_AUTO = "auto"
    const val SELECT_PHONE = "phone"
    const val SELECT_TABLET = "tablet_10_16"

    /** 세로/가로 비율(긴 변/짧은 변)이 이 값보다 작으면 자동 감지로 태블릿(10:16) 프로필을 고른다. 폰 9:19.3 = 2.14, 갤탭 10:16 = 1.60 */
    const val AUTO_TABLET_MAX_RATIO = 1.85

    val SELECTIONS = listOf(SELECT_AUTO, SELECT_PHONE, SELECT_TABLET)
    val SELECTION_LABELS = listOf(
        "자동 감지 (폰 / 갤탭 S7 FE)",
        "폰 (S23 Ultra 등 · 9:19.3)",
        "태블릿 (갤탭 S7 FE · 10:16)"
    )

    /** 어떤 문자열이 와도 "auto" | "phone" | "tablet_10_16" 중 하나로 맞춘다. */
    fun normalizeSelection(selection: String?): String = when (selection) {
        SELECT_PHONE -> SELECT_PHONE
        SELECT_TABLET -> SELECT_TABLET
        else -> SELECT_AUTO
    }

    fun selectionIndex(selection: String?): Int =
        SELECTIONS.indexOf(normalizeSelection(selection)).coerceAtLeast(0)

    fun selectionAt(index: Int): String = SELECTIONS.getOrElse(index) { SELECT_AUTO }

    /**
     * 지금 화면 크기와 사용자 선택으로 실제 프로필을 정한다.
     *  - 수동 "폰"/"태블릿" 선택 → 그대로
     *  - "자동" → 긴 변/짧은 변 비율 < 1.85 이면 태블릿(10:16), 아니면 폰(9:19.3).
     *    (가로/세로 방향과 무관하게 같은 결과 — 폰 가로 2316×1080 도 2.14 → 폰)
     *    화면 크기를 모르면 폰(v6 와 동일).
     */
    fun resolve(selection: String?, w: Float, h: Float): DeviceProfile {
        when (normalizeSelection(selection)) {
            SELECT_PHONE -> return DeviceProfile.PHONE
            SELECT_TABLET -> return DeviceProfile.TABLET_10_16
        }
        if (w <= 0f || h <= 0f) return DeviceProfile.PHONE
        val longSide = maxOf(w, h)
        val shortSide = minOf(w, h)
        if (shortSide <= 0f) return DeviceProfile.PHONE
        return if (longSide / shortSide < AUTO_TABLET_MAX_RATIO) DeviceProfile.TABLET_10_16 else DeviceProfile.PHONE
    }

    fun isTablet(selection: String?, w: Float, h: Float): Boolean =
        resolve(selection, w, h) == DeviceProfile.TABLET_10_16

    /** "1.60" 같은 긴 변/짧은 변 비율 글자 (세로·가로 방향 무관) */
    fun ratioText(w: Float, h: Float): String {
        if (w <= 0f || h <= 0f) return "-"
        val longSide = maxOf(w, h).toDouble()
        val shortSide = minOf(w, h).toDouble()
        return String.format(Locale.US, "%.2f", longSide / shortSide)
    }

    /** 메인 화면 안내 줄: 지금 화면과 적용 프로필, 실측/추정 범위를 솔직하게 적는다. */
    fun describe(selection: String?, w: Float, h: Float): String {
        val p = resolve(selection, w, h)
        val sel = normalizeSelection(selection)
        val head = if (w > 0f && h > 0f) {
            val ww = Math.round(w)
            val hh = Math.round(h)
            "지금 화면: " + ww + "×" + hh + " (긴 변/짧은 변 " + ratioText(w, h) + ") → "
        } else {
            "지금 화면: 크기 확인 중 → "
        }
        val mode = if (sel == SELECT_AUTO) "자동 감지" else "수동 선택"
        if (p == DeviceProfile.TABLET_10_16) {
            return head + "태블릿 (갤탭 S7 FE · 10:16) 프로필 · " + mode + "\n" +
                "실측 완료: 쿠키 상세 · 아레나 · 의뢰 지도 · 쿠키 목록\n" +
                "비율 추정(폰 비율 그대로): 초기화 팝업 · 롱프레스 스테퍼 · 크럼블 던전 · 골라보기 필터 · 전투 HUD · 길드 토벌전"
        }
        return head + "폰 (9:19.3) 프로필 · " + mode + "\n" +
            "v1~v6 폰 좌표 그대로예요. (S23 Ultra 등 9:19.3 실측 기준)"
    }

    /** 로그용 한 줄 요약 */
    fun shortName(profile: DeviceProfile): String =
        if (profile == DeviceProfile.TABLET_10_16) "tablet_10_16(1280×2048 기준)" else "phone(955×2048 기준)"
}

/**
 * 갤럭시 탭 S7 FE (10:16, 1280×2048 스크린샷) 실측 좌표.
 *
 *  - 위쪽 기준 y = 비율 × W  (tapTop / boxTop 의 y0, y1)
 *  - 아래쪽 기준 y = H − 비율 × W  (fromBottom)
 *  - 박스 좌표는 픽셀(1280×2048)로 잰 글자/버튼 bbox 에 여유를 조금 둔 값이다.
 *  - 실측이 없는 화면은 여기 넣지 않고 AutoMoveAccessibilityService / OverlayService 의 폰 상수를 그대로 쓴다.
 */
object TabletGeometry {

    // =====================================================================
    // 1) 쿠키 상세 (실측 · Screenshot_20261220_033732, 1280×2048)
    //    - 이름 "바다요정 쿠키"  px x 412..611,  y 1028..1061
    //    - Level "140/140"      px x 683..1074, y 1326..1405  ("Level" 글자 포함 683..1074)
    //    - 공격력 "24.18M"       px x 285..439,  y 1478..1513
    //    - Lv 초기화 초록 아이콘 px 1080..1180 × 1329..1410, 중심 (1130, 1370)
    //    - > 다음 화살표 탭      px 1180..1280 × 934..1039, 중심 (1230, 986)
    //    - < 이전 화살표 탭      px 0..105 × 934..1039, 중심 (55, 986)
    // =====================================================================
    const val CD_COOKIE_NEXT_X = 0.961f
    const val CD_COOKIE_NEXT_Y = 0.770f
    const val CD_COOKIE_PREV_X = 0.043f
    const val CD_COOKIE_PREV_Y = 0.770f
    const val CD_LV_RESET_X = 0.883f
    const val CD_LV_RESET_Y = 1.070f

    const val VD_NAME_X0 = 0.316f
    const val VD_NAME_Y0 = 0.797f
    const val VD_NAME_X1 = 0.780f
    const val VD_NAME_Y1 = 0.834f
    const val VD_LEVEL_X0 = 0.527f
    const val VD_LEVEL_Y0 = 1.030f
    const val VD_LEVEL_X1 = 0.841f
    const val VD_LEVEL_Y1 = 1.102f
    const val VD_ATK_X0 = 0.215f
    const val VD_ATK_Y0 = 1.148f
    const val VD_ATK_X1 = 0.350f
    const val VD_ATK_Y1 = 1.190f

    // =====================================================================
    // 2) 아레나 도전 상대 (실측 · Screenshot_20261220_033643, 1280×2048)
    //    - 상대 전투력 "197.87K"  px x 730..887,  y 226..254   (분홍 배경 · 흰 글자)
    //    - 내 전투력 "315.58M"    px x 215..378,  y 917..943
    //    - 티켓 "85/6"            px x 601..663,  y 1543..1561
    //    - 새로고침 버튼 글자      px x 1041..1162, y 1493..1525
    //    - 도전하기 주황 버튼      px 403..871 × 1460..1565, 중심 (637, 1512)
    //    - 새로고침 초록 버튼      px 968..1234 × 1470..1552, 중심 (1101, 1510)
    //    ※ 상대 투력 박스(0.560~0.700 × 0.174~0.202W)는 숫자 줄만 담아 배경 분홍이
    //      "빨간 글자" 로 세어지지 않는다 (실측 red 0.000 / white 0.228).
    // =====================================================================
    const val ARENA_CHALLENGE_X = 0.498f
    const val ARENA_CHALLENGE_FROM_BOTTOM = 0.419f
    const val ARENA_REFRESH_X = 0.860f
    const val ARENA_REFRESH_FROM_BOTTOM = 0.420f

    const val AR_OPP_X0 = 0.560f
    const val AR_OPP_Y0 = 0.174f
    const val AR_OPP_X1 = 0.700f
    const val AR_OPP_Y1 = 0.202f
    const val AR_MY_X0 = 0.160f
    const val AR_MY_Y0 = 0.711f
    const val AR_MY_X1 = 0.320f
    const val AR_MY_Y1 = 0.745f
    const val AR_TICKET_X0 = 0.425f
    const val AR_TICKET_Y0 = 1.197f
    const val AR_TICKET_X1 = 0.545f
    const val AR_TICKET_Y1 = 1.228f
    const val AR_RBTN_X0 = 0.800f
    const val AR_RBTN_Y0 = 1.155f
    const val AR_RBTN_X1 = 0.945f
    const val AR_RBTN_Y1 = 1.200f

    // =====================================================================
    // 3) 부스러기 쟁탈전 · 의뢰 지도 (실측 · Screenshot_20261220_033623, 1280×2048)
    //    - 제목 "부스러기 쟁탈전"(411..883 × 86..153) + "의뢰 지도"(563..715 × 162..194)
    //    - 새로고침 ↺ 버튼 px 30..155 × 1505..1615, 중심 (93, 1560)
    //    - Auto 검은 버튼  px 170..327 × 1543..1614, 중심 (248, 1578)
    //    - 포탈 4곳 (배지+남은시간 카드 중심) px 470 / 660 / 855 / 1050, y 1755
    //    - 아래 가운데 주황 X px 561..710 × 1907..2047, 노란 X 중심 (635, 1961) → 탭 y 1965
    //    - 지도 왼쪽 아래 묶음(갱신 타이머 1425..1489 · ↺ · Auto · 내 점령 포탈 · 정찰 현황 ~1780)
    // =====================================================================
    const val CRUMBS_REFRESH_X = 0.073f
    const val CRUMBS_REFRESH_FROM_BOTTOM = 0.381f
    const val CRUMBS_AUTO_X = 0.194f
    const val CRUMBS_AUTO_FROM_BOTTOM = 0.367f
    const val CRUMBS_SLOT1_X = 0.367f
    const val CRUMBS_SLOT2_X = 0.516f
    const val CRUMBS_SLOT3_X = 0.668f
    const val CRUMBS_SLOT4_X = 0.820f
    const val CRUMBS_SLOT_FROM_BOTTOM = 0.229f
    const val SW_CLOSE_X = 0.496f
    const val SW_CLOSE_FROM_BOTTOM = 0.065f

    const val CRUMBS_GUARD_X0 = 0.310f
    const val CRUMBS_GUARD_Y0 = 0.062f
    const val CRUMBS_GUARD_X1 = 0.705f
    const val CRUMBS_GUARD_Y1 = 0.157f

    const val FA_MAPUTIL_X0 = 0.0f
    const val FA_MAPUTIL_X1 = 0.420f
    const val FA_MAPUTIL_FROM_BOTTOM_TOP = 0.487f
    const val FA_MAPUTIL_FROM_BOTTOM_BOTTOM = 0.209f
    // v7.4: 의뢰 지도 "정찰 현황 N/4" 줄 전용 OCR 박스 (태블릿 1280×2048 실측)
    //   글자 bbox px x 16..259 · y 1723..1767 (내 점령 포탈 줄 1647..1688 아래 · 그 아래 1790+ 는 비어 있음)
    //   → x 0~0.28W(358) · 아래에서부터 k 0.264(1710) ~ 0.205(1786)
    // v7.5: 높이 1.2배 확대 — '0/4 ⓘ' 가 잘리지 않게 (k 0.270 ~ 0.199 → px y 1702..1793)
    const val CRUMBS_SCOUT_X0 = 0.0f
    const val CRUMBS_SCOUT_X1 = 0.28f
    const val CRUMBS_SCOUT_FROM_BOTTOM_TOP = 0.270f
    const val CRUMBS_SCOUT_FROM_BOTTOM_BOTTOM = 0.199f

    // =====================================================================
    // 4) 쿠키 목록 (실측 · Screenshot_20261220_033657, 1280×2048)
    //    - 5열 그리드: 카드 열 중심 px 218 / 427 / 637 / 847 / 1057 (간격 209.4)
    //                  행 중심 px 779 / 1033 / 1286 / 1540 (간격 253.7)
    //    - 골라보기(왼쪽 아래) px 10..159 × 1611..1729, 중심 (85, 1670)
    //    - 일괄 승급(주황)      px 294..619 × 1629..1729, 중심 (457, 1679)
    //    - 자동 편성(초록)      px 1131..1235 × 1629..1751, 중심 (1183, 1690)
    //    - 탭 줄(쿠키/핏/도감)  y 1770..1850, 중심 1810
    //    - 맨 아래 내비게이션 바 주황 X 중심 (635, 1961) — 의뢰 지도와 같은 버튼
    // =====================================================================
    const val PT_GRID_COL1_X = 0.170f
    const val PT_GRID_COL_STEP = 0.164f
    const val PT_GRID_ROW1_Y_FROM_TOP = 0.609f
    const val PT_GRID_ROW_STEP = 0.198f
    const val PT_TILE_HALF = 0.073f
    const val PT_FILTER_X = 0.066f
    const val PT_FILTER_FROM_BOTTOM = 0.295f
    const val LIST_BULK_PROMOTE_X = 0.357f
    const val LIST_BULK_PROMOTE_FROM_BOTTOM = 0.288f
    const val LIST_AUTO_TEAM_X = 0.924f
    const val LIST_AUTO_TEAM_FROM_BOTTOM = 0.280f
    const val LIST_TAB_Y_FROM_BOTTOM = 0.186f
    const val LIST_NAV_Y_FROM_BOTTOM = 0.077f

    // =====================================================================
    // 5) 길드 토벌전 자동 재도전 (v7.3 · 태블릿 실측 스크린샷 없음 → 폰 비율 그대로 "비율 추정")
    //    - 도전하기! 중심: 폰 실측(420×902 f_01 · 320×687 e_10/e_12) (0.496W, 아래 0.267W)
    //    - 결과 X: 아래 가운데 주황 X 라 태블릿 실측 SW_CLOSE(0.496W, 아래 0.065W) 자리를 그대로 쓰고
    //      closeX() 와 같은 함수를 상다 (태블릿 실측: 픽셀 (635,1965)).
    //    - 아래 기준 y = H − k·W 공식은 폰·태블릿 동일. 태블릿 실측이 생기면 이 상수만 바꾸면 된다.
    // =====================================================================
    const val GR_CHALLENGE_X = 0.496f
    const val GR_CHALLENGE_FROM_BOTTOM = 0.267f
    const val GR_CLOSE_X = SW_CLOSE_X
    const val GR_CLOSE_FROM_BOTTOM = SW_CLOSE_FROM_BOTTOM

    // ---- 탭 좌표 (실측) ----

    fun topTap(xFrac: Float, yFrac: Float, w: Float): TapXY = TapXY(xFrac * w, yFrac * w)

    fun bottomTap(xFrac: Float, fromBottom: Float, w: Float, h: Float): TapXY =
        TapXY(xFrac * w, h - fromBottom * w)

    fun cookieNext(w: Float): TapXY = topTap(CD_COOKIE_NEXT_X, CD_COOKIE_NEXT_Y, w)

    fun cookiePrev(w: Float): TapXY = topTap(CD_COOKIE_PREV_X, CD_COOKIE_PREV_Y, w)

    fun cookieLvReset(w: Float): TapXY = topTap(CD_LV_RESET_X, CD_LV_RESET_Y, w)

    fun arenaChallenge(w: Float, h: Float): TapXY =
        bottomTap(ARENA_CHALLENGE_X, ARENA_CHALLENGE_FROM_BOTTOM, w, h)

    fun arenaRefresh(w: Float, h: Float): TapXY =
        bottomTap(ARENA_REFRESH_X, ARENA_REFRESH_FROM_BOTTOM, w, h)

    fun crumbsRefresh(w: Float, h: Float): TapXY =
        bottomTap(CRUMBS_REFRESH_X, CRUMBS_REFRESH_FROM_BOTTOM, w, h)

    fun crumbsAuto(w: Float, h: Float): TapXY =
        bottomTap(CRUMBS_AUTO_X, CRUMBS_AUTO_FROM_BOTTOM, w, h)

    /** 의뢰 지도 포탈 슬롯 (1..4). 범위 밖은 1..4 로 맞춘다. */
    fun crumbsSlot(slot: Int, w: Float, h: Float): TapXY {
        val xs = floatArrayOf(CRUMBS_SLOT1_X, CRUMBS_SLOT2_X, CRUMBS_SLOT3_X, CRUMBS_SLOT4_X)
        val idx = slot.coerceIn(1, 4) - 1
        return bottomTap(xs[idx], CRUMBS_SLOT_FROM_BOTTOM, w, h)
    }

    /** 아래 가운데 주황 X (의뢰 지도 보상 팝업 닫기 · 프리셋 전환 ④ · 쿠키 목록 내비) */
    fun closeX(w: Float, h: Float): TapXY = bottomTap(SW_CLOSE_X, SW_CLOSE_FROM_BOTTOM, w, h)

    /** 길드 토벌전 입장(로비) 화면의 "도전하기!" 주황 버튼 (v7.3 · 태블릿은 폰 비율 추정) */
    fun guildRaidChallenge(w: Float, h: Float): TapXY =
        bottomTap(GR_CHALLENGE_X, GR_CHALLENGE_FROM_BOTTOM, w, h)

    /** 길드 토벌전 BATTLE OVER! 결과 화면의 아래 가운데 주황 X (태블릿 실측 closeX 와 같은 자리) */
    fun guildRaidClose(w: Float, h: Float): TapXY = closeX(w, h)

    /** 골라보기 버튼 (쿠키 목록 왼쪽 아래) */
    fun ptFilter(w: Float, h: Float): TapXY = bottomTap(PT_FILTER_X, PT_FILTER_FROM_BOTTOM, w, h)

    /** 쿠키 목록 그리드 타일 (col 0..4, row 0..4) 중심 */
    fun ptTile(col: Int, row: Int, w: Float): TapXY {
        val c = col.coerceIn(0, 4)
        val r = row.coerceIn(0, 4)
        return TapXY(
            (PT_GRID_COL1_X + c * PT_GRID_COL_STEP) * w,
            (PT_GRID_ROW1_Y_FROM_TOP + r * PT_GRID_ROW_STEP) * w
        )
    }

    // ---- OCR 박스 (실측) — 모두 픽셀 FloatArray(x0, y0, x1, y1) ----

    private fun topBox(x0: Float, y0: Float, x1: Float, y1: Float, w: Float): FloatArray =
        floatArrayOf(x0 * w, y0 * w, x1 * w, y1 * w)

    private fun bottomBox(x0: Float, kTop: Float, x1: Float, kBot: Float, w: Float, h: Float): FloatArray =
        floatArrayOf(x0 * w, h - kTop * w, x1 * w, h - kBot * w)

    fun vdNameBox(w: Float): FloatArray = topBox(VD_NAME_X0, VD_NAME_Y0, VD_NAME_X1, VD_NAME_Y1, w)

    fun vdLevelBox(w: Float): FloatArray = topBox(VD_LEVEL_X0, VD_LEVEL_Y0, VD_LEVEL_X1, VD_LEVEL_Y1, w)

    fun vdAtkBox(w: Float): FloatArray = topBox(VD_ATK_X0, VD_ATK_Y0, VD_ATK_X1, VD_ATK_Y1, w)

    fun arOppBox(w: Float): FloatArray = topBox(AR_OPP_X0, AR_OPP_Y0, AR_OPP_X1, AR_OPP_Y1, w)

    fun arMyBox(w: Float): FloatArray = topBox(AR_MY_X0, AR_MY_Y0, AR_MY_X1, AR_MY_Y1, w)

    fun arTicketBox(w: Float): FloatArray = topBox(AR_TICKET_X0, AR_TICKET_Y0, AR_TICKET_X1, AR_TICKET_Y1, w)

    fun arRbtnBox(w: Float): FloatArray = topBox(AR_RBTN_X0, AR_RBTN_Y0, AR_RBTN_X1, AR_RBTN_Y1, w)

    fun crumbsGuardBox(w: Float): FloatArray =
        topBox(CRUMBS_GUARD_X0, CRUMBS_GUARD_Y0, CRUMBS_GUARD_X1, CRUMBS_GUARD_Y1, w)

    fun crumbsMapUtilBox(w: Float, h: Float): FloatArray =
        bottomBox(FA_MAPUTIL_X0, FA_MAPUTIL_FROM_BOTTOM_TOP, FA_MAPUTIL_X1, FA_MAPUTIL_FROM_BOTTOM_BOTTOM, w, h)

    /** v7.4: 의뢰 지도 "정찰 현황 N/4" 줄 전용 OCR 박스 (태블릿 실측) */
    fun crumbsScoutBox(w: Float, h: Float): FloatArray =
        bottomBox(CRUMBS_SCOUT_X0, CRUMBS_SCOUT_FROM_BOTTOM_TOP, CRUMBS_SCOUT_X1, CRUMBS_SCOUT_FROM_BOTTOM_BOTTOM, w, h)

    /** 쿠키 목록 타일 OCR 박스 (중심 ± PT_TILE_HALF·W) */
    fun ptTileBox(col: Int, row: Int, w: Float): FloatArray {
        val c = ptTile(col, row, w)
        val half = PT_TILE_HALF * w
        return floatArrayOf(c.x - half, c.y - half, c.x + half, c.y + half)
    }
}
