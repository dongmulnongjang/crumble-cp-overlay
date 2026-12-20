package com.chunseongjun.crumbleoverlay

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Point
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 접근성 서비스 — 사용자가 폰 설정의 "접근성 > 설치된 서비스"에서 허용했을 때만 동작한다.
 *
 * 하는 일은 세 가지뿐이다:
 *   1) 보스가 나타났을 때 "화면 가운데 -> 오른쪽"으로 손가락을 durationMs 동안 미는 제스처 한 번.
 *   2) 보스 이름에 맞는 프리셋이 있으면 쿠키 탭 -> 프리셋 드롭다운 -> 프리셋 N -> X 닫기 순서로 탭 4번.
 *   3) 부스러기 쟁탈전 의뢰 지도에서 포탈 4곳을 차례로 탭하고, 보상 팝업(채굴 성공!)이 확인됐을 때만 주황 X 로 닫기.
 * 화면 내용을 읽거나 밖으로 보내지 않는다. (화면 읽기는 MediaProjection + ML Kit 쪽에서 따로 한다.)
 */
class AutoMoveAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "CrumbleAutoMove"

        // 스와이프 시작/끝 위치 (화면 크기 대비 비율) — 화면 가운데 -> 오른쪽
        const val SWIPE_START_X = 0.50f
        const val SWIPE_END_X = 0.88f
        const val SWIPE_Y = 0.45f

        // -----------------------------------------------------------------
        // 프리셋 자동 전환 시퀀스: 탭 4번 좌표 (첨부 스크린샷 955x2048 에서 실측)
        //
        // 화면 비율이 다른 폰(20:9, 19.5:9 등)에서도 같은 자리를 누르도록 좌표를 비율로 둔다.
        //  * 위쪽 HUD(프리셋 버튼)는 화면 "위"에서부터 W(폭) 기준 비율.
        //      → 게임 상단 UI 는 화면 폭에 맞춰 커지고 위에 붙어 있어서 W 비율이 화면 높이와 무관하게 맞는다.
        //  * 아래에 붙은 것들(쿠키 탭 아이콘, 프리셋 드롭다운 목록, 주황 X 닫기)은 화면 "아래"에서부터 W 기준 비율.
        //      → 폰이 세로로 길거나 짧아도 아래쪽 UI 는 화면 맨 아래에 붙어 있으므로
        //        y = H - (비율 × W) 로 계산해야 H 가 달라져도 같은 버튼을 누른다.
        //      → 드롭다운 목록은 가로 가운데(x=0.50W)에 뜨고 아래로부터 1줄씩 같은 간격(88.5px = 0.09267W)으로 쌓인다.
        // -----------------------------------------------------------------
        const val SW_COOKIE_X = 0.0728f              // ① 쿠키 탭 아이콘 중심 x: 69.5px = 0.0728W
        const val SW_COOKIE_FROM_BOTTOM = 0.0874f    // ① 쿠키 탭 아이콘 중심: 화면 아래에서 83.5px = 0.0874W
        const val SW_PRESET_BTN_X = 0.1623f          // ② '프리셋 1 ▾' 버튼 중심 x: 155px = 0.1623W
        const val SW_PRESET_BTN_Y_FROM_TOP = 0.5927f // ② '프리셋 1 ▾' 버튼 중심 y: 위에서 566px = 0.5927W
        const val SW_PRESET_ROW_CX = 0.50f           // ③ 프리셋 목록 팝업 가로 중심: 477.5px = 0.50W
        const val SW_PRESET_ROW7_FROM_BOTTOM = 0.10314f // ③ '프리셋 7' 줄 중심: 화면 아래에서 98.5px = 0.10314W
        const val SW_PRESET_ROW_STEP = 0.09267f      // ③ 줄 간격: 88.5px = 0.09267W (한 줄 위로 갈수록 +1칸)
        const val SW_CLOSE_X = 0.496f                // ④ 주황 X 닫기 버튼 중심 x: 473px = 0.496W
        const val SW_CLOSE_FROM_BOTTOM = 0.0712f     // ④ 주황 X 닫기 버튼 중심: 화면 아래에서 68px = 0.0712W

        // -----------------------------------------------------------------
        // 부스러기 쟁탈전 자동 수거: 의뢰 지도 아래쪽 포탈 4곳 탭 좌표
        // (첨부 스크린샷 955x2048 실측, 화면 폭 W 기준 비율)
        //  * 포탈 4곳은 아래쪽 패널에 붙어 있어 화면 "아래"에서부터 W 기준 비율.
        //  * x 중심은 포탈 배지·남은 시간 상자 중심 실측: 394 / 553 / 712 / 862.5 px
        //  * y 는 배지 가운데 1782px -> 화면 아래에서 266px = 0.2785W
        //  * 닫기 X 는 프리셋 전환 시퀀스의 주황 X 와 같은 버튼이라 그대로 쓴다.
        //    (SW_CLOSE_X = 0.496W, SW_CLOSE_FROM_BOTTOM = 0.0712W)
        // -----------------------------------------------------------------
        const val CRUMBS_SLOT1_X = 0.4126f
        const val CRUMBS_SLOT2_X = 0.5791f
        const val CRUMBS_SLOT3_X = 0.7455f
        const val CRUMBS_SLOT4_X = 0.9031f
        const val CRUMBS_SLOT_FROM_BOTTOM = 0.2785f
        const val CRUMBS_SLOT_COUNT = 4

        // -----------------------------------------------------------------
        // 부스러기 쟁탈전 밤새 풀자동 (v4) 탭 좌표
        // (실제 스크린샷 955x2048 · 영상 프레임 480x1031 실측, 화면 폭 W 기준 비율)
        //  * 모든 패널/모달은 아래쪽에 붙어 있어 y = H - (아래에서부터 비율) * W 로 계산한다.
        //  * 지도 왼쪽 아래 새로고침(↺) · Auto 버튼
        // -----------------------------------------------------------------
        const val CRUMBS_REFRESH_X = 0.075f
        const val CRUMBS_REFRESH_FROM_BOTTOM = 0.431f
        const val CRUMBS_AUTO_X = 0.216f
        const val CRUMBS_AUTO_FROM_BOTTOM = 0.409f
        // 공격 준비 패널: 곰젤리 고용 상자(x50 베어 아이콘), 공격하기 버튼
        const val PREP_HIRE_X = 0.619f
        const val PREP_HIRE_FROM_BOTTOM = 0.4604f
        const val PREP_ATTACK_X = 0.497f
        const val PREP_ATTACK_FROM_BOTTOM = 0.235f
        // 곰젤리 고용실 모달: 고용하기 버튼
        const val HIRE_BTN_X = 0.50f
        const val HIRE_BTN_FROM_BOTTOM = 0.262f
        // 포탈 패널: 봉인 풀기(청록) → 봉인 해제 후 같은 자리가 보상 받기(주황)
        const val PORTAL_ACTION_X = 0.498f
        const val PORTAL_ACTION_FROM_BOTTOM = 0.444f
        // 봉인 해제 팝업: 봉인 풀기 (20) 주황 버튼
        const val UNLOCK_TAP_X = 0.497f
        const val UNLOCK_TAP_FROM_BOTTOM = 0.3125f
        // 포탈 공격 성공! 패널: 넘어가기 / 교체하기
        const val SUCCESS_SKIP_X = 0.301f
        const val SUCCESS_REPLACE_X = 0.691f
        const val SUCCESS_BTN_FROM_BOTTOM = 0.432f
        // 포탈 공격 성공! 패널: 점령 중인 포탈 4/4 슬롯 4곳
        const val SUCCESS_SLOT1_X = 0.203f
        const val SUCCESS_SLOT2_X = 0.402f
        const val SUCCESS_SLOT3_X = 0.601f
        const val SUCCESS_SLOT4_X = 0.801f
        const val SUCCESS_SLOT_FROM_BOTTOM = 0.90f
        // 넘어갈까요? / 교체할까요? 확인 팝업: 주황 확인 버튼
        const val CONFIRM_X = 0.497f
        const val CONFIRM_FROM_BOTTOM = 0.2104f
        // 자동 진행 설정 모달: 아르바이트 정찰 일괄 보내기(초록) 버튼
        const val SCOUT_SEND_X = 0.495f
        const val SCOUT_SEND_FROM_BOTTOM = 0.337f
        // 전투 결과(WIN 등) 화면 넘기기: 화면 가운데
        const val ADVANCE_X = 0.50f
        const val ADVANCE_Y = 0.50f

        // -----------------------------------------------------------------
        // 아르바이트 자동화 (v5) 탭 좌표 — 화면 폭 W 기준 비율, 아래쪽 UI 는 y = H - k*W
        // (실제 스크린샷 955x2048 · 영상 프레임 420x902 실측)
        //  * 포스터 초록 버튼 "동행쿠키 고르기": 중심 (0.50W, 아래 0.293W)
        //  * 동행 쿠키 화면 아래 막대: 골라보기 (0.065W, 0.072W) / X (0.494W, 0.078W) /
        //    아르바이트 시작 (0.783W, 0.085W)
        //  * 골라보기 필터 팝업 (955x2048 스크린샷 1000325768 실측): 팝업은 아래 막대 바로 위에
        //    붙어 있어 아래 기준으로 잡는다.
        //      희귀도 줄1 TSSR·SP·SSR·SR  k=1.2921 | 줄2 R·U·C  k=1.1623
        //      속성 불·물·풀·빛·어둠        k=0.9822 | 역할 방어·근거리·원거리·지원  k=0.8021
        //      모두 선택 (0.4942W, k=0.3832)
        //  * 팝업 바깥(위쪽 어두운 영역)을 탭하면 닫힌다: (0.05W, 위에서 0.25W)
        //  * 쿠키 그리드: 열 중심 0.1377W + 0.1814W*col (5열), 행 중심 0.9712W + 0.2204W*row (5행)
        // -----------------------------------------------------------------
        const val PT_PICK_COOKIE_X = 0.50f
        const val PT_PICK_COOKIE_FROM_BOTTOM = 0.293f
        const val PT_FILTER_X = 0.065f
        const val PT_FILTER_FROM_BOTTOM = 0.072f
        const val PT_START_X = 0.783f
        const val PT_START_FROM_BOTTOM = 0.085f
        const val PT_CLOSE_X = 0.494f
        const val PT_CLOSE_FROM_BOTTOM = 0.078f
        const val PT_FILT_RARITY1_FROM_BOTTOM = 1.2921f
        const val PT_FILT_RARITY2_FROM_BOTTOM = 1.1623f
        const val PT_FILT_ELEMENT_FROM_BOTTOM = 0.9822f
        const val PT_FILT_ROLE_FROM_BOTTOM = 0.8021f
        const val PT_FILT_ALL_X = 0.4942f
        const val PT_FILT_ALL_FROM_BOTTOM = 0.3832f
        const val PT_FILT_RX1 = 0.2073f
        const val PT_FILT_RX2 = 0.3288f
        const val PT_FILT_RX3 = 0.4482f
        const val PT_FILT_RX4 = 0.5675f
        const val PT_FILT_X1 = 0.2115f
        const val PT_FILT_X2 = 0.3330f
        const val PT_FILT_X3 = 0.4524f
        const val PT_FILT_X4 = 0.5717f
        const val PT_FILT_X5 = 0.6932f
        const val PT_FILTER_DISMISS_X = 0.05f
        const val PT_FILTER_DISMISS_Y_FROM_TOP = 0.25f
        const val PT_GRID_COL1_X = 0.1377f
        const val PT_GRID_COL_STEP = 0.1814f
        const val PT_GRID_ROW1_Y_FROM_TOP = 0.9712f
        const val PT_GRID_ROW_STEP = 0.2204f

        // -----------------------------------------------------------------
        // 아레나 자동 도전 (v5) 탭 좌표 — 화면 폭 W 기준 비율, 아래쪽 도전 막대는 y = H - k*W
        // (영상 프레임 420x902 실측)
        //  * 도전하기 (주황): 중심 (0.475W, k=0.457W)
        //  * 다음 상대 / 새로고침 (초록): 중심 (0.845W, k=0.457W)
        //  * 크리스탈 사용 확인 팝업의 확인 (주황): 중심 (0.6905W, k=0.213W)
        //  * WIN/LOSE 결과 화면 "다음 상대 도전" (주황): 중심 (0.495W, k=0.286W)
        // -----------------------------------------------------------------
        const val ARENA_CHALLENGE_X = 0.475f
        const val ARENA_CHALLENGE_FROM_BOTTOM = 0.457f
        const val ARENA_REFRESH_X = 0.845f
        const val ARENA_REFRESH_FROM_BOTTOM = 0.457f
        const val ARENA_CONFIRM_X = 0.6905f
        const val ARENA_CONFIRM_FROM_BOTTOM = 0.213f
        const val ARENA_RESULT_NEXT_X = 0.495f
        const val ARENA_RESULT_NEXT_FROM_BOTTOM = 0.286f

        // -----------------------------------------------------------------
        // 길드 토벌전 자동 재도전 (v7.3) 탭 좌표 — 화면 폭 W 기준 비율, 아래쪽 UI 는 y = H - k*W
        // (영상 프레임 420×902 f_01/f_68/f_69 · 320×687 e_10/e_12 로비, e_03~e_07 결과 실측)
        //  * 도전하기! (주황): 로비 버튼 x 145..272 px (0.345..0.648W) · y 768..812 (아래 0.319..0.214W)
        //    → 중심 (0.496W, 아래 0.267W)   (e_10: 중심 (0.500W, 아래 0.264W))
        //  * 결과 화면 주황 X: 버튼 x 137..180 px (0.428..0.566W) · y 646..686 (아래 0.128..0W)
        //    노란 X 중심 아래 0.044~0.079W → 기존 SW_CLOSE(0.496W, 아래 0.0712W) 와 같은 버튼·같은 좌표
        // -----------------------------------------------------------------
        const val GUILD_RAID_CHALLENGE_X = 0.496f
        const val GUILD_RAID_CHALLENGE_FROM_BOTTOM = 0.267f
        const val GUILD_RAID_CLOSE_X = 0.496f
        const val GUILD_RAID_CLOSE_FROM_BOTTOM = 0.0712f

        // -----------------------------------------------------------------
        // 쿠키 레벨 백업 · 1~40위 세팅 · 던전 자동 · 복구 (v6) 탭 좌표 — 화면 폭 W 기준 비율
        // (영상 프레임 420x902 · 스크린샷 955x2048 실측)
        //  * 화면 위쪽 상세 UI(이름 배너·레벨·공격력·Lv 초기화·스테퍼)는 y = 비율 × W (위에서부터)
        //  * 화면 아래쪽 UI(초기화 확인 버튼·스테퍼·던전 버튼·결과 X)는 y = H − 비율 × W
        //  * 쿠키 상세 오른쪽 화살표 > (0.958W, 1.222W) · 왼쪽 < (0.044W, 1.224W)
        //  * 원형 Lv 초기화 아이콘 (0.925W, 1.556W)
        //  * 레벨 초기화 팝업의 주황 버튼 '쿠키 레벨 초기화' (0.495W, 아래 0.212W)
        //  * 스테퍼: − (0.457W, 0.495W) / 숫자 (0.602W, 0.495W) / + (0.726W, 0.495W) / 최대 (0.850W, 0.495W)
        //  * 레벨업 버튼 (0.660W, 아래 0.350W) — 1.15초 이상 길게 누르면 스테퍼가 열린다
        //  * 키보드 확인 (0.886W, 1.262W)  ※ ACTION_SET_TEXT 실패 시 폴백
        //  * 던전 메뉴 배너 (0.50W, 0.595W) / 입장 화면 '도전하기' (0.50W, 아래 0.357W) /
        //    BATTLE OVER! 결과 화면의 아래 가운데 주황 X (0.496W, 아래 0.0712W — 프리셋 X 와 같은 자리)
        // -----------------------------------------------------------------
        const val CD_COOKIE_NEXT_X = 0.958f
        const val CD_COOKIE_NEXT_Y = 1.222f
        const val CD_COOKIE_PREV_X = 0.044f
        const val CD_COOKIE_PREV_Y = 1.224f
        const val CD_LV_RESET_X = 0.925f
        const val CD_LV_RESET_Y = 1.556f
        const val CD_RESET_CONFIRM_X = 0.495f
        const val CD_RESET_CONFIRM_FROM_BOTTOM = 0.212f
        const val CD_STEP_MINUS_X = 0.457f
        const val CD_STEP_MINUS_FROM_BOTTOM = 0.495f
        const val CD_STEP_NUMBER_X = 0.602f
        const val CD_STEP_NUMBER_FROM_BOTTOM = 0.495f
        const val CD_STEP_PLUS_X = 0.726f
        const val CD_STEP_PLUS_FROM_BOTTOM = 0.495f
        const val CD_STEP_MAX_X = 0.850f
        const val CD_STEP_MAX_FROM_BOTTOM = 0.495f
        const val CD_LEVELUP_X = 0.660f
        const val CD_LEVELUP_FROM_BOTTOM = 0.350f
        const val CD_KEYPAD_CONFIRM_X = 0.886f
        const val CD_KEYPAD_CONFIRM_Y = 1.262f
        const val CD_DUNGEON_BANNER_X = 0.50f
        const val CD_DUNGEON_BANNER_Y = 0.595f
        const val CD_DUNGEON_START_X = 0.50f
        const val CD_DUNGEON_START_FROM_BOTTOM = 0.357f
        const val CD_DUNGEON_CLOSE_X = 0.496f
        const val CD_DUNGEON_CLOSE_FROM_BOTTOM = 0.0712f
        const val CD_LONG_PRESS_MS = 1150L

        // 탭 한 번 누르는 시간과 단계 사이 대기(ms)
        const val TAP_HOLD_MS = 60L
        const val PRESET_STEP1_DELAY_MS = 650L       // ① 쿠키 탭 → 쿠키 화면이 뜰 때까지
        const val PRESET_STEP2_DELAY_MS = 450L       // ② 프리셋 버튼 → 드롭다운이 뜰 때까지
        const val PRESET_STEP3_DELAY_MS = 450L       // ③ 프리셋 N 선택 → 적용될 때까지
        const val PRESET_STEP4_DELAY_MS = 400L       // ④ X 닫기 → 전투 화면으로 돌아갈 때까지

        @Volatile
        private var instance: AutoMoveAccessibilityService? = null

        // 시퀀스가 겹치거나 연달아 실행되지 않도록 막는 깃발
        private val isSequenceRunning = AtomicBoolean(false)

        // -----------------------------------------------------------------
        // v7: 기기 화면 비율 프로필 (폰 9:19.3 / 갤탭 S7 FE 10:16)
        //  - 기본값 PHONE 이면 아래 좌표 함수들은 v1~v6 와 100% 같은 값을 돌려준다.
        //  - TABLET_10_16 이면 ScreenProfile.kt 의 실측 태블릿 좌표를 쓰고,
        //    태블릿 실측이 없는 화면은 폰 비율 그대로(비율 추정) 계산한다.
        //  - OverlayService 가 화면 크기·설정을 알고 setActiveProfile 로 맞춰 준다.
        // -----------------------------------------------------------------
        @Volatile
        private var activeProfile: DeviceProfile = DeviceProfile.PHONE

        /** 지금 쓸 기기 프로필을 정한다 (OverlayService 가 화면 크기와 설정으로 계산해 넘긴다). */
        fun setActiveProfile(profile: DeviceProfile) {
            activeProfile = profile
        }

        fun activeProfile(): DeviceProfile = activeProfile

        private fun isTabletActive(): Boolean = activeProfile == DeviceProfile.TABLET_10_16

        /** ScreenProfile 의 순수 TapXY → Android Point */
        private fun tapToPoint(t: TapXY): Point = Point(t.x.toInt(), t.y.toInt())

        /** 접근성 서비스가 켜져서 실제로 제스처를 실행할 수 있는 상태인가? */
        fun isRunning(): Boolean = instance != null

        /** 프리셋 전환 시퀀스가 지금 실행 중인가? */
        fun isSwitchSequenceRunning(): Boolean = isSequenceRunning.get()

        /** 폰 설정의 접근성 서비스 목록에 이 서비스가 허용돼 있는가? (연결 전일 수 있음) */
        fun isEnabledInSettings(context: Context): Boolean {
            if (instance != null) return true
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
                ?: return false
            val me = ComponentName(context, AutoMoveAccessibilityService::class.java)
            val enabled = try {
                am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            } catch (t: Throwable) {
                return false
            }
            if (enabled == null) return false
            for (info in enabled) {
                val si = info.resolveInfo?.serviceInfo ?: continue
                if (ComponentName(si.packageName, si.name) == me) return true
            }
            return false
        }

        /**
         * 화면 가운데(x=0.50*W, y=0.45*H)에서 오른쪽(x=0.88*W, y=0.45*H)으로
         * durationMs 동안 손가락을 미는 동작을 실행한다.
         * 접근성 서비스가 켜져 있지 않으면 아무것도 하지 않고 false 를 돌려준다.
         */
        fun swipeRight(durationMs: Long = Prefs.DEFAULT_BOSS_MOVE_MS): Boolean {
            val svc = instance ?: return false
            return svc.performSwipeRight(durationMs)
        }

        /**
         * 화면의 (x, y) 픽셀 자리를 holdMs 동안 한 번 탭한다.
         * onDone 은 탭 제스처가 끝났을 때 불린다. 실행하지 못하면 false.
         */
        fun tap(x: Float, y: Float, holdMs: Long = TAP_HOLD_MS, onDone: (() -> Unit)? = null): Boolean {
            val svc = instance ?: return false
            return svc.performTap(x, y, holdMs, onDone)
        }

        /**
         * 화면의 (x, y) 픽셀 자리를 holdMs 동안 길게 누른다 (기본 1150ms).
         * '레벨업' 버튼을 길게 눌러 레벨 스테퍼(− [숫자] + 최대)를 여는 데 쓴다.
         * 제스처는 같은 자리에 머문 채 holdMs 만큼 누르고 있는 StrokeDescription 하나다.
         */
        fun longPress(x: Float, y: Float, holdMs: Long = CD_LONG_PRESS_MS, onDone: (() -> Unit)? = null): Boolean {
            val svc = instance ?: return false
            return svc.performLongPress(x, y, holdMs, onDone)
        }

        /**
         * 지금 포커스된 숫자 입력칸(레벨 스테퍼 숫자)에 text 를 넣는다 (접근성 ACTION_SET_TEXT).
         * 접근성 서비스가 켜져 있고 입력칸을 찾았을 때만 true.
         */
        fun setTextOnFocusedInput(text: String): Boolean {
            val svc = instance ?: return false
            return svc.performSetText(text)
        }

        /** 화면에서 글자가 text 인(또는 그 글자를 가진) 눌러지는 요소를 찾아 누른다 (예: 키보드 '확인'). */
        fun clickNodeWithText(text: String): Boolean {
            val svc = instance ?: return false
            return svc.performClickByText(text)
        }

        /**
         * v7.6: 시스템 뒤로가기 (GLOBAL_ACTION_BACK) 한 번.
         * 아르바이트 오류 복귀에서 하단 주황 ↩ 가 안 먹는 화면(의뢰중 등)일 때 의뢰 지도로 돌아가는 용도.
         */
        fun pressBack(): Boolean {
            val svc = instance ?: return false
            return try {
                svc.performGlobalAction(GLOBAL_ACTION_BACK)
            } catch (t: Throwable) {
                Log.w(TAG, "pressBack failed", t)
                false
            }
        }

        /** v6: 화면 위쪽 기준 (xW, yW) 픽셀 좌표 */
        fun cdTopPoint(xFrac: Float, yFrac: Float, w: Float, h: Float): Point =
            Point((xFrac * w).toInt(), (yFrac * w).toInt())

        /** v6: 화면 아래쪽 기준 y = H − fromBottom·W 픽셀 좌표 */
        fun cdBottomPoint(xFrac: Float, fromBottom: Float, w: Float, h: Float): Point =
            Point((xFrac * w).toInt(), (h - fromBottom * w).toInt())

        fun cookieNextPoint(w: Float, h: Float): Point =
            if (isTabletActive()) tapToPoint(TabletGeometry.cookieNext(w))
            else cdTopPoint(CD_COOKIE_NEXT_X, CD_COOKIE_NEXT_Y, w, h)

        fun cookiePrevPoint(w: Float, h: Float): Point =
            if (isTabletActive()) tapToPoint(TabletGeometry.cookiePrev(w))
            else cdTopPoint(CD_COOKIE_PREV_X, CD_COOKIE_PREV_Y, w, h)

        fun cookieLvResetPoint(w: Float, h: Float): Point =
            if (isTabletActive()) tapToPoint(TabletGeometry.cookieLvReset(w))
            else cdTopPoint(CD_LV_RESET_X, CD_LV_RESET_Y, w, h)

        fun cookieResetConfirmPoint(w: Float, h: Float): Point =
            cdBottomPoint(CD_RESET_CONFIRM_X, CD_RESET_CONFIRM_FROM_BOTTOM, w, h)

        fun cookieStepMinusPoint(w: Float, h: Float): Point =
            cdBottomPoint(CD_STEP_MINUS_X, CD_STEP_MINUS_FROM_BOTTOM, w, h)

        fun cookieStepNumberPoint(w: Float, h: Float): Point =
            cdBottomPoint(CD_STEP_NUMBER_X, CD_STEP_NUMBER_FROM_BOTTOM, w, h)

        fun cookieStepPlusPoint(w: Float, h: Float): Point =
            cdBottomPoint(CD_STEP_PLUS_X, CD_STEP_PLUS_FROM_BOTTOM, w, h)

        fun cookieStepMaxPoint(w: Float, h: Float): Point =
            cdBottomPoint(CD_STEP_MAX_X, CD_STEP_MAX_FROM_BOTTOM, w, h)

        fun cookieLevelUpPoint(w: Float, h: Float): Point =
            cdBottomPoint(CD_LEVELUP_X, CD_LEVELUP_FROM_BOTTOM, w, h)

        fun cookieKeypadConfirmPoint(w: Float, h: Float): Point =
            cdTopPoint(CD_KEYPAD_CONFIRM_X, CD_KEYPAD_CONFIRM_Y, w, h)

        fun dungeonBannerPoint(w: Float, h: Float): Point =
            cdTopPoint(CD_DUNGEON_BANNER_X, CD_DUNGEON_BANNER_Y, w, h)

        fun dungeonStartPoint(w: Float, h: Float): Point =
            cdBottomPoint(CD_DUNGEON_START_X, CD_DUNGEON_START_FROM_BOTTOM, w, h)

        fun dungeonClosePoint(w: Float, h: Float): Point =
            cdBottomPoint(CD_DUNGEON_CLOSE_X, CD_DUNGEON_CLOSE_FROM_BOTTOM, w, h)

        /**
         * 보스 프리셋 자동 전환 시퀀스 (약 2초).
         *   ① 쿠키 탭 → 650ms → ② '프리셋 ▾' 버튼 탭 → 450ms → ③ '프리셋 N' 줄 탭
         *   → 450ms → ④ 주황 X 닫기 탭 → 400ms → afterClose()
         * 이미 다른 시퀀스가 돌고 있거나 접근성 서비스가 꺼져 있으면 false.
         */
        fun switchPresetSequence(presetNumber: Int, afterClose: (() -> Unit)? = null): Boolean {
            val svc = instance ?: return false
            return svc.performSwitchPresetSequence(presetNumber, afterClose)
        }

        /**
         * 시퀀스(프리셋 전환 / 쟁탈전 수거)가 겹치지 않도록 잠근다.
         * 이미 다른 시퀀스가 돌고 있으면 false.
         */
        fun tryBeginSequence(): Boolean = isSequenceRunning.compareAndSet(false, true)

        /** tryBeginSequence 로 잠근 시퀀스를 푼다. */
        fun endSequence() {
            isSequenceRunning.set(false)
        }

        /**
         * 부스러기 쟁탈전 의뢰 지도 포탈(slot 1..4)의 화면 픽셀 좌표.
         * 아래쪽 패널에 붙어 있어 y = H - 0.2785W 로 계산한다.
         */
        fun crumbsSlotPoint(slot: Int, w: Float, h: Float): Point {
            if (isTabletActive()) return tapToPoint(TabletGeometry.crumbsSlot(slot, w, h))
            val xs = floatArrayOf(CRUMBS_SLOT1_X, CRUMBS_SLOT2_X, CRUMBS_SLOT3_X, CRUMBS_SLOT4_X)
            val idx = slot.coerceIn(1, CRUMBS_SLOT_COUNT) - 1
            val x = xs[idx] * w
            val y = h - CRUMBS_SLOT_FROM_BOTTOM * w
            return Point(x.toInt(), y.toInt())
        }

        /** 의뢰 지도 포탈 4곳 탭 좌표 목록 (verify.py 가 같은 식으로 검증한다). */
        fun crumbsSlotPoints(w: Float, h: Float): List<Point> =
            (1..CRUMBS_SLOT_COUNT).map { crumbsSlotPoint(it, w, h) }

        /** 보상 팝업(채굴 성공!)을 닫는 아래 가운데 주황 X 좌표. 프리셋 X 와 같은 버튼. */
        fun crumbsClosePoint(w: Float, h: Float): Point =
            if (isTabletActive()) tapToPoint(TabletGeometry.closeX(w, h))
            else Point((SW_CLOSE_X * w).toInt(), (h - SW_CLOSE_FROM_BOTTOM * w).toInt())

        /** 아래에서부터 k*W 위치의 (x비율, 아래비율) 탭 좌표. (v4 풀자동 공용) */
        fun crumbsBottomPoint(xFrac: Float, fromBottom: Float, w: Float, h: Float): Point =
            Point((xFrac * w).toInt(), (h - fromBottom * w).toInt())

        fun crumbsRefreshPoint(w: Float, h: Float): Point =
            if (isTabletActive()) tapToPoint(TabletGeometry.crumbsRefresh(w, h))
            else crumbsBottomPoint(CRUMBS_REFRESH_X, CRUMBS_REFRESH_FROM_BOTTOM, w, h)

        fun crumbsAutoPoint(w: Float, h: Float): Point =
            if (isTabletActive()) tapToPoint(TabletGeometry.crumbsAuto(w, h))
            else crumbsBottomPoint(CRUMBS_AUTO_X, CRUMBS_AUTO_FROM_BOTTOM, w, h)

        fun prepHirePoint(w: Float, h: Float): Point =
            crumbsBottomPoint(PREP_HIRE_X, PREP_HIRE_FROM_BOTTOM, w, h)

        fun prepAttackPoint(w: Float, h: Float): Point =
            crumbsBottomPoint(PREP_ATTACK_X, PREP_ATTACK_FROM_BOTTOM, w, h)

        fun hireButtonPoint(w: Float, h: Float): Point =
            crumbsBottomPoint(HIRE_BTN_X, HIRE_BTN_FROM_BOTTOM, w, h)

        fun portalActionPoint(w: Float, h: Float): Point =
            crumbsBottomPoint(PORTAL_ACTION_X, PORTAL_ACTION_FROM_BOTTOM, w, h)

        fun unlockTapPoint(w: Float, h: Float): Point =
            crumbsBottomPoint(UNLOCK_TAP_X, UNLOCK_TAP_FROM_BOTTOM, w, h)

        fun successSkipPoint(w: Float, h: Float): Point =
            crumbsBottomPoint(SUCCESS_SKIP_X, SUCCESS_BTN_FROM_BOTTOM, w, h)

        fun successReplacePoint(w: Float, h: Float): Point =
            crumbsBottomPoint(SUCCESS_REPLACE_X, SUCCESS_BTN_FROM_BOTTOM, w, h)

        /** 포탈 공격 성공! 패널의 점령 중인 포탈 슬롯(k = 1..4) */
        fun successSlotPoint(k: Int, w: Float, h: Float): Point {
            val xs = floatArrayOf(SUCCESS_SLOT1_X, SUCCESS_SLOT2_X, SUCCESS_SLOT3_X, SUCCESS_SLOT4_X)
            val idx = k.coerceIn(1, 4) - 1
            return crumbsBottomPoint(xs[idx], SUCCESS_SLOT_FROM_BOTTOM, w, h)
        }

        fun confirmPoint(w: Float, h: Float): Point =
            crumbsBottomPoint(CONFIRM_X, CONFIRM_FROM_BOTTOM, w, h)

        fun scoutSendPoint(w: Float, h: Float): Point =
            crumbsBottomPoint(SCOUT_SEND_X, SCOUT_SEND_FROM_BOTTOM, w, h)

        /** 전투 결과 화면 넘기기: 화면 가운데 (x=0.50W, y=0.50H) */
        fun advancePoint(w: Float, h: Float): Point = Point((ADVANCE_X * w).toInt(), (ADVANCE_Y * h).toInt())

        // ---- 아르바이트 자동화 (v5) 좌표 헬퍼 ----

        fun ptPickCookiePoint(w: Float, h: Float): Point =
            crumbsBottomPoint(PT_PICK_COOKIE_X, PT_PICK_COOKIE_FROM_BOTTOM, w, h)

        fun ptFilterPoint(w: Float, h: Float): Point =
            if (isTabletActive()) tapToPoint(TabletGeometry.ptFilter(w, h))
            else crumbsBottomPoint(PT_FILTER_X, PT_FILTER_FROM_BOTTOM, w, h)

        fun ptStartPoint(w: Float, h: Float): Point =
            crumbsBottomPoint(PT_START_X, PT_START_FROM_BOTTOM, w, h)

        fun ptClosePoint(w: Float, h: Float): Point =
            crumbsBottomPoint(PT_CLOSE_X, PT_CLOSE_FROM_BOTTOM, w, h)

        /** 골라보기 필터 팝업의 항목 버튼(id) 중심. 모르는 id 면 null. */
        fun ptFilterPoint(id: String, w: Float, h: Float): Point? = when (id) {
            "TSSR" -> crumbsBottomPoint(PT_FILT_RX1, PT_FILT_RARITY1_FROM_BOTTOM, w, h)
            "SP" -> crumbsBottomPoint(PT_FILT_RX2, PT_FILT_RARITY1_FROM_BOTTOM, w, h)
            "SSR" -> crumbsBottomPoint(PT_FILT_RX3, PT_FILT_RARITY1_FROM_BOTTOM, w, h)
            "SR" -> crumbsBottomPoint(PT_FILT_RX4, PT_FILT_RARITY1_FROM_BOTTOM, w, h)
            "R" -> crumbsBottomPoint(PT_FILT_RX1, PT_FILT_RARITY2_FROM_BOTTOM, w, h)
            "U" -> crumbsBottomPoint(PT_FILT_RX2, PT_FILT_RARITY2_FROM_BOTTOM, w, h)
            "C" -> crumbsBottomPoint(PT_FILT_RX3, PT_FILT_RARITY2_FROM_BOTTOM, w, h)
            "FIRE" -> crumbsBottomPoint(PT_FILT_X1, PT_FILT_ELEMENT_FROM_BOTTOM, w, h)
            "WATER" -> crumbsBottomPoint(PT_FILT_X2, PT_FILT_ELEMENT_FROM_BOTTOM, w, h)
            "GRASS" -> crumbsBottomPoint(PT_FILT_X3, PT_FILT_ELEMENT_FROM_BOTTOM, w, h)
            "LIGHT" -> crumbsBottomPoint(PT_FILT_X4, PT_FILT_ELEMENT_FROM_BOTTOM, w, h)
            "DARK" -> crumbsBottomPoint(PT_FILT_X5, PT_FILT_ELEMENT_FROM_BOTTOM, w, h)
            "DEFENSE" -> crumbsBottomPoint(PT_FILT_X1, PT_FILT_ROLE_FROM_BOTTOM, w, h)
            "MELEE" -> crumbsBottomPoint(PT_FILT_X2, PT_FILT_ROLE_FROM_BOTTOM, w, h)
            "RANGED" -> crumbsBottomPoint(PT_FILT_X3, PT_FILT_ROLE_FROM_BOTTOM, w, h)
            "SUPPORT" -> crumbsBottomPoint(PT_FILT_X4, PT_FILT_ROLE_FROM_BOTTOM, w, h)
            else -> null
        }

        /** "모두 선택" 버튼 */
        fun ptFilterAllPoint(w: Float, h: Float): Point =
            crumbsBottomPoint(PT_FILT_ALL_X, PT_FILT_ALL_FROM_BOTTOM, w, h)

        /** 필터 팝업 바깥(위쪽 어두운 영역) 탭 — 닫기용 */
        fun ptFilterDismissPoint(w: Float, h: Float): Point =
            Point((PT_FILTER_DISMISS_X * w).toInt(), (PT_FILTER_DISMISS_Y_FROM_TOP * w).toInt())

        /** 쿠키 그리드 (col 0..4, row 0..4) 타일 중심. 위에서부터 W 비율. */
        fun ptTilePoint(col: Int, row: Int, w: Float, h: Float): Point {
            if (isTabletActive()) return tapToPoint(TabletGeometry.ptTile(col, row, w))
            val c = col.coerceIn(0, 4)
            val r = row.coerceIn(0, 4)
            val x = (PT_GRID_COL1_X + c * PT_GRID_COL_STEP) * w
            val y = (PT_GRID_ROW1_Y_FROM_TOP + r * PT_GRID_ROW_STEP) * w
            return Point(x.toInt(), y.toInt())
        }

        // ---- 아레나 자동 도전 (v5) 좌표 헬퍼 ----

        fun arenaChallengePoint(w: Float, h: Float): Point =
            if (isTabletActive()) tapToPoint(TabletGeometry.arenaChallenge(w, h))
            else crumbsBottomPoint(ARENA_CHALLENGE_X, ARENA_CHALLENGE_FROM_BOTTOM, w, h)

        fun arenaRefreshPoint(w: Float, h: Float): Point =
            if (isTabletActive()) tapToPoint(TabletGeometry.arenaRefresh(w, h))
            else crumbsBottomPoint(ARENA_REFRESH_X, ARENA_REFRESH_FROM_BOTTOM, w, h)

        fun arenaConfirmPoint(w: Float, h: Float): Point =
            crumbsBottomPoint(ARENA_CONFIRM_X, ARENA_CONFIRM_FROM_BOTTOM, w, h)

        fun arenaResultNextPoint(w: Float, h: Float): Point =
            crumbsBottomPoint(ARENA_RESULT_NEXT_X, ARENA_RESULT_NEXT_FROM_BOTTOM, w, h)

        // ---- 길드 토벌전 자동 재도전 (v7.3) 좌표 헬퍼 ----

        /** 길드 토벌전 입장(로비) 화면의 "도전하기!" 주황 버튼 */
        fun guildRaidChallengePoint(w: Float, h: Float): Point =
            if (isTabletActive()) tapToPoint(TabletGeometry.guildRaidChallenge(w, h))
            else crumbsBottomPoint(GUILD_RAID_CHALLENGE_X, GUILD_RAID_CHALLENGE_FROM_BOTTOM, w, h)

        /** 길드 토벌전 BATTLE OVER! 결과 화면의 아래 가운데 주황 X (프리셋 X·던전 X 와 같은 자리) */
        fun guildRaidClosePoint(w: Float, h: Float): Point =
            if (isTabletActive()) tapToPoint(TabletGeometry.guildRaidClose(w, h))
            else crumbsBottomPoint(GUILD_RAID_CLOSE_X, GUILD_RAID_CLOSE_FROM_BOTTOM, w, h)

        /**
         * k번째(1..7) 프리셋 줄의 화면 픽셀 좌표.
         * 목록은 화면 가운데(x=0.50W)에 뜨고, 맨 아래 '프리셋 7' 줄에서 위로 한 줄씩 0.09267W 간격으로 쌓인다.
         */
        fun presetRowPoint(k: Int, w: Float, h: Float): Point {
            val idx = k.coerceIn(Prefs.PRESET_MIN, Prefs.PRESET_MAX)
            val stepsUp = (Prefs.PRESET_MAX - idx).toFloat()
            val x = SW_PRESET_ROW_CX * w
            val y = h - (SW_PRESET_ROW7_FROM_BOTTOM + stepsUp * SW_PRESET_ROW_STEP) * w
            return Point(x.toInt(), y.toInt())
        }

        /**
         * 시퀀스 4단계 탭 좌표 (화면 픽셀). verify.py 가 같은 식으로 검증한다.
         * v7: 태블릿이면 ④ 주황 X 만 실측 좌표(ScreenProfile.kt)로 바꾼다 — ①②③ 은 폰 비율(비율 추정).
         */
        fun presetSequencePoints(presetNumber: Int, w: Float, h: Float, profile: DeviceProfile = activeProfile): List<Point> {
            val idx = presetNumber.coerceIn(Prefs.PRESET_MIN, Prefs.PRESET_MAX)
            val p1 = Point((SW_COOKIE_X * w).toInt(), (h - SW_COOKIE_FROM_BOTTOM * w).toInt())
            val p2 = Point((SW_PRESET_BTN_X * w).toInt(), (SW_PRESET_BTN_Y_FROM_TOP * w).toInt())
            val p3 = presetRowPoint(idx, w, h)
            val p4 = if (profile == DeviceProfile.TABLET_10_16) tapToPoint(TabletGeometry.closeX(w, h))
            else Point((SW_CLOSE_X * w).toInt(), (h - SW_CLOSE_FROM_BOTTOM * w).toInt())
            return listOf(p1, p2, p3, p4)
        }
    }

    private val seqHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        isSequenceRunning.set(false)
        Log.i(TAG, "AutoMoveAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 화면 내용은 읽지 않는다. 제스처 실행에만 사용한다.
    }

    override fun onInterrupt() {
        // 할 일 없음
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        seqHandler.removeCallbacksAndMessages(null)
        isSequenceRunning.set(false)
        Log.i(TAG, "AutoMoveAccessibilityService unbound")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        seqHandler.removeCallbacksAndMessages(null)
        isSequenceRunning.set(false)
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun screenSize(): Point {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            Point(bounds.width(), bounds.height())
        } else {
            val point = Point()
            wm.defaultDisplay.getRealSize(point)
            point
        }
    }

    private fun performSwipeRight(durationMs: Long): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val size = screenSize()
        val w = size.x.toFloat()
        val h = size.y.toFloat()
        if (w <= 0f || h <= 0f) return false

        val startX = SWIPE_START_X * w
        val endX = SWIPE_END_X * w
        val y = SWIPE_Y * h
        val ms = durationMs.coerceIn(Prefs.MIN_BOSS_MOVE_MS, Prefs.MAX_BOSS_MOVE_MS)

        // 시작점에서 끝점까지 직선 Path — 시스템이 durationMs 동안 부드럽게 이어서 민다.
        val path = Path().apply {
            moveTo(startX, y)
            lineTo(endX, y)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, ms)
        val gesture = GestureDescription.Builder()
            .addStroke(stroke)
            .build()
        val ok = try {
            dispatchGesture(gesture, null, null)
        } catch (t: Throwable) {
            Log.w(TAG, "dispatchGesture failed", t)
            false
        }
        if (ok) {
            Log.i(TAG, "swipeRight dispatched: " + ms + "ms")
        } else {
            Log.w(TAG, "swipeRight dispatch returned false")
        }
        return ok
    }

    /** (x, y) 픽셀 자리를 holdMs 동안 누르는 탭 제스처 한 번. */
    private fun performTap(x: Float, y: Float, holdMs: Long, onDone: (() -> Unit)?): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val size = screenSize()
        val w = size.x.toFloat()
        val h = size.y.toFloat()
        if (w <= 0f || h <= 0f) return false

        val tx = x.coerceIn(1f, w - 2f)
        val ty = y.coerceIn(1f, h - 2f)
        val path = Path().apply { moveTo(tx, ty) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, holdMs.coerceAtLeast(20L))
        val gesture = GestureDescription.Builder()
            .addStroke(stroke)
            .build()
        return try {
            dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        onDone?.invoke()
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        onDone?.invoke()
                    }
                },
                seqHandler
            )
        } catch (t: Throwable) {
            Log.w(TAG, "tap dispatch failed", t)
            false
        }
    }

    /** 탭 제스처 자체는 콜백 없이 던진다 (시퀀스는 postDelayed 로 다음 단계를 이어 간다). */
    private fun tapRaw(x: Float, y: Float): Boolean = performTap(x, y, TAP_HOLD_MS, null)

    /** 같은 자리를 holdMs 동안 길게 누르는 제스처 한 번 (레벨업 버튼 롱프레스 → 스테퍼). */
    private fun performLongPress(x: Float, y: Float, holdMs: Long, onDone: (() -> Unit)?): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val size = screenSize()
        val w = size.x.toFloat()
        val h = size.y.toFloat()
        if (w <= 0f || h <= 0f) return false
        val tx = x.coerceIn(1f, w - 2f)
        val ty = y.coerceIn(1f, h - 2f)
        val path = Path().apply { moveTo(tx, ty) }
        val hold = holdMs.coerceAtLeast(CD_LONG_PRESS_MS)
        val stroke = GestureDescription.StrokeDescription(path, 0L, hold)
        val gesture = GestureDescription.Builder()
            .addStroke(stroke)
            .build()
        return try {
            dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        onDone?.invoke()
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        onDone?.invoke()
                    }
                },
                seqHandler
            )
        } catch (t: Throwable) {
            Log.w(TAG, "longPress dispatch failed", t)
            false
        }
    }

    /** 접근성 노드로 포커스된 입력칸(레벨 스테퍼 숫자칸)에 글자를 넣는다. */
    private fun performSetText(text: String): Boolean {
        return try {
            val root = rootInActiveWindow ?: return false
            val node = findEditableNode(root, 0) ?: return false
            try {
                if (!node.isFocused) node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            } catch (_: Throwable) {
            }
            val args = Bundle()
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        } catch (t: Throwable) {
            Log.w(TAG, "setText failed", t)
            false
        }
    }

    private fun findEditableNode(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
        if (node == null || depth > 14) return null
        val editable = try {
            node.isEditable
        } catch (_: Throwable) {
            false
        }
        if (editable) return node
        val count = try {
            node.childCount
        } catch (_: Throwable) {
            0
        }
        for (i in 0 until count) {
            val child = try {
                node.getChild(i)
            } catch (_: Throwable) {
                null
            }
            val found = findEditableNode(child, depth + 1)
            if (found != null) return found
        }
        return null
    }

    /** 화면 글자가 text 인 눌러지는 요소(또는 그 글자의 눌러지는 부모)를 찾아 클릭한다. */
    private fun performClickByText(text: String): Boolean {
        return try {
            val root = rootInActiveWindow ?: return false
            val target = findClickableByText(root, text, 0) ?: return false
            target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } catch (t: Throwable) {
            Log.w(TAG, "clickByText failed", t)
            false
        }
    }

    private fun findClickableByText(node: AccessibilityNodeInfo?, text: String, depth: Int): AccessibilityNodeInfo? {
        if (node == null || depth > 24) return null
        val flat = try {
            (node.text?.toString() ?: "").replace(Regex("\\s+"), "")
        } catch (_: Throwable) {
            ""
        }
        val desc = try {
            (node.contentDescription?.toString() ?: "").replace(Regex("\\s+"), "")
        } catch (_: Throwable) {
            ""
        }
        if (flat.contains(text) || desc.contains(text)) {
            try {
                if (node.isClickable) return node
                var p = node.parent
                var up = 0
                while (p != null && up < 4) {
                    if (p.isClickable) return p
                    p = p.parent
                    up++
                }
            } catch (_: Throwable) {
            }
        }
        val count = try {
            node.childCount
        } catch (_: Throwable) {
            0
        }
        for (i in 0 until count) {
            val child = try {
                node.getChild(i)
            } catch (_: Throwable) {
                null
            }
            val found = findClickableByText(child, text, depth + 1)
            if (found != null) return found
        }
        return null
    }

    private fun performSwitchPresetSequence(presetNumber: Int, afterClose: (() -> Unit)?): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        // 이미 시퀀스가 돌고 있으면 무시 — 겹쳐서 연타되지 않게 한다.
        if (!isSequenceRunning.compareAndSet(false, true)) {
            Log.i(TAG, "switchPreset skipped: sequence already running")
            return false
        }
        val size = screenSize()
        val w = size.x.toFloat()
        val h = size.y.toFloat()
        if (w <= 0f || h <= 0f) {
            isSequenceRunning.set(false)
            return false
        }
        val idx = presetNumber.coerceIn(Prefs.PRESET_MIN, Prefs.PRESET_MAX)
        // v7: 화면 크기와 설정으로 프로필을 맞춘 뒤 시퀀스 좌표를 계산한다 (MainActivity 테스트 버튼 포함).
        setActiveProfile(ScreenProfile.resolve(Prefs.deviceProfile(Prefs.get(this)), w, h))
        val pts = presetSequencePoints(idx, w, h)
        val p1 = pts[0]
        val p2 = pts[1]
        val p3 = pts[2]
        val p4 = pts[3]

        // ① 쿠키 탭 아이콘
        if (!tapRaw(p1.x.toFloat(), p1.y.toFloat())) {
            isSequenceRunning.set(false)
            Log.w(TAG, "switchPreset: step1 tap failed")
            return false
        }
        Log.i(TAG, "switchPreset: step1 cookie (" + p1.x + "," + p1.y + ")")
        seqHandler.postDelayed({
            // ② '프리셋 ▾' 버튼
            if (!tapRaw(p2.x.toFloat(), p2.y.toFloat())) {
                isSequenceRunning.set(false)
                Log.w(TAG, "switchPreset: step2 tap failed")
                return@postDelayed
            }
            Log.i(TAG, "switchPreset: step2 preset button (" + p2.x + "," + p2.y + ")")
            seqHandler.postDelayed({
                // ③ '프리셋 N' 줄
                if (!tapRaw(p3.x.toFloat(), p3.y.toFloat())) {
                    isSequenceRunning.set(false)
                    Log.w(TAG, "switchPreset: step3 tap failed")
                    return@postDelayed
                }
                Log.i(TAG, "switchPreset: step3 preset " + idx + " (" + p3.x + "," + p3.y + ")")
                seqHandler.postDelayed({
                    // ④ 주황 X 닫기
                    if (!tapRaw(p4.x.toFloat(), p4.y.toFloat())) {
                        isSequenceRunning.set(false)
                        Log.w(TAG, "switchPreset: step4 tap failed")
                        return@postDelayed
                    }
                    Log.i(TAG, "switchPreset: step4 close (" + p4.x + "," + p4.y + ")")
                    seqHandler.postDelayed({
                        isSequenceRunning.set(false)
                        Log.i(TAG, "switchPreset: done, preset " + idx)
                        try {
                            afterClose?.invoke()
                        } catch (t: Throwable) {
                            Log.w(TAG, "switchPreset afterClose failed", t)
                        }
                    }, PRESET_STEP4_DELAY_MS)
                }, PRESET_STEP3_DELAY_MS)
            }, PRESET_STEP2_DELAY_MS)
        }, PRESET_STEP1_DELAY_MS)
        return true
    }
}
