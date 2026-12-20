package com.chunseongjun.crumbleoverlay

/**
 * ScreenProfile / TabletGeometry(순수 Kotlin, Android 의존 없음) 단위 테스트 (v7).
 * 실행: scratch/crumble-overlay/run_engine_tests.sh  (kotlinc + JVM)
 *
 * 실측 기준: 갤럭시 탭 S7 FE 1280×2048 (10:16) 스크린샷 4장 (2026-12-20 첨부)
 *   쿠키 상세 033732 · 아레나 033643 · 의뢰 지도 033623 · 쿠키 목록 033657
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

private fun near(a: Float, b: Float, eps: Float = 0.6f): Boolean = Math.abs(a - b) <= eps

/** 박스 (x0,y0,x1,y1) 가 픽셀 사각형 (px0,py0,px1,py1) 을 덮는가 */
private fun covers(box: FloatArray, px0: Int, py0: Int, px1: Int, py1: Int): Boolean =
    box[0] <= px0 + 0.5f && box[1] <= py0 + 0.5f && box[2] >= px1 - 0.5f && box[3] >= py1 - 0.5f

/** 박스 안에 점 (px,py) 가 들어가는가 */
private fun inside(box: FloatArray, px: Float, py: Float): Boolean =
    px >= box[0] && px <= box[2] && py >= box[1] && py <= box[3]

fun main() {
    val S = ScreenProfile
    val G = TabletGeometry

    // ---- 1. 프로필 자동 감지 (H/W < 1.85 → 태블릿) ----
    t("resolve 자동: 1080×2316 (폰 9:19.3, 2.14) → PHONE",
        S.resolve(S.SELECT_AUTO, 1080f, 2316f) == DeviceProfile.PHONE)
    t("resolve 자동: 955×2048 (v1~v6 기준 폰) → PHONE",
        S.resolve(S.SELECT_AUTO, 955f, 2048f) == DeviceProfile.PHONE)
    t("resolve 자동: 420×902 (v5 영상 프레임 폰) → PHONE",
        S.resolve(S.SELECT_AUTO, 420f, 902f) == DeviceProfile.PHONE)
    t("resolve 자동: 1280×2048 (갤탭 S7 FE 10:16, 1.60) → TABLET_10_16",
        S.resolve(S.SELECT_AUTO, 1280f, 2048f) == DeviceProfile.TABLET_10_16)
    t("resolve 자동: 1600×2560 (갤탭 S7 FE 해상도 10:16) → TABLET_10_16",
        S.resolve(S.SELECT_AUTO, 1600f, 2560f) == DeviceProfile.TABLET_10_16)
    t("resolve 자동: 1200×1920 (10:16) → TABLET_10_16",
        S.resolve(S.SELECT_AUTO, 1200f, 1920f) == DeviceProfile.TABLET_10_16)
    t("resolve 자동: 경계 1850/1000 = 1.85 → PHONE (< 1.85 만 태블릿)",
        S.resolve(S.SELECT_AUTO, 1000f, 1850f) == DeviceProfile.PHONE)
    t("resolve 자동: 경계 1849/1000 = 1.849 → TABLET_10_16",
        S.resolve(S.SELECT_AUTO, 1000f, 1849f) == DeviceProfile.TABLET_10_16)
    t("resolve 자동: 가로 방향 폰 2316×1080 (2.14) → PHONE",
        S.resolve(S.SELECT_AUTO, 2316f, 1080f) == DeviceProfile.PHONE)
    t("resolve 자동: 가로 방향 갤탭 2048×1280 (1.60) → TABLET_10_16",
        S.resolve(S.SELECT_AUTO, 2048f, 1280f) == DeviceProfile.TABLET_10_16)

    // ---- 2. 수동 선택이 자동 감지보다 우선 ----
    t("resolve 수동 폰: 1280×2048 이어도 PHONE",
        S.resolve(S.SELECT_PHONE, 1280f, 2048f) == DeviceProfile.PHONE)
    t("resolve 수동 태블릿: 955×2048 이어도 TABLET_10_16",
        S.resolve(S.SELECT_TABLET, 955f, 2048f) == DeviceProfile.TABLET_10_16)
    t("resolve: 알 수 없는 선택 → 자동 감지",
        S.resolve("??", 1280f, 2048f) == DeviceProfile.TABLET_10_16 &&
            S.resolve("??", 955f, 2048f) == DeviceProfile.PHONE)
    t("resolve: 화면 크기 모름(0) → PHONE (v6 와 동일하게 동작)",
        S.resolve(S.SELECT_AUTO, 0f, 0f) == DeviceProfile.PHONE &&
            S.resolve(S.SELECT_AUTO, 1080f, 0f) == DeviceProfile.PHONE)
    t("normalizeSelection: null/빈 문자열 → auto, phone/tablet_10_16 유지",
        S.normalizeSelection(null) == S.SELECT_AUTO && S.normalizeSelection("") == S.SELECT_AUTO &&
            S.normalizeSelection(S.SELECT_PHONE) == S.SELECT_PHONE &&
            S.normalizeSelection(S.SELECT_TABLET) == S.SELECT_TABLET)
    t("selectionIndex/selectionAt: 스피너 3개 순서 왕복",
        S.SELECTIONS.size == 3 && S.selectionIndex(S.SELECT_AUTO) == 0 &&
            S.selectionIndex(S.SELECT_PHONE) == 1 && S.selectionIndex(S.SELECT_TABLET) == 2 &&
            S.selectionAt(2) == S.SELECT_TABLET && S.selectionAt(99) == S.SELECT_AUTO)
    t("SELECTION_LABELS: 자동 감지 / 폰 / 태블릿 3개",
        S.SELECTION_LABELS.size == 3 && S.SELECTION_LABELS[0].contains("자동 감지") &&
            S.SELECTION_LABELS[1].contains("폰") && S.SELECTION_LABELS[2].contains("태블릿"))
    t("ratioText: 1280×2048 → 1.60 · 1080×2316 → 2.14",
        S.ratioText(1280f, 2048f) == "1.60" && S.ratioText(1080f, 2316f) == "2.14")
    t("isTablet: 1600×2560 자동 → true / 1080×2400 자동 → false",
        S.isTablet(S.SELECT_AUTO, 1600f, 2560f) && !S.isTablet(S.SELECT_AUTO, 1080f, 2400f))

    // ---- 3. 태블릿 실측 탭 좌표 (1280×2048 기준 픽셀) ----
    val W = 1280f
    val H = 2048f
    val n = G.cookieNext(W)
    t("태블릿 쿠키 상세 > 다음: (1230, 986) — 오른쪽 화살표 탭 중심",
        near(n.x, 1230f) && near(n.y, 986f))
    val p = G.cookiePrev(W)
    t("태블릿 쿠키 상세 < 이전: (55, 986) — 왼쪽 화살표 탭 중심",
        near(p.x, 55f) && near(p.y, 986f))
    val lv = G.cookieLvReset(W)
    t("태블릿 쿠키 상세 Lv 초기화 아이콘: (1130, 1370)",
        near(lv.x, 1130f) && near(lv.y, 1370f))
    val ac = G.arenaChallenge(W, H)
    t("태블릿 아레나 도전하기: (637, 1512) — 주황 버튼 중심",
        near(ac.x, 637f) && near(ac.y, 1512f))
    val ar = G.arenaRefresh(W, H)
    t("태블릿 아레나 새로고침: (1101, 1510) — 초록 버튼 중심",
        near(ar.x, 1101f) && near(ar.y, 1510f))
    val cr = G.crumbsRefresh(W, H)
    t("태블릿 의뢰 지도 새로고침 ↺: (93, 1560)",
        near(cr.x, 93f) && near(cr.y, 1560f))
    val ca = G.crumbsAuto(W, H)
    t("태블릿 의뢰 지도 Auto: (248, 1578)",
        near(ca.x, 248f) && near(ca.y, 1578f))
    val s1 = G.crumbsSlot(1, W, H); val s2 = G.crumbsSlot(2, W, H)
    val s3 = G.crumbsSlot(3, W, H); val s4 = G.crumbsSlot(4, W, H)
    t("태블릿 의뢰 지도 포탈 4곳 x: 470 / 660 / 855 / 1050 · y 1755",
        near(s1.x, 470f) && near(s2.x, 660f) && near(s3.x, 855f) && near(s4.x, 1050f) &&
            near(s1.y, 1755f) && near(s4.y, 1755f))
    t("태블릿 의뢰 지도 포탈 슬롯 범위 밖은 1..4 로 고정",
        G.crumbsSlot(0, W, H).x == s1.x && G.crumbsSlot(9, W, H).x == s4.x)
    val cx = G.closeX(W, H)
    t("태블릿 아래 가운데 주황 X: (635, 1965) — 노란 X 중심 (635,1961) 안",
        near(cx.x, 635f) && near(cx.y, 1965f))
    t("주황 X 가 실제 버튼 px 561..710 × 1907..2047 안에 들어감",
        cx.x >= 561f && cx.x <= 710f && cx.y >= 1907f && cx.y <= 2047f)
    val pf = G.ptFilter(W, H)
    t("태블릿 쿠키 목록 골라보기: (85, 1670)",
        near(pf.x, 85f) && near(pf.y, 1670f))
    val t00 = G.ptTile(0, 0, W); val t40 = G.ptTile(4, 0, W); val t03 = G.ptTile(0, 3, W)
    t("태블릿 쿠키 목록 그리드: (0,0)=(218,779) · (4,0) x=1057 · (0,3) y=1540",
        near(t00.x, 218f) && near(t00.y, 779f) && near(t40.x, 1057f) && near(t03.y, 1540f))
    t("태블릿 그리드 범위 밖 col/row 는 0..4 로 고정",
        G.ptTile(-1, 0, W).x == t00.x && G.ptTile(9, 0, W).x == t40.x)

    // ---- 4. 태블릿 실측 OCR 박스가 실제 글자/버튼을 덮는가 ----
    val nb = G.vdNameBox(W)
    t("태블릿 쿠키 이름 OCR 박스가 '바다요정 쿠키' (412..611 × 1028..1061) 를 덮음",
        covers(nb, 412, 1028, 611, 1061))
    t("태블릿 쿠키 이름 박스는 위 줄 '달빛에 흐늘리는 잔물결' (y 983..1016) 을 안 덮음",
        nb[1] > 1016f)
    val lb = G.vdLevelBox(W)
    t("태블릿 Level OCR 박스가 'Level 140/140' (683..1074 × 1326..1405) 를 덮음",
        covers(lb, 683, 1326, 1074, 1405))
    t("태블릿 Level 박스 오른쪽 끝(1076)이 Lv 초기화 아이콘(1080..) 왼쪽",
        lb[2] < 1080f)
    val ab = G.vdAtkBox(W)
    t("태블릿 공격력 OCR 박스가 '24.18M' (285..439 × 1478..1513) 를 덮음",
        covers(ab, 285, 1478, 439, 1513))
    t("태블릿 공격력 박스는 오른쪽 방어력 (643..) 을 안 덮음", ab[2] < 643f)

    val ob = G.arOppBox(W)
    t("태블릿 아레나 상대 투력 박스가 '197.87K' (730..887 × 226..254) 를 덮음",
        covers(ob, 730, 226, 887, 254))
    t("태블릿 상대 투력 박스는 왼쪽 검 아이콘(645..690)과 '2,000'(~960..) 을 제외",
        ob[0] > 690f && ob[2] < 950f)
    val mb = G.arMyBox(W)
    t("태블릿 아레나 내 투력 박스가 '315.58M' (215..378 × 917..943) 를 덮음",
        covers(mb, 215, 917, 378, 943))
    val tb = G.arTicketBox(W)
    t("태블릿 아레나 티켓 박스가 '85/6' (601..663 × 1543..1561) 를 덮음",
        covers(tb, 601, 1543, 663, 1561))
    t("태블릿 아레나 티켓 박스는 위 '도전하기' 글자 (y 1477..1511) 를 안 덮음", tb[1] > 1511f)
    val rb = G.arRbtnBox(W)
    t("태블릿 아레나 오른쪽 버튼 글자 박스가 '새로고침' (1041..1162 × 1493..1525) 를 덮음",
        covers(rb, 1041, 1493, 1162, 1525))
    t("태블릿 아레나 오른쪽 버튼 박스는 아래 '6/6' (y 1545..) 을 안 덮음", rb[3] < 1545f)

    val gb = G.crumbsGuardBox(W)
    t("태블릿 의뢰 지도 확인 박스가 '부스러기 쟁탈전' (411..883 × 86..153) 을 덮음",
        covers(gb, 411, 86, 883, 153))
    t("태블릿 의뢰 지도 확인 박스가 '의뢰 지도' (563..715 × 162..194) 를 덮음",
        covers(gb, 563, 162, 715, 194))
    val ub = G.crumbsMapUtilBox(W, H)
    t("태블릿 지도 왼쪽 아래 박스(y 1425..1780)가 타이머·↺·Auto·점령/정찰 글자를 모두 덮음",
        ub[1] <= 1425f && ub[3] >= 1755f && ub[0] <= 30f && ub[2] >= 420f)
    t("태블릿 지도 왼쪽 아래 박스 안에 ↺(93,1560) · Auto(248,1578) 탭이 들어감",
        inside(ub, cr.x, cr.y) && inside(ub, ca.x, ca.y))
    // v7.4: "정찰 현황 N/4" 줄 전용 박스 (태블릿 실측: 글자 16..259 × 1723..1767)
    val sb = G.crumbsScoutBox(W, H)
    t("태블릿 정찰 현황 박스가 '정찰 현황 0/4' 글자 (16..259 × 1723..1767) 를 덮음",
        covers(sb, 16, 1723, 259, 1767))
    t("태블릿 정찰 현황 박스는 위 '내 점령 포탈' 줄 (1647..1688) 을 안 덮음", sb[1] > 1688f)
    t("태블릿 정찰 현황 박스 아래가 포탈 슬롯 줄 (y 1730+ 의 오른쪽 380+) 과 겹치지 않는 폭 (x1 ≤ 380)",
        sb[2] <= 380f && sb[3] <= 1800f)
    val pb = G.ptTileBox(0, 0, W)
    t("태블릿 쿠키 목록 타일 OCR 박스가 첫 카드(120..315 × 674..885) 안에 들어감",
        pb[0] >= 120f && pb[2] <= 315f && pb[1] >= 674f && pb[3] <= 885f)
    t("태블릿 타일 박스 폭/높이 = 2 × 0.073W = 187px",
        near(pb[2] - pb[0], 2f * G.PT_TILE_HALF * W, 0.5f))

    // ---- 4-b. 길드 토벌전 (v7.3 · 태블릿 실측 없음 → 폰 비율 그대로 하단 기준 H − k·W) ----
    val grcT = G.guildRaidChallenge(W, H)
    t("태블릿 길드 토벌전 도전하기 (비율 추정): (0.496W, 아래 0.267W) = (634.9, 1706.2)",
        near(grcT.x, 0.496f * W) && near(grcT.y, H - 0.267f * W))
    t("태블릿 길드 토벌전 도전하기 y = H − k·W 공식 (하단 기준)",
        near(grcT.y, H - G.GR_CHALLENGE_FROM_BOTTOM * W))
    val grxT = G.guildRaidClose(W, H)
    t("태블릿 길드 토벌전 결과 X (비율 추정): (0.496W, 아래 0.065W) = (634.9, 1964.8) — closeX 와 같은 자리",
        near(grxT.x, 0.496f * W) && near(grxT.y, H - 0.065f * W) &&
            near(grxT.x, G.closeX(W, H).x) && near(grxT.y, G.closeX(W, H).y))
    val grcP = G.guildRaidChallenge(420f, 902f)
    t("폰 420×902 길드 토벌전 도전하기: (208.3, 789.9) — f_01 버튼 안",
        near(grcP.x, 0.496f * 420f) && near(grcP.y, 902f - 0.267f * 420f))
    val grxP = G.guildRaidClose(320f, 687f)
    t("폰 320×687 길드 토벌전 결과 X: (158.7, 666.2) — e_06 주황 X 버튼(646..686) 안",
        near(grxP.x, 0.496f * 320f) && near(grxP.y, 687f - 0.065f * 320f))
    t("길드 토벌전 상수: GR_CHALLENGE 0.496/0.267 · GR_CLOSE = SW_CLOSE(0.496/0.065)",
        near(G.GR_CHALLENGE_X, 0.496f) && near(G.GR_CHALLENGE_FROM_BOTTOM, 0.267f) &&
            near(G.GR_CLOSE_X, 0.496f) && near(G.GR_CLOSE_FROM_BOTTOM, 0.065f))

    // ---- 5. 안내 문구 (실측/추정 솔직 표기) ----
    val descTab = S.describe(S.SELECT_AUTO, 1280f, 2048f)
    t("describe(태블릿): 프로필·실측 완료·비율 추정 문구 포함",
        descTab.contains("태블릿 (갤탭 S7 FE · 10:16)") && descTab.contains("실측 완료") &&
            descTab.contains("쿠키 상세") && descTab.contains("아레나") && descTab.contains("의뢰 지도") &&
            descTab.contains("쿠키 목록") && descTab.contains("비율 추정") && descTab.contains("초기화 팝업") &&
            descTab.contains("스테퍼") && descTab.contains("던전") && descTab.contains("골라보기 필터") &&
            descTab.contains("길드 토벌전"))
    val descPhone = S.describe(S.SELECT_AUTO, 1080f, 2316f)
    t("describe(폰): 폰 프로필 · v1~v6 좌표 그대로 문구",
        descPhone.contains("폰 (9:19.3)") && descPhone.contains("v1~v6 폰 좌표 그대로"))
    t("describe: 화면 크기 모름 → 크기 확인 중",
        S.describe(S.SELECT_AUTO, 0f, 0f).contains("크기 확인 중"))

    println()
    println("ScreenProfile tests: passed=$passed failed=$failed")
    if (failed > 0) {
        throw RuntimeException("ScreenProfile tests failed: $failed")
    }
}
