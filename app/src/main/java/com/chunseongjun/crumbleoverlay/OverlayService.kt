package com.chunseongjun.crumbleoverlay

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * 화면 캡처(MediaProjection) -> 1.5초마다 두 밴드만 잘라 OCR -> 투력컷 계산 -> 오버레이 갱신.
 */
class OverlayService : Service() {

    companion object {
        private const val TAG = "CrumbleOverlay"

        const val ACTION_START = "com.chunseongjun.crumbleoverlay.action.START"
        const val ACTION_STOP = "com.chunseongjun.crumbleoverlay.action.STOP"
        const val ACTION_CRUMBS_TEST = "com.chunseongjun.crumbleoverlay.action.CRUMBS_TEST"
        const val ACTION_CRUMBS_FULL_TEST = "com.chunseongjun.crumbleoverlay.action.CRUMBS_FULL_TEST"
        const val ACTION_CRUMBS_FULL_STOP = "com.chunseongjun.crumbleoverlay.action.CRUMBS_FULL_STOP"
        const val ACTION_PARTTIME_TEST = "com.chunseongjun.crumbleoverlay.action.PARTTIME_TEST"
        const val ACTION_ARENA_TEST = "com.chunseongjun.crumbleoverlay.action.ARENA_TEST"
        const val ACTION_ARENA_STOP = "com.chunseongjun.crumbleoverlay.action.ARENA_STOP"
        const val ACTION_GUILD_RAID_TEST = "com.chunseongjun.crumbleoverlay.action.GUILD_RAID_TEST"
        const val ACTION_GUILD_RAID_STOP = "com.chunseongjun.crumbleoverlay.action.GUILD_RAID_STOP"
        const val ACTION_GUILD_RAID_REFRESH = "com.chunseongjun.crumbleoverlay.action.GUILD_RAID_REFRESH"
        const val ACTION_COOKIE_BACKUP = "com.chunseongjun.crumbleoverlay.action.COOKIE_BACKUP"
        const val ACTION_COOKIE_APPLY_RANK = "com.chunseongjun.crumbleoverlay.action.COOKIE_APPLY_RANK"
        const val ACTION_COOKIE_RESTORE = "com.chunseongjun.crumbleoverlay.action.COOKIE_RESTORE"
        const val ACTION_CRUMBLE_FULL = "com.chunseongjun.crumbleoverlay.action.CRUMBLE_FULL"
        const val ACTION_CRUMBLE_STOP = "com.chunseongjun.crumbleoverlay.action.CRUMBLE_STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        private const val CHANNEL_ID = "overlay_status"
        private const val NOTIFICATION_ID = 1001
        private const val CAPTURE_INTERVAL_MS = 1500L

        // v7.9: 전투 HUD OCR 밴드(전투력·단계·보스 배지/HP/이름)는 HudBands.kt 로 옮겼다.
        //   - 폰(카메라 컷아웃·상태바 있음) 밴드는 v1~v8 그대로 (shift 0.0). CP_X1 만 0.555 → 0.600 으로 넓힘.
        //   - LD플레이어처럼 위쪽 컷아웃/상태바가 없는 화면은 상단 HUD 가 폭의 0.085 만큼 **위로** 올라가 있다
        //     (2026-12-21 LD 스크린샷 실측: 전투력 y 0.100..0.122W · 단계 y 0.432..0.455W).
        //     그래서 -0.085W 밴드를 따로 두고, HudShiftTracker 가 반대 밴드에서 한 번 읽히면 자동으로 바꾼다.
        //   - 측정값·박스 계산은 HudBands.kt 주석 참고.
        // 실제 측정값: 보스 화면 = 배지 빨강 0.41, HP 분홍 0.75 / 일반 화면 = 0.00, 0.00
        private const val BOSS_ICON_RED_THRESHOLD = 0.15
        private const val BOSS_HP_PINK_THRESHOLD = 0.06
        private const val BOSS_HP_RIM_THRESHOLD = 0.03
        // 프리셋 전환 시퀀스가 X 닫기까지 끝난 뒤, 오른쪽으로 밀기 전에 잠깐 기다리는 시간
        private const val PRESET_AFTER_CLOSE_MOVE_DELAY_MS = 300L

        // 보스 등장 판정(연속 프레임), 해제(재무장) 판정, 자동 이동 최소 간격
        // v7.1: 보스 이동은 "BOSS" 인트로 배너(BossBanner · 주황 대각선 띠 + 주황 글씨)를
        //   한 프레임만 보여도 바로 발동한다. (BOSS_CONFIRM_FRAMES 는 전투 중 HUD 표시용)
        private const val BOSS_CONFIRM_FRAMES = 2
        private const val BOSS_CLEAR_FRAMES = 2
        private const val BOSS_MOVE_COOLDOWN_MS = 15000L

        // -----------------------------------------------------------------
        // 부스러기 쟁탈전 자동 수거 (선택 기능 · 기본 OFF)
        //   - 화면 맨 위 "부스러기 쟁탈전 / 의뢰 지도" 글자를 OCR 로 확인해서
        //     의뢰 지도 화면일 때만 포탈 4곳을 차례로 탭한다.
        //   - 탭 뒤 가운데 보상 팝업("채굴 성공! / 점령한 포탈 / 획득한 보상")이
        //     실제로 떴을 때만 아래 가운데 주황 X 로 닫는다.
        //     ★ 팝업이 없으면 X 를 누르지 않는다 (의뢰 지도 화면에서는 그 X 가 화면을 닫아 버림).
        //
        //  * 상단 화면 확인 박스 (스크린샷 955x2048 실측, 화면 폭 W 기준 비율)
        //      제목 "부스러기 쟁탈전" 픽셀 x 288..679, y 140..210
        //      부제 "의뢰 지도"       픽셀 x 413..540, y 218..244
        //      -> x 28.5%~72.5% of W, y 13.5%~26.5% of W (위에서부터)
        //  * 보상 팝업 박스 (영상 프레임 f_04.jpg 540x1160 실측, 화면 가운데(H/2) 기준 W 비율)
        //      "채굴 성공!"     y 397..427 (가운데에서 -0.339W .. -0.283W)
        //      "점령한 포탈 ..." y 456..470 (가운데에서 -0.230W .. -0.204W)
        //      "획득한 보상"     y 656..673 (가운데에서 +0.141W .. +0.172W)
        //      -> x 5%~95% of W, y = H/2 + (-0.36W .. +0.20W)
        // -----------------------------------------------------------------
        // v7.1: 실기기(S23 Ultra) 확인 — 상단 제목 배너 위쪽이 잘리지 않게 Y0=0.05, 아래 여유 Y1=0.30
        private const val CRUMBS_GUARD_X0 = 0.285
        private const val CRUMBS_GUARD_Y0 = 0.05
        private const val CRUMBS_GUARD_X1 = 0.725
        private const val CRUMBS_GUARD_Y1 = 0.30
        private const val CRUMBS_POPUP_X0 = 0.05
        private const val CRUMBS_POPUP_X1 = 0.95
        private const val CRUMBS_POPUP_DY0 = -0.36
        private const val CRUMBS_POPUP_DY1 = 0.20
        // v7.1: 상단 제목 OCR 이 흔들릴 때 아래쪽 지도 HUD/버튼 줄로 의뢰 지도임을 재확인
        //   (아래에서부터 W 기준: 화면 아래 0.62W ~ 0.01W = 갱신 가능 · 내 점령 포탈 · 정찰 현황 · 사무실/교환소/랜드마크/의뢰 지도)
        private const val CRUMBS_FALLBACK_FROM_BOTTOM_TOP = 0.62
        private const val CRUMBS_FALLBACK_FROM_BOTTOM_BOTTOM = 0.01
        private const val CRUMBS_FALLBACK_KEYWORDS = "내점령,정찰현황,랜드마크,사무실,교환소,갱신가능"
        // v7.1: 슬롯 탭 뒤 보상 팝업 대신 열리는 포탈 상세 패널 확인 · 닫기 (v3 수거)
        //   실측(1000325863, 955×2048): Lv.17 포탈 · 남은 보상량 · 1시간당 획득 수량 · 보상 받기 · 점령 포기
        //   박스: x 0.02..0.98W, 아래에서부터 0.98W ~ 0.37W (아래 HUD/버튼 줄은 빼고 패널만)
        private const val CRUMBS_DETAIL_X0 = 0.02
        private const val CRUMBS_DETAIL_X1 = 0.98
        private const val CRUMBS_DETAIL_FROM_BOTTOM_TOP = 0.98
        private const val CRUMBS_DETAIL_FROM_BOTTOM_BOTTOM = 0.37
        private const val CRUMBS_DETAIL_KEYWORDS = "남은보상량,보상받기,점령포기,시간당획득수량"
        private const val CRUMBS_MAX_SLOTS = 4
        private const val CRUMBS_POPUP_SETTLE_MS = 900L   // 슬롯 탭 → 보상 팝업이 다 뜰 때까지
        private const val CRUMBS_AFTER_CLOSE_MS = 600L    // 주황 X/뒤로가기 탭 → 닫혀 다음 슬롯 탭까지
        private const val CRUMBS_NEXT_SLOT_MS = 300L      // 팝업이 없을 때 다음 슬롯까지
        // v7.8: 쟁탈전 수거 = OCR 없이 1분마다 [돈 아이콘 → 보상 받기 → 6시 X] 만 누르는 터치 사이클
        private const val CRUMBS_CLAIM_SETTLE_MS = 1200L   // 돈 아이콘 탭 → 포탈 패널이 뜰 때까지
        private const val CRUMBS_CLAIM_TAP_GAP_MS = 1200L  // 보상 받기 탭 → 보상(+60) 팝업/패널이 뜰 때까지
        private const val CRUMBS_CLOSE_RETRY_MS = 800L     // 6시 X 탭 → 아직 패널/팝업이면 한 번 더 누르기 전
        // v7.8: 픽셀 색으로 본 화면 상태 (OCR 없음)
        private const val CRUMBS_STATE_UNKNOWN = -1
        private const val CRUMBS_STATE_MAP = 0
        private const val CRUMBS_STATE_PANEL = 1
        private const val CRUMBS_TICK_MS = 5000L          // v7.8: 1분 간격을 놓치지 않게 15초 → 5초 틱
        private const val CRUMBS_GUARD_KEYWORDS = "부스러기,의뢰,쟁탈전"
        private const val CRUMBS_POPUP_KEYWORDS = "채굴,성공,획득한,보상"

        // -----------------------------------------------------------------
        // 부스러기 쟁탈전 밤새 풀자동 (v4 · 기본 OFF)
        //   의뢰 지도 화면에서 반복:
        //    ① 내 포탈 4곳 수거 + 봉인 포탈 해제 + 보상 받기
        //    ② 12시간 새로고침 · 정찰 현황 < 4/4 이면 알바 정찰 보내기
        //    ③ "공격 가능!" 주황 배지 색/모양 스캔 → 배지 글자 OCR → 공격 준비 패널
        //    ④ 누적 보상 시간(없으면 공격 안 함) · 투력 비교 → (곰젤리 고용) → 공격 → WIN
        //    ⑤ 포탈 공격 성공!: 지금 점령 중인 포탈 vs 새로 얻은 포탈 비교 → 교체 / 넘어가기
        //
        //  * 실측 근거: 955x2048 스크린샷(photo1~4) · 480x1031 영상 프레임(attack/unlock)
        //  * 패널/모달은 모두 아래에 붙어 있어 y = H - (아래비율)*W 로 계산한다.
        // -----------------------------------------------------------------
        // 화면 전체 판별 OCR 박스 (위에서부터 0.19W ~ 아래에서 0.025W)
        private const val FA_PROBE_X0 = 0.02
        private const val FA_PROBE_X1 = 0.98
        private const val FA_PROBE_Y0 = 0.05
        private const val FA_PROBE_FROM_BOTTOM = 0.025
        // v7.1: 오버레이를 접은 뒤 첫 OCR 전에 화면이 정리될 시간 (오버레이 패널이 OCR 을 가리지 않게)
        private const val OVERLAY_SETTLE_MS = 400L
        // v7.5: 공격 준비(PREP) 패널 필드별 OCR 박스 — 실기기 프레임 596×1280(1000325736 t=3.5s) 실측
        //   · "1시간 누적 보상" 라벨 (372..491 × 628..647, k 1.094..1.062) + 숫자 줄 (383..556 × 653..684)
        //       → x 0.60..0.97W · 아래 1.11..0.985W
        //   · 상대 투력 "101.02M" (38..250 × 798..816, k 0.809..0.779) → x 0.02..0.47W · 아래 0.83..0.76W
        //   · 내 투력 "289.19M" (37..259 × 1018..1035, k 0.440..0.411) → x 0.02..0.47W · 아래 0.46..0.395W
        //   · "공격하기" (263..335 × 1098..1120) · "8/10" (273..305 × 1118..1130, k 0.277..0.247)
        //       → x 0.40..0.62W · 아래 0.325..0.235W  (v7.4 이전 박스는 0.27 이하라 8/10 위가 잘렸다)
        private const val FA_HOURS_X0 = 0.60
        private const val FA_HOURS_X1 = 0.97
        private const val FA_HOURS_FROM_BOTTOM_TOP = 1.11
        private const val FA_HOURS_FROM_BOTTOM_BOTTOM = 0.985
        // 공격 준비 패널: 위(분홍) 줄 = 상대 투력. 닉네임은 읽지 않고 화면 위치(줄)로만 구분한다.
        private const val FA_ENEMY_X0 = 0.02
        private const val FA_ENEMY_X1 = 0.47
        private const val FA_ENEMY_FROM_BOTTOM_TOP = 0.83
        private const val FA_ENEMY_FROM_BOTTOM_BOTTOM = 0.76
        // 공격 준비 패널: 아래(하늘) 줄 = 내 투력. 닉네임·계정값과 무관하게 위치로만 구분한다.
        private const val FA_MY_X0 = 0.02
        private const val FA_MY_X1 = 0.47
        private const val FA_MY_FROM_BOTTOM_TOP = 0.46
        private const val FA_MY_FROM_BOTTOM_BOTTOM = 0.395
        // 공격 준비 패널: 공격하기 버튼 + 남은 횟수 (8/10)
        private const val FA_TICKET_X0 = 0.40
        private const val FA_TICKET_X1 = 0.62
        private const val FA_TICKET_FROM_BOTTOM_TOP = 0.325
        private const val FA_TICKET_FROM_BOTTOM_BOTTOM = 0.235
        // v7.5: 공격 준비 패널 전체 폴백 박스 (1시간 누적 보상 ~ 공격하기 버튼)
        private const val FA_PREP_PANEL_X0 = 0.02
        private const val FA_PREP_PANEL_X1 = 0.98
        private const val FA_PREP_PANEL_FROM_BOTTOM_TOP = 1.13
        private const val FA_PREP_PANEL_FROM_BOTTOM_BOTTOM = 0.18
        // v7.5: 알바 배지 '정찰 완료!' 알약 왼쪽에 붙은 갈색 다이아 중심 = 알약 중심 − 0.085W (실측 1000325890·1000325898)
        private const val FA_CHAIN_DIAMOND_DX = 0.085
        private const val FA_CHAIN_WAIT_MS = 1800L
        // v7.6: PT 이관 뒤 오류 복귀로 돌아온 배지는 30초 동안 같은 좌표를 다시 탭하지 않는다
        private const val FA_CHAIN_FAIL_COOLDOWN_MS = 30_000L
        // v7.5: 돈 아이콘(초록 지폐 + 금색 동전) 스캔 줄 — 아래에서부터 W 비율 · 4슬롯 가로 밴드 (실측 955×2048)
        private const val MONEY_BAND_K_TOP = 0.35
        private const val MONEY_BAND_K_BOTTOM = 0.25
        private val MONEY_BAND_X0 = doubleArrayOf(0.27, 0.4415, 0.592, 0.744)
        private val MONEY_BAND_X1 = doubleArrayOf(0.4415, 0.592, 0.744, 0.97)
        // v7.4: 의뢰 지도 "정찰 현황 N/4" 줄 전용 OCR 박스 (955×2048 실측 1000325890 · 1000325898)
        //   글자 bbox px x 14..214 (0.015~0.224W) · y 1782..1815 (아래에서부터 0.279~0.244W)
        //   → x 0~0.34W(325) · 아래에서부터 k 0.302(1760) ~ 0.221(1837). 위의 '내 점령 포탈' 줄(1729..1749)과 분리.
        // v7.5: 높이 1.2배 확대(0.067W→0.080W) — 실기기에서 '4' 가 잘려 '정찰 현황 O' 로 읽히던 문제
        private const val FA_SCOUT_X0 = 0.0
        private const val FA_SCOUT_X1 = 0.34
        private const val FA_SCOUT_FROM_BOTTOM_TOP = 0.302
        private const val FA_SCOUT_FROM_BOTTOM_BOTTOM = 0.221
        // 지도 왼쪽 아래 묶음 (갱신 타이머 + 새로고침/Auto 버튼 + 점령 포탈/정찰 현황)
        private const val FA_MAPUTIL_X0 = 0.0
        private const val FA_MAPUTIL_X1 = 0.42
        private const val FA_MAPUTIL_FROM_BOTTOM_TOP = 0.555
        private const val FA_MAPUTIL_FROM_BOTTOM_BOTTOM = 0.225
        // 봉인 해제 팝업 가운데 남은 게이지 % 글자 (좌우 -25% 증감 배지 제외)
        private const val FA_UNLOCK_PCT_X0 = 0.40
        private const val FA_UNLOCK_PCT_X1 = 0.60
        private const val FA_UNLOCK_PCT_FROM_BOTTOM_TOP = 0.59
        private const val FA_UNLOCK_PCT_FROM_BOTTOM_BOTTOM = 0.445
        // 포탈 공격 성공! 패널: 왼쪽 카드(지금 점령 중인 포탈) · 오른쪽 카드(새로 얻은 포탈)
        private const val FA_SUCCESS_LEFT_X0 = 0.10
        private const val FA_SUCCESS_LEFT_X1 = 0.45
        private const val FA_SUCCESS_RIGHT_X0 = 0.50
        private const val FA_SUCCESS_RIGHT_X1 = 0.90
        private const val FA_SUCCESS_TOP_FROM_BOTTOM_TOP = 1.62
        private const val FA_SUCCESS_TOP_FROM_BOTTOM_BOTTOM = 1.306
        private const val FA_SUCCESS_MID_FROM_BOTTOM_TOP = 1.265
        private const val FA_SUCCESS_MID_FROM_BOTTOM_BOTTOM = 1.139
        // 포탈 공격 성공! 패널: 점령 중인 포탈 4/4 슬롯 줄
        private const val FA_SUCCESS_SLOTS_X0 = 0.06
        private const val FA_SUCCESS_SLOTS_X1 = 0.94
        private const val FA_SUCCESS_SLOTS_FROM_BOTTOM_TOP = 1.06
        private const val FA_SUCCESS_SLOTS_FROM_BOTTOM_BOTTOM = 0.79
        // "공격 가능!" 배지 스캔: 지도 영역(위에서부터 0.45W ~ 1.70W) · 색/모양 기준(모두 W 비율)
        // v7.2: Y0 0.58→0.45 (위쪽 포탈 배지가 스캔 시작선에 걸려 잘림) · MIN_FILL 0.40→0.30
        //       (셀 격자에 맞춰 상자가 부풀면 흰 글자가 빽빽한 진짜 배지가 0.39 로 떨어져 탈락)
        private const val FA_BADGE_Y0 = 0.45
        private const val FA_BADGE_Y1 = 1.70
        private const val FA_BADGE_MIN_W = 0.035
        private const val FA_BADGE_MAX_W = 0.135
        private const val FA_BADGE_MIN_H = 0.014
        private const val FA_BADGE_MAX_H = 0.046
        private const val FA_BADGE_MIN_ASPECT = 1.8
        private const val FA_BADGE_MAX_ASPECT = 5.5
        private const val FA_BADGE_MIN_FILL = 0.30
        private const val FA_BADGE_MIN_CREAM = 0.012
        private const val FA_BADGE_MAX_CANDIDATES = 14
        // 타이밍(ms)
        private const val FA_TICK_MS = 5000L
        private const val FA_INTERVAL_MS = 12000L
        private const val FA_AFTER_TAP_MS = 900L
        private const val FA_NEXT_SLOT_MS = 250L
        private const val FA_AFTER_CLOSE_MS = 650L
        private const val FA_POPUP_SETTLE_MS = 900L
        private const val FA_UNLOCK_TAP_GAP_MS = 650L
        private const val FA_UNLOCK_DONE_WAIT_MS = 1100L
        private const val FA_UNLOCK_MAX_TAPS = 15
        private const val FA_HIRE_MAX_TAPS = 6
        private const val FA_HIRE_TAP_GAP_MS = 550L
        private const val FA_BATTLE_POLL_MS = 2500L
        private const val FA_BATTLE_MAX_POLLS = 36
        private const val FA_SUCCESS_POLL_MS = 1200L
        private const val FA_SUCCESS_MAX_POLLS = 10
        private const val FA_ATTACK_PAUSE_MS = 30 * 60 * 1000L
        private const val FA_MAX_ATTACKS_PER_PASS = 8

        // -----------------------------------------------------------------
        // 아르바이트 자동화 (v5 · 기본 OFF)
        //   아르바이트 모집 포스터 → 동행쿠키 고르기 → 자격 요건 읽기 →
        //   골라보기 필터(희귀도/속성/역할)로 해당 쿠키만 보이게 → 그리드에서 고르기 →
        //   요건 충족 시 아르바이트 시작 → 의뢰중 → CLEAR → 화면 탭 → 동행 쿠키 화면 X → 의뢰 지도.
        //   의뢰 지도에 있으면 Auto → 아르바이트 정찰 일괄 보내기도 실행한다.
        //
        //  * 화면 판별 OCR 박스: 위 0.06W ~ 아래 0.02W (동행 쿠키 제목·버튼·의뢰지도 제목까지)
        //  * 자격 요건 줄 세로 중심 = PartTimeBotEngine.rowCenterW(n, i) (가운데 0.730W, 간격 0.085W)
        //  * 만족한 요건 줄: ✓ 아이콘의 밝은(흰/청록) 픽셀 >= 0.012, 글자는 청록(흰 글자 0.0)
        //    미만족 줄: ✓ 자리 0.000, 글자는 흰색(흰 픽셀 0.13~0.22)
        //  * 아르바이트 시작 버튼: 활성 주황 픽셀 비율 0.29~0.51 / 비활성 0.00
        // -----------------------------------------------------------------
        private const val PT_PROBE_X0 = 0.02
        private const val PT_PROBE_X1 = 0.98
        private const val PT_PROBE_Y0 = 0.06
        private const val PT_PROBE_FROM_BOTTOM = 0.02
        private const val PT_HDR_X0 = 0.70
        private const val PT_HDR_X1 = 0.99
        private const val PT_HDR_Y0 = 0.545
        private const val PT_HDR_Y1 = 0.645
        private const val PT_REQ_TITLE_X0 = 0.05
        private const val PT_REQ_TITLE_X1 = 0.62
        private const val PT_REQ_CNT_X0 = 0.785
        private const val PT_REQ_CNT_X1 = 0.885
        private const val PT_REQ_CHECK_X0 = 0.885
        private const val PT_REQ_CHECK_X1 = 0.960
        private const val PT_REQ_WHITE_X0 = 0.08
        private const val PT_REQ_WHITE_X1 = 0.45
        private const val PT_REQ_ROW_HALF = 0.028
        private const val PT_SUPER_X0 = 0.62
        private const val PT_SUPER_X1 = 0.97
        private const val PT_SUPER_Y0 = 0.115
        private const val PT_SUPER_Y1 = 0.265
        private const val PT_STARTBOX_X0 = 0.60
        private const val PT_STARTBOX_X1 = 0.96
        private const val PT_STARTBOX_Y0 = 1.995
        private const val PT_STARTBOX_Y1 = 2.100
        private const val PT_TILE_HALF = 0.082
        private const val PT_TICK_MS = 5000L
        private const val PT_INTERVAL_MS = 8000L
        private const val PT_POLL_MS = 1500L
        private const val PT_MAX_POLLS = 40
        private const val PT_MAX_TILE_TAPS = 10
        private const val PT_FILTER_TAP_GAP_MS = 450L
        private const val PT_SCOUT_COOLDOWN_MS = 10 * 60 * 1000L
        private const val PT_ROW_MAX = 3
        // v7.8: 전체 판별 OCR 비트맵 최대 폭 — LD플레이어(1080x2316)에서 OCR 1회 10~13초를 줄인다
        //   (1080 폭 전체 화면 1037x2235 → 720x1552 로 줄여 ML Kit 입력 픽셀을 약 절반으로)
        private const val OCR_MAX_WIDTH = 720
        // v8.0: 전투력 글자(흰색) 이진화 기준 — min(R,G,B) 가 이 값보다 밝으면 흰 글자로 본다.
        //   갤탭 실측: "2T 329G 495M 562K" 뒤쪽이 밝은 얼음 결정 위에 겹치면 ML Kit 이 끝 'K' 를 놓쳤다.
        //   흰 글자(≒240,240,240)는 통과, 얼음·마법진(파랑·청록)이나 노란 숫자는 한 채널이 낮아 지워진다.
        private const val WHITE_TEXT_MIN = 150
        // v7.8: 정찰 진행 중 재확인 간격 (정찰 슬롯 쿨다운 10분 ÷ 3 ≒ 3분 20초)
        private const val PT_SCOUT_RECHECK_MS = PT_SCOUT_COOLDOWN_MS / 3
        // v7.8: 정찰 현황 판독 불가 재확인 간격
        private const val PT_MAP_UNKNOWN_RECHECK_MS = 60 * 1000L

        // -----------------------------------------------------------------
        // 아레나 자동 도전 (v5 · 기본 OFF)
        //   도전 상대 화면에서 상대 전투력 글자색(빨강=나보다 셈) + OCR 투력 이중 확인 →
        //   셈: 오른쪽 초록 버튼(다음 상대/새로고침) → 크리스탈 확인 팝업이면 확인
        //   약함/같음: 도전하기 → 전투 → WIN/LOSE → 다음 상대 도전 → 반복, 티켓 0 이면 완료
        //
        //  * 실측 (420x902 영상 프레임, 위에서부터 W 비율)
        //      상대 투력 글자 박스  x 0.515~0.675W, y 0.413~0.453W  (빨강 0.18 / 흰 0.08~0.16)
        //      내 투력 글자 박스    x 0.18~0.36W, y 1.020~1.050W
        //      도전하기 티켓 (85/6) x 0.40~0.55W, y 1.690~1.737W
        //      오른쪽 초록 버튼 글자 x 0.726~0.964W, y 1.640~1.730W (다음 상대 / 새로고침)
        // -----------------------------------------------------------------
        private const val AR_OPP_X0 = 0.515
        private const val AR_OPP_X1 = 0.675
        private const val AR_OPP_Y0 = 0.413
        private const val AR_OPP_Y1 = 0.453
        private const val AR_MY_X0 = 0.18
        private const val AR_MY_X1 = 0.36
        private const val AR_MY_Y0 = 1.020
        private const val AR_MY_Y1 = 1.050
        private const val AR_TICKET_X0 = 0.40
        private const val AR_TICKET_X1 = 0.55
        private const val AR_TICKET_Y0 = 1.690
        private const val AR_TICKET_Y1 = 1.737
        private const val AR_RBTN_X0 = 0.726
        private const val AR_RBTN_X1 = 0.964
        private const val AR_RBTN_Y0 = 1.640
        private const val AR_RBTN_Y1 = 1.730
        private const val AR_TICK_MS = 5000L
        private const val AR_INTERVAL_MS = 15000L
        private const val AR_AFTER_CHALLENGE_MS = 1100L
        private const val AR_AFTER_REFRESH_MS = 900L
        private const val AR_AFTER_TAP_MS = 900L
        private const val AR_BATTLE_POLL_MS = 2000L
        private const val AR_BATTLE_MAX_POLLS = 30

        // -----------------------------------------------------------------
        // 쿠키 레벨 백업 · 공격력 1~40위 세팅 · 크럼블 던전 자동 · 원래대로 복구 (v6 · 기본 OFF)
        //  ① 백업: 쿠키 상세 화면에서 > 화살표로 넘기며 이름·레벨·공격력 OCR → Prefs JSON 스냅샷
        //  ② 1~40위 세팅: 백업 확인 → 순위별 쿠키를 찾아 Lv 초기화(Lv 아이콘 → 쿠키 레벨 초기화)
        //     → 레벨업 버튼 길게 눌러 스테퍼 → 5레벨씩 상승(오버슈트 시 1레벨씩 미세조정)
        //  ③ 크럼블 던전: 입장 화면 열쇠(N/5)를 읽어 0/5 까지 도전하기 → BATTLE OVER! → 아래 가운데 X
        //  ④ 원클릭 풀코스: 백업 → 세팅 → 던전 → 원래 레벨 복구
        //  ⑤ 복구: 백업 스냅샷의 원래 레벨로 쿠키를 한 마리씩 되돌린다
        //
        //  * OCR 박스 (위에서부터 W 기준, 프레임 420x902·스크린샷 955x2048 실측)
        //      이름 배너 x 0.14~0.88W, y 1.14~1.32W
        //      Level 행  x 0.60~0.88W, y 1.515~1.605W   ("Level 140/140")
        //      공격력 행 x 0.16~0.36W, y 1.625~1.705W   (검 아이콘 줄 "30.27M")
        //  * OCR 박스 (아래에서부터 k·W): 레벨 초기화 팝업 x 0.06~0.94W, k 0.58~0.15W /
        //      스테퍼 숫자 x 0.50~0.68W, k 0.55~0.425W / 도전하기 버튼 x 0.28~0.72W, k 0.43~0.27W
        //  * 탭 좌표는 AutoMoveAccessibilityService 의 CD_* 상수 (cookieNextPoint · cookieLvResetPoint …)
        // -----------------------------------------------------------------
        private const val VD_NAME_X0 = 0.20
        private const val VD_NAME_Y0 = 1.14
        private const val VD_NAME_X1 = 0.90
        private const val VD_NAME_Y1 = 1.30
        // v7.4: Level 박스를 'Level 1/140' 줄에 꼭 맞게 조정 (955×2048 실측 1000325894)
        //   글자 bbox x 624..838 (0.653~0.877W) · y 1450..1514 (1.518~1.585W) — v6 스샷 'Level 140/140' 은 x 906 까지
        //   → x 0.56~0.96W (535..917) · y 1.47~1.62W (1404..1547). 위 별 게이지·아래 탭·공격력 줄은 빠진다.
        private const val VD_LEVEL_X0 = 0.56
        private const val VD_LEVEL_Y0 = 1.47
        private const val VD_LEVEL_X1 = 0.96
        private const val VD_LEVEL_Y1 = 1.62
        private const val VD_ATK_X0 = 0.08
        private const val VD_ATK_Y0 = 1.48
        private const val VD_ATK_X1 = 0.48
        private const val VD_ATK_Y1 = 1.85
        // v7.1: 위 세 밴스 중 하나라도 못 읽으면 상세 패널 전체를 한 번 더 OCR 하는 폴백 밴스
        private const val VD_FULL_X0 = 0.04
        private const val VD_FULL_Y0 = 0.95
        private const val VD_FULL_X1 = 0.96
        private const val VD_FULL_Y1 = 1.90
        private const val VD_POPUP_X0 = 0.06
        private const val VD_POPUP_X1 = 0.94
        private const val VD_POPUP_KTOP = 0.58
        private const val VD_POPUP_KBOT = 0.15
        private const val VD_STEPPER_X0 = 0.50
        private const val VD_STEPPER_X1 = 0.68
        private const val VD_STEPPER_KTOP = 0.55
        private const val VD_STEPPER_KBOT = 0.425
        private const val VD_KEYS_X0 = 0.28
        private const val VD_KEYS_X1 = 0.72
        private const val VD_KEYS_KTOP = 0.43
        private const val VD_KEYS_KBOT = 0.27
        private const val VD_TICK_MS = 5000L
        private const val VD_INTERVAL_MS = 20000L
        private const val VD_LONG_PRESS_MS = 1150L
        private const val VD_AFTER_NEXT_MS = 750L
        private const val VD_AFTER_RESET_ICON_MS = 750L
        private const val VD_AFTER_RESET_CONFIRM_MS = 1100L
        private const val VD_AFTER_STEPPER_OPEN_MS = 500L
        private const val VD_AFTER_FIELD_TAP_MS = 800L
        private const val VD_AFTER_CONFIRM_MS = 650L
        private const val VD_AFTER_LEVELUP_MS = 1300L
        private const val VD_LEVELUP_POLL_MS = 1200L
        private const val VD_LEVELUP_MAX_POLLS = 8
        private const val VD_BATTLE_POLL_MS = 2500L
        private const val VD_BATTLE_MAX_POLLS = 40
        private const val VD_DUNGEON_RETRIES = 3
        private const val VD_MAX_TRAVERSE = 150
        private const val VD_STEPPER_MAX_TAPS = 60
        private const val VD_STEPPER_DEFAULT = 20
        private const val VD_MAX_STEPS_PER_COOKIE = 60
        private const val VD_OCR_RETRIES = 4
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var recognizer: TextRecognizer? = null
    private var overlayView: OverlayView? = null

    private lateinit var prefs: SharedPreferences
    private var data: CrumbleData? = null

    private var screenW = 0
    private var screenH = 0
    private var screenDpi = 0

    @Volatile
    private var running = false

    @Volatile
    private var busy = false

    // v7.9: 상단 HUD 밴드 위치 자동 감지 (폰 0.0 ↔ 컷아웃 없는 화면 -0.085W). 내부는 synchronized.
    private var hudShift = HudShiftTracker()

    // 아래 값들은 메인 스레드에서만 읽고 쓴다.
    private var lastCp: Double? = null
    private var lastCpText: String? = null
    private var lastRiftStage = 0
    private var manualRiftStage = -1
    private var mainStage = 1
    private var mode = CpCalculator.MODE_RIFT
    private var savedCp = 0L
    private var savedStage = 0

    // 보스 화면 감지 상태 (메인 스레드에서만 읽고 쓴다)
    private var bossVisible = false
    private var bossIntroVisible = false
    private var bossHudVisible = false
    private var bossStreak = 0
    private var noBossStreak = 0
    private var lastBossMoveAt = 0L
    private var overlayHiddenForCapture = false

    // 부스러기 쟁탈전 자동 수거 상태 (메인 스레드에서만 읽고 쓴다)
    private var crumbsRunning = false
    private var crumbsGen = 0
    private var crumbsSlot = 1
    private var crumbsCollected = 0
    private var lastCrumbsAttemptAt = 0L

    // ---- 부스러기 쟁탈전 밤새 풀자동 (v4) 상태 (메인 스레드에서만 읽고 쓴다) ----
    private enum class FaState {
        IDLE,
        MAP_START,
        SLOT_AFTER_TAP,
        UNLOCK_OPEN,
        UNLOCK_TICK,
        PANEL_AFTER_UNLOCK,
        PANEL_AFTER_COLLECT,
        PANEL_CLOSE_WAIT,
        UTIL_START,
        UTIL_AFTER_REFRESH,
        UTIL_AUTO_MODAL,
        UTIL_SCOUT_SENT,
        UTIL_SCOUT_CLOSED,
        ATTACK_SCAN,
        CAND_CONTINUE,
        PREP_WAIT,
        HIRE_OPEN,
        HIRE_TICK,
        HIRE_CLOSED,
        BATTLE_WAIT,
        SUCCESS_WAIT,
        SUCCESS_READ,
        SUCCESS_CONFIRM,
        REWARD_WAIT,
        DONE_CHECK,
        RECOVER,
        CHAIN_MODAL,
        CHAIN_SENT,
        CHAIN_CLOSED,
        CHAIN_TAP_WAIT,
        CHAIN_CONTINUE
    }

    private class FaBadge(
        val cx: Int,
        val cy: Int,
        val bitmap: Bitmap?,
        val kind: Int = CrumbsBotEngine.BADGE_KIND_ATTACK,
        val ownPin: Boolean = false,
        val pinLemon: Double = 0.0,
        val pinDark: Double = 0.0
    )

    /** v7.5: 돈 아이콘(초록 지폐·금색 동전)을 찾은 슬롯과 탭 좌표 */
    private class MoneyPoint(val slot: Int, val cx: Int, val cy: Int, val px: Int)

    private var fullAutoRunning = false
    private var fullAutoManual = false
    private var fullAutoGen = 0
    private var faState = FaState.IDLE
    private var faSlot = 0
    private var faCandidates: List<FaBadge> = emptyList()
    private var faScoutQueue: MutableList<Point> = ArrayList()   // v7.4: 알바 연계용 갈색 다이아 '정찰 완료!' 배지 좌표
    private var faChainTapPoint: Point? = null                  // v7.5: 지금 탭한 알바 배지 중심 (다이아 재탭용)
    private var faChainTapPhase = 0                              // v7.5: 0=말풍선 중심 탭함 · 1=왼쪽 다이아 탭함
    // v7.6: PT 이관 뒤 오류 복귀로 돌아왔을 때 같은 배지 무한 루프 방지 (30초 쿨다운 · 그 좌표 1회 건너뛰기)
    private var faChainCooldownUntil = 0L
    private var faChainFailPoint: Point? = null
    private var faCandIndex = 0
    private var faHireTaps = 0
    private var faUnlockTaps = 0
    private var faUnlockMiss = 0
    private var faPercentMiss = 0
    private var faBattlePolls = 0
    private var faSuccessPolls = 0
    private var faRetries = 0
    private var faAttacksThisPass = 0
    private var faLastAttemptAt = 0L
    private var faAttackPausedUntil = 0L
    private var faRefreshTried = false
    private var faScoutTried = false
    private var faPendingButton = ""
    private var faReselected = false
    private var faWeakIdx = -1
    private var faHours: Double? = null
    private var faEnemyPower: Double? = null
    private var faMyPower: Double? = null
    private var faTickets: Int? = null
    // v7.6: 공격 준비 패널 OCR 에 다이아 소모 문구가 보였는가 (다이아 보호)
    private var faDiamondWarn = false
    private var faNewCard: CrumbsBotEngine.CardInfo? = null
    private var faCurCard: CrumbsBotEngine.CardInfo? = null
    private var faSlots: List<CrumbsBotEngine.PortalInfo> = emptyList()
    private var faLeftTopText = ""
    private var faLeftMidText = ""
    private var faRightTopText = ""
    private var faRightMidText = ""
    @Volatile
    private var faScanSummary = ""          // v7.2: 마지막 배지 스캔 요약 (진단 로그용)
    @Volatile
    private var faScanReject = ""           // v7.2: 후보 탈락 사유 목록
    private var cntCollected = 0
    private var cntUnlocked = 0
    private var cntAttacked = 0
    private var cntSkipped = 0

    // ---- 아르바이트 자동화 (v5) 상태 (메인 스레드에서만 읽고 쓴다) ----
    private enum class PtState {
        IDLE,
        START,
        SELECT_INFO,
        FILTER_WAIT,
        FILTER_CLOSE_WAIT,
        TILE_SCAN,
        START_CHECK,
        PLAYING,
        RESULT_WAIT,
        EXIT_WAIT,
        SCOUT_OPEN,
        SCOUT_SEND,
        SCOUT_CLOSED,
        DIAMOND_WAIT,
        ERROR_RECOVER
    }

    private class PtRowCap(
        val title: Bitmap?,
        val counter: Bitmap?,
        val checkBright: Double,
        val titleWhite: Double
    )

    private var ptRunning = false
    private var ptManual = false
    private var ptGen = 0
    private var ptState = PtState.IDLE
    private var ptRetries = 0
    private var ptPolls = 0
    private var ptTileTaps = 0
    private var ptPickedLocal = 0
    private var ptHeaderSatisfied = 0
    private var ptHeaderTotal = 0
    private var ptReqs: MutableList<PartTimeBotEngine.Requirement?> = ArrayList()
    private var ptStatuses: MutableList<Boolean?> = ArrayList()
    private var ptCounters: MutableList<PartTimeBotEngine.ReqCounter?> = ArrayList()
    private var ptCurrentRow = -1
    private var ptPlanNeed = 0
    private var ptTileMode = ""
    private var ptTileIndex = 0
    private var ptTilesLeft = 0
    private var ptFilterQueue: List<String> = emptyList()
    private var ptFilterIdx = 0
    private var ptFillTried = 0
    private var ptLastAttemptAt = 0L
    private var ptLastScoutAt = 0L
    private var ptDoneCount = 0
    private var ptTapPendingRow = -1
    private var ptTapHaveBefore = -1
    private var ptMissTaps = 0
    // v7.6: SELECT 전체 OCR 글자 (머리글 박스가 빈 글자일 때 요건 폴백 판독용)
    private var ptSelectText = ""
    private var ptFallbackReqs: List<PartTimeBotEngine.Requirement?> = emptyList()
    // v7.6: 오류 시 의뢰 지도 자동 복귀 (하단 주황 ↩ 또는 시스템 뒤로가기 최대 2회)
    private var ptRecoverReason = ""
    private var ptRecoverTaps = 0
    private var ptFromFaHandover = false
    // v7.8: PT 지도 아르바이트 배지(갈색 다이아 + '정찰 완료!') 스캔 · 정찰 진행 중 대기 상태
    private var ptDiamondCandidates: List<FaBadge> = emptyList()
    private var ptDiamondIndex = 0
    private var ptDiamondPoint: Point? = null
    private var ptDiamondPhase = 0
    private var ptDiamondScout: Int? = null
    private var ptDiamondUtilText = ""
    private var ptMapWaitUntil = 0L
    private var ptMapWaitMessage = ""
    private var ptLastScout: Int? = null
    private var ptScoutModalBusy = false
    // v7.8: OCR 소요 시간·입력 크기 진단 (LD플레이어 OCR 지연 확인용)
    private var faLastOcrRawW = 0
    private var faLastOcrRawH = 0
    private var faLastOcrOutW = 0
    private var faLastOcrOutH = 0
    private var faLastOcrMs = 0L
    private var ptLastOcrRawW = 0
    private var ptLastOcrRawH = 0
    private var ptLastOcrOutW = 0
    private var ptLastOcrOutH = 0
    private var ptLastOcrMs = 0L

    // ---- 아레나 자동 도전 (v5) 상태 (메인 스레드에서만 읽고 쓴다) ----
    private enum class ArState { START, INFO }

    private var arRunning = false
    private var arGen = 0
    private var arState = ArState.START
    private var arRetries = 0
    private var arBattlePolls = 0
    private var arChallenges = 0
    private var arWins = 0
    private var arPaidRefreshes = 0
    private var arFreeRefreshes = 0
    private var arTickets = -1
    private var arTicketLabel = ""
    private var arLastAttemptAt = 0L
    private var arInfoRed = 0.0
    private var arInfoWhite = 0.0
    private var arInfoOppText = ""
    private var arInfoMyText = ""
    private var arInfoTicketText = ""
    private var arInfoBtnText = ""

    // ---- 길드 토벌전 자동 재도전 (v7.3) 상태 (메인 스레드에서만 읽고 쓴다) ----
    private enum class GrState { IDLE, START, BATTLE_WAIT, RESULT_SETTLE, AFTER_CLOSE }

    private var grRunning = false
    private var grGen = 0
    private var grState = GrState.IDLE
    private var grBattlePolls = 0
    private var grTapCount = 0
    private var grLobbyMisses = 0
    private var grCloseRetries = 0
    private var grAfterCloseMisses = 0
    private var grStartMisses = 0
    private var grLastAttemptAt = 0L
    // v7.6: 한 판 RESULT 중복 합산 방지 · 전체 텍스트에서 먼저 뽑아 둔 점수
    private var grScoreRecordedForRun = false
    private var grPendingTextScore: Long? = null

    // ---- 쿠키 레벨 백업 · 1~40위 세팅 · 크럼블 던전 자동 · 원래대로 복구 (v6) 상태 (메인 스레드에서만 읽고 쓴다) ----
    private enum class VdJob { NONE, BACKUP, APPLY, DUNGEON, RESTORE, FULL }
    private enum class VdPhase { IDLE, BACKUP, APPLY, DUNGEON, RESTORE }

    private var vdRunning = false
    private var vdGen = 0
    private var vdJob = VdJob.NONE
    private var vdPhase = VdPhase.IDLE
    private var vdLastAttemptAt = 0L
    private var vdBackupMap: LinkedHashMap<String, Int> = LinkedHashMap()
    private var vdVisitedNames: LinkedHashSet<String> = LinkedHashSet()
    private var vdBackupCount = 0
    private var vdRank = 1
    private var vdRankDone = 0
    private var vdRestoreDone = 0
    private var vdRestoreChanged = 0
    private var vdDungeonRuns = 0
    private var vdRetries = 0
    private var vdFindTaps = 0
    private var vdSteps = 0
    private var vdCurLevel = 1
    private var vdCurAtk: Double? = null
    private var vdPrevAtk: Double? = null
    private var vdLastGoodLevel = 0
    private var vdStepSize = CookieRankEngine.STEP_COARSE
    private var vdWaitLevel = -1
    private var vdWaitFromLevel = -1
    private var vdLevelPolls = 0
    private var vdResetTries = 0
    private var vdBattlePolls = 0
    private var vdChallengeTapped = false
    private var vdDungeonRetries = 0
    private var vdStepperTapLeft = 0
    private var vdStepperTapDir = 0
    private var vdLastNorm = ""             // v7.2: 직전에 읽은 쿠키 이름(정규화) — 연속 중복 판단
    private var vdDupStreak = 0              // v7.2: 같은 이름 연속 등장 횟수
    private var vdDupOther = 0               // v7.2: 이미 본 다른 이름 재등장 횟수
    private var vdBackupFailStreak = 0       // v7.4: 백업 중 연속으로 이름/레벨을 못 읽은 마리 수
    private var vdBackupSkipTotal = 0        // v7.4: 백업 중 건너뛴 쿠키 수 (스킵 #N)

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection stopped")
            stopSelf()
        }
    }

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Prefs.KEY_MODE || key == Prefs.KEY_MANUAL_RIFT || key == Prefs.KEY_MAIN_STAGE) {
            syncPrefs()
            refreshOverlay()
        } else if (key == Prefs.KEY_BOSS_AUTO || key == Prefs.KEY_BOSS_MOVE_MS) {
            refreshOverlay()
        } else if (key == Prefs.KEY_BOSS_PRESET_AUTO || key == Prefs.KEY_LAST_BOSS_NAME) {
            refreshOverlay()
        } else if (key == Prefs.KEY_CRUMBS_AUTO_COLLECT || key == Prefs.KEY_CRUMBS_INTERVAL_MIN ||
            key == Prefs.KEY_LAST_CRUMBS_COLLECT
        ) {
            refreshOverlay()
        } else if (key == Prefs.KEY_CRUMBS_FULL_AUTO) {
            if (!Prefs.isCrumbsFullAutoEnabled(prefs) && fullAutoRunning) {
                stopFullAuto("스위치 꺼짐")
            }
            refreshOverlay()
        } else if (key == Prefs.KEY_CRUMBS_FULL_STATUS || key == Prefs.KEY_CRUMBS_STRONG_HOURS ||
            key == Prefs.KEY_CRUMBS_AUTO_HIRE || key == Prefs.KEY_CRUMBS_AUTO_UNLOCK ||
            key == Prefs.KEY_CRUMBS_AUTO_REPLACE || key == Prefs.KEY_CRUMBS_AUTO_REFRESH
        ) {
            refreshOverlay()
        } else if (key == Prefs.KEY_PARTTIME_AUTO) {
            if (!Prefs.isPartTimeAutoEnabled(prefs) && ptRunning) stopPartTime("스위치 꺼짐")
            refreshOverlay()
        } else if (key == Prefs.KEY_PARTTIME_STATUS) {
            refreshOverlay()
        } else if (key == Prefs.KEY_ARENA_AUTO) {
            if (!Prefs.isArenaAutoEnabled(prefs) && arRunning) stopArena("스위치 꺼짐")
            refreshOverlay()
        } else if (key == Prefs.KEY_ARENA_STATUS || key == Prefs.KEY_ARENA_USE_DIAMOND ||
            key == Prefs.KEY_ARENA_MAX_REFRESH
        ) {
            refreshOverlay()
        } else if (key == Prefs.KEY_GUILD_RAID_AUTO) {
            if (!Prefs.isGuildRaidEnabled(prefs) && grRunning) stopGuildRaid("스위치 꺼짐")
            refreshOverlay()
        } else if (key == Prefs.KEY_GUILD_RAID_STATUS || key == Prefs.KEY_GUILD_RAID_COUNT) {
            refreshOverlay()
        } else if (key == Prefs.KEY_CRUMBLE_DUNGEON_AUTO) {
            if (!Prefs.isCrumbleDungeonAutoEnabled(prefs) && vdRunning && vdJob == VdJob.DUNGEON) {
                stopVd("스위치 꺼짐")
            }
            refreshOverlay()
        } else if (key == Prefs.KEY_COOKIE_RANK_STATUS || key == Prefs.KEY_COOKIE_RANK_BACKUP) {
            refreshOverlay()
        } else if (key == Prefs.KEY_DEVICE_PROFILE) {
            applyDeviceProfile()
            refreshOverlay()
        }
    }

    private val overlayListener = object : OverlayView.Listener {
        override fun onClose() {
            stopSelf()
        }

        override fun onStageDelta(delta: Int) {
            val d = data ?: return
            val now = System.currentTimeMillis()
            val choice = CpCalculator.resolve(d, now, mode, manualRiftStage, lastRiftStage, mainStage)
            val base = when {
                choice.index > 0 -> choice.index
                choice.mode == CpCalculator.MODE_MAIN -> 1
                else -> 17
            }
            val next = (base + delta).coerceIn(1, choice.maxIndex)
            if (choice.mode == CpCalculator.MODE_MAIN) {
                prefs.edit().putInt(Prefs.KEY_MAIN_STAGE, next).apply()
            } else {
                prefs.edit().putInt(Prefs.KEY_MANUAL_RIFT, next).apply()
            }
        }

        override fun onStageSelected(stage: Int) {
            if (mode == CpCalculator.MODE_MAIN) {
                prefs.edit().putInt(Prefs.KEY_MAIN_STAGE, stage).apply()
            } else {
                prefs.edit().putInt(Prefs.KEY_MANUAL_RIFT, stage).apply()
            }
        }

        override fun onAutoTracking() {
            prefs.edit().putInt(Prefs.KEY_MANUAL_RIFT, -1).apply()
        }

        override fun onBossMoveToggle() {
            val next = !Prefs.isBossAutoMoveEnabled(prefs)
            prefs.edit().putBoolean(Prefs.KEY_BOSS_AUTO, next).apply()
            refreshOverlay()
        }

        override fun onBossMoveDelta(deltaMs: Long) {
            val next = Prefs.bossMoveMs(prefs) + deltaMs
            Prefs.setBossMoveMs(prefs, next)
            refreshOverlay()
        }

        override fun onBossMoveTest() {
            AutoMoveAccessibilityService.swipeRight(Prefs.bossMoveMs(prefs))
        }

        override fun onBossPresetToggle() {
            val next = !Prefs.isBossPresetAutoEnabled(prefs)
            prefs.edit().putBoolean(Prefs.KEY_BOSS_PRESET_AUTO, next).apply()
            refreshOverlay()
        }

        override fun onCrumbsToggle() {
            val next = !Prefs.isCrumbsAutoCollectEnabled(prefs)
            prefs.edit().putBoolean(Prefs.KEY_CRUMBS_AUTO_COLLECT, next).apply()
            refreshOverlay()
        }

        override fun onCrumbsFullToggle() {
            val next = !Prefs.isCrumbsFullAutoEnabled(prefs)
            prefs.edit().putBoolean(Prefs.KEY_CRUMBS_FULL_AUTO, next).apply()
            if (!next) stopFullAuto("오버레이에서 끔")
            refreshOverlay()
        }

        override fun onPartTimeToggle() {
            val next = !Prefs.isPartTimeAutoEnabled(prefs)
            prefs.edit().putBoolean(Prefs.KEY_PARTTIME_AUTO, next).apply()
            if (!next) stopPartTime("오버레이에서 끔")
            refreshOverlay()
        }

        override fun onArenaToggle() {
            val next = !Prefs.isArenaAutoEnabled(prefs)
            prefs.edit().putBoolean(Prefs.KEY_ARENA_AUTO, next).apply()
            if (!next) stopArena("오버레이에서 끔")
            refreshOverlay()
        }

        override fun onGuildRaidToggle() {
            val next = !Prefs.isGuildRaidEnabled(prefs)
            if (next) {
                Prefs.setGuildRaidCount(prefs, 0)   // 켜면 완료 횟수를 0부터 다시 셈
                Prefs.setGuildRaidEnabled(prefs, true)
            } else {
                stopGuildRaid("오버레이에서 끔")          // 먼저 멈춰 "직전: 사유" 를 보존한 뒤
                Prefs.setGuildRaidEnabled(prefs, false)  // 스위치를 끈다 (리스너는 이미 멈춘 상태라 no-op)
            }
            refreshOverlay()
        }

        override fun onCookieDungeonToggle() {
            val next = !Prefs.isCrumbleDungeonAutoEnabled(prefs)
            prefs.edit().putBoolean(Prefs.KEY_CRUMBLE_DUNGEON_AUTO, next).apply()
            if (!next && vdRunning && vdJob == VdJob.DUNGEON) stopVd("오버레이에서 끔")
            refreshOverlay()
        }

        override fun onCookieStop() {
            stopVd("오버레이에서 즉시 중지")
        }
    }

    private val captureRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            try {
                captureFrame()
            } catch (t: Throwable) {
                Log.w(TAG, "capture failed", t)
            }
            if (running) workerHandler?.postDelayed(this, CAPTURE_INTERVAL_MS)
        }
    }

    /** 15초마다 부스러기 쟁탈전 자동 수거가 때가 됐는지 확인한다. */
    private val crumbsTickRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            try {
                maybeAutoCrumbs()
            } catch (t: Throwable) {
                Log.w(TAG, "crumbs tick failed", t)
            }
            if (running) mainHandler.postDelayed(this, CRUMBS_TICK_MS)
        }
    }

    /** 5초마다 밤새 풀자동(v4)이 시작할 때가 됐는지 확인한다. */
    private val fullAutoTickRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            try {
                maybeAutoFullAuto()
            } catch (t: Throwable) {
                Log.w(TAG, "full auto tick failed", t)
            }
            if (running) mainHandler.postDelayed(this, FA_TICK_MS)
        }
    }

    /** 5초마다 아르바이트 자동화(v5)가 시작할 때가 됐는지 확인한다. */
    private val partTimeTickRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            try {
                maybeAutoPartTime()
            } catch (t: Throwable) {
                Log.w(TAG, "parttime tick failed", t)
            }
            if (running) mainHandler.postDelayed(this, PT_TICK_MS)
        }
    }

    /** 5초마다 아레나 자동 도전(v5)이 시작할 때가 됐는지 확인한다. */
    private val arenaTickRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            try {
                maybeAutoArena()
            } catch (t: Throwable) {
                Log.w(TAG, "arena tick failed", t)
            }
            if (running) mainHandler.postDelayed(this, AR_TICK_MS)
        }
    }

    /** 5초마다 크럼블 던전 자동(v6)이 시작할 때가 됐는지 확인한다. */
    private val dungeonTickRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            try {
                maybeAutoDungeon()
            } catch (t: Throwable) {
                Log.w(TAG, "dungeon tick failed", t)
            }
            if (running) mainHandler.postDelayed(this, VD_TICK_MS)
        }
    }

    /** 5초마다 길드 토벌전 자동 재도전(v7.3)이 시작할 때가 됐는지 확인한다. */
    private val guildRaidTickRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            try {
                maybeAutoGuildRaid()
            } catch (t: Throwable) {
                Log.w(TAG, "guild raid tick failed", t)
            }
            if (running) mainHandler.postDelayed(this, GuildRaidBotEngine.TICK_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs.get(this)
        data = DataRepository.load(this)
        syncPrefs()
        // v7.9: 지난번에 찾은 상단 HUD 밴드 위치(폰 0.0 / 컷아웃 없음 -0.085W)를 이어서 쓴다
        hudShift = HudShiftTracker(Prefs.hudShiftW(prefs), Prefs.hudShiftConfirmed(prefs))
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        createNotificationChannel()
    }

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            // 시스템이 서비스를 다시 띄운 경우(화면 공유 동의 데이터 없음)는 종료한다.
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CRUMBS_TEST -> {
                if (running) {
                    mainHandler.post { startCrumbsSequence(true) }
                } else {
                    setStatus(getString(R.string.crumbs_status_need_capture))
                    stopSelf()
                }
                return START_NOT_STICKY
            }
            ACTION_CRUMBS_FULL_TEST -> {
                if (running) {
                    mainHandler.post { startFullAutoPass(true) }
                } else {
                    setStatus(getString(R.string.crumbs_status_need_capture))
                }
                return START_NOT_STICKY
            }
            ACTION_CRUMBS_FULL_STOP -> {
                mainHandler.post { stopFullAuto("앱에서 즉시 중지") }
                return START_NOT_STICKY
            }
            ACTION_PARTTIME_TEST -> {
                if (running) {
                    mainHandler.post {
                        ptFromFaHandover = false
                        startPartTimePass(true)
                    }
                } else {
                    setStatus(getString(R.string.crumbs_status_need_capture))
                }
                return START_NOT_STICKY
            }
            ACTION_ARENA_TEST -> {
                if (running) {
                    mainHandler.post { startArenaPass(true) }
                } else {
                    setStatus(getString(R.string.crumbs_status_need_capture))
                }
                return START_NOT_STICKY
            }
            ACTION_ARENA_STOP -> {
                mainHandler.post { stopArena("앱에서 즉시 중지") }
                return START_NOT_STICKY
            }
            ACTION_GUILD_RAID_TEST -> {
                if (running) {
                    mainHandler.post { startGuildRaidPass(true) }
                } else {
                    setStatus(getString(R.string.crumbs_status_need_capture))
                }
                return START_NOT_STICKY
            }
            ACTION_GUILD_RAID_STOP -> {
                mainHandler.post { stopGuildRaid("앱에서 즉시 중지") }
                return START_NOT_STICKY
            }
            ACTION_GUILD_RAID_REFRESH -> {
                mainHandler.post {
                    if (running) refreshOverlay() else stopSelf()
                }
                return START_NOT_STICKY
            }
            ACTION_COOKIE_BACKUP -> {
                if (running) {
                    mainHandler.post { startVdJob(VdJob.BACKUP, true) }
                } else {
                    setStatus(getString(R.string.crumbs_status_need_capture))
                }
                return START_NOT_STICKY
            }
            ACTION_COOKIE_APPLY_RANK -> {
                if (running) {
                    mainHandler.post { startVdJob(VdJob.APPLY, true) }
                } else {
                    setStatus(getString(R.string.crumbs_status_need_capture))
                }
                return START_NOT_STICKY
            }
            ACTION_COOKIE_RESTORE -> {
                if (running) {
                    mainHandler.post { startVdJob(VdJob.RESTORE, true) }
                } else {
                    setStatus(getString(R.string.crumbs_status_need_capture))
                }
                return START_NOT_STICKY
            }
            ACTION_CRUMBLE_FULL -> {
                if (running) {
                    mainHandler.post { startVdJob(VdJob.FULL, true) }
                } else {
                    setStatus(getString(R.string.crumbs_status_need_capture))
                }
                return START_NOT_STICKY
            }
            ACTION_CRUMBLE_STOP -> {
                mainHandler.post { stopVd("앱에서 즉시 중지") }
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Int.MIN_VALUE)
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (resultCode == Int.MIN_VALUE || resultData == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                // Android 14+: mediaProjection 포그라운드 서비스는 화면 공유 동의를 받은 뒤
                // startForeground 를 먼저 부르고, 그 다음에 getMediaProjection 을 해야 한다.
                startForegroundCompat()
                startProjection(resultCode, resultData)
            }
            else -> {
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        try {
            prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        } catch (_: Throwable) {
        }
        stopEverything()
        super.onDestroy()
    }

    // ---------------------------------------------------------------------
    // 알림 / 포그라운드
    // ---------------------------------------------------------------------

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel),
                NotificationManager.IMPORTANCE_LOW
            )
            channel.description = getString(R.string.notif_channel_desc)
            channel.setShowBadge(false)
            nm.createNotificationChannel(channel)
        }
    }

    private fun startForegroundCompat() {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, OverlayService::class.java).apply { action = ACTION_STOP }
        val stopPi = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_overlay)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setContentIntent(openPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, getString(R.string.notif_stop), stopPi)
            .build()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        )
    }

    // ---------------------------------------------------------------------
    // 화면 캡처 시작 / 정리
    // ---------------------------------------------------------------------

    private fun startProjection(resultCode: Int, resultData: Intent) {
        cleanupSession()
        syncPrefs()

        if (!Settings.canDrawOverlays(this)) {
            setStatus(getString(R.string.status_no_overlay_permission))
            stopSelf()
            return
        }

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection: MediaProjection? = try {
            mpm.getMediaProjection(resultCode, resultData)
        } catch (t: Throwable) {
            Log.w(TAG, "getMediaProjection failed", t)
            null
        }
        if (projection == null) {
            setStatus("화면 공유 권한을 받지 못했어요.")
            stopSelf()
            return
        }
        mediaProjection = projection
        projection.registerCallback(projectionCallback, mainHandler)

        val thread = HandlerThread("CrumbleCapture")
        thread.start()
        workerThread = thread
        val worker = Handler(thread.looper)
        workerHandler = worker

        val size = realScreenSize()
        screenW = size.x
        screenH = size.y
        screenDpi = resources.displayMetrics.densityDpi
        applyDeviceProfile()

        val reader = ImageReader.newInstance(screenW, screenH, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        val display: VirtualDisplay? = try {
            projection.createVirtualDisplay(
                "CrumbleOverlayDisplay",
                screenW,
                screenH,
                screenDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                worker
            )
        } catch (t: Throwable) {
            Log.w(TAG, "createVirtualDisplay failed", t)
            null
        }
        if (display == null) {
            setStatus("화면을 캡처하지 못했어요.")
            stopSelf()
            return
        }
        virtualDisplay = display

        recognizer = TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())

        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dpOf(16)
            y = (screenH * 0.58).toInt()
        }
        val ov = OverlayView(this, wm, lp, overlayListener)
        try {
            wm.addView(ov.view, lp)
        } catch (t: Throwable) {
            Log.w(TAG, "addView overlay failed", t)
            setStatus("오버레이를 띄우지 못했어요.")
            stopSelf()
            return
        }
        overlayView = ov

        running = true
        busy = false
        crumbsRunning = false
        crumbsSlot = 1
        crumbsCollected = 0
        lastCrumbsAttemptAt = 0L
        crumbsGen++
        fullAutoRunning = false
        faState = FaState.IDLE
        faLastAttemptAt = 0L
        faAttackPausedUntil = 0L
        fullAutoGen++
        faClearCandidates()
        ptRunning = false
        ptState = PtState.IDLE
        ptGen++
        ptLastAttemptAt = 0L
        ptLastScoutAt = 0L
        arRunning = false
        arGen++
        arLastAttemptAt = 0L
        grRunning = false
        grState = GrState.IDLE
        grGen++
        grLastAttemptAt = 0L
        vdRunning = false
        vdJob = VdJob.NONE
        vdPhase = VdPhase.IDLE
        vdGen++
        vdLastAttemptAt = 0L
        prefs.edit().putBoolean(Prefs.KEY_RUNNING, true).apply()
        setStatus("")
        refreshOverlay()
        worker.post(captureRunnable)
        mainHandler.postDelayed(crumbsTickRunnable, CRUMBS_TICK_MS)
        mainHandler.postDelayed(fullAutoTickRunnable, FA_TICK_MS)
        mainHandler.postDelayed(partTimeTickRunnable, PT_TICK_MS)
        mainHandler.postDelayed(arenaTickRunnable, AR_TICK_MS)
        mainHandler.postDelayed(guildRaidTickRunnable, GuildRaidBotEngine.TICK_MS)
        mainHandler.postDelayed(dungeonTickRunnable, VD_TICK_MS)
    }

    private fun dpOf(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun cleanupSession() {
        running = false
        busy = false
        bossVisible = false
        bossIntroVisible = false
        bossHudVisible = false
        bossStreak = 0
        noBossStreak = 0
        lastBossMoveAt = 0L
        overlayHiddenForCapture = false
        val wasCrumbs = crumbsRunning
        val wasFull = fullAutoRunning
        val wasPt = ptRunning
        val wasAr = arRunning
        val wasGr = grRunning
        val wasVd = vdRunning
        crumbsRunning = false
        crumbsSlot = 1
        crumbsCollected = 0
        fullAutoRunning = false
        fullAutoGen++
        faClearCandidates()
        faState = FaState.IDLE
        ptRunning = false
        ptState = PtState.IDLE
        ptGen++
        arRunning = false
        arGen++
        grRunning = false
        grState = GrState.IDLE
        grGen++
        vdRunning = false
        vdJob = VdJob.NONE
        vdPhase = VdPhase.IDLE
        vdGen++
        // 시퀀스 잠금이 남아 있지 않게 푼다 (수거/풀자동/알바/아레나/v6 중이었을 때만 접근성 서비스 잠금도 풀어 준다)
        if (wasCrumbs || wasFull || wasPt || wasAr || wasVd) AutoMoveAccessibilityService.endSequence()
        if (wasGr) AutoMoveAccessibilityService.endSequence()
        crumbsGen++
        workerHandler?.removeCallbacksAndMessages(null)
        workerHandler = null
        mainHandler.removeCallbacksAndMessages(null)
        releaseProjection()
        hideOverlay()
        try {
            recognizer?.close()
        } catch (_: Throwable) {
        }
        recognizer = null
        try {
            workerThread?.quitSafely()
        } catch (_: Throwable) {
        }
        workerThread = null
    }

    private fun stopEverything() {
        cleanupSession()
        try {
            prefs.edit().putBoolean(Prefs.KEY_RUNNING, false).apply()
        } catch (_: Throwable) {
        }
    }

    private fun releaseProjection() {
        try {
            virtualDisplay?.release()
        } catch (_: Throwable) {
        }
        virtualDisplay = null
        try {
            imageReader?.close()
        } catch (_: Throwable) {
        }
        imageReader = null
        val p = mediaProjection
        mediaProjection = null
        if (p != null) {
            try {
                p.unregisterCallback(projectionCallback)
            } catch (_: Throwable) {
            }
            try {
                p.stop()
            } catch (_: Throwable) {
            }
        }
    }

    private fun hideOverlay() {
        val ov = overlayView ?: return
        overlayView = null
        try {
            val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            wm.removeView(ov.view)
        } catch (_: Throwable) {
        }
    }

    private fun setStatus(message: String) {
        try {
            prefs.edit().putString(Prefs.KEY_STATUS, message).apply()
        } catch (_: Throwable) {
        }
    }

    // ---------------------------------------------------------------------
    // v7.2 진단 로그 도우미
    //   - 상태 줄이 바뀔 때마다 로그에 남기고, 핵심 분기(스캔·OCR·필터·백업 중복)도 남긴다.
    //   - 수동 중지(오버레이에서 끔) 때는 직전 상태 메시지를 "직전:" 으로 보존한다.
    // ---------------------------------------------------------------------
    private fun diag(tag: String, msg: String) {
        try {
            Prefs.appendDiagLog(prefs, tag, msg)
        } catch (_: Throwable) {
        }
    }

    /** "… · 10:01 메시지" 상태 줄에서 메시지 부분만 꺼낸다. */
    private fun statusTailMessage(status: String): String {
        val m = Regex("·\\s*\\d{1,2}:\\d{2}\\s+(.*)$").find(status) ?: return ""
        return m.groupValues[1].trim().take(60)
    }

    /** 중지 상태 문구: "중지 (이유) · 직전: <직전 메시지>" */
    private fun stoppedWithPrev(reason: String, prevStatus: String): String {
        val tail = statusTailMessage(prevStatus)
        if (tail.isEmpty() || tail.startsWith("중지")) return "중지 (" + reason + ")"
        return "중지 (" + reason + ") · 직전: " + tail
    }

    private fun syncPrefs() {
        mode = Prefs.mode(prefs)
        manualRiftStage = Prefs.manualRiftStage(prefs)
        mainStage = Prefs.mainStage(prefs)
        savedCp = prefs.getLong(Prefs.KEY_LAST_CP, 0L)
        savedStage = prefs.getInt(Prefs.KEY_LAST_RIFT_STAGE, 0)
        if (lastRiftStage == 0 && savedStage in 1..100) lastRiftStage = savedStage
        if (lastCp == null && savedCp > 0L) {
            lastCp = savedCp.toDouble()
            lastCpText = CpParser.formatPower(savedCp)
        }
    }

    @Suppress("DEPRECATION")
    private fun realScreenSize(): Point {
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

    // ---------------------------------------------------------------------
    // v7: 기기 화면 비율 프로필 (폰 9:19.3 / 갤탭 S7 FE 10:16)
    //  - 화면 크기와 설정(KEY_DEVICE_PROFILE)으로 폰/태블릿을 정해 접근성 서비스에도 알려 준다.
    //  - 태블릿이면 실측 스크린샷이 있는 박스만 TabletGeometry 의 정확한 비율을 쓰고,
    //    나머지(더전 HUD 등)는 폰 비율 그대로다.
    // ---------------------------------------------------------------------

    /** 지금 화면과 설정 기준으로 태블릿(10:16) 프로필을 쓰는가? */
    private fun tabletProfileNow(): Boolean =
        ScreenProfile.isTablet(Prefs.deviceProfile(prefs), screenW.toFloat(), screenH.toFloat())

    /** 화면 크기와 설정이 정해지면 접근성 서비스에도 같은 프로필을 알려 준다. */
    private fun applyDeviceProfile() {
        if (screenW <= 0 || screenH <= 0) return
        val p = ScreenProfile.resolve(Prefs.deviceProfile(prefs), screenW.toFloat(), screenH.toFloat())
        AutoMoveAccessibilityService.setActiveProfile(p)
        Log.i(TAG, "device profile: " + p.id + " (" + screenW + "x" + screenH + ")")
    }

    /** ScreenProfile.kt 의 실측 태블릿 박스 FloatArray(x0,y0,x1,y1) → IntArray */
    private fun tabBox(b: FloatArray): IntArray =
        intArrayOf(b[0].toInt(), b[1].toInt(), b[2].toInt(), b[3].toInt())

    /** 지도 왼쪽 아래 묶음(타이머·↺·Auto·점령/정찰) OCR 박스 — 태블릿 실측(1425..1780px) 지원 */
    private fun mapUtilBox(w: Int, h: Int): IntArray =
        if (ScreenProfile.isTablet(Prefs.deviceProfile(prefs), w.toFloat(), h.toFloat()))
            tabBox(TabletGeometry.crumbsMapUtilBox(w.toFloat(), h.toFloat()))
        else intArrayOf(
            (FA_MAPUTIL_X0 * w).toInt(), (h - FA_MAPUTIL_FROM_BOTTOM_TOP * w).toInt(),
            (FA_MAPUTIL_X1 * w).toInt(), (h - FA_MAPUTIL_FROM_BOTTOM_BOTTOM * w).toInt()
        )

    /** v7.4: 의뢰 지도 “정찰 현황 N/4” 줄 전용 OCR 박스 — 폰 실측 · 태블릿 실측(TabletGeometry.crumbsScoutBox) */
    private fun scoutHudBox(w: Int, h: Int): IntArray =
        if (ScreenProfile.isTablet(Prefs.deviceProfile(prefs), w.toFloat(), h.toFloat()))
            tabBox(TabletGeometry.crumbsScoutBox(w.toFloat(), h.toFloat()))
        else intArrayOf(
            (FA_SCOUT_X0 * w).toInt(), (h - FA_SCOUT_FROM_BOTTOM_TOP * w).toInt(),
            (FA_SCOUT_X1 * w).toInt(), (h - FA_SCOUT_FROM_BOTTOM_BOTTOM * w).toInt()
        )

    /** 쿠키 상세 이름 OCR 박스 — 태블릿 실측(404..998 × 1020..1068px) 지원 */
    private fun vdNameBoxPx(): IntArray =
        if (tabletProfileNow()) tabBox(TabletGeometry.vdNameBox(screenW.toFloat()))
        else vdBoxTop(VD_NAME_X0, VD_NAME_Y0, VD_NAME_X1, VD_NAME_Y1)

    /** 쿠키 상세 Level OCR 박스 — 태블릿 실측(675..1076 × 1318..1410px) 지원 */
    private fun vdLevelBoxPx(): IntArray =
        if (tabletProfileNow()) tabBox(TabletGeometry.vdLevelBox(screenW.toFloat()))
        else vdBoxTop(VD_LEVEL_X0, VD_LEVEL_Y0, VD_LEVEL_X1, VD_LEVEL_Y1)

    /** 쿠키 상세 공격력 OCR 박스 — 태블릿 실측(275..448 × 1469..1523px) 지원 */
    private fun vdAtkBoxPx(): IntArray =
        if (tabletProfileNow()) tabBox(TabletGeometry.vdAtkBox(screenW.toFloat()))
        else vdBoxTop(VD_ATK_X0, VD_ATK_Y0, VD_ATK_X1, VD_ATK_Y1)

    // ---------------------------------------------------------------------
    // 캡처 -> 자르기 -> OCR
    // ---------------------------------------------------------------------

    private fun captureFrame() {
        if (busy || !running) return
        val reader = imageReader ?: return
        val image: Image? = try {
            reader.acquireLatestImage()
        } catch (t: Throwable) {
            Log.w(TAG, "acquireLatestImage failed", t)
            null
        }
        if (image == null) return

        var bossNow = false
        var bossIntroNow = false
        var cpBitmap: Bitmap? = null
        var stageBitmap: Bitmap? = null
        var bossNameBitmap: Bitmap? = null
        // v7.9: 상단 HUD 위치(폰 0.0 / 컷아웃 없음 -0.085W). 아직 확정 전이면 반대 밴드도 함께 잘라 두고
        //       지금 밴드가 실패했을 때만 반대 밴드를 OCR 한다. 반대 밴드에서 한 번 읽히면 그 위치로 확정 → 이후 추가 OCR 0.
        // v8.0: 갤탭 S7 FE(10:16)는 HudBands 의 태블릿 전용 밴드를 쓴다 (세로 UI 가 압축돼 단계 알약이 0.39W).
        //   태블릿은 위쪽 컷아웃이 없으므로 shiftW 를 -0.085 로 고정하고 반대 밴드 탐색은 하지 않는다.
        val tabletHud = tabletProfileNow()
        val shiftW = if (tabletHud) HudBands.SHIFT_NO_CUTOUT else hudShift.shiftW()
        val altShiftW = hudShift.altShiftW()
        val probeAlt = !tabletHud && hudShift.shouldProbeAlt()
        var frameShiftW = shiftW
        var tryAltBand = probeAlt
        var altCpBitmap: Bitmap? = null
        var altStageBitmap: Bitmap? = null
        try {
            val w = image.width
            // 1) 색 비율만으로 보스 상태를 먼저 판정한다 (OCR 없이 빠름).
            //    bossIntroNow: 화면 가운데 "BOSS" 인트로 배너 (v7.1 · 1프레임 즉시 발동)
            //    bossNow:      전투 중 보스 HUD (빨간 배지 + HP 바 · 표시용)
            bossIntroNow = try {
                detectBossIntro(image)
            } catch (t: Throwable) {
                Log.w(TAG, "boss intro detect failed", t)
                false
            }
            bossNow = try {
                detectBoss(image, shiftW)
            } catch (t: Throwable) {
                Log.w(TAG, "boss detect failed", t)
                false
            }
            // v7.9: 아직 위치가 확정되지 않았고 지금 밴드에서 보스가 안 보이면 반대 밴드로도 본다 (픽셀 검사뿐 · OCR 없음)
            if (!bossNow && probeAlt) {
                val altBoss = try {
                    detectBoss(image, altShiftW)
                } catch (t: Throwable) {
                    Log.w(TAG, "boss detect (alt) failed", t)
                    false
                }
                if (altBoss) {
                    bossNow = true
                    frameShiftW = altShiftW
                    tryAltBand = false
                }
            }

            val cpBox = HudBands.cpBand(frameShiftW, tabletHud)
            val cpX0 = (cpBox[0] * w).toInt()
            val cpY0 = (cpBox[1] * w).toInt()
            val cpX1 = (cpBox[2] * w).toInt()
            val cpY1 = (cpBox[3] * w).toInt()
            val stBox = HudBands.stageBand(frameShiftW, bossNow, tabletHud)
            val stX0 = (stBox[0] * w).toInt()
            val stY0 = (stBox[1] * w).toInt()
            val stX1 = (stBox[2] * w).toInt()
            val stY1 = (stBox[3] * w).toInt()
            val bnBox = HudBands.bossNameBand(frameShiftW)
            val bnX0 = (bnBox[0] * w).toInt()
            val bnX1 = (bnBox[2] * w).toInt()
            val bnY0 = (bnBox[1] * w).toInt()
            val bnY1 = (bnBox[3] * w).toInt()

            val cpCrop = cropBand(image, cpX0, cpY0, cpX1, cpY1)
            // 2) 보스 화면이면 보스 전용 단계 밴드(HP 바 바로 아래), 아니면 일반 단계 밴드.
            val stCrop = cropBand(image, stX0, stY0, stX1, stY1)
            // 3) 보스 이름 박스: v7.1 — 인트로 배너 화면이면 배너 아래 검은 알약(보스 이름),
            //    아니면 기존 전투 HUD 이름 박스. (OCR 은 상승 에지에서 한 번만)
            val bnCrop = if (bossIntroNow) {
                val ib = BossBanner.introNameBoxPx(w)
                cropBand(image, ib[0], ib[1], ib[2], ib[3])
            } else if (bossNow) {
                cropBand(image, bnX0, bnY0, bnX1, bnY1)
            } else {
                null
            }
            // v7.9: 반대 밴드 후보 (지금 밴드가 실패했을 때만 OCR)
            val altCpCrop = if (tryAltBand) {
                val ab = HudBands.cpBand(altShiftW, tabletHud)
                cropBand(image, (ab[0] * w).toInt(), (ab[1] * w).toInt(), (ab[2] * w).toInt(), (ab[3] * w).toInt())
            } else {
                null
            }
            val altStCrop = if (tryAltBand) {
                val ab = HudBands.stageBand(altShiftW, bossNow, tabletHud)
                cropBand(image, (ab[0] * w).toInt(), (ab[1] * w).toInt(), (ab[2] * w).toInt(), (ab[3] * w).toInt())
            } else {
                null
            }
            // v8.0: 전투력 크롭만 흰 글자 이진화(whiteTextCrop) 후 2배 확대. 밝은 배경 위 글자도 놓치지 않는다.
            //   단계 크롭은 '26' 이 노란색이라 min(R,G,B) 이 낮아 지워지므로 이진화하지 않는다.
            if (cpCrop != null) cpBitmap = upscale2x(whiteTextCrop(cpCrop))
            if (stCrop != null) stageBitmap = upscale2x(stCrop)
            if (bnCrop != null) bossNameBitmap = upscale2x(bnCrop)
            if (altCpCrop != null) altCpBitmap = upscale2x(whiteTextCrop(altCpCrop))
            if (altStCrop != null) altStageBitmap = upscale2x(altStCrop)
        } catch (t: Throwable) {
            Log.w(TAG, "crop failed", t)
        } finally {
            try {
                image.close()
            } catch (_: Throwable) {
            }
        }

        val cpToRead = cpBitmap
        val stageToRead = stageBitmap
        val altCpToRead = altCpBitmap
        val altStageToRead = altStageBitmap
        val bossHudFrame = bossNow
        val bossIntroFrame = bossIntroNow
        val bossNameToRead = bossNameBitmap
        val frameShift = frameShiftW
        val altShift = altShiftW
        val altAllowed = tryAltBand
        if (cpToRead == null && stageToRead == null && !bossHudFrame && !bossIntroFrame) {
            altCpToRead?.recycle()
            altStageToRead?.recycle()
            return
        }
        mainHandler.post {
            onBossFrame(bossIntroFrame, bossHudFrame, bossNameToRead)
            dispatchRecognition(cpToRead, stageToRead, frameShift, altCpToRead, altStageToRead, altShift, altAllowed)
        }
    }

    /**
     * ImageReader 의 RGBA_8888 버퍼에서 두 박스의 픽셀 색만 세어 보스 화면인지 판정한다.
     *  - 보스 배지 박스: 빨간 픽셀 비율 >= 0.15  (악마 아이콘은 보스가 살아 있는 동안 항상 보인다)
     *  - 보스 HP 바 박스: 분홍 채움 비율 >= 0.06 또는 어두운 붉은 테두리 비율 >= 0.03
     * 두 조건을 모두 만족해야 true. (첨부 스크린샷: 보스 0.41/0.75, 일반 0.00/0.00)
     * v7.9: 상단 HUD 라서 박스가 shiftW(폰 0.0 / 컷아웃 없음 -0.085W) 만큼 y 로 움직인다 (HudBands).
     */
    private fun detectBoss(image: Image, shiftW: Double = hudShift.shiftW()): Boolean {
        val w = image.width
        val h = image.height
        if (w <= 0 || h <= 0) return false
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        if (pixelStride != 4) return false
        val limit = buffer.limit()

        // 1) 보스 배지(빨간 악마 아이콘) — r, g, b 순서 (RGBA_8888)
        val iconBand = HudBands.bossIconBand(shiftW)
        val ix0 = (iconBand[0] * w).toInt().coerceIn(0, w - 1)
        val ix1 = (iconBand[2] * w).toInt().coerceIn(ix0 + 1, w)
        val iy0 = (iconBand[1] * w).toInt().coerceIn(0, h - 1)
        val iy1 = (iconBand[3] * w).toInt().coerceIn(iy0 + 1, h)
        var iconRed = 0
        var iconTotal = 0
        var y = iy0
        while (y < iy1) {
            val row = y * rowStride
            var x = ix0
            while (x < ix1) {
                val idx = row + x * 4
                if (idx + 3 < limit) {
                    val r = buffer.get(idx).toInt() and 0xFF
                    val g = buffer.get(idx + 1).toInt() and 0xFF
                    val b = buffer.get(idx + 2).toInt() and 0xFF
                    iconTotal++
                    if (r >= 150 && g <= 115 && b <= 95 && r - g >= 65) iconRed++
                }
                x += 2
            }
            y += 2
        }
        val iconRatio = if (iconTotal > 0) iconRed.toDouble() / iconTotal else 0.0
        if (iconRatio < BOSS_ICON_RED_THRESHOLD) {
            Log.v(TAG, "boss? no (iconRed=" + String.format("%.3f", iconRatio) + ")")
            return false
        }

        // 2) 보스 HP 바(분홍 채움 + 어두운 붉은 테두리)
        val hpBand = HudBands.bossHpBand(shiftW)
        val hx0 = (hpBand[0] * w).toInt().coerceIn(0, w - 1)
        val hx1 = (hpBand[2] * w).toInt().coerceIn(hx0 + 1, w)
        val hy0 = (hpBand[1] * w).toInt().coerceIn(0, h - 1)
        val hy1 = (hpBand[3] * w).toInt().coerceIn(hy0 + 1, h)
        var hpPink = 0
        var hpRim = 0
        var hpTotal = 0
        y = hy0
        while (y < hy1) {
            val row = y * rowStride
            var x = hx0
            while (x < hx1) {
                val idx = row + x * 4
                if (idx + 3 < limit) {
                    val r = buffer.get(idx).toInt() and 0xFF
                    val g = buffer.get(idx + 1).toInt() and 0xFF
                    val b = buffer.get(idx + 2).toInt() and 0xFF
                    hpTotal++
                    if (r >= 195 && g <= 140 && b <= 185 && r - g >= 75) {
                        hpPink++
                    } else if (r in 100..190 && g <= 70 && b <= 85 && r - g >= 60) {
                        hpRim++
                    }
                }
                x += 2
            }
            y += 2
        }
        val pinkRatio = if (hpTotal > 0) hpPink.toDouble() / hpTotal else 0.0
        val rimRatio = if (hpTotal > 0) hpRim.toDouble() / hpTotal else 0.0
        val isBoss = pinkRatio >= BOSS_HP_PINK_THRESHOLD || rimRatio >= BOSS_HP_RIM_THRESHOLD
        Log.v(
            TAG,
            "boss=" + isBoss +
                " (iconRed=" + String.format("%.3f", iconRatio) +
                ", hpPink=" + String.format("%.3f", pinkRatio) +
                ", hpRim=" + String.format("%.3f", rimRatio) + ")"
        )
        return isBoss
    }

    /**
     * v7.1: 화면 가운데 "BOSS" 인트로 배너 판별 (색 비율만 · OCR 없음 · 1프레임 즉시).
     *  - BOSS 글씨 박스(BossBanner.introBoxPx) 안 주황-빨강 채움 비율 >= BossBanner.MIN_LETTER_ORANGE_RATIO
     *  - 대각선 띠 밴드(BossBanner.ribbonBandPx)에서 세로로 이어지는 주황 띠가 있는 열 비율 >= MIN_RIBBON_COVERAGE
     * 실측(955×2048): 인트로 0.219 / 0.73 · 전투중 HUD 0.001 / 0.00 · 일반 0.000 / 0.05 · 소환연출 0.001 / 0.60
     */
    private fun detectBossIntro(image: Image): Boolean {
        val w = image.width
        val h = image.height
        if (w <= 0 || h <= 0) return false
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        if (pixelStride != 4) return false
        val limit = buffer.limit()

        // 1) BOSS 글씨 주황-빨강 채움 비율
        val ib = BossBanner.introBoxPx(w, h)
        val lx0 = ib[0].coerceIn(0, w - 1)
        val lx1 = ib[2].coerceIn(lx0 + 1, w)
        val ly0 = ib[1].coerceIn(0, h - 1)
        val ly1 = ib[3].coerceIn(ly0 + 1, h)
        var letterPx = 0
        var letterTotal = 0
        var y = ly0
        while (y < ly1) {
            val row = y * rowStride
            var x = lx0
            while (x < lx1) {
                val idx = row + x * 4
                if (idx + 3 < limit) {
                    val r = buffer.get(idx).toInt() and 0xFF
                    val g = buffer.get(idx + 1).toInt() and 0xFF
                    val b = buffer.get(idx + 2).toInt() and 0xFF
                    letterTotal++
                    if (BossBanner.isLetterOrange(r, g, b)) letterPx++
                }
                x += 2
            }
            y += 2
        }
        val letterRatio = if (letterTotal > 0) letterPx.toDouble() / letterTotal else 0.0
        if (letterRatio < BossBanner.MIN_LETTER_ORANGE_RATIO) {
            Log.v(TAG, "boss intro? no (letterOrange=" + String.format(Locale.US, "%.3f", letterRatio) + ")")
            return false
        }

        // 2) 대각선 주황 띠가 화면 가로를 가로지르는지 (열마다 세로로 이어지는 주황 픽셀 길이)
        val rb = BossBanner.ribbonBandPx(w, h)
        val by0 = rb[1].coerceIn(0, h - 1)
        val by1 = rb[3].coerceIn(by0 + 1, h)
        val minRun = ((BossBanner.RIBBON_MIN_RUN_FRAC_W * w) / 2.0).toInt().coerceAtLeast(1)
        var okCols = 0
        var totalCols = 0
        var x = 0
        while (x < w) {
            val col = x * 4
            var run = 0
            var best = 0
            y = by0
            while (y < by1) {
                val idx = y * rowStride + col
                var ribbonPx = false
                if (idx + 3 < limit) {
                    val r = buffer.get(idx).toInt() and 0xFF
                    val g = buffer.get(idx + 1).toInt() and 0xFF
                    val b = buffer.get(idx + 2).toInt() and 0xFF
                    ribbonPx = BossBanner.isRibbonOrange(r, g, b)
                }
                if (ribbonPx) {
                    run++
                    if (run > best) best = run
                } else {
                    run = 0
                }
                y += 2
            }
            totalCols++
            if (best >= minRun) okCols++
            x += 2
        }
        val coverage = if (totalCols > 0) okCols.toDouble() / totalCols else 0.0
        val isIntro = BossBanner.isIntroBanner(letterRatio, coverage)
        Log.v(
            TAG,
            "boss intro=" + isIntro +
                " (letterOrange=" + String.format(Locale.US, "%.3f", letterRatio) +
                ", ribbonCov=" + String.format(Locale.US, "%.3f", coverage) + ")"
        )
        return isIntro
    }

    /**
     * 메인 스레드에서만 호출된다.
     * v7.1: "BOSS" 인트로 배너(introDetected)는 한 프레임만 보여도 바로 발동한다(대기 없음) →
     *   보스 등장 즉시 오른쪽 이동 / 프리셋 자동 전환.
     *   배너가 BOSS_CLEAR_FRAMES 프레임 연속 사라져야 다시 재무장하므로 전투 중에는 반복하지 않는다.
     *   전투 중 보스 HUD(hudDetected)는 헤더 "보스●" 표시용으로만 쓰고 이동 트리거로 쓰지 않는다.
     *
     * bossNameBitmap 은 이 프레임에서 잘라 둔 보스 이름 박스 — 상승 에지일 때만 OCR 하고, 아니면 바로 버린다.
     */
    private fun onBossFrame(introDetected: Boolean, hudDetected: Boolean, bossNameBitmap: Bitmap? = null) {
        if (!running) {
            bossNameBitmap?.recycle()
            return
        }
        var rising = false
        if (introDetected) {
            noBossStreak = 0
            if (!bossIntroVisible) {
                bossIntroVisible = true
                rising = true
            }
        } else {
            noBossStreak++
            if (bossIntroVisible && noBossStreak >= BOSS_CLEAR_FRAMES) {
                bossIntroVisible = false
            }
        }
        if (hudDetected) {
            bossStreak++
            if (bossStreak >= BOSS_CONFIRM_FRAMES) bossHudVisible = true
        } else {
            bossStreak = 0
            bossHudVisible = false
        }
        bossVisible = bossIntroVisible || bossHudVisible
        if (rising) {
            // 비트맵의 소유권이 onBossConfirmed 로 넘어간다 (OCR 후 recycle).
            onBossConfirmed(bossNameBitmap)
        } else {
            bossNameBitmap?.recycle()
        }
        // 상태(보스 감지·접근성 연결)가 바뀌었을 수 있으니 매 프레임 모델을 맞춘다.
        // OverlayView.render 는 모델이 같으면 바로 돌아간다.
        refreshOverlay()
    }

    /**
     * 보스가 새로 나타났을 때(상승 에지) 한 번만 실행한다.
     *  1) 보스 이름 박스를 ML Kit 한국어 OCR → 다듬어서 Prefs.KEY_LAST_BOSS_NAME 에 저장 (비어 있지 않을 때만)
     *  2) '보스별 프리셋 자동 전환'이 켜져 있고 규칙에 맞는 프리셋이 있으면 → 쿠키→프리셋→N→X 시퀀스
     *  3) '보스 등장 시 오른쪽 이동'이 켜져 있으면 → swipeRight
     *     (프리셋 전환을 먼저 했으면 그 시퀀스가 끝나고 300ms 뒤에 민다)
     */
    private fun onBossConfirmed(bossNameBitmap: Bitmap?) {
        val now = System.currentTimeMillis()
        if (lastBossMoveAt > 0L && now - lastBossMoveAt < BOSS_MOVE_COOLDOWN_MS) {
            Log.i(TAG, "boss action skipped: cooldown")
            bossNameBitmap?.recycle()
            return
        }
        val rec = recognizer
        if (rec == null || bossNameBitmap == null) {
            bossNameBitmap?.recycle()
            runBossActions("", now)
            return
        }
        try {
            rec.process(InputImage.fromBitmap(bossNameBitmap, 0))
                .addOnSuccessListener { result ->
                    if (running) runBossActions(Prefs.cleanBossName(result.text), System.currentTimeMillis())
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "boss name ocr failed", e)
                    if (running) runBossActions("", System.currentTimeMillis())
                }
                .addOnCompleteListener { bossNameBitmap.recycle() }
        } catch (t: Throwable) {
            Log.w(TAG, "boss name ocr start failed", t)
            bossNameBitmap.recycle()
        }
    }

    /** 보스 이름 OCR 결과로 무엇을 할지 정한다 (프리셋 전환 / 오른쪽 이동 / 둘 다 / 아무것도 안 함). */
    private fun runBossActions(bossName: String, now: Long) {
        if (!running) return
        if (bossName.isNotEmpty()) {
            if (bossName != Prefs.lastBossName(prefs)) Prefs.setLastBossName(prefs, bossName)
            Log.i(TAG, "boss name: " + bossName)
        }
        val wantPreset = Prefs.isBossPresetAutoEnabled(prefs)
        val doMove = Prefs.isBossAutoMoveEnabled(prefs)
        if (!wantPreset && !doMove) return
        if (!AutoMoveAccessibilityService.isRunning()) {
            Log.i(TAG, "boss action skipped: accessibility service not connected")
            return
        }
        if (crumbsRunning || fullAutoRunning || ptRunning || arRunning || vdRunning || grRunning ||
            AutoMoveAccessibilityService.isSwitchSequenceRunning()
        ) {
            Log.i(TAG, "boss action skipped: another sequence running")
            return
        }
        val targetPreset = if (wantPreset) Prefs.findPresetForBoss(prefs, bossName) else null
        val ms = Prefs.bossMoveMs(prefs)
        when {
            targetPreset != null && doMove -> {
                val started = AutoMoveAccessibilityService.switchPresetSequence(targetPreset) {
                    mainHandler.postDelayed({
                        if (running) {
                            AutoMoveAccessibilityService.swipeRight(ms)
                            Log.i(TAG, "boss auto move after preset " + targetPreset + ": swipeRight " + ms + "ms")
                        }
                    }, PRESET_AFTER_CLOSE_MOVE_DELAY_MS)
                }
                if (started) {
                    lastBossMoveAt = now
                    Log.i(TAG, "boss preset " + targetPreset + " + swipeRight " + ms + "ms")
                }
            }
            targetPreset != null -> {
                val started = AutoMoveAccessibilityService.switchPresetSequence(targetPreset)
                if (started) {
                    lastBossMoveAt = now
                    Log.i(TAG, "boss preset switch: " + targetPreset)
                }
            }
            doMove -> {
                if (AutoMoveAccessibilityService.swipeRight(ms)) {
                    lastBossMoveAt = now
                    Log.i(TAG, "boss auto move: swipeRight " + ms + "ms")
                }
            }
        }
    }

    /** ImageReader 의 RGBA_8888 버퍼에서 (x0,y0)-(x1,y1) 영역만 꺼내 작은 Bitmap 으로 만든다. */
    private fun cropBand(image: Image, x0: Int, y0: Int, x1: Int, y1: Int): Bitmap? {
        val w = image.width
        val h = image.height
        if (w <= 0 || h <= 0) return null
        val left = x0.coerceIn(0, w - 1)
        val right = x1.coerceIn(left + 1, w)
        val top = y0.coerceIn(0, h - 1)
        val bottom = y1.coerceIn(top + 1, h)
        val bw = right - left
        val bh = bottom - top
        if (bw <= 0 || bh <= 0) return null

        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        if (pixelStride != 4) return null

        val rowBytes = bw * 4
        val limit = buffer.limit()
        val tight = ByteBuffer.allocate(rowBytes * bh)
        val dup = buffer.duplicate()
        for (r in 0 until bh) {
            val start = (top + r) * rowStride + left * 4
            val end = start + rowBytes
            if (start < 0 || end > limit) return null
            dup.limit(limit)
            dup.position(start)
            dup.limit(end)
            tight.put(dup)
        }
        tight.rewind()
        val bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        bitmap.copyPixelsFromBuffer(tight)
        return bitmap
    }

    /**
     * v8.0: 전투력 글자(흰색)만 남기는 이진화 — 흰 글자는 흰색, 나머지는 검정.
     *  갤탭 S7 FE 실측(2026-12-22): "2T 329G 495M 562K" 의 뒤쪽 글자가 밝은 얼음 결정 위에 겹치면
     *  ML Kit 이 끝의 'K' 를 놓쳐 "2T 329G 495M 562" 로 읽었다. 흰 글자는 R·G·B 가 모두 밝고
     *  얼음·마법진 배경은 한 채널(R)이 낮으므로 min(R,G,B) > WHITE_TEXT_MIN 인 픽셀만 남기면
     *  폰·LD·갤탭 모두 글자만 깨끗하게 떨어진다. (단계 글자의 노란 숫자는 min 이 낮아 지워지므로
     *  단계 크롭에는 쓰지 않는다.) 원본 비트맵은 재활용한다.
     */
    private fun whiteTextCrop(src: Bitmap, threshold: Int = WHITE_TEXT_MIN): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val c = px[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val mn = if (r < g) (if (r < b) r else b) else (if (g < b) g else b)
            px[i] = if (mn > threshold) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(px, 0, w, 0, 0, w, h)
        try {
            src.recycle()
        } catch (_: Throwable) {
        }
        return out
    }

    /** OCR 정확도를 높이기 위해 2배로 키운다. */
    private fun upscale2x(src: Bitmap): Bitmap {
        val w = src.width * 2
        val h = src.height * 2
        val out = Bitmap.createScaledBitmap(src, w, h, true)
        if (out !== src) src.recycle()
        return out
    }

    // ---------------------------------------------------------------------
    // v7.9: 전투 HUD OCR 묶음 — 지금 밴드(전투력·단계)를 먼저 읽고, 둘 다 못 읽었을 때만
    //   반대 밴드(폰 ↔ 컷아웃 없음, 0.085W 차이)를 이어서 읽는다. 반대 밴드에서 읽히면
    //   HudShiftTracker 가 그 위치를 기억해 다음 프레임부터는 한 밴드만 쓴다 (추가 OCR 없음).
    // ---------------------------------------------------------------------

    /** 한 프레임 전투 HUD OCR 묶음 (메인 스레드에서만 다룬다) */
    private class HudOcrBatch(
        val shiftUsed: Double,
        val altShift: Double,
        var cp: Bitmap?,
        var stage: Bitmap?,
        var altCp: Bitmap?,
        var altStage: Bitmap?,
        val allowAlt: Boolean
    ) {
        var pending = 0
        var inAltPhase = false
        var cpValue: Double? = null
        var stageValue: Int? = null
        var altCpValue: Double? = null
        var altStageValue: Int? = null
    }

    private fun recycleBatch(b: HudOcrBatch) {
        b.cp?.recycle(); b.cp = null
        b.stage?.recycle(); b.stage = null
        b.altCp?.recycle(); b.altCp = null
        b.altStage?.recycle(); b.altStage = null
    }

    /** OCR 글자 → 전투력 값 (1000 이상만) */
    private fun parseCpValue(text: String): Double? =
        CpParser.parseCp(text)?.takeIf { it >= 1000.0 }

    /** 메인 스레드에서 ML Kit 인식을 시작한다. (v7.9: 밴드 위치 자동 탐색) */
    private fun dispatchRecognition(
        cpBitmap: Bitmap?,
        stageBitmap: Bitmap?,
        shiftUsed: Double = hudShift.shiftW(),
        altCpBitmap: Bitmap? = null,
        altStageBitmap: Bitmap? = null,
        altShift: Double = hudShift.altShiftW(),
        allowAlt: Boolean = false
    ) {
        val rec = recognizer
        if (rec == null || !running) {
            cpBitmap?.recycle()
            stageBitmap?.recycle()
            altCpBitmap?.recycle()
            altStageBitmap?.recycle()
            return
        }
        busy = true
        val batch = HudOcrBatch(shiftUsed, altShift, cpBitmap, stageBitmap, altCpBitmap, altStageBitmap, allowAlt)
        startHudPhase(batch, alt = false)
    }

    /** 현재 밴드(alt=false) 또는 반대 밴드(alt=true) 비트맵 두 개를 OCR 한다. */
    private fun startHudPhase(batch: HudOcrBatch, alt: Boolean) {
        val rec = recognizer
        if (rec == null || !running) {
            recycleBatch(batch)
            busy = false
            return
        }
        batch.inAltPhase = alt
        val cp = if (alt) batch.altCp else batch.cp
        val st = if (alt) batch.altStage else batch.stage
        if (alt) {
            batch.altCp = null
            batch.altStage = null
        } else {
            batch.cp = null
            batch.stage = null
        }
        batch.pending = (if (cp != null) 1 else 0) + (if (st != null) 1 else 0)
        if (cp != null) {
            val target = cp
            try {
                rec.process(InputImage.fromBitmap(target, 0))
                    .addOnSuccessListener { result ->
                        if (!running) return@addOnSuccessListener
                        if (alt) batch.altCpValue = parseCpValue(result.text)
                        else batch.cpValue = parseCpValue(result.text)
                    }
                    .addOnFailureListener { e -> Log.w(TAG, if (alt) "cp ocr (alt) failed" else "cp ocr failed", e) }
                    .addOnCompleteListener {
                        target.recycle()
                        hudTaskDone(batch)
                    }
            } catch (t: Throwable) {
                Log.w(TAG, if (alt) "cp ocr (alt) start failed" else "cp ocr start failed", t)
                target.recycle()
                batch.pending--
            }
        }
        if (st != null) {
            val target = st
            try {
                rec.process(InputImage.fromBitmap(target, 0))
                    .addOnSuccessListener { result ->
                        if (!running) return@addOnSuccessListener
                        if (alt) batch.altStageValue = CpParser.parseRiftStage(result.text)
                        else batch.stageValue = CpParser.parseRiftStage(result.text)
                    }
                    .addOnFailureListener { e -> Log.w(TAG, if (alt) "stage ocr (alt) failed" else "stage ocr failed", e) }
                    .addOnCompleteListener {
                        target.recycle()
                        hudTaskDone(batch)
                    }
            } catch (t: Throwable) {
                Log.w(TAG, if (alt) "stage ocr (alt) start failed" else "stage ocr start failed", t)
                target.recycle()
                batch.pending--
            }
        }
        if (batch.pending <= 0) onHudPhaseDone(batch)
    }

    private fun hudTaskDone(batch: HudOcrBatch) {
        batch.pending--
        if (batch.pending <= 0) onHudPhaseDone(batch)
    }

    /** 한 밴드(현재 또는 반대)의 OCR 두 개가 끝났을 때 */
    private fun onHudPhaseDone(batch: HudOcrBatch) {
        if (!running) {
            recycleBatch(batch)
            busy = false
            return
        }
        val alt = batch.inAltPhase
        val cpValue = if (alt) batch.altCpValue else batch.cpValue
        val stageValue = if (alt) batch.altStageValue else batch.stageValue
        if (cpValue != null || stageValue != null) {
            // 이 밴드에서 읽혔다 → 값 반영 + 이 위치를 확정 (남은 반대 밴드 비트맵은 버린다)
            recycleBatch(batch)
            applyCpValue(cpValue)
            applyStageValue(stageValue)
            val wasConfirmed = hudShift.isConfirmed()
            val shiftUsed = if (alt) batch.altShift else batch.shiftUsed
            val switched = hudShift.onHit(shiftUsed)
            val nowShift = hudShift.shiftW()
            if (switched || !wasConfirmed) {
                prefs.edit()
                    .putFloat(Prefs.KEY_HUD_SHIFT_W, nowShift.toFloat())
                    .putBoolean(Prefs.KEY_HUD_SHIFT_CONFIRMED, true)
                    .apply()
            }
            if (switched) {
                Log.i(TAG, "hud shift switched: " + String.format(Locale.US, "%.3f", nowShift) + "W")
                diag("HUD", "상단 HUD 위치 감지 → " + hudShiftLabel(nowShift) + " 밴드로 전환 (전투력·단계 자동 보정)")
            } else if (!wasConfirmed) {
                diag("HUD", "상단 HUD 위치 확인: " + hudShiftLabel(nowShift))
            }
            busy = false
            return
        }
        // 이 밴드에서는 못 읽었다
        if (!alt && batch.allowAlt && (batch.altCp != null || batch.altStage != null)) {
            startHudPhase(batch, alt = true)
            return
        }
        recycleBatch(batch)
        hudShift.onMiss()
        busy = false
    }

    /** 진단 로그용 상단 HUD 위치 이름 (v8.0: 태블릿 전용 밴드 포함) */
    private fun hudShiftLabel(shiftW: Double): String =
        if (tabletProfileNow()) "태블릿(갤탭 10:16) 전용"
        else if (HudBands.isNoCutout(shiftW)) "컷아웃 없음(LD플레이어형 -0.085W)"
        else "폰(컷아웃 있음 0.0W)"

    /** v7.9: 전투력 값 반영 (전 onCpText 의 몸통) */
    private fun applyCpValue(value: Double?) {
        if (value == null || value < 1000.0) return
        val rounded = value.roundToLong()
        val formatted = CpParser.formatPower(rounded)
        val changed = lastCp == null || lastCp != rounded.toDouble()
        lastCp = rounded.toDouble()
        lastCpText = formatted
        if (rounded != savedCp) {
            savedCp = rounded
            prefs.edit().putLong(Prefs.KEY_LAST_CP, rounded).apply()
        }
        if (changed) refreshOverlay()
    }

    /** v7.9: 단계 값 반영 (전 onStageText 의 몸통) */
    private fun applyStageValue(stage: Int?) {
        if (stage == null) return
        if (stage != lastRiftStage) {
            lastRiftStage = stage
            if (stage != savedStage) {
                savedStage = stage
                prefs.edit().putInt(Prefs.KEY_LAST_RIFT_STAGE, stage).apply()
            }
            refreshOverlay()
        }
    }

    // ---------------------------------------------------------------------
    // 부스러기 쟁탈전 자동 수거 (의뢰 지도 → 포탈 4곳 탭 → 보상 팝업이면 X 닫기)
    // ---------------------------------------------------------------------

    /** 15초 틱: 기능이 켜져 있고 간격이 지났으면 수거 시퀀스를 시작한다. */
    private fun maybeAutoCrumbs() {
        if (!running || crumbsRunning) return
        // 밤새 풀자동(v4)이 켜져 있으면 그쪽이 수거를 포함하므로 v3 타이머는 쉰다
        if (Prefs.isCrumbsFullAutoEnabled(prefs) || fullAutoRunning) return
        if (!Prefs.isCrumbsAutoCollectEnabled(prefs)) return
        if (!AutoMoveAccessibilityService.isRunning()) return
        val now = System.currentTimeMillis()
        if (lastCrumbsAttemptAt > 0L && now - lastCrumbsAttemptAt < Prefs.crumbsIntervalMs(prefs)) return
        startCrumbsSequence(false)
    }

    /** 테스트 버튼(앱 화면)에서 호출: 켜짐 여부와 상관없이 지금 한 번 실행한다. */
    private fun startCrumbsSequence(manual: Boolean) {
        if (!running) {
            if (manual) setStatus(getString(R.string.crumbs_status_need_capture))
            return
        }
        if (crumbsRunning) return
        if (!AutoMoveAccessibilityService.isRunning()) {
            if (manual) {
                Prefs.setLastCrumbsCollect(prefs, getString(R.string.crumbs_need_accessibility))
                refreshOverlay()
            }
            return
        }
        // 보스 프리셋 전환 등 다른 시퀀스와 겹치지 않게 잠근다.
        if (!AutoMoveAccessibilityService.tryBeginSequence()) {
            Log.i(TAG, "crumbs skipped: another sequence running")
            if (manual) {
                Prefs.setLastCrumbsCollect(prefs, getString(R.string.crumbs_sequence_busy))
                refreshOverlay()
            }
            return
        }
        val w = screenW
        val h = screenH
        if (w <= 0 || h <= 0) {
            AutoMoveAccessibilityService.endSequence()
            if (manual) {
                Prefs.setLastCrumbsCollect(prefs, getString(R.string.crumbs_status_need_capture))
                refreshOverlay()
            }
            return
        }
        crumbsRunning = true
        crumbsSlot = 1
        crumbsCollected = 0
        crumbsGen++
        val gen = crumbsGen
        refreshOverlay()

        // v7.8: 화면 확인 OCR·보상 팝업 OCR 을 모두 건어내고, 1분마다 [돈 아이콘 → 보상 받기 → 6시 X] 만 누른다.
        //   시작할 때만 픽셀 색으로 의뢰 지도인지 빠르게 확인한다 (OCR 없음 · 0.1초).
        mainHandler.postDelayed({
            if (!isCrumbsActive(gen)) return@postDelayed
            captureCrumbsMapState { state ->
                if (!isCrumbsActive(gen)) return@captureCrumbsMapState
                if (state == CRUMBS_STATE_MAP) {
                    tapCrumbsSlot(gen)
                } else {
                    diag("COL", "의뢰 지도 아님(픽셀 · state=" + state + ") → 터치 건너뜀")
                    finishCrumbs(getString(R.string.crumbs_not_map))
                }
            }
        }, OVERLAY_SETTLE_MS)
    }

    /** OCR 글자에서 공백을 모두 지우고 키워드가 하나라도 들어 있는지 본다. */
    private fun containsAnyKeyword(text: String, keywords: String): Boolean {
        val flat = text.replace(Regex("\\s+"), "")
        for (kw in keywords.split(",")) {
            if (kw.isNotEmpty() && flat.contains(kw)) return true
        }
        return false
    }

    private fun isCrumbsActive(gen: Int): Boolean = crumbsRunning && gen == crumbsGen

    private fun onCrumbsGuardCaptured(bitmap: Bitmap?, gen: Int) {
        if (!isCrumbsActive(gen)) {
            bitmap?.recycle()
            return
        }
        val rec = recognizer
        if (bitmap == null || rec == null) {
            bitmap?.recycle()
            finishCrumbs(getString(R.string.crumbs_not_map))
            return
        }
        try {
            rec.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { result ->
                    if (!isCrumbsActive(gen)) return@addOnSuccessListener
                    if (containsAnyKeyword(result.text, CRUMBS_GUARD_KEYWORDS)) {
                        Log.i(TAG, "crumbs guard ok: " + result.text.replace("\n", " "))
                        tapCrumbsSlot(gen)
                    } else {
                        // v7.1: 상단 장식 제목 OCR 이 흔들리면 아래쪽 지도 HUD/버튼 줄로 한 번 더 확인
                        Log.i(TAG, "crumbs guard miss (title): " + result.text.replace("\n", " ") + " → bottom fallback")
                        captureCrumbsFallback(gen)
                    }
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "crumbs guard ocr failed", e)
                    if (isCrumbsActive(gen)) captureCrumbsFallback(gen)
                }
                .addOnCompleteListener { bitmap.recycle() }
        } catch (t: Throwable) {
            Log.w(TAG, "crumbs guard ocr start failed", t)
            bitmap.recycle()
            if (isCrumbsActive(gen)) finishCrumbs(getString(R.string.crumbs_not_map))
        }
    }

    /**
     * v7.1: 상단 제목을 못 읽었을 때 화면 아래쪽(갱신 가능 · 내 점령 포탈 · 정찰 현황 ·
     * 사무실/교환소/랜드마크/의뢰 지도 버튼 줄)을 OCR 해 의뢰 지도인지 다시 확인한다.
     */
    private fun captureCrumbsFallback(gen: Int) {
        if (!isCrumbsActive(gen)) return
        val w = screenW
        val h = screenH
        val fx0 = 0
        val fx1 = w
        val fy0 = (h - CRUMBS_FALLBACK_FROM_BOTTOM_TOP * w).toInt()
        val fy1 = (h - CRUMBS_FALLBACK_FROM_BOTTOM_BOTTOM * w).toInt()
        captureBandNow(fx0, fy0, fx1, fy1) { bmp -> onCrumbsFallbackCaptured(bmp, gen) }
    }

    private fun onCrumbsFallbackCaptured(bitmap: Bitmap?, gen: Int) {
        if (!isCrumbsActive(gen)) {
            bitmap?.recycle()
            return
        }
        val rec = recognizer
        if (bitmap == null || rec == null) {
            bitmap?.recycle()
            finishCrumbs(getString(R.string.crumbs_not_map))
            return
        }
        try {
            rec.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { result ->
                    if (!isCrumbsActive(gen)) return@addOnSuccessListener
                    if (containsAnyKeyword(result.text, CRUMBS_FALLBACK_KEYWORDS)) {
                        Log.i(TAG, "crumbs fallback ok: " + result.text.replace("\n", " ").take(80))
                        tapCrumbsSlot(gen)
                    } else {
                        Log.i(TAG, "crumbs fallback miss: " + result.text.replace("\n", " ").take(80))
                        finishCrumbs(getString(R.string.crumbs_not_map))
                    }
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "crumbs fallback ocr failed", e)
                    if (isCrumbsActive(gen)) finishCrumbs(getString(R.string.crumbs_not_map))
                }
                .addOnCompleteListener { bitmap.recycle() }
        } catch (t: Throwable) {
            Log.w(TAG, "crumbs fallback ocr start failed", t)
            bitmap.recycle()
            if (isCrumbsActive(gen)) finishCrumbs(getString(R.string.crumbs_not_map))
        }
    }

    /** 지금 차례의 포탈 슬롯을 탭하고, 팝업이 뜰 때까지 기다렸다가 확인한다. */
    private fun tapCrumbsSlot(gen: Int) {
        if (!isCrumbsActive(gen)) return
        // v7.5: 내 점령 포탈은 4칸을 차례로 누를 필요가 없다 — 돈 아이콘 1회 탭으로 일괄 수거
        crumbsSlot = 1
        val worker = workerHandler
        if (worker == null) {
            crumbsTapAtPoint(gen, null)
            return
        }
        worker.post {
            var found: MoneyPoint? = null
            var image: Image? = null
            for (attempt in 0 until 8) {
                if (!running) break
                image = try {
                    imageReader?.acquireLatestImage()
                } catch (t: Throwable) {
                    Log.w(TAG, "crumbs money acquire failed", t)
                    null
                }
                if (image != null) break
                try {
                    Thread.sleep(100L)
                } catch (_: InterruptedException) {
                    break
                }
            }
            val img = image
            if (img != null) {
                try {
                    found = scanMoneySlot(img)
                } catch (t: Throwable) {
                    Log.w(TAG, "crumbs money scan failed", t)
                } finally {
                    try {
                        img.close()
                    } catch (_: Throwable) {
                    }
                }
            }
            mainHandler.post {
                if (isCrumbsActive(gen)) crumbsTapAtPoint(gen, found)
            }
        }
    }

    /** v7.5: 돈 아이콘을 찾았으면 그 좌표를, 못 찾았으면 1번 슬롯 중심을 딱 1번 탭한다. */
    private fun crumbsTapAtPoint(gen: Int, found: MoneyPoint?) {
        if (!isCrumbsActive(gen)) return
        val w = screenW.toFloat()
        val h = screenH.toFloat()
        val ok: Boolean
        if (found != null) {
            crumbsSlot = found.slot
            ok = AutoMoveAccessibilityService.tap(found.cx.toFloat(), found.cy.toFloat())
            Log.i(TAG, "crumbs tap money icon slot " + found.slot + " (" + found.cx + "," + found.cy + ") px=" + found.px)
            diag("COL", "돈 아이콘 탭: 슬롯 " + found.slot + " (" + found.cx + "," + found.cy + ") · 픽셀 " + found.px + " → " + CRUMBS_CLAIM_SETTLE_MS + "ms 뒤 보상 받기")
        } else {
            val pt = AutoMoveAccessibilityService.crumbsSlotPoint(1, w, h)
            ok = AutoMoveAccessibilityService.tap(pt.x.toFloat(), pt.y.toFloat())
            Log.i(TAG, "crumbs tap slot 1 (돈 아이콘 미감지 폴백) (" + pt.x + "," + pt.y + ")")
            diag("COL", "돈 아이콘 미감지 → 1번 슬롯 탭 (" + pt.x + "," + pt.y + ") → " + CRUMBS_CLAIM_SETTLE_MS + "ms 뒤 보상 받기")
        }
        if (!ok) {
            finishCrumbs(getString(R.string.crumbs_tap_failed))
            return
        }
        // v7.8: 보상 팝업 OCR 대신 1.2초 뒤 바로 보상 받기 버튼을 누른다
        mainHandler.postDelayed({
            if (isCrumbsActive(gen)) crumbsStepClaim(gen)
        }, CRUMBS_CLAIM_SETTLE_MS)
    }

    /** v7.8: 돈 아이콘 탭 뒤 1.2초 — 패널이 열렸으면 보상 받기 탭, 지도 그대로면 보상이 없는 것이라 끝낸다. */
    private fun crumbsStepClaim(gen: Int) {
        if (!isCrumbsActive(gen)) return
        captureCrumbsMapState { state ->
            if (!isCrumbsActive(gen)) return@captureCrumbsMapState
            if (state == CRUMBS_STATE_MAP) {
                // 돈 아이콘 탭으로 패널이 안 열렸다 = 지금 수거할 보상이 없다 → 6시 X 를 누르지 않고 끝낸다
                diag("COL", "포탈 패널이 안 열림(지도 그대로) → 보상 받기·6시 X 생략")
                finishCrumbs("수거할 보상 없음")
                return@captureCrumbsMapState
            }
            val w = screenW.toFloat()
            val h = screenH.toFloat()
            val pt = AutoMoveAccessibilityService.portalActionPoint(w, h)
            val ok = AutoMoveAccessibilityService.tap(pt.x.toFloat(), pt.y.toFloat())
            if (!ok) {
                finishCrumbs(getString(R.string.crumbs_tap_failed))
                return@captureCrumbsMapState
            }
            diag("COL", "보상 받기 탭 (" + pt.x + "," + pt.y + ") → " + CRUMBS_CLAIM_TAP_GAP_MS + "ms 뒤 6시 X")
            mainHandler.postDelayed({
                if (isCrumbsActive(gen)) crumbsStepClose(gen)
            }, CRUMBS_CLAIM_TAP_GAP_MS)
        }
    }

    /** v7.8: 보상(+60)이 뚰 뒤 아래 가운데 6시 X 를 누른다. (OCR 없음) */
    private fun crumbsStepClose(gen: Int) {
        if (!isCrumbsActive(gen)) return
        val pt = AutoMoveAccessibilityService.crumbsClosePoint(screenW.toFloat(), screenH.toFloat())
        val ok = AutoMoveAccessibilityService.tap(pt.x.toFloat(), pt.y.toFloat())
        if (!ok) {
            finishCrumbs(getString(R.string.crumbs_tap_failed))
            return
        }
        crumbsCollected++
        Log.i(TAG, "crumbs 6시 X tap (" + pt.x + "," + pt.y + ")")
        diag("COL", "6시 X 탭 (" + pt.x + "," + pt.y + ") · " + CRUMBS_CLOSE_RETRY_MS + "ms 뒤 패널 남았나 확인")
        mainHandler.postDelayed({
            if (isCrumbsActive(gen)) crumbsStepCloseCheck(gen)
        }, CRUMBS_CLOSE_RETRY_MS)
    }

    /** v7.8: 6시 X 로 아직 패널/팝업이 남아 있으면(픽셀 확인) 6시 X 를 한 번 더 누르고 끝낸다. */
    private fun crumbsStepCloseCheck(gen: Int) {
        if (!isCrumbsActive(gen)) return
        captureCrumbsMapState { state ->
            if (!isCrumbsActive(gen)) return@captureCrumbsMapState
            if (state == CRUMBS_STATE_PANEL) {
                val pt = AutoMoveAccessibilityService.crumbsClosePoint(screenW.toFloat(), screenH.toFloat())
                val ok = AutoMoveAccessibilityService.tap(pt.x.toFloat(), pt.y.toFloat())
                if (!ok) {
                    finishCrumbs(getString(R.string.crumbs_tap_failed))
                    return@captureCrumbsMapState
                }
                diag("COL", "6시 X 한 번 더 탭 (" + pt.x + "," + pt.y + ") · 아직 패널/팝업이 남아 있음")
                mainHandler.postDelayed({
                    if (isCrumbsActive(gen)) crumbsBlindDone(gen)
                }, CRUMBS_AFTER_CLOSE_MS)
            } else {
                crumbsBlindDone(gen)
            }
        }
    }

    private fun crumbsBlindDone(gen: Int) {
        if (!isCrumbsActive(gen)) return
        diag("COL", "1분 수거 터치 완료 (돈→받기→6시X)")
        finishCrumbs("1분 수거 터치 완료 (돈→받기→6시X)")
    }

    /**
     * v7.8: 지금 프레임이 의뢰 지도(밝은 베이지) 인지 패널/팝업(어두운 청록) 인지 픽셀 평균 색만으로 빠르게 본다 (OCR 없음).
     *  - 실측(955×2048): 지도 가운데 아래 x 0.30~0.70W · 아래에서 0.86~0.70W = 밝은 베이지 (246,230,212)
     *    포탈 상세 패널(1000325863) = 어두운 청록 (86,105,87) · 보상 팝업(f_04) = 청록 (69,115,137)
     */
    private fun crumbsMapPixelState(image: Image): Int {
        val w = image.width
        val h = image.height
        if (w <= 0 || h <= 0) return CRUMBS_STATE_UNKNOWN
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        if (pixelStride != 4) return CRUMBS_STATE_UNKNOWN
        val limit = buffer.limit()
        val x0 = (0.30 * w).toInt().coerceIn(0, w - 1)
        val x1 = (0.70 * w).toInt().coerceIn(x0 + 1, w)
        val y0 = (h - 0.86 * w).toInt().coerceIn(0, h - 1)
        val y1 = (h - 0.70 * w).toInt().coerceIn(y0 + 1, h)
        var n = 0
        var sumR = 0L
        var sumG = 0L
        var y = y0
        while (y < y1) {
            val row = y * rowStride
            var x = x0
            while (x < x1) {
                val idx = row + x * 4
                if (idx + 3 < limit) {
                    sumR += buffer.get(idx).toInt() and 0xFF
                    sumG += buffer.get(idx + 1).toInt() and 0xFF
                    n++
                }
                x += 4
            }
            y += 4
        }
        if (n <= 0) return CRUMBS_STATE_UNKNOWN
        val meanR = sumR.toDouble() / n
        val meanG = sumG.toDouble() / n
        return if (meanR >= 200.0 && meanG >= 180.0) CRUMBS_STATE_MAP else CRUMBS_STATE_PANEL
    }

    /** v7.8: 최신 프레임을 작업 스레드에서 꺼내 지도/패널 상태를 픽셀로 판정해 메인으로 돌려준다. */
    private fun captureCrumbsMapState(cb: (Int) -> Unit) {
        val worker = workerHandler
        if (worker == null) {
            cb(CRUMBS_STATE_UNKNOWN)
            return
        }
        worker.post {
            var image: Image? = null
            for (attempt in 0 until 8) {
                if (!running) break
                image = try {
                    imageReader?.acquireLatestImage()
                } catch (t: Throwable) {
                    Log.w(TAG, "crumbs state acquire failed", t)
                    null
                }
                if (image != null) break
                try {
                    Thread.sleep(80L)
                } catch (_: InterruptedException) {
                    break
                }
            }
            val img = image
            var state = CRUMBS_STATE_UNKNOWN
            if (img != null) {
                try {
                    state = crumbsMapPixelState(img)
                } catch (t: Throwable) {
                    Log.w(TAG, "crumbs state scan failed", t)
                } finally {
                    try {
                        img.close()
                    } catch (_: Throwable) {
                    }
                }
            }
            mainHandler.post { cb(state) }
        }
    }

    /** 화면 가운데 보상 팝업 박스를 캡처한다. */
    private fun captureCrumbsPopup(gen: Int) {
        if (!isCrumbsActive(gen)) return
        val w = screenW
        val h = screenH
        val px0 = (CRUMBS_POPUP_X0 * w).toInt()
        val px1 = (CRUMBS_POPUP_X1 * w).toInt()
        val py0 = (h * 0.5 + CRUMBS_POPUP_DY0 * w).toInt()
        val py1 = (h * 0.5 + CRUMBS_POPUP_DY1 * w).toInt()
        captureBandNow(px0, py0, px1, py1) { bmp -> onCrumbsPopupCaptured(bmp, gen) }
    }

    private fun onCrumbsPopupCaptured(bitmap: Bitmap?, gen: Int) {
        if (!isCrumbsActive(gen)) {
            bitmap?.recycle()
            return
        }
        val rec = recognizer
        if (bitmap == null || rec == null) {
            // 팝업을 확인하지 못하면 X 를 누르지 않고 다음 슬롯으로 넘어간다.
            bitmap?.recycle()
            advanceCrumbsSlot(gen, false)
            return
        }
        try {
            rec.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { result ->
                    if (!isCrumbsActive(gen)) return@addOnSuccessListener
                    if (containsAnyKeyword(result.text, CRUMBS_POPUP_KEYWORDS)) {
                        Log.i(TAG, "crumbs popup detected on slot " + crumbsSlot)
                        crumbsCollected++
                        tapCrumbsClose(gen)
                    } else {
                        // v7.1: 보상이 없으면 포탈 상세 패널이 열린다 → 그 때만 뒤로가기로 닫는다
                        Log.i(TAG, "crumbs no popup on slot " + crumbsSlot + " → detail panel check")
                        captureCrumbsDetail(gen)
                    }
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "crumbs popup ocr failed", e)
                    if (isCrumbsActive(gen)) advanceCrumbsSlot(gen, false)
                }
                .addOnCompleteListener { bitmap.recycle() }
        } catch (t: Throwable) {
            Log.w(TAG, "crumbs popup ocr start failed", t)
            bitmap.recycle()
            if (isCrumbsActive(gen)) advanceCrumbsSlot(gen, false)
        }
    }

    /**
     * v7.1: 슬롯 탭 뒤 보상 팝업이 없을 때, 포탈 상세 패널(남은 보상량 · 1시간당 획득 수량 ·
     * 보상 받기 · 점령 포기)이 열렸는지 확인할 박스를 캡처한다.
     */
    private fun captureCrumbsDetail(gen: Int) {
        if (!isCrumbsActive(gen)) return
        val w = screenW
        val h = screenH
        val dx0 = (CRUMBS_DETAIL_X0 * w).toInt()
        val dx1 = (CRUMBS_DETAIL_X1 * w).toInt()
        val dy0 = (h - CRUMBS_DETAIL_FROM_BOTTOM_TOP * w).toInt()
        val dy1 = (h - CRUMBS_DETAIL_FROM_BOTTOM_BOTTOM * w).toInt()
        captureBandNow(dx0, dy0, dx1, dy1) { bmp -> onCrumbsDetailCaptured(bmp, gen) }
    }

    private fun onCrumbsDetailCaptured(bitmap: Bitmap?, gen: Int) {
        if (!isCrumbsActive(gen)) {
            bitmap?.recycle()
            return
        }
        val rec = recognizer
        if (bitmap == null || rec == null) {
            // 상세 패널인지 확인하지 못하면 하단 버튼을 누르지 않고 다음 슬롯으로 넘어간다.
            bitmap?.recycle()
            advanceCrumbsSlot(gen, false)
            return
        }
        try {
            rec.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { result ->
                    if (!isCrumbsActive(gen)) return@addOnSuccessListener
                    if (containsAnyKeyword(result.text, CRUMBS_DETAIL_KEYWORDS)) {
                        Log.i(TAG, "crumbs detail panel open on slot " + crumbsSlot + " → back arrow close")
                        tapCrumbsBack(gen)
                    } else {
                        Log.i(TAG, "crumbs detail panel no on slot " + crumbsSlot)
                        advanceCrumbsSlot(gen, false)
                    }
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "crumbs detail ocr failed", e)
                    if (isCrumbsActive(gen)) advanceCrumbsSlot(gen, false)
                }
                .addOnCompleteListener { bitmap.recycle() }
        } catch (t: Throwable) {
            Log.w(TAG, "crumbs detail ocr start failed", t)
            bitmap.recycle()
            if (isCrumbsActive(gen)) advanceCrumbsSlot(gen, false)
        }
    }

    /**
     * 포탈 상세 패널이 확인됐을 때만 부른다: 아래 가운데 주황 뒤로가기(↩, X 와 같은 자리)를 탭해
     * 패널을 닫는다. (맨 지도에서는 절대 부르지 않는다 — 거기서 누르면 의뢰 지도가 닫힌다)
     */
    private fun tapCrumbsBack(gen: Int) {
        if (!isCrumbsActive(gen)) return
        val w = screenW.toFloat()
        val h = screenH.toFloat()
        val pt = AutoMoveAccessibilityService.crumbsClosePoint(w, h)
        val ok = AutoMoveAccessibilityService.tap(pt.x.toFloat(), pt.y.toFloat())
        if (!ok) {
            finishCrumbs(getString(R.string.crumbs_tap_failed))
            return
        }
        Log.i(TAG, "crumbs detail panel close (back arrow) (" + pt.x + "," + pt.y + ")")
        advanceCrumbsSlot(gen, true)
    }

    /** 보상 팝업이 확인됐을 때만 부른다: 아래 가운데 주황 X 를 탭해 팝업을 닫는다. */
    private fun tapCrumbsClose(gen: Int) {
        if (!isCrumbsActive(gen)) return
        val w = screenW.toFloat()
        val h = screenH.toFloat()
        val pt = AutoMoveAccessibilityService.crumbsClosePoint(w, h)
        val ok = AutoMoveAccessibilityService.tap(pt.x.toFloat(), pt.y.toFloat())
        if (!ok) {
            finishCrumbs(getString(R.string.crumbs_tap_failed))
            return
        }
        Log.i(TAG, "crumbs popup close (" + pt.x + "," + pt.y + ")")
        advanceCrumbsSlot(gen, true)
    }

    /**
     * 다음 슬롯으로 넘어가거나, 4곳을 다 봤으면 요약을 저장하고 끝낸다.
     * v7.5: 돈 아이콘 1회 탭으로 일괄 수거하므로 다음 슬롯 없이 바로 끝낸다.
     */
    private fun advanceCrumbsSlot(gen: Int, afterClose: Boolean) {
        val delay = if (afterClose) CRUMBS_AFTER_CLOSE_MS else CRUMBS_NEXT_SLOT_MS
        mainHandler.postDelayed({
            if (!isCrumbsActive(gen)) return@postDelayed
            finishCrumbs(null)
        }, delay)
    }

    /**
     * 수거 시퀀스를 끝낸다 (모든 종료 경로에서 부른다).
     *  - 시퀀스 잠금을 풀고 결과를 Prefs 에 저장한다.
     *  - 예: "01:45 · 2곳 수거" / "01:45 · 수거할 보상 없음" / "01:45 · 의뢰 지도 아님 · 대기"
     */
    private fun finishCrumbs(custom: String?) {
        if (!crumbsRunning) return
        crumbsRunning = false
        AutoMoveAccessibilityService.endSequence()
        val now = System.currentTimeMillis()
        lastCrumbsAttemptAt = now
        val time = SimpleDateFormat("HH:mm", Locale.KOREA).format(Date(now))
        val summary = when {
            custom != null -> custom
            crumbsCollected > 0 -> crumbsCollected.toString() + "곳 수거"
            else -> "수거할 보상 없음"
        }
        val text = time + " · " + summary
        Prefs.setLastCrumbsCollect(prefs, text)
        Log.i(TAG, "crumbs finished: " + text)
        refreshOverlay()
    }

    /**
     * 화면을 지금 한 번 캡처해서 (x0,y0)-(x1,y1) 영역만 2배로 키워 돌려준다.
     * 정규 캡처 루프와 같은 작업 스레드에서 차례대로 실행되며,
     * 화면이 그대로라 새 프레임이 아직 없으면 짧게 몇 번 다시 기다린다.
     */
    private fun captureBandNow(x0: Int, y0: Int, x1: Int, y1: Int, callback: (Bitmap?) -> Unit) {
        captureRegionNow(x0, y0, x1, y1, 2, callback = callback)
    }

    /**
     * v7.1: 오버레이 패널이 펼쳐진 상태면 캡처하는 동안만 아주 잠깐 숨긴다.
     *  - 펼친 패널이 화면 왼쪽을 크게 가려 OCR 이 게임 대신 오버레이 글자를 읽는 문제 방지.
     * v7.8: 접힌 알약도 캡처 동안 숨긴다.
     *  - LD플레이어 실기기 로그(2026-12-20 22:48~22:54)에서 알약 글자 "이면 단계 인식 중... x" 가 매 OCR 에
     *    섞여 들어와 화면 판별·제목 OCR 을 오염시켰다 (알약이 상단 제목을 가리기도 함).
     *  - 캡처는 0.1~0.3초라 깜박임은 잠깐이다. 메인 스레드에서만 호출된다.
     */
    private fun setOverlayCaptureHidden(hidden: Boolean) {
        if (Looper.myLooper() != Looper.getMainLooper()) return
        val view = overlayView?.view ?: return
        if (hidden) {
            if (view.visibility == View.VISIBLE && !overlayHiddenForCapture) {
                view.visibility = View.INVISIBLE
                overlayHiddenForCapture = true
            }
        } else if (overlayHiddenForCapture) {
            view.visibility = View.VISIBLE
            overlayHiddenForCapture = false
        }
    }

    /**
     * 화면을 지금 한 번 캡처해서 (x0,y0)-(x1,y1) 영역만 꺼낸다.
     * scale >= 2 면 2배로 키워서 돌려준다 (작은 글씨 OCR 용).
     * 정규 캡처 루프와 같은 작업 스레드에서 차례대로 실행되며,
     * 화면이 그대로라 새 프레임이 아직 없으면 짧게 몇 번 다시 기다린다.
     * hideExpandedOverlay=true 면 펼친 오버레이를 캡처 동안만 숨기고, 새 프레임이 올 때까지 잠깐 기다린다.
     */
    private fun captureRegionNow(
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        scale: Int,
        hideExpandedOverlay: Boolean = false,
        callback: (Bitmap?) -> Unit
    ) {
        val worker = workerHandler
        if (worker == null) {
            mainHandler.post { callback(null) }
            return
        }
        worker.post {
            var out: Bitmap? = null
            val reader = imageReader
            if (reader != null && running) {
                if (hideExpandedOverlay) {
                    val latch = CountDownLatch(1)
                    mainHandler.post {
                        setOverlayCaptureHidden(true)
                        latch.countDown()
                    }
                    try {
                        latch.await(300, TimeUnit.MILLISECONDS)
                    } catch (_: InterruptedException) {
                    }
                    try {
                        Thread.sleep(170L)
                    } catch (_: InterruptedException) {
                    }
                    // 숨기기 전에 큐에 남아 있던 옛 프레임을 버린다
                    try {
                        reader.acquireLatestImage()?.close()
                    } catch (_: Throwable) {
                    }
                    try {
                        Thread.sleep(70L)
                    } catch (_: InterruptedException) {
                    }
                }
                for (attempt in 0 until 10) {
                    if (!running) break
                    val image: Image? = try {
                        reader.acquireLatestImage()
                    } catch (t: Throwable) {
                        Log.w(TAG, "capture acquireLatestImage failed", t)
                        null
                    }
                    if (image != null) {
                        try {
                            val crop = cropBand(image, x0, y0, x1, y1)
                            if (crop != null) out = if (scale >= 2) upscale2x(crop) else crop
                        } catch (t: Throwable) {
                            Log.w(TAG, "capture region crop failed", t)
                        } finally {
                            try {
                                image.close()
                            } catch (_: Throwable) {
                            }
                        }
                        if (out != null) break
                    }
                    try {
                        Thread.sleep(120L)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
            if (hideExpandedOverlay) {
                val latch = CountDownLatch(1)
                mainHandler.post {
                    setOverlayCaptureHidden(false)
                    latch.countDown()
                }
                try {
                    latch.await(300, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                }
            }
            val result = out
            mainHandler.post { callback(result) }
        }
    }

    /** OCR 정확도를 높이기 위해 배율만큼 키운다 (up-4x 등). */
    private fun upscaleFactor(src: Bitmap, factor: Int): Bitmap {
        val w = src.width * factor
        val h = src.height * factor
        val out = Bitmap.createScaledBitmap(src, w, h, true)
        if (out !== src) src.recycle()
        return out
    }

    /**
     * v7.8: OCR 에 넣을 비트맵이 OCR_MAX_WIDTH(720) 보다 넓으면 같은 비율로 줄인다 (원본은 재활용).
     *  - LD플레이어(1080x2316)에서 1037x2235 전체 판별 비트맵은 OCR 1회에 10~13초가 걸렸다.
     *  - 720 폭으로 줄이면 글자 높이(20~45px → 13~30px)는 ML Kit 한글 인식에 충분하면서 픽셀 수가 절반이 된다.
     */
    private fun limitOcrWidth(src: Bitmap, maxW: Int = OCR_MAX_WIDTH): Bitmap {
        if (src.width <= maxW) return src
        val outW = maxW
        val outH = Math.max(1, (src.height.toDouble() * outW / src.width).roundToInt())
        val out = try {
            Bitmap.createScaledBitmap(src, outW, outH, true)
        } catch (t: Throwable) {
            Log.w(TAG, "ocr downscale failed", t)
            src
        }
        if (out !== src) src.recycle()
        return out
    }

    /** v7.8: 진단 로그용 FA OCR 입력 크기·소요 시간 (예: "1037x2235→720x1552 4200ms") */
    private fun faOcrInfo(): String {
        if (faLastOcrRawW <= 0) return "OCR ?"
        val size = if (faLastOcrOutW in 1 until faLastOcrRawW) "" + faLastOcrRawW + "x" + faLastOcrRawH +
            "→" + faLastOcrOutW + "x" + faLastOcrOutH else "" + faLastOcrRawW + "x" + faLastOcrRawH
        return "OCR " + size + " " + faLastOcrMs + "ms"
    }

    /** v7.8: 진단 로그용 PT OCR 입력 크기·소요 시간 */
    private fun ptOcrInfo(): String {
        if (ptLastOcrRawW <= 0) return "OCR ?"
        val size = if (ptLastOcrOutW in 1 until ptLastOcrRawW) "" + ptLastOcrRawW + "x" + ptLastOcrRawH +
            "→" + ptLastOcrOutW + "x" + ptLastOcrOutH else "" + ptLastOcrRawW + "x" + ptLastOcrRawH
        return "OCR " + size + " " + ptLastOcrMs + "ms"
    }

    /**
     * v7.8: 아래 가운데(6시 방향) 주황 닫기 버튼(X 또는 패널의 ↩)을 탭하고 좌표를 진단 로그에 남긴다.
     *  - 실기기 LD플레이어(1080x2316) 스크린샷 실측: 주황 X 중심 = 뷰포트 폭의 0.4968W · 아래에서 0.0823W
     *    → 1080x2316 에서 (537, 2227). 기존 crumbsClosePoint (0.496W, 아래 0.0712W) = (536, 2239) 는 버튼 안.
     *  - back=true 면 같은 자리의 패널 ↩(ptClosePoint 0.494W, 아래 0.078W) 좌표를 쓴다.
     */
    private fun faTapBottomClose(gen: Int, label: String, back: Boolean = false): Boolean {
        if (!faIsActive(gen)) return false
        val pt = if (back) AutoMoveAccessibilityService.ptClosePoint(screenW.toFloat(), screenH.toFloat())
        else AutoMoveAccessibilityService.crumbsClosePoint(screenW.toFloat(), screenH.toFloat())
        val name = if (back) "↩" else "X"
        diag("FA", "6시 " + name + " 탭 (" + pt.x + "," + pt.y + ") · " + label)
        val ok = AutoMoveAccessibilityService.tap(pt.x.toFloat(), pt.y.toFloat())
        if (!ok) faFinish(getString(R.string.crumbs_tap_failed))
        return ok
    }

    // ---------------------------------------------------------------------
    // 부스러기 쟁탈전 밤새 풀자동 (v4)
    //   의뢰 지도에서 반복: ① 내 포탈 4곳 수거(+봉인 해제·보상 받기)
    //   ② 12시간 새로고침·자동 정찰 ③ "공격 가능!" 배지 스캔 → 공격 준비 패널 OCR
    //   ④ 누적 보상 시간 확인 → 투력 비교 → (곰젤리 고용) → 공격 → WIN → 포탈 공격 성공!
    //   ⑤ 등급·시간당 보상·남은 % 비교 → 교체/넘어가기 → 보상 획득! 닫기
    // 모든 지연/캡처 콜백은 세대 토큰(gen)이 살아 있을 때만 이어 간다.
    // ---------------------------------------------------------------------

    private fun faIsActive(gen: Int): Boolean = fullAutoRunning && gen == fullAutoGen

    private fun faStatusLine(message: String): String {
        val time = SimpleDateFormat("HH:mm", Locale.KOREA).format(Date(System.currentTimeMillis()))
        return "수거 " + cntCollected + " / 해제 " + cntUnlocked + " / 공격 " + cntAttacked +
            " / 스킵 " + cntSkipped + " · " + time + " " + message
    }

    private fun faSetStatus(message: String) {
        try {
            Prefs.setCrumbsFullStatus(prefs, faStatusLine(message))
        } catch (_: Throwable) {
        }
        diag("FA", "상태: " + message)
        refreshOverlay()
    }

    private fun faClearCandidates() {
        for (b in faCandidates) {
            try {
                b.bitmap?.recycle()
            } catch (_: Throwable) {
            }
        }
        faCandidates = emptyList()
        faCandIndex = 0
    }

    private fun faPost(gen: Int, delayMs: Long, block: () -> Unit) {
        if (!faIsActive(gen)) return
        mainHandler.postDelayed({
            if (faIsActive(gen)) block()
        }, delayMs)
    }

    /** 테스트 버튼(앱 화면)에서도 쓰는 지연 탭. 실행하지 못하면 끝낸다. */
    private fun faTapPoint(pt: Point, gen: Int): Boolean {
        if (!faIsActive(gen)) return false
        val ok = AutoMoveAccessibilityService.tap(pt.x.toFloat(), pt.y.toFloat())
        if (!ok) faFinish(getString(R.string.crumbs_tap_failed))
        return ok
    }

    /** 6초 틱: 풀자동이 켜져 있고 접근성·화면 인식이 준비돼 있으면 한 바퀴 시작 */
    private fun maybeAutoFullAuto() {
        if (!running || fullAutoRunning) return
        if (!Prefs.isCrumbsFullAutoEnabled(prefs)) return
        if (!AutoMoveAccessibilityService.isRunning()) return
        val now = System.currentTimeMillis()
        if (faLastAttemptAt > 0L && now - faLastAttemptAt < FA_INTERVAL_MS) return
        startFullAutoPass(false)
    }

    /** 풀자동 한 바퀴 시작 (manual=true 면 마스터 스위치와 상관없이 1회 테스트) */
    private fun startFullAutoPass(manual: Boolean) {
        if (!running) {
            if (manual) setStatus(getString(R.string.crumbs_status_need_capture))
            return
        }
        if (fullAutoRunning) return
        if (!AutoMoveAccessibilityService.isRunning()) {
            if (manual) {
                Prefs.setCrumbsFullStatus(prefs, getString(R.string.crumbs_need_accessibility))
                refreshOverlay()
            }
            return
        }
        if (!AutoMoveAccessibilityService.tryBeginSequence()) {
            Log.i(TAG, "full auto skipped: another sequence running")
            faSetStatus("다른 동작 실행 중 · 잠시 후 다시")
            return
        }
        val w = screenW
        val h = screenH
        if (w <= 0 || h <= 0) {
            AutoMoveAccessibilityService.endSequence()
            return
        }
        fullAutoRunning = true
        fullAutoManual = manual
        fullAutoGen++
        val gen = fullAutoGen
        cntCollected = 0
        cntUnlocked = 0
        cntAttacked = 0
        cntSkipped = 0
        faSlot = 0
        faHireTaps = 0
        faUnlockTaps = 0
        faUnlockMiss = 0
        faPercentMiss = 0
        faBattlePolls = 0
        faSuccessPolls = 0
        faRetries = 0
        faAttacksThisPass = 0
        faPendingButton = ""
        faReselected = false
        faWeakIdx = -1
        faHours = null
        faEnemyPower = null
        faMyPower = null
        faTickets = null
        faDiamondWarn = false
        faNewCard = null
        faCurCard = null
        faSlots = emptyList()
        faLeftTopText = ""
        faLeftMidText = ""
        faRightTopText = ""
        faRightMidText = ""
        faScanSummary = ""
        faScanReject = ""
        faRefreshTried = false
        faScoutTried = false
        faScoutQueue.clear()
        faClearCandidates()
        faSetStatus(if (manual) "1회 테스트 시작 · 의뢰 지도 확인" else "풀자동 시작 · 의뢰 지도 확인")
        // v7.1: 오버레이를 접은 직후 첫 프로브 전에 화면이 정리될 시간을 준다
        faFullProbe(gen, OVERLAY_SETTLE_MS, FaState.MAP_START)
    }

    /** 즉시 중지: 진행 중인 바퀴를 끊고 시퀀스 잠금을 푼다. */
    private fun stopFullAuto(reason: String) {
        val wasRunning = fullAutoRunning
        fullAutoRunning = false
        fullAutoGen++
        faState = FaState.IDLE
        faClearCandidates()
        if (wasRunning) AutoMoveAccessibilityService.endSequence()
        faLastAttemptAt = System.currentTimeMillis()
        val prev = try {
            Prefs.crumbsFullStatus(prefs)
        } catch (_: Throwable) {
            ""
        }
        val stopMsg = stoppedWithPrev(reason, prev)
        try {
            Prefs.setCrumbsFullStatus(prefs, faStatusLine(stopMsg))
        } catch (_: Throwable) {
        }
        diag("FA", "중지: " + reason + " | 직전 상태: " + if (prev.isEmpty()) "-" else prev.take(90))
        Log.i(TAG, "full auto stopped: " + reason)
        refreshOverlay()
    }

    /** 모든 종료 경로에서 부른다: 잠금 해제 + 카운터 저장 + 상태 갱신. */
    private fun faFinish(message: String) {
        if (!fullAutoRunning) return
        fullAutoRunning = false
        fullAutoGen++
        AutoMoveAccessibilityService.endSequence()
        faClearCandidates()
        faState = FaState.IDLE
        faLastAttemptAt = System.currentTimeMillis()
        try {
            Prefs.setCrumbsFullStatus(prefs, faStatusLine(message))
        } catch (_: Throwable) {
        }
        diag("FA", "종료: " + message + (if (faScanSummary.isNotEmpty()) " | " + faScanSummary else ""))
        Log.i(TAG, "full auto finished: " + faStatusLine(message))
        refreshOverlay()
    }

    // ---- 캡처 + OCR 도우미 ----

    private fun faProbeRegion(
        gen: Int,
        delayMs: Long,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        scale: Int,
        hideExpandedOverlay: Boolean = false,
        action: (String) -> Unit
    ) {
        if (!faIsActive(gen)) return
        mainHandler.postDelayed({
            if (!faIsActive(gen)) return@postDelayed
            captureRegionNow(x0, y0, x1, y1, scale, hideExpandedOverlay) { bmp ->
                if (!faIsActive(gen)) {
                    bmp?.recycle()
                    return@captureRegionNow
                }
                val rec = recognizer
                if (bmp == null || rec == null) {
                    bmp?.recycle()
                    action("")
                    return@captureRegionNow
                }
                // v7.8: LD플레이어에서 10~13초 걸리던 전체 판별 OCR 을 위해 입력을 720 폭 이하로 줄인다
                val rawW = bmp.width
                val rawH = bmp.height
                val ocrBmp = limitOcrWidth(bmp)
                faLastOcrRawW = rawW
                faLastOcrRawH = rawH
                faLastOcrOutW = ocrBmp.width
                faLastOcrOutH = ocrBmp.height
                faLastOcrMs = 0L
                val t0 = System.currentTimeMillis()
                try {
                    rec.process(InputImage.fromBitmap(ocrBmp, 0))
                        .addOnSuccessListener { result ->
                            faLastOcrMs = System.currentTimeMillis() - t0
                            if (faIsActive(gen)) action(result.text)
                        }
                        .addOnFailureListener { e ->
                            faLastOcrMs = System.currentTimeMillis() - t0
                            Log.w(TAG, "fa region ocr failed", e)
                            if (faIsActive(gen)) action("")
                        }
                        .addOnCompleteListener { ocrBmp.recycle() }
                } catch (t: Throwable) {
                    Log.w(TAG, "fa region ocr start failed", t)
                    ocrBmp.recycle()
                    if (faIsActive(gen)) action("")
                }
            }
        }, delayMs)
    }

    /** (x비율, 아래에서부터 kTop .. kBottom) 사각형을 화면 픽셀 [x0,y0,x1,y1] 로 */
    private fun faRect(x0: Double, kTop: Double, x1: Double, kBottom: Double): IntArray {
        val w = screenW.toDouble()
        val h = screenH.toDouble()
        return intArrayOf(
            (x0 * w).toInt(),
            (h - kTop * w).toInt(),
            (x1 * w).toInt(),
            (h - kBottom * w).toInt()
        )
    }

    /** 화면 전체(위 0.19W ~ 아래 0.025W)를 OCR 해서 faOnProbe 로 보낸다. */
    private fun faFullProbe(gen: Int, delayMs: Long, state: FaState) {
        if (!faIsActive(gen)) return
        faState = state
        val w = screenW
        val h = screenH
        if (w <= 0 || h <= 0) {
            faFinish("화면 크기 없음")
            return
        }
        val x0 = (FA_PROBE_X0 * w).toInt()
        val x1 = (FA_PROBE_X1 * w).toInt()
        val y0 = (FA_PROBE_Y0 * w).toInt()
        val y1 = (h - FA_PROBE_FROM_BOTTOM * w).toInt()
        // v7.1: 전체 판별 프로브는 펼친 오버레이를 캡처 동안만 숨긴다 (패널 글자 오인 방지)
        faProbeRegion(gen, delayMs, x0, y0, x1, y1, 1, true) { text ->
            if (!faIsActive(gen)) return@faProbeRegion
            faOnProbe(gen, text)
        }
    }

    private fun faOnProbe(gen: Int, text: String) {
        if (!faIsActive(gen)) return
        val screen = CrumbsBotEngine.classifyScreen(text)
        diag("FA", "판별 " + faState + " → " + screen + " · " + faOcrInfo() + " · ocr=" + CrumbsBotEngine.sanitizeDiagSnippet(text))
        when (faState) {
            FaState.MAP_START -> faOnMapStart(gen, text, screen)
            FaState.SLOT_AFTER_TAP -> faOnSlotAfterTap(gen, text, screen)
            FaState.UNLOCK_OPEN -> faOnUnlockOpen(gen, text, screen)
            FaState.PANEL_AFTER_UNLOCK -> faOnPanelAfterUnlock(gen, text, screen)
            FaState.PANEL_AFTER_COLLECT -> faOnPanelAfterCollect(gen, text, screen)
            FaState.PANEL_CLOSE_WAIT -> faOnPanelCloseWait(gen, text, screen)
            FaState.UTIL_AFTER_REFRESH -> faOnUtilAfterRefresh(gen, text, screen)
            FaState.UTIL_AUTO_MODAL -> faOnUtilAutoModal(gen, text, screen)
            FaState.UTIL_SCOUT_SENT -> faOnUtilScoutSent(gen, text, screen)
            FaState.UTIL_SCOUT_CLOSED -> faOnUtilScoutClosed(gen, text, screen)
            FaState.ATTACK_SCAN -> faOnAttackScan(gen, text, screen)
            FaState.CAND_CONTINUE -> faOnCandContinue(gen, text, screen)
            FaState.PREP_WAIT -> faOnPrepWait(gen, text, screen)
            FaState.HIRE_OPEN -> faOnHireOpen(gen, text, screen)
            FaState.HIRE_TICK -> faOnHireTick(gen, text, screen)
            FaState.HIRE_CLOSED -> faOnHireClosed(gen, text, screen)
            FaState.BATTLE_WAIT -> faOnBattleWait(gen, text, screen)
            FaState.SUCCESS_WAIT -> faOnSuccessWait(gen, text, screen)
            FaState.SUCCESS_CONFIRM -> faOnSuccessConfirm(gen, text, screen)
            FaState.REWARD_WAIT -> faOnRewardWait(gen, text, screen)
            FaState.DONE_CHECK -> faOnDoneCheck(gen, text, screen)
            FaState.CHAIN_MODAL -> faOnChainModal(gen, text, screen)
            FaState.CHAIN_SENT -> faOnChainSent(gen, text, screen)
            FaState.CHAIN_CLOSED -> faOnChainClosed(gen, text, screen)
            FaState.CHAIN_TAP_WAIT -> faOnChainTapWait(gen, text, screen)
            FaState.CHAIN_CONTINUE -> faOnChainContinue(gen, text, screen)
            else -> faFinish("알 수 없는 상태")
        }
    }

    private fun faLooksLikeMapHud(text: String): Boolean =
        CrumbsBotEngine.containsAny(
            text, "정찰현황", "갱신가능", "Auto", "가방", "미션",
            "내점령", "랜드마크", "사무실", "교환소", "의뢰지도",
            // v7.5: 접힌 오버레이 알약에 제목이 가려도 지역 이름(3급지 여유…)으로 지도임을 안다
            "급지", "여유"
        )

    private fun faIsCloseableScreen(screen: CrumbsBotEngine.Screen): Boolean = when (screen) {
        CrumbsBotEngine.Screen.LOCKED_PANEL,
        CrumbsBotEngine.Screen.PORTAL_PANEL,
        CrumbsBotEngine.Screen.UNLOCK_POPUP,
        CrumbsBotEngine.Screen.COLLECT_POPUP,
        CrumbsBotEngine.Screen.REWARD_POPUP,
        CrumbsBotEngine.Screen.PREP,
        CrumbsBotEngine.Screen.HIRE,
        CrumbsBotEngine.Screen.SUCCESS_PANEL,
        CrumbsBotEngine.Screen.CONFIRM_POPUP,
        CrumbsBotEngine.Screen.AUTO_MODAL -> true
        else -> false
    }

    /** 아래 가운데 주황 X(닫기)를 탭한 뒤 지정한 상태로 전체 화면을 다시 본다. */
    private fun faCloseXThen(gen: Int, delayMs: Long, state: FaState) {
        if (!faTapBottomClose(gen, "닫고 → " + state)) return
        faFullProbe(gen, delayMs, state)
    }

    /** X 로 닫고 잠깐 뒤 그 메시지로 바퀴를 끝낸다. */
    private fun faCloseXThenFinish(gen: Int, message: String) {
        if (!faIsActive(gen)) return
        if (!faTapBottomClose(gen, "닫고 종료: " + message)) return
        faPost(gen, FA_AFTER_CLOSE_MS) { faFinish(message) }
    }

    // ---- ① 의뢰 지도 시작 / 내 포탈 4곳 수거 ----

    private fun faOnMapStart(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        // v7.5: 지도로 넘어가는 순간 알바 포스터 등 아르바이트 화면이 열려 있으면 아르바이트 자동화로 이관
        val ptScreen = PartTimeBotEngine.classifyScreen(text)
        if (isPartTimeFlowScreen(ptScreen)) {
            faHandoverToPartTime(gen, ptScreen.name, text)
            return
        }
        when (screen) {
            CrumbsBotEngine.Screen.MAP -> {
                faRetries = 0
                faBeginSlots(gen)
            }
            CrumbsBotEngine.Screen.OTHER -> {
                if (faRetries < 2) {
                    faRetries++
                    faFullProbe(gen, 800, FaState.MAP_START)
                } else {
                    faRetries = 0
                    Log.w(TAG, "MAP not matched, ocr=" + CrumbsBotEngine.flatten(text).take(24))
                    diag("FA", "의뢰 지도 미인식 · ocr=" + CrumbsBotEngine.sanitizeDiagSnippet(text))
                    faFinish("의뢰 지도 미인식 · 오버레이 치우고 재시도")
                }
            }
            else -> faRecover(gen, text, screen)
        }
    }

    /** 앞선 실행에서 열린 패널/팝업이 남아 있으면 X 로 닫고 지도를 찾는다. */
    private fun faRecover(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        if (screen == CrumbsBotEngine.Screen.BATTLE_RESULT) {
            val pt = AutoMoveAccessibilityService.advancePoint(screenW.toFloat(), screenH.toFloat())
            if (!faTapPoint(pt, gen)) return
            faRetries++
            if (faRetries > 4) {
                faRetries = 0
                faFinish("보스/전투 화면을 넘기지 못했어요")
                return
            }
            faFullProbe(gen, 1300, FaState.MAP_START)
            return
        }
        if (faIsCloseableScreen(screen)) {
            if (faRetries >= 4) {
                faRetries = 0
                faFinish("열린 화면을 닫지 못했어요")
                return
            }
            faRetries++
            faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.MAP_START)
            return
        }
        if (faRetries < 2) {
            faRetries++
            faFullProbe(gen, 900, FaState.MAP_START)
        } else {
            faRetries = 0
            Log.w(TAG, "MAP not matched (recover), ocr=" + CrumbsBotEngine.flatten(text).take(24))
            diag("FA", "복구 실패 · 의뢰 지도 미인식 · ocr=" + CrumbsBotEngine.sanitizeDiagSnippet(text))
            faFinish("의뢰 지도 미인식 · 오버레이 치우고 재시도")
        }
    }

    private fun faBeginSlots(gen: Int) {
        if (!faIsActive(gen)) return
        faSlot = 1
        faRetries = 0
        faSetStatus("내 포탈 수거 시작 (돈 아이콘 1회)")
        faTapSlotNow(gen)
    }

    /**
     * v7.5: 내 점령 포탈은 4칸을 차례로 누를 필요가 없다 — 돈 아이콘 1회 탭으로 일괄 수거.
     *  · 지도 아래 4슬롯 줄에서 초록 지폐·금색 동전(돈 아이콘) 픽셀이 먼저 보이는 슬롯(보통 1번)의 돈뭉치 중심을 1회 탭
     *  · 돈 아이콘을 못 찾으면 1번 슬롯 중심을 1회 탭
     */
    private fun faTapSlotNow(gen: Int) {
        if (!faIsActive(gen)) return
        val worker = workerHandler
        if (worker == null) {
            faTapSlotAt(1, gen, null)
            return
        }
        val w = screenW
        val h = screenH
        if (w <= 0 || h <= 0) {
            faFinish("화면 크기 없음")
            return
        }
        worker.post {
            var found: MoneyPoint? = null
            var image: Image? = null
            for (attempt in 0 until 8) {
                if (!running) break
                image = try {
                    imageReader?.acquireLatestImage()
                } catch (t: Throwable) {
                    Log.w(TAG, "fa money acquire failed", t)
                    null
                }
                if (image != null) break
                try {
                    Thread.sleep(100L)
                } catch (_: InterruptedException) {
                    break
                }
            }
            val img = image
            if (img != null) {
                try {
                    found = scanMoneySlot(img)
                } catch (t: Throwable) {
                    Log.w(TAG, "fa money scan failed", t)
                } finally {
                    try {
                        img.close()
                    } catch (_: Throwable) {
                    }
                }
            }
            mainHandler.post {
                if (!faIsActive(gen)) return@post
                val m = found
                if (m != null) {
                    faTapSlotAt(m.slot, gen, m)
                } else {
                    faTapSlotAt(1, gen, null)
                }
            }
        }
    }

    /** v7.5: 돈 아이콘 좌표(또는 1번 슬롯)를 딱 1번 탭하고 수거 결과(SLOT_AFTER_TAP)를 본다. */
    private fun faTapSlotAt(slot: Int, gen: Int, found: MoneyPoint?) {
        if (!faIsActive(gen)) return
        faSlot = slot
        if (found != null) {
            Log.i(TAG, "full auto: tap money icon slot " + found.slot + " (" + found.cx + "," + found.cy + ") px=" + found.px)
            diag("FA", "돈 아이콘 1회 탭: 슬롯 " + found.slot + " (" + found.cx + "," + found.cy + ") · 픽셀 " + found.px + " → 일괄 수거")
            if (!AutoMoveAccessibilityService.tap(found.cx.toFloat(), found.cy.toFloat())) {
                faFinish(getString(R.string.crumbs_tap_failed))
                return
            }
        } else {
            val pt = AutoMoveAccessibilityService.crumbsSlotPoint(slot, screenW.toFloat(), screenH.toFloat())
            if (!faTapPoint(pt, gen)) return
            Log.i(TAG, "full auto: tap slot " + slot + " (돈 아이콘 미감지 폴백) (" + pt.x + "," + pt.y + ")")
            diag("FA", "돈 아이콘 미감지 → " + slot + "번 슬롯 1회 탭 (" + pt.x.toInt() + "," + pt.y.toInt() + ")")
        }
        // v7.8: OCR 로 화면을 확인하지 않고 바로 [돈 → 1.2초 → 보상 받기 → 1.2초 → 6시 X] 터치 사이클을 돌린다.
        //   LD플레이어에서 SLOT_AFTER_TAP · PANEL_AFTER_COLLECT · PANEL_CLOSE_WAIT OCR 에만 30초 이상 걸리던 병목 제거.
        faPost(gen, CRUMBS_CLAIM_SETTLE_MS) { faBlindCollectClaim(gen) }
    }

    /** v7.8: FA 수거 — 돈 아이콘 탭 뒤 1.2초. 픽셀로 패널을 확인하고 보상 받기 탭 (OCR 없음). */
    private fun faBlindCollectClaim(gen: Int) {
        if (!faIsActive(gen)) return
        captureCrumbsMapState { state ->
            if (!faIsActive(gen)) return@captureCrumbsMapState
            if (state == CRUMBS_STATE_MAP) {
                diag("FA", "수거: 돈 아이콘 탭 뒤 지도 그대로(열린 패널 없음) → 보상 받기·6시 X 생략하고 갱신/정찰 확인")
                faRetries = 0
                faAfterSlots(gen)
                return@captureCrumbsMapState
            }
            val pt = AutoMoveAccessibilityService.portalActionPoint(screenW.toFloat(), screenH.toFloat())
            diag("FA", "수거: 보상 받기 탭 (" + pt.x + "," + pt.y + ") · 패널 열림(픽셀)")
            if (!faTapPoint(pt, gen)) return@captureCrumbsMapState
            cntCollected++
            faSetStatus("보상 받기 탭 · 6시 X 닫기")
            faPost(gen, CRUMBS_CLAIM_TAP_GAP_MS) { faBlindCollectClose(gen) }
        }
    }

    /** v7.8: FA 수거 — 보상(+60)이 뚰 뒤 6시 X 로 닫는다 (OCR 없음). */
    private fun faBlindCollectClose(gen: Int) {
        if (!faIsActive(gen)) return
        if (!faTapBottomClose(gen, "수거: 보상 받기 뒤 6시 X")) return
        faPost(gen, CRUMBS_CLOSE_RETRY_MS) { faBlindCollectCloseCheck(gen) }
    }

    /** v7.8: FA 수거 — 6시 X 뒤 0.8초. 픽셀로 아직 패널/팝업이 남았으면 6시 X 를 한 번 더 누른다. */
    private fun faBlindCollectCloseCheck(gen: Int) {
        if (!faIsActive(gen)) return
        captureCrumbsMapState { state ->
            if (!faIsActive(gen)) return@captureCrumbsMapState
            if (state == CRUMBS_STATE_PANEL) {
                if (!faTapBottomClose(gen, "수거: 6시 X 한 번 더 (팝업/패널 남음)")) return@captureCrumbsMapState
                faPost(gen, CRUMBS_AFTER_CLOSE_MS) {
                    if (!faIsActive(gen)) return@faPost
                    diag("FA", "수거 완료: 돈→받기→6시 X 두 번 (수거 " + cntCollected + "곳) · 갱신/정찰 확인")
                    faRetries = 0
                    faAfterSlots(gen)
                }
            } else {
                diag("FA", "수거 완료: 돈→받기→6시 X (수거 " + cntCollected + "곳 · 지도 확인)")
                faRetries = 0
                faAfterSlots(gen)
            }
        }
    }

    /** v7.5: 슬롯 1곳(돈 아이콘) 처리 후 다른 슬롯으로 넘기지 않고 바로 수거 완료 → 갱신/정찰 확인으로 간다. */
    private fun faNextSlot(gen: Int, delayMs: Long) {
        if (!faIsActive(gen)) return
        faRetries = 0
        faPost(gen, delayMs) { faAfterSlots(gen) }
    }

    /**
     * v7.5: 지도 아래 내 포탈 4슬롯 줄(k = H − 0.35W .. H − 0.25W)에서
     * 돈 아이콘(초록 지폐 + 금색 동전) 픽셀이 먼저 보이는 슬롯을 찾는다 (작업 스레드).
     *  - 실기기 955×2048 실측(1000325890 · 1000325898): 지폐·동전 픽셀 886 / 89개 — 1번 슬롯 위 돈뭉치
     *  - 어느 슬롯도 기준(moneyMinPixels) 미만이면 null → 호출 쪽이 1번 슬롯으로 폴백
     */
    private fun scanMoneySlot(image: Image): MoneyPoint? {
        val w = image.width
        val h = image.height
        if (w <= 0 || h <= 0) return null
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        if (pixelStride != 4) return null
        val limit = buffer.limit()
        val y0 = (h - MONEY_BAND_K_TOP * w).toInt().coerceIn(0, h - 1)
        val y1 = (h - MONEY_BAND_K_BOTTOM * w).toInt().coerceIn(y0 + 1, h)
        val minPx = CrumbsBotEngine.moneyMinPixels(w)
        for (i in 0 until 4) {
            val x0 = (MONEY_BAND_X0[i] * w).toInt().coerceIn(0, w - 1)
            val x1 = (MONEY_BAND_X1[i] * w).toInt().coerceIn(x0 + 1, w)
            var count = 0
            var sumX = 0L
            var sumY = 0L
            var y = y0
            while (y < y1) {
                val row = y * rowStride
                var x = x0
                while (x < x1) {
                    val idx = row + x * 4
                    if (idx + 3 < limit) {
                        val r = buffer.get(idx).toInt() and 0xFF
                        val g = buffer.get(idx + 1).toInt() and 0xFF
                        val b = buffer.get(idx + 2).toInt() and 0xFF
                        if (CrumbsBotEngine.isMoneyBankPixel(r, g, b) || CrumbsBotEngine.isMoneyGoldPixel(r, g, b)) {
                            count++
                            sumX += x
                            sumY += y
                        }
                    }
                    x++
                }
                y++
            }
            if (count >= minPx) {
                return MoneyPoint(i + 1, (sumX / count).toInt(), (sumY / count).toInt(), count)
            }
        }
        return null
    }

    /** X 를 눌러 팝업/패널을 닫은 뒤, 정말 지도로 돌아왔는지 확인하고 수거 완료로 간다. */
    private fun faCloseXThenNextSlot(gen: Int) {
        if (!faTapBottomClose(gen, "팝업/패널 닫고 지도 확인")) return
        faRetries = 0
        faFullProbe(gen, FA_AFTER_CLOSE_MS, FaState.PANEL_CLOSE_WAIT)
    }

    private fun faOnSlotAfterTap(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        when (screen) {
            CrumbsBotEngine.Screen.COLLECT_POPUP -> {
                cntCollected++
                faSetStatus("채굴 성공! 수거 (" + cntCollected + "곳)")
                faCloseXThenNextSlot(gen)
            }
            CrumbsBotEngine.Screen.LOCKED_PANEL -> {
                if (Prefs.isCrumbsAutoUnlockEnabled(prefs)) faUnlockStart(gen)
                else faCloseXThenNextSlot(gen)
            }
            CrumbsBotEngine.Screen.PORTAL_PANEL -> faPortalCollectStart(gen)
            CrumbsBotEngine.Screen.REWARD_POPUP -> faCloseXThenNextSlot(gen)
            CrumbsBotEngine.Screen.MAP -> faNextSlot(gen, FA_NEXT_SLOT_MS)
            CrumbsBotEngine.Screen.OTHER -> {
                if (faLooksLikeMapHud(text)) {
                    faNextSlot(gen, FA_NEXT_SLOT_MS)
                } else if (faRetries < 1) {
                    faRetries++
                    faFullProbe(gen, 600, FaState.SLOT_AFTER_TAP)
                } else {
                    faRetries = 0
                    faNextSlot(gen, FA_NEXT_SLOT_MS)
                }
            }
            else -> faCloseXThenNextSlot(gen)
        }
    }

    private fun faOnPanelCloseWait(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        when {
            screen == CrumbsBotEngine.Screen.MAP -> {
                faRetries = 0
                faNextSlot(gen, FA_NEXT_SLOT_MS)
            }
            faIsCloseableScreen(screen) -> {
                if (faRetries < 2) {
                    faRetries++
                    faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.PANEL_CLOSE_WAIT)
                } else if (faRetries < 3) {
                    // v7.8: 6시 X 를 두 번 눌러도 패널이 남아 있으면 같은 자리의 ↩(뒤로) 로 한 번 더 닫는다
                    faRetries++
                    if (!faTapBottomClose(gen, "닫기 재시도 (X 2회 뒤 " + screen + ")", back = true)) return
                    faFullProbe(gen, FA_AFTER_CLOSE_MS, FaState.PANEL_CLOSE_WAIT)
                } else {
                    faRetries = 0
                    faNextSlot(gen, FA_NEXT_SLOT_MS)
                }
            }
            screen == CrumbsBotEngine.Screen.BATTLE_RESULT -> {
                if (faRetries < 2) {
                    faRetries++
                    val pt = AutoMoveAccessibilityService.advancePoint(screenW.toFloat(), screenH.toFloat())
                    if (!faTapPoint(pt, gen)) return
                    faFullProbe(gen, 1200, FaState.PANEL_CLOSE_WAIT)
                } else {
                    faRetries = 0
                    faNextSlot(gen, FA_NEXT_SLOT_MS)
                }
            }
            else -> {
                if (faLooksLikeMapHud(text)) {
                    faRetries = 0
                    faNextSlot(gen, FA_NEXT_SLOT_MS)
                } else if (faRetries < 1) {
                    faRetries++
                    faFullProbe(gen, 600, FaState.PANEL_CLOSE_WAIT)
                } else {
                    faRetries = 0
                    faNextSlot(gen, FA_NEXT_SLOT_MS)
                }
            }
        }
    }

    // ---- ② 봉인 풀기 / 보상 받기 ----

    private fun faUnlockStart(gen: Int) {
        val pt = AutoMoveAccessibilityService.portalActionPoint(screenW.toFloat(), screenH.toFloat())
        if (!faTapPoint(pt, gen)) return
        faUnlockTaps = 0
        faUnlockMiss = 0
        faPercentMiss = 0
        faRetries = 0
        faSetStatus("봉인 풀기 탭")
        faFullProbe(gen, FA_POPUP_SETTLE_MS, FaState.UNLOCK_OPEN)
    }

    private fun faOnUnlockOpen(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        when (screen) {
            CrumbsBotEngine.Screen.UNLOCK_POPUP -> faUnlockTapStep(gen)
            CrumbsBotEngine.Screen.LOCKED_PANEL -> {
                if (faRetries < 1) {
                    faRetries++
                    faUnlockStart(gen)
                } else {
                    faRetries = 0
                    faCloseXThenNextSlot(gen)
                }
            }
            CrumbsBotEngine.Screen.PORTAL_PANEL -> faPortalCollectStart(gen)
            CrumbsBotEngine.Screen.COLLECT_POPUP, CrumbsBotEngine.Screen.REWARD_POPUP -> faCloseXThenNextSlot(gen)
            CrumbsBotEngine.Screen.MAP -> faNextSlot(gen, FA_NEXT_SLOT_MS)
            else -> faCloseXThenNextSlot(gen)
        }
    }

    /** 봉인 해제 팝업의 주황 "봉인 풀기 (20)" 버튼을 한 번 탭하고 % 를 확인한다. */
    private fun faUnlockTapStep(gen: Int) {
        if (!faIsActive(gen)) return
        if (faUnlockTaps >= FA_UNLOCK_MAX_TAPS) {
            faSetStatus("봉인 해제 상한(" + FA_UNLOCK_MAX_TAPS + "회) · 멈춤")
            faCloseXThenNextSlot(gen)
            return
        }
        val pt = AutoMoveAccessibilityService.unlockTapPoint(screenW.toFloat(), screenH.toFloat())
        if (!faTapPoint(pt, gen)) return
        faUnlockTaps++
        faProbeUnlockPercent(gen, FA_UNLOCK_TAP_GAP_MS)
    }

    /** 봉인 해제 팝업 가운데의 남은 게이지 % 글자만 따로 읽는다. */
    private fun faProbeUnlockPercent(gen: Int, delayMs: Long) {
        if (!faIsActive(gen)) return
        faState = FaState.UNLOCK_TICK
        val w = screenW
        val h = screenH
        if (w <= 0 || h <= 0) {
            faFinish("화면 크기 없음")
            return
        }
        val x0 = (FA_UNLOCK_PCT_X0 * w).toInt()
        val x1 = (FA_UNLOCK_PCT_X1 * w).toInt()
        val y0 = (h - FA_UNLOCK_PCT_FROM_BOTTOM_TOP * w).toInt()
        val y1 = (h - FA_UNLOCK_PCT_FROM_BOTTOM_BOTTOM * w).toInt()
        faProbeRegion(gen, delayMs, x0, y0, x1, y1, 2) { text ->
            if (!faIsActive(gen)) return@faProbeRegion
            faOnUnlockTick(gen, text)
        }
    }

    private fun faOnUnlockTick(gen: Int, text: String) {
        if (!faIsActive(gen)) return
        val pct = CrumbsBotEngine.parseUnlockPercent(text)
        if (pct == null) {
            faPercentMiss++
            if (faPercentMiss <= 2) {
                faProbeUnlockPercent(gen, 450)
            } else {
                faPercentMiss = 0
                faRetries = 0
                faFullProbe(gen, 200, FaState.PANEL_AFTER_UNLOCK)
            }
            return
        }
        faPercentMiss = 0
        if (pct <= 0) {
            cntUnlocked++
            faSetStatus("봉인 해제 완료! (" + cntUnlocked + "개)")
            faPost(gen, FA_UNLOCK_DONE_WAIT_MS) { faFullProbe(gen, 0, FaState.PANEL_AFTER_UNLOCK) }
            return
        }
        if (faUnlockTaps >= FA_UNLOCK_MAX_TAPS) {
            faSetStatus("봉인 해제 상한(" + FA_UNLOCK_MAX_TAPS + "회) · 멈춤")
            faCloseXThenNextSlot(gen)
            return
        }
        faUnlockTapStep(gen)
    }

    private fun faOnPanelAfterUnlock(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        when (screen) {
            CrumbsBotEngine.Screen.UNLOCK_POPUP -> {
                if (faRetries < 2) {
                    faRetries++
                    faFullProbe(gen, 700, FaState.PANEL_AFTER_UNLOCK)
                } else {
                    faRetries = 0
                    faCloseXThenNextSlot(gen)
                }
            }
            CrumbsBotEngine.Screen.PORTAL_PANEL -> {
                faRetries = 0
                faPortalCollectStart(gen)
            }
            CrumbsBotEngine.Screen.LOCKED_PANEL -> {
                faRetries = 0
                faCloseXThenNextSlot(gen)
            }
            CrumbsBotEngine.Screen.COLLECT_POPUP, CrumbsBotEngine.Screen.REWARD_POPUP -> {
                faRetries = 0
                faCloseXThenNextSlot(gen)
            }
            CrumbsBotEngine.Screen.MAP -> {
                faRetries = 0
                faNextSlot(gen, FA_NEXT_SLOT_MS)
            }
            CrumbsBotEngine.Screen.OTHER -> {
                if (faRetries < 1) {
                    faRetries++
                    faFullProbe(gen, 700, FaState.PANEL_AFTER_UNLOCK)
                } else {
                    faRetries = 0
                    faNextSlot(gen, FA_NEXT_SLOT_MS)
                }
            }
            else -> {
                faRetries = 0
                faCloseXThenNextSlot(gen)
            }
        }
    }

    private fun faPortalCollectStart(gen: Int) {
        val pt = AutoMoveAccessibilityService.portalActionPoint(screenW.toFloat(), screenH.toFloat())
        if (!faTapPoint(pt, gen)) return
        cntCollected++
        faSetStatus("포탈 보상 받기 (" + cntCollected + "곳)")
        faRetries = 0
        faFullProbe(gen, FA_AFTER_TAP_MS, FaState.PANEL_AFTER_COLLECT)
    }

    private fun faOnPanelAfterCollect(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        when (screen) {
            CrumbsBotEngine.Screen.COLLECT_POPUP, CrumbsBotEngine.Screen.REWARD_POPUP -> {
                // v7.8: 보상 받은 뒤 보상 팝업은 6시 X 로 닫는다 (좌표는 faTapBottomClose 가 로그에 남김)
                faSetStatus("보상 팝업 확인 · 6시 X 닫기")
                faCloseXThenNextSlot(gen)
            }
            CrumbsBotEngine.Screen.PORTAL_PANEL -> {
                // v7.8: "보상 받기" 뒤 "+60" 보상이 뜨고 포탈 상세 패널이 남으면 6시 X 로 닫는다
                faSetStatus("보상 받기 완료 · 6시 X 닫기")
                faCloseXThenNextSlot(gen)
            }
            CrumbsBotEngine.Screen.MAP -> faNextSlot(gen, FA_NEXT_SLOT_MS)
            CrumbsBotEngine.Screen.OTHER -> {
                if (faLooksLikeMapHud(text)) {
                    faNextSlot(gen, FA_NEXT_SLOT_MS)
                } else if (faRetries < 1) {
                    faRetries++
                    faFullProbe(gen, 600, FaState.PANEL_AFTER_COLLECT)
                } else {
                    faRetries = 0
                    faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.PANEL_CLOSE_WAIT)
                }
            }
            else -> faCloseXThenNextSlot(gen)
        }
    }

    // ---- ③ 12시간 새로고침 · 자동 정찰 ----

    private fun faAfterSlots(gen: Int) {
        if (!faIsActive(gen)) return
        faSetStatus("수거 완료 · 갱신/정찰 확인")
        faProbeMapUtil(gen, 250)
    }

    private fun faProbeMapUtil(gen: Int, delayMs: Long) {
        if (!faIsActive(gen)) return
        faState = FaState.UTIL_START
        val w = screenW
        val h = screenH
        if (w <= 0 || h <= 0) {
            faFinish("화면 크기 없음")
            return
        }
        val mub = mapUtilBox(w, h)
        faProbeRegion(gen, delayMs, mub[0], mub[1], mub[2], mub[3], 2) { text ->
            if (!faIsActive(gen)) return@faProbeRegion
            faOnMapUtil(gen, text)
        }
    }

    private fun faOnMapUtil(gen: Int, text: String) {
        if (!faIsActive(gen)) return
        val autoRefresh = Prefs.isCrumbsAutoRefreshEnabled(prefs)
        val ready = CrumbsBotEngine.isMapRefreshReady(text)
        val scout = CrumbsBotEngine.parseScoutCount(text)
        diag(
            "FA",
            "지도 util: 새로고침가능=" + ready + " 정찰=" + (scout ?: "?") + "/" + CRUMBS_MAX_SLOTS +
                " auto=" + autoRefresh + " tried=" + faRefreshTried + "/" + faScoutTried +
                " · ocr=" + CrumbsBotEngine.sanitizeDiagSnippet(text, 32)
        )
        if (autoRefresh && ready && !faRefreshTried) {
            faRefreshTried = true
            val pt = AutoMoveAccessibilityService.crumbsRefreshPoint(screenW.toFloat(), screenH.toFloat())
            if (!faTapPoint(pt, gen)) return
            faSetStatus("지도 새로고침 탭")
            faRetries = 0
            faFullProbe(gen, 1300, FaState.UTIL_AFTER_REFRESH)
            return
        }
        if (autoRefresh && scout != null && scout < CRUMBS_MAX_SLOTS && !faScoutTried) {
            faScoutTried = true
            val pt = AutoMoveAccessibilityService.crumbsAutoPoint(screenW.toFloat(), screenH.toFloat())
            if (!faTapPoint(pt, gen)) return
            faSetStatus("자동 정찰 설정 열기 (정찰 " + scout + "/" + CRUMBS_MAX_SLOTS + ")")
            faRetries = 0
            faFullProbe(gen, 1000, FaState.UTIL_AUTO_MODAL)
            return
        }
        faAttackScanStart(gen)
    }

    private fun faOnUtilAfterRefresh(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        when {
            screen == CrumbsBotEngine.Screen.MAP -> {
                faRetries = 0
                faProbeMapUtil(gen, 250)
            }
            screen == CrumbsBotEngine.Screen.OTHER -> {
                if (faRetries < 2) {
                    faRetries++
                    faFullProbe(gen, 900, FaState.UTIL_AFTER_REFRESH)
                } else {
                    faRetries = 0
                    faProbeMapUtil(gen, 200)
                }
            }
            faIsCloseableScreen(screen) && screen != CrumbsBotEngine.Screen.CONFIRM_POPUP -> {
                // v7.2: 봉인/포탈/보상 패널이 열려 있으면 아래 확인 버튼이 아니라 X(뒤로가기)로 닫고 지도 확인
                if (faRetries < 3) {
                    faRetries++
                    diag("FA", "새로고침 확인 중 패널 " + screen + " 열림 → X로 닫고 다시 확인")
                    faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.UTIL_AFTER_REFRESH)
                } else {
                    faRetries = 0
                    faProbeMapUtil(gen, 200)
                }
            }
            else -> {
                // 새로고침 확인 팝업이면 아래 주황 확인 버튼을 탭한다 (지도가 아니면 그대로 진행)
                if (faRetries < 2) {
                    faRetries++
                    val pt = AutoMoveAccessibilityService.confirmPoint(screenW.toFloat(), screenH.toFloat())
                    if (!faTapPoint(pt, gen)) return
                    faFullProbe(gen, 1200, FaState.UTIL_AFTER_REFRESH)
                } else {
                    faRetries = 0
                    faProbeMapUtil(gen, 200)
                }
            }
        }
    }

    private fun faOnUtilAutoModal(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        when {
            screen == CrumbsBotEngine.Screen.AUTO_MODAL -> {
                // v7.8: "모든 정찰 슬롯이 사용중입니다" 면 보내기를 눌러도 소용없다 → 6시 X 로 닫는다
                if (CrumbsBotEngine.isAutoModalScoutBusy(text)) {
                    diag("FA", "자동 진행 설정: 모든 정찰 슬롯 사용중 → 보내지 않고 6시 X 닫기")
                    faSetStatus("정찰 슬롯 사용중 · 6시 X 닫기")
                    faRetries = 0
                    faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.UTIL_SCOUT_CLOSED)
                    return
                }
                val pt = AutoMoveAccessibilityService.scoutSendPoint(screenW.toFloat(), screenH.toFloat())
                if (!faTapPoint(pt, gen)) return
                faRetries = 0
                faSetStatus("아르바이트 정찰 일괄 보내기 탭")
                faFullProbe(gen, 1300, FaState.UTIL_SCOUT_SENT)
            }
            screen == CrumbsBotEngine.Screen.MAP -> {
                faRetries = 0
                faProbeMapUtil(gen, 200)
            }
            faIsCloseableScreen(screen) -> {
                faRetries = 0
                faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.UTIL_SCOUT_CLOSED)
            }
            else -> {
                if (faRetries < 1) {
                    faRetries++
                    faFullProbe(gen, 700, FaState.UTIL_AUTO_MODAL)
                } else {
                    faRetries = 0
                    faProbeMapUtil(gen, 200)
                }
            }
        }
    }

    private fun faOnUtilScoutSent(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        when (screen) {
            CrumbsBotEngine.Screen.AUTO_MODAL -> {
                // 정찰을 보낸 뒤 모달이 그대로면 X 로 닫는다
                if (faRetries < 2) {
                    faRetries++
                    faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.UTIL_SCOUT_CLOSED)
                } else {
                    faRetries = 0
                    faAttackScanStart(gen)
                }
            }
            CrumbsBotEngine.Screen.MAP -> {
                faRetries = 0
                faProbeMapUtil(gen, 200)
            }
            CrumbsBotEngine.Screen.OTHER -> {
                if (faRetries < 2) {
                    faRetries++
                    faFullProbe(gen, 800, FaState.UTIL_SCOUT_SENT)
                } else {
                    faRetries = 0
                    faAttackScanStart(gen)
                }
            }
            else -> {
                if (faIsCloseableScreen(screen) && faRetries < 2) {
                    faRetries++
                    faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.UTIL_SCOUT_CLOSED)
                } else {
                    faRetries = 0
                    faAttackScanStart(gen)
                }
            }
        }
    }

    private fun faOnUtilScoutClosed(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        when {
            screen == CrumbsBotEngine.Screen.MAP || screen == CrumbsBotEngine.Screen.OTHER -> {
                if (screen == CrumbsBotEngine.Screen.OTHER && !faLooksLikeMapHud(text) && faRetries < 1) {
                    faRetries++
                    faFullProbe(gen, 500, FaState.UTIL_SCOUT_CLOSED)
                } else {
                    faRetries = 0
                    faProbeMapUtil(gen, 200)
                }
            }
            else -> {
                if (faIsCloseableScreen(screen) && faRetries < 1) {
                    faRetries++
                    faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.UTIL_SCOUT_CLOSED)
                } else {
                    faRetries = 0
                    faAttackScanStart(gen)
                }
            }
        }
    }

    // ---- ④ 공격 가능 배지 스캔 → 공격 준비 패널 ----

    private fun faAttackScanStart(gen: Int) {
        if (!faIsActive(gen)) return
        if (System.currentTimeMillis() < faAttackPausedUntil) {
            faFinish("공격 티켓 없음 · 잠시 대기")
            return
        }
        if (faAttacksThisPass >= FA_MAX_ATTACKS_PER_PASS) {
            faFinish("한 바퀴 공격 상한(" + FA_MAX_ATTACKS_PER_PASS + "회) 도달")
            return
        }
        faSetStatus("공격 가능한 포탈 찾는 중")
        faFullProbe(gen, 0, FaState.ATTACK_SCAN)
    }

    private fun faOnAttackScan(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        // v7.5: 알바 화면(POSTER 등)이 백지처럼 잡혔으면 아르바이트 자동화로 넘긴다
        val ptScreen = PartTimeBotEngine.classifyScreen(text)
        if (isPartTimeFlowScreen(ptScreen)) {
            faHandoverToPartTime(gen, ptScreen.name, text)
            return
        }
        when (screen) {
            CrumbsBotEngine.Screen.MAP -> {
                faRetries = 0
                faScanBadges(gen)
            }
            CrumbsBotEngine.Screen.OTHER -> {
                if (faRetries < 2) {
                    faRetries++
                    faFullProbe(gen, 700, FaState.ATTACK_SCAN)
                } else {
                    faRetries = 0
                    faFinish("지도를 확인할 수 없어요")
                }
            }
            CrumbsBotEngine.Screen.BATTLE_RESULT -> {
                faRetries++
                if (faRetries > 4) {
                    faRetries = 0
                    faFinish("전투 화면을 넘기지 못했어요")
                    return
                }
                val pt = AutoMoveAccessibilityService.advancePoint(screenW.toFloat(), screenH.toFloat())
                if (!faTapPoint(pt, gen)) return
                faFullProbe(gen, 1300, FaState.ATTACK_SCAN)
            }
            else -> {
                if (faRetries < 4) {
                    faRetries++
                    faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.ATTACK_SCAN)
                } else {
                    faRetries = 0
                    faFinish("열린 화면을 닫지 못했어요")
                }
            }
        }
    }

    /** 지도 화면을 캡처해서 "공격 가능!" 주황 배지 후보(색·모양)를 찾고, 배지 글자는 OCR 로 확인한다. */
    private fun faScanBadges(gen: Int) {
        if (!faIsActive(gen)) return
        val worker = workerHandler
        if (worker == null) {
            faFinish("캡처 준비 안 됨")
            return
        }
        val w = screenW
        val h = screenH
        if (w <= 0 || h <= 0) {
            faFinish("화면 크기 없음")
            return
        }
        faSetStatus("공격 가능 배지 스캔")
        faScoutQueue.clear()
        worker.post {
            val found = ArrayList<FaBadge>()
            var image: Image? = null
            for (attempt in 0 until 8) {
                if (!running) break
                image = try {
                    imageReader?.acquireLatestImage()
                } catch (t: Throwable) {
                    Log.w(TAG, "fa badge acquire failed", t)
                    null
                }
                if (image != null) break
                try {
                    Thread.sleep(100L)
                } catch (_: InterruptedException) {
                    break
                }
            }
            val img = image
            if (img != null) {
                try {
                    found.addAll(scanBadgeCandidates(img))
                } catch (t: Throwable) {
                    Log.w(TAG, "fa badge scan failed", t)
                } finally {
                    try {
                        img.close()
                    } catch (_: Throwable) {
                    }
                }
            }
            mainHandler.post {
                if (!faIsActive(gen)) {
                    for (b in found) {
                        try {
                            b.bitmap?.recycle()
                        } catch (_: Throwable) {
                        }
                    }
                    return@post
                }
                faCandidates = found
                faCandIndex = 0
                if (found.isEmpty()) {
                    diag("FA", "공격 가능한 포탈 없음 · 후보 0개 (" + faScanSummary + ")")
                    faFinishOrChain(gen)
                    return@post
                }
                diag("FA", "배지 후보 " + found.size + "개 확인 시작 (" + faScanSummary + ")")
                faTryNextCandidate(gen)
            }
        }
    }

    /**
     * ImageReader 의 RGBA_8888 버퍼에서 지도 영역만 훑어 "공격 가능!" 배지 후보를 찾는다 (작업 스레드).
     *  1) 주황·금색 채움 픽셀 → 연결된 덩어리
     *  2) 크기·가로세로 비율·채움 비율 → 배지 모양만
     *  3) 크림색 글자 픽셀 비율 → 글자가 들어 있는 배지(빈 막대 제외)
     * 후보마다 배지 부분만 잘라 4배로 키운 비트맵을 함께 돌려준다 (글자 OCR 용).
     *
     * v7.2 (실기기 S23 Ultra 955×2048 스크린샷 실측):
     *  - 셀을 1/320W 로 더 잘게 나누고, 상자를 셀 경계가 아니라 실제 주황 픽셀의 최소·최대 좌표로 다시 좁힌다.
     *    (v7.1: 셀 1/240W 경계에 맞추느라 45×21 배지가 48×24 로 부풀어 채움 0.476→0.392 로 떨어져 탈락)
     *  - 채움 기준을 0.40→0.30(CrumbsBotEngine.BADGE_MIN_FILL) 으로 낮춘다. 흰 글자가 빽빽한 "공격 가능!" 배지도 통과.
     *  - 2px 간격으로 훑어 작은 배지도 놓치지 않는다. 스캔 영역은 FA_BADGE_Y0 0.45W 부터(위쪽 포탈 배지 포함).
     *  - 덩어리 수·주황 픽셀 수·통과/탈락 사유를 진단 로그에 남긴다.
     */
    /**
     * v7.6: 배지 후보 바로 위 핀 영역을 훑어 [채도 높은 노랑 비율, 어두운 프레임 비율] 을 돌려준다.
     *  - 영역: 후보 상자 x 좌우 0.02W 여유 · 위로 0.075W ~ 0.004W 위 (실측 1000325850·5854·5737·5890·5898)
     *  - 노랑: H 50~70° · S>=0.55 · V>=0.75 (노란 곰젤리·보석) / 어둡게: V<=0.42 (남의 프사 검은 초상화 프레임)
     */
    private fun measurePinRatios(
        buffer: ByteBuffer, rowStride: Int, limit: Int, w: Int, h: Int,
        bx0: Int, by0: Int, bx1: Int, by1: Int
    ): DoubleArray {
        val pad = (0.02 * w).toInt()
        val gx0 = (bx0 - pad).coerceAtLeast(0)
        val gx1 = (bx1 + pad).coerceAtMost(w)
        val gy0 = (by0 - (0.075 * w).toInt()).coerceAtLeast(0)
        val gy1 = (by0 - (0.004 * w).toInt()).coerceAtMost(h)
        if (gx1 - gx0 < 4 || gy1 - gy0 < 4) return doubleArrayOf(0.0, 1.0)
        var total = 0
        var lemon = 0
        var dark = 0
        val step = 2
        var yy = gy0
        while (yy < gy1) {
            val row = yy * rowStride
            var xx = gx0
            while (xx < gx1) {
                val idx = row + xx * 4
                if (idx + 3 < limit) {
                    val r = buffer.get(idx).toInt() and 0xFF
                    val g = buffer.get(idx + 1).toInt() and 0xFF
                    val b = buffer.get(idx + 2).toInt() and 0xFF
                    total++
                    val mx = maxOf(r, g, b)
                    val mn = minOf(r, g, b)
                    val v = mx / 255.0
                    val d = (mx - mn).toDouble()
                    val s = if (mx == 0) 0.0 else d / mx
                    if (v <= CrumbsBotEngine.OWN_PIN_DARK_MAX_V) {
                        dark++
                    } else if (d > 0.0 && s >= CrumbsBotEngine.OWN_PIN_MIN_S && v >= CrumbsBotEngine.OWN_PIN_MIN_V) {
                        var hue = when (mx) {
                            r -> ((g - b) / d).let { if (it < 0) it + 6.0 else it }
                            g -> (b - r) / d + 2.0
                            else -> (r - g) / d + 4.0
                        }
                        hue *= 60.0
                        if (hue >= CrumbsBotEngine.OWN_PIN_HUE_MIN && hue <= CrumbsBotEngine.OWN_PIN_HUE_MAX) lemon++
                    }
                }
                xx += step
            }
            yy += step
        }
        if (total <= 0) return doubleArrayOf(0.0, 1.0)
        return doubleArrayOf(lemon.toDouble() / total, dark.toDouble() / total)
    }

    private fun scanBadgeCandidates(image: Image, diagTag: String = "FA"): List<FaBadge> {
        val w = image.width
        val h = image.height
        if (w <= 0 || h <= 0) return emptyList()
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        if (pixelStride != 4) return emptyList()
        val limit = buffer.limit()

        val yStart = (FA_BADGE_Y0 * w).toInt().coerceIn(0, h - 1)
        val yEnd = (FA_BADGE_Y1 * w).toInt().coerceIn(yStart + 1, h)
        val cell = (w / 320).coerceAtLeast(2)
        val gw = (w + cell - 1) / cell
        val gh = (yEnd - yStart + cell - 1) / cell
        if (gw <= 0 || gh <= 0) return emptyList()
        val grid = BooleanArray(gw * gh)
        var orangePx = 0
        val step = 2

        var y = yStart
        while (y < yEnd) {
            val row = y * rowStride
            var x = 0
            while (x < w) {
                val idx = row + x * 4
                if (idx + 3 < limit) {
                    val r = buffer.get(idx).toInt() and 0xFF
                    val g = buffer.get(idx + 1).toInt() and 0xFF
                    val b = buffer.get(idx + 2).toInt() and 0xFF
                    if (r >= 200 && g >= 120 && g <= 215 && b <= 95 && (r - b) >= 120) {
                        orangePx++
                        val gx = x / cell
                        val gy = (y - yStart) / cell
                        if (gx < gw && gy < gh) grid[gy * gw + gx] = true
                    }
                }
                x += step
            }
            y += step
        }

        // v7.4: 가로 1×3 열림(erode → dilate) — 지도의 노란 경로선(1칸 폭)이 배지에 붙어 덩어리가 커지던 문제를 끊는다.
        //   (1000325890 아래쪽 갈색 다이아 알약: 경로선과 붙어 149×263 덩어리로 탈락하던 것)
        //   작은 포탈 배지(가로 44px ≈ 22칸)·큰 알약(110~133px ≈ 55~66칸)은 열림 뒤에도 그대로 남는다.
        val eroded = BooleanArray(gw * gh)
        for (gy in 0 until gh) {
            val row = gy * gw
            for (gx in 1 until gw - 1) {
                if (grid[row + gx - 1] && grid[row + gx] && grid[row + gx + 1]) eroded[row + gx] = true
            }
        }
        val open = BooleanArray(gw * gh)
        for (gy in 0 until gh) {
            val row = gy * gw
            for (gx in 0 until gw) {
                if (eroded[row + gx]) {
                    open[row + gx] = true
                    if (gx > 0) open[row + gx - 1] = true
                    if (gx < gw - 1) open[row + gx + 1] = true
                }
            }
        }

        // 연결된 덩어리 (8방향)
        val seen = BooleanArray(gw * gh)
        val stackIdx = IntArray(gw * gh)
        val compMark = BooleanArray(gw * gh)
        val out = ArrayList<FaBadge>()
        val rejects = LinkedHashMap<String, Int>()
        val notes = ArrayList<String>()
        var blobs = 0
        for (gy in 0 until gh) {
            for (gx in 0 until gw) {
                val startIdx = gy * gw + gx
                if (!open[startIdx] || seen[startIdx]) continue
                var sp = 0
                stackIdx[sp] = startIdx
                sp++
                seen[startIdx] = true
                var minGx = gx
                var maxGx = gx
                var minGy = gy
                var maxGy = gy
                var count = 0
                while (sp > 0) {
                    sp--
                    val cur = stackIdx[sp]
                    val cy = cur / gw
                    val cx = cur % gw
                    count++
                    compMark[cur] = true
                    if (cx < minGx) minGx = cx
                    if (cx > maxGx) maxGx = cx
                    if (cy < minGy) minGy = cy
                    if (cy > maxGy) maxGy = cy
                    for (dy in -1..1) {
                        for (dx in -1..1) {
                            val ny = cy + dy
                            val nx = cx + dx
                            if (ny < 0 || ny >= gh || nx < 0 || nx >= gw) continue
                            val ni = ny * gw + nx
                            if (open[ni] && !seen[ni]) {
                                seen[ni] = true
                                if (sp < stackIdx.size) {
                                    stackIdx[sp] = ni
                                    sp++
                                }
                            }
                        }
                    }
                }
                if (count < 4) {
                    for (i in 0 until gw * gh) if (compMark[i]) compMark[i] = false
                    continue
                }
                blobs++
                val bx0 = minGx * cell
                val bx1 = minOf(w, (maxGx + 1) * cell)
                val by0 = yStart + minGy * cell
                val by1 = minOf(yEnd, yStart + (maxGy + 1) * cell)
                if (bx1 <= bx0 || by1 <= by0) {
                    for (i in 0 until gw * gh) if (compMark[i]) compMark[i] = false
                    continue
                }
                // v7.2: 셀 경계 대신 실제 주황 픽셀의 최소·최대 좌표로 상자를 좁힌다
                // v7.4: 열림 계산으로 끊긴 경로선 픽셀이 다시 들어오지 않게, 이 덩어리의 칸(compMark) 안 픽셀만 센다
                var rx0 = Int.MAX_VALUE
                var ry0 = Int.MAX_VALUE
                var rx1 = -1
                var ry1 = -1
                var yy = by0
                while (yy < by1) {
                    val row = yy * rowStride
                    val cgy = (yy - yStart) / cell
                    var xx = bx0
                    while (xx < bx1) {
                        val idx = row + xx * 4
                        if (idx + 3 < limit && compMark[cgy * gw + xx / cell]) {
                            val r = buffer.get(idx).toInt() and 0xFF
                            val g = buffer.get(idx + 1).toInt() and 0xFF
                            val b = buffer.get(idx + 2).toInt() and 0xFF
                            if (r >= 200 && g >= 120 && g <= 215 && b <= 95 && (r - b) >= 120) {
                                if (xx < rx0) rx0 = xx
                                if (xx > rx1) rx1 = xx
                                if (yy < ry0) ry0 = yy
                                if (yy > ry1) ry1 = yy
                            }
                        }
                        xx++
                    }
                    yy++
                }
                for (i in 0 until gw * gh) if (compMark[i]) compMark[i] = false
                if (rx1 < rx0 || ry1 < ry0) continue
                val bx0r = rx0
                val by0r = ry0
                val bx1r = rx1 + 1
                val by1r = ry1 + 1
                val bw = bx1r - bx0r
                val bh = by1r - by0r
                if (bw <= 0 || bh <= 0) continue
                // 배지 색 채움 비율 + 크림색 글자 비율 (좁힌 상자 기준)
                var badgePx = 0
                var creamPx = 0
                var total = 0
                var y2 = by0r
                while (y2 < by1r) {
                    val row = y2 * rowStride
                    var x2 = bx0r
                    while (x2 < bx1r) {
                        val idx = row + x2 * 4
                        if (idx + 3 < limit) {
                            val r = buffer.get(idx).toInt() and 0xFF
                            val g = buffer.get(idx + 1).toInt() and 0xFF
                            val b = buffer.get(idx + 2).toInt() and 0xFF
                            total++
                            if (r >= 200 && g >= 120 && g <= 215 && b <= 95 && (r - b) >= 120) badgePx++
                            if (r >= 170 && g >= 170 && b >= 170) creamPx++
                        }
                        x2++
                    }
                    y2++
                }
                if (total <= 0) continue
                val fill = badgePx.toDouble() / total.toDouble()
                val cream = creamPx.toDouble() / total.toDouble()
                // v7.4: 작은 배지(공격 우선) vs 큰 알약(아르바이트 나중) 분류
                val kind = CrumbsBotEngine.badgeKind(bw, bh, w, fill, cream)
                if (kind < 0) {
                    var reason = CrumbsBotEngine.badgeRejectReason(bw, bh, w, fill, cream)
                    if (reason.isEmpty()) reason = "알약모양"
                    rejects[reason] = (rejects[reason] ?: 0) + 1
                    continue
                }
                val cx = (bx0r + bx1r) / 2
                val cy = (by0r + by1r) / 2
                // v7.6: 배지 바로 위 핀 영역 색 측정 → 노란 곰젤리(내 포탈) 가드
                val pin = measurePinRatios(buffer, rowStride, limit, w, h, bx0r, by0r, bx1r, by1r)
                val ownPin = CrumbsBotEngine.isOwnMiningPin(pin[0], pin[1])
                if (notes.size < FA_BADGE_MAX_CANDIDATES) {
                    notes.add(cx.toString() + "," + cy.toString() + " " + bw + "x" + bh +
                        " f" + String.format(Locale.US, "%.2f", fill) +
                        (if (kind == CrumbsBotEngine.BADGE_KIND_DIAMOND) " D" else " A") +
                        (if (ownPin) " M" + String.format(Locale.US, "%.3f", pin[0]) + "/" + String.format(Locale.US, "%.3f", pin[1]) else ""))
                }
                val margin = (w * 0.012f).toInt().coerceAtLeast(4)
                val cropX0 = (bx0r - margin).coerceAtLeast(0)
                val cropY0 = (by0r - margin).coerceAtLeast(0)
                val cropX1 = (bx1r + margin).coerceAtMost(w)
                val cropY1 = (by1r + margin).coerceAtMost(h)
                val raw = try {
                    cropBand(image, cropX0, cropY0, cropX1, cropY1)
                } catch (t: Throwable) {
                    Log.w(TAG, "fa badge crop failed", t)
                    null
                }
                val bmp = if (raw != null) upscaleFactor(raw, 4) else null
                out.add(FaBadge(cx, cy, bmp, kind, ownPin, pin[0], pin[1]))
            }
        }
        val summary = CrumbsBotEngine.describeBadgeScan(orangePx, blobs, out.size, rejects)
        faScanSummary = summary
        faScanReject = rejects.entries.joinToString(",") { it.key + "=" + it.value }
        diag(diagTag, summary + " · 후보: " + (if (notes.isEmpty()) "없음" else notes.joinToString(" | ")))
        // v7.4: 공격 우선(작은 배지 A)을 먼저, 갈색 다이아 알약(D)은 나중에. 같은 종류끼리는 글자가 큰(비트맵이 큰) 순서
        out.sortWith(compareBy<FaBadge> { it.kind }.thenByDescending { b -> if (b.bitmap != null) b.bitmap.width else 0 })
        return out.take(FA_BADGE_MAX_CANDIDATES)
    }

    private fun faTryNextCandidate(gen: Int) {
        if (!faIsActive(gen)) return
        while (faCandIndex < faCandidates.size) {
            val cand = faCandidates[faCandIndex]
            faCandIndex++
            val bmp = cand.bitmap ?: continue
            // v7.6: 배지 바로 위 핀 영역이 노란 곰젤리(내 포탈 · 곡괭이질 중) → OCR 안 하고 건넌다
            if (cand.ownPin) {
                bmp.recycle()
                val kindName = if (cand.kind == CrumbsBotEngine.BADGE_KIND_DIAMOND) "알바알약" else "작은배지"
                diag(
                    "FA",
                    "배지 " + faCandIndex + "/" + faCandidates.size + " ('" + kindName + "') 곰젤리 곡괭이 포탈(내 포탈) → 탭 안 함 · 스킵 · 핀 노랑=" +
                        String.format(Locale.US, "%.3f", cand.pinLemon) + " 흑색=" + String.format(Locale.US, "%.3f", cand.pinDark)
                )
                continue
            }
            val rec = recognizer
            if (rec == null) {
                bmp.recycle()
                faFinish("OCR 준비 안 됨")
                return
            }
            faSetStatus("공격 가능 배지 확인 " + faCandIndex + "/" + faCandidates.size)
            try {
                rec.process(InputImage.fromBitmap(bmp, 0))
                    .addOnSuccessListener { result ->
                        if (faIsActive(gen)) faOnBadgeOcr(gen, cand, result.text)
                    }
                    .addOnFailureListener { e ->
                        Log.w(TAG, "fa badge ocr failed", e)
                        if (faIsActive(gen)) faPost(gen, 100) { faTryNextCandidate(gen) }
                    }
                    .addOnCompleteListener { bmp.recycle() }
            } catch (t: Throwable) {
                Log.w(TAG, "fa badge ocr start failed", t)
                bmp.recycle()
                faPost(gen, 100) { faTryNextCandidate(gen) }
            }
            return
        }
        diag("FA", "후보 " + faCandidates.size + "개 모두 확인 · 공격 가능 배지 없음 (" + faScanSummary + ")")
        faFinishOrChain(gen)
    }

    private fun faOnBadgeOcr(gen: Int, cand: FaBadge, text: String) {
        if (!faIsActive(gen)) return
        val snippet = CrumbsBotEngine.sanitizeDiagSnippet(text, 20)
        val attackable = CrumbsBotEngine.isAttackableBadgeText(text)
        val scoutDone = CrumbsBotEngine.isScoutDoneBadgeText(text)
        val kindName = if (cand.kind == CrumbsBotEngine.BADGE_KIND_DIAMOND) "알바알약" else "작은배지"
        // v7.6: 빈 글자(OCR 실패)인 배지는 절대 탭하지 않는다 (실기기 13:40:39 이미 스킵)
        if (text.isBlank()) {
            Log.i(TAG, "fa badge skip blank")
            diag("FA", "배지 " + faCandIndex + "/" + faCandidates.size + " ('" + kindName + "') '(빈글자)' → 탭 안 함 · 스킵")
            faPost(gen, 120) { faTryNextCandidate(gen) }
            return
        }
        if (!attackable && !scoutDone) {
            Log.i(TAG, "fa badge skip: " + text.replace("\n", " "))
            diag("FA", "배지 " + faCandIndex + "/" + faCandidates.size + " ('" + kindName + "') '" + snippet + "' → 스킵")
            faPost(gen, 120) { faTryNextCandidate(gen) }
            return
        }
        if (scoutDone && !attackable && cand.kind == CrumbsBotEngine.BADGE_KIND_DIAMOND) {
            // v7.4: 갈색 다이아 큰 알약 = 아르바이트 '정찰 완료!' → 공격 스캔이 끝난 뒤 연계 단계에서 탭한다
            faScoutQueue.add(Point(cand.cx, cand.cy))
            Log.i(TAG, "fa badge part-time candidate: " + text.replace("\n", " ") + " @ (" + cand.cx + "," + cand.cy + ")")
            diag("FA", "배지 " + faCandIndex + "/" + faCandidates.size + " ('" + kindName + "') '" + snippet + "' → 알바 연계 후보 보관 (" + cand.cx + "," + cand.cy + ")")
            faPost(gen, 120) { faTryNextCandidate(gen) }
            return
        }
        Log.i(TAG, "fa badge tap: " + text.replace("\n", " ") + " @ (" + cand.cx + "," + cand.cy + ")")
        diag("FA", "배지 " + faCandIndex + "/" + faCandidates.size + " ('" + kindName + "') '" + snippet + "' → 탭 (" + cand.cx + "," + cand.cy + ")")
        val ok = AutoMoveAccessibilityService.tap(cand.cx.toFloat(), cand.cy.toFloat())
        if (!ok) {
            faFinish(getString(R.string.crumbs_tap_failed))
            return
        }
        faRetries = 0
        faFullProbe(gen, FA_AFTER_TAP_MS, FaState.PREP_WAIT)
    }

    private fun faOnCandContinue(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        when {
            screen == CrumbsBotEngine.Screen.MAP -> {
                faRetries = 0
                faPost(gen, 150) { faTryNextCandidate(gen) }
            }
            screen == CrumbsBotEngine.Screen.OTHER -> {
                if (faLooksLikeMapHud(text)) {
                    faRetries = 0
                    faPost(gen, 150) { faTryNextCandidate(gen) }
                } else if (faRetries < 2) {
                    faRetries++
                    faFullProbe(gen, 500, FaState.CAND_CONTINUE)
                } else {
                    faRetries = 0
                    faAttackScanStart(gen)
                }
            }
            else -> {
                if (faIsCloseableScreen(screen) && faRetries < 2) {
                    faRetries++
                    faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.CAND_CONTINUE)
                } else {
                    faRetries = 0
                    faAttackScanStart(gen)
                }
            }
        }
    }

    private fun faOnPrepWait(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        // v7.4: 탭한 배지가 아르바이트 화면(POSTER 등)을 열었으면 아르바이트 자동화로 이관한다
        val ptScreen = PartTimeBotEngine.classifyScreen(text)
        if (isPartTimeFlowScreen(ptScreen)) {
            faHandoverToPartTime(gen, ptScreen.name, text)
            return
        }
        when (screen) {
            CrumbsBotEngine.Screen.PREP -> {
                faRetries = 0
                faPrepReadInfo(gen)
            }
            CrumbsBotEngine.Screen.LOCKED_PANEL -> {
                // v7.4: 작은 '정찰 완료!' 배지가 봉인 포탈 패널을 열었으면 봉인 해제
                faRetries = 0
                faUnlockStart(gen)
            }
            CrumbsBotEngine.Screen.PORTAL_PANEL -> {
                // v7.6: 탭한 배지가 내 포탈 상세창을 열었으면 수거/보상 버튼을 누르지 않고 곧바로 ↩ 닫고 다음 후보
                faRetries = 0
                diag(
                    "FA",
                    "내 포탈 상세창(PORTAL_PANEL) 열림 → 보상 안 누르고 ↩ 닫고 다음 후보 · ocr=" +
                        CrumbsBotEngine.sanitizeDiagSnippet(text, 24)
                )
                faSetStatus("내 포탈 상세창 · 보상 안 누르고 닫고 다음")
                val pt = AutoMoveAccessibilityService.ptClosePoint(screenW.toFloat(), screenH.toFloat())
                if (!AutoMoveAccessibilityService.tap(pt.x.toFloat(), pt.y.toFloat())) {
                    faFinish(getString(R.string.crumbs_tap_failed))
                    return
                }
                faFullProbe(gen, FA_AFTER_CLOSE_MS, FaState.CAND_CONTINUE)
            }
            CrumbsBotEngine.Screen.MAP -> {
                if (faRetries < 1) {
                    faRetries++
                    faFullProbe(gen, 600, FaState.PREP_WAIT)
                } else {
                    faRetries = 0
                    faPost(gen, 150) { faTryNextCandidate(gen) }
                }
            }
            CrumbsBotEngine.Screen.OTHER -> {
                if (faLooksLikeMapHud(text) && faRetries < 1) {
                    faRetries++
                    faFullProbe(gen, 600, FaState.PREP_WAIT)
                } else if (faRetries < 2 && !faLooksLikeMapHud(text)) {
                    faRetries++
                    faFullProbe(gen, 700, FaState.PREP_WAIT)
                } else {
                    faRetries = 0
                    faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.CAND_CONTINUE)
                }
            }
            else -> {
                // 공격 준비 패널이 아닌 다른 패널이 열렸다 → 닫고 다음 후보
                faSetStatus("공격 준비 패널 아님 · 닫고 다음")
                faRetries = 0
                faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.CAND_CONTINUE)
            }
        }
    }

    // ---- 공격 준비 패널 읽기 (안내줄 → 상대 투력 → 내 투력 → 공격 횟수) ----
    // v7.5: 실기기 로그(`누적=? 나=290M 240K 상대=? 티켓=?`) 대응
    //   · 박스를 실측 위치로 좁히고 모두 2배 확대 OCR
    //   · 한 항목이라도 못 읽으면 PREP 패널 전체 OCR 폴백(faPrepReadPanelRaw)
    //   · 박스별·전체 원본 글자를 `raw prep …` 진단 로그로 남긴다

    private fun faPrepReadInfo(gen: Int) {
        if (!faIsActive(gen)) return
        faHours = null
        faEnemyPower = null
        faMyPower = null
        faTickets = null
        faDiamondWarn = false
        val r = faRect(FA_HOURS_X0, FA_HOURS_FROM_BOTTOM_TOP, FA_HOURS_X1, FA_HOURS_FROM_BOTTOM_BOTTOM)
        faProbeRegion(gen, 0, r[0], r[1], r[2], r[3], 2) { text ->
            if (!faIsActive(gen)) return@faProbeRegion
            faHours = CrumbsBotEngine.parseAccumulatedHours(text)
            diag("FA", "raw prep hours: " + CrumbsBotEngine.sanitizeDiagSnippet(text, 36) + " → 누적=" + (faHours?.let { CrumbsBotEngine.formatHours(it) } ?: "?"))
            faPrepReadEnemy(gen)
        }
    }

    private fun faPrepReadEnemy(gen: Int) {
        if (!faIsActive(gen)) return
        val r = faRect(FA_ENEMY_X0, FA_ENEMY_FROM_BOTTOM_TOP, FA_ENEMY_X1, FA_ENEMY_FROM_BOTTOM_BOTTOM)
        faProbeRegion(gen, 0, r[0], r[1], r[2], r[3], 2) { text ->
            if (!faIsActive(gen)) return@faProbeRegion
            faEnemyPower = CrumbsBotEngine.parsePower(text)
            diag("FA", "raw prep enemy: " + CrumbsBotEngine.sanitizeDiagSnippet(text, 36) + " → 상대=" + faFormatPower(faEnemyPower))
            faPrepReadMy(gen)
        }
    }

    private fun faPrepReadMy(gen: Int) {
        if (!faIsActive(gen)) return
        val r = faRect(FA_MY_X0, FA_MY_FROM_BOTTOM_TOP, FA_MY_X1, FA_MY_FROM_BOTTOM_BOTTOM)
        faProbeRegion(gen, 0, r[0], r[1], r[2], r[3], 2) { text ->
            if (!faIsActive(gen)) return@faProbeRegion
            faMyPower = CrumbsBotEngine.parsePower(text)
            diag("FA", "raw prep my: " + CrumbsBotEngine.sanitizeDiagSnippet(text, 36) + " → 나=" + faFormatPower(faMyPower))
            faPrepReadTicket(gen)
        }
    }

    private fun faPrepReadTicket(gen: Int) {
        if (!faIsActive(gen)) return
        val r = faRect(FA_TICKET_X0, FA_TICKET_FROM_BOTTOM_TOP, FA_TICKET_X1, FA_TICKET_FROM_BOTTOM_BOTTOM)
        faProbeRegion(gen, 0, r[0], r[1], r[2], r[3], 2) { text ->
            if (!faIsActive(gen)) return@faProbeRegion
            faTickets = CrumbsBotEngine.parseTickets(text)
            // v7.6: 티켓 줄 OCR 에 다이아/크리스탈/구매/충전 문구가 섞여 있으면 공격하지 않는다
            if (CrumbsBotEngine.hasDiamondCostWarning(text)) faDiamondWarn = true
            diag("FA", "raw prep ticket: " + CrumbsBotEngine.sanitizeDiagSnippet(text, 36) + " → 티켓=" + (faTickets ?: "?"))
            val missing = faHours == null || faEnemyPower == null || faMyPower == null
            if (missing) {
                faPrepReadPanelRaw(gen)
            } else {
                faPrepDecide(gen)
            }
        }
    }

    /**
     * v7.5: 일부 항목을 못 읽었을 때 공격 준비 패널 전체를 한 번 더 OCR 해서 빈 항목만 채운다.
     *  - 투력은 읽기 순서(상대 줄 → 내 줄)로 구분한다 (parsePrepPanel)
     */
    private fun faPrepReadPanelRaw(gen: Int) {
        if (!faIsActive(gen)) return
        val r = faRect(FA_PREP_PANEL_X0, FA_PREP_PANEL_FROM_BOTTOM_TOP, FA_PREP_PANEL_X1, FA_PREP_PANEL_FROM_BOTTOM_BOTTOM)
        faProbeRegion(gen, 0, r[0], r[1], r[2], r[3], 1) { text ->
            if (!faIsActive(gen)) return@faProbeRegion
            val info = CrumbsBotEngine.parsePrepPanel(text)
            faHours = faHours ?: info.hours
            faEnemyPower = faEnemyPower ?: info.enemyPower
            faMyPower = faMyPower ?: info.myPower
            faTickets = faTickets ?: info.tickets
            // v7.6: 패널 어딘가에 다이아 소모 문구가 보이면 공격하지 않는다
            if (CrumbsBotEngine.hasDiamondCostWarning(text)) faDiamondWarn = true
            diag(
                "FA",
                "raw prep panel: " + CrumbsBotEngine.sanitizeDiagSnippet(text, 90) +
                    " → 누적=" + (faHours?.let { CrumbsBotEngine.formatHours(it) } ?: "?") +
                    " 상대=" + faFormatPower(faEnemyPower) + " 나=" + faFormatPower(faMyPower) +
                    " 티켓=" + (faTickets ?: "?")
            )
            faPrepDecide(gen)
        }
    }

    private fun faFormatPower(v: Double?): String {
        if (v == null) return "?"
        return CpParser.formatPower(v.roundToLong())
    }

    private fun faPrepDecide(gen: Int) {
        if (!faIsActive(gen)) return
        val hours = faHours
        val enemy = faEnemyPower
        val mine = faMyPower
        val tickets = faTickets
        val strongHours = Prefs.crumbsStrongHours(prefs)
        val autoHire = Prefs.isCrumbsAutoHireEnabled(prefs)
        val decision = CrumbsBotEngine.decidePrep(
            CrumbsBotEngine.PrepInfo(hours, enemy, mine, tickets, faDiamondWarn), strongHours, autoHire
        )
        diag(
            "FA",
            "공격 판단: 누적=" + (hours?.let { CrumbsBotEngine.formatHours(it) } ?: "?") +
                " 나=" + faFormatPower(mine) + " 상대=" + faFormatPower(enemy) +
                " 티켓=" + (tickets ?: "?") + " 기준=" + strongHours + "시간 → " + decision.action +
                (if (decision.hire) " · 곰젤리 최대 고용" else "") +
                (if (faDiamondWarn) " · 다이아문구" else "")
        )
        when (decision.action) {
            CrumbsBotEngine.PrepAction.NO_TICKET -> {
                // v7.6 다이아 보호: 공격 10/10 소진 → 다음 공격은 다이아 소모. 절대 공격하지 않고 30분 대기
                diag("FA", "티켓 0/10 → 다이아 보호로 공격 스킵 · 30분 대기")
                faAttackPausedUntil = System.currentTimeMillis() + FA_ATTACK_PAUSE_MS
                faSetStatus("티켓 0/10 · 다이아 보호로 공격 스킵 (30분 대기)")
                faCloseXThenFinish(gen, "티켓 0/10 · 다이아 보호로 공격 스킵")
                return
            }
            CrumbsBotEngine.PrepAction.TICKET_UNREAD -> {
                // v7.6 다이아 보호: 티켓을 못 읽었으면 다이아를 쓸 수도 있으니 안전하게 공격 안 함
                diag("FA", "티켓 미판독 → 다이아 보호로 공격 스킵")
                faSetStatus("티켓 미판독 · 다이아 보호로 공격 스킵")
                faSkipCandidate(gen)
                return
            }
            CrumbsBotEngine.PrepAction.DIAMOND_GUARD -> {
                // v7.6 다이아 보호: 패널에 다이아/크리스탈 소모 문구 → 즉시 취소하고 30분 대기
                diag("FA", "다이아 소모 문구 감지 → 다이아 보호로 공격 스킵 · 30분 대기")
                faAttackPausedUntil = System.currentTimeMillis() + FA_ATTACK_PAUSE_MS
                faSetStatus("다이아 소모 감지 · 다이아 보호로 공격 스킵")
                faCloseXThenFinish(gen, "다이아 소모 감지 · 다이아 보호로 공격 스킵")
                return
            }
            CrumbsBotEngine.PrepAction.NO_HOURS -> {
                faSetStatus("누적 보상 시간 없음 · 공격 안 함")
                faSkipCandidate(gen)
                return
            }
            CrumbsBotEngine.PrepAction.SKIP -> {
                faSetStatus(
                    "공격 안 함 (나 " + faFormatPower(mine) + " vs 상대 " + faFormatPower(enemy) +
                        " · " + CrumbsBotEngine.formatHours(hours ?: 0.0) + " 누적)"
                )
                faSkipCandidate(gen)
                return
            }
            CrumbsBotEngine.PrepAction.ATTACK -> {
                faSetStatus(
                    "공격 결정! (나 " + faFormatPower(mine) + " vs 상대 " + faFormatPower(enemy) +
                        " · " + CrumbsBotEngine.formatHours(hours ?: 0.0) + " 누적)"
                )
                if (decision.hire) {
                    faHireOpen(gen)
                } else {
                    faTapAttack(gen)
                }
            }
        }
    }

    private fun faSkipCandidate(gen: Int) {
        if (!faIsActive(gen)) return
        faRetries = 0
        faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.CAND_CONTINUE)
    }

    // ---- 곰젤리 최대 고용 ----

    private fun faHireOpen(gen: Int) {
        val pt = AutoMoveAccessibilityService.prepHirePoint(screenW.toFloat(), screenH.toFloat())
        if (!faTapPoint(pt, gen)) return
        faHireTaps = 0
        faRetries = 0
        faSetStatus("곰젤리 고용실 열기")
        faFullProbe(gen, FA_AFTER_TAP_MS, FaState.HIRE_OPEN)
    }

    private fun faOnHireOpen(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        when (screen) {
            CrumbsBotEngine.Screen.HIRE -> {
                if (CrumbsBotEngine.isHireMaxed(text)) {
                    faSetStatus("곰젤리 이미 최대 고용 · 닫기")
                    faHireClose(gen)
                } else {
                    faHireTapStep(gen)
                }
            }
            CrumbsBotEngine.Screen.PREP -> {
                // 고용실이 안 열렸다 → 그냥 공격으로
                faTapAttack(gen)
            }
            CrumbsBotEngine.Screen.OTHER -> {
                if (faRetries < 1) {
                    faRetries++
                    faFullProbe(gen, 700, FaState.HIRE_OPEN)
                } else {
                    faRetries = 0
                    faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.HIRE_CLOSED)
                }
            }
            else -> {
                faRetries = 0
                faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.HIRE_CLOSED)
            }
        }
    }

    private fun faHireTapStep(gen: Int) {
        if (!faIsActive(gen)) return
        if (faHireTaps >= FA_HIRE_MAX_TAPS) {
            faHireClose(gen)
            return
        }
        val pt = AutoMoveAccessibilityService.hireButtonPoint(screenW.toFloat(), screenH.toFloat())
        if (!faTapPoint(pt, gen)) return
        faHireTaps++
        faFullProbe(gen, FA_HIRE_TAP_GAP_MS, FaState.HIRE_TICK)
    }

    private fun faOnHireTick(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        if (screen == CrumbsBotEngine.Screen.HIRE) {
            if (CrumbsBotEngine.isHireMaxed(text)) {
                faSetStatus("곰젤리 최대 고용 완료 (" + faHireTaps + "회)")
                faHireClose(gen)
            } else {
                faHireTapStep(gen)
            }
            return
        }
        if (CrumbsBotEngine.containsAny(text, "더이상고용")) {
            faSetStatus("곰젤리 최대 고용 완료 · 더 이상 고용 불가")
            faHireClose(gen)
            return
        }
        if (screen == CrumbsBotEngine.Screen.PREP) {
            // 모달이 먼저 닫혔다면 바로 공격
            faTapAttack(gen)
            return
        }
        faHireClose(gen)
    }

    private fun faHireClose(gen: Int) {
        if (!faIsActive(gen)) return
        faRetries = 0
        faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.HIRE_CLOSED)
    }

    private fun faOnHireClosed(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        when (screen) {
            CrumbsBotEngine.Screen.PREP -> {
                faRetries = 0
                faTapAttack(gen)
            }
            CrumbsBotEngine.Screen.HIRE -> {
                if (faRetries < 2) {
                    faRetries++
                    faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.HIRE_CLOSED)
                } else {
                    faRetries = 0
                    faAttackScanStart(gen)
                }
            }
            CrumbsBotEngine.Screen.MAP -> {
                faRetries = 0
                faAttackScanStart(gen)
            }
            else -> {
                if (faRetries < 1) {
                    faRetries++
                    faFullProbe(gen, 500, FaState.HIRE_CLOSED)
                } else {
                    faRetries = 0
                    faAttackScanStart(gen)
                }
            }
        }
    }

    // ---- 공격하기 → 전투 → WIN → 포탈 공격 성공! ----

    private fun faTapAttack(gen: Int) {
        if (!faIsActive(gen)) return
        val pt = AutoMoveAccessibilityService.prepAttackPoint(screenW.toFloat(), screenH.toFloat())
        if (!faTapPoint(pt, gen)) return
        faAttacksThisPass++
        cntAttacked++
        faBattlePolls = 0
        faRetries = 0
        faSetStatus("공격하기 탭 · 전투 대기")
        faFullProbe(gen, 1100, FaState.BATTLE_WAIT)
    }

    private fun faOnBattleWait(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        // v7.6 다이아 보호 2중 가드: 공격하기 탭 뒤 다이아·구매·부족·충전 확인 팝업이 뜨면 확인을 누르지 않고 닫는다
        if (CrumbsBotEngine.hasDiamondConfirmPopup(text)) {
            diag(
                "FA",
                "공격 후 다이아 소모 확인 팝업 감지 → 확인 안 누름 · 다이아 보호로 공격 취소 · ocr=" +
                    CrumbsBotEngine.sanitizeDiagSnippet(text, 36)
            )
            faSetStatus("다이아 소모 팝업 감지 · 공격 취소")
            // 확인 버튼은 절대 누르지 않는다 — 시스템 뒤로가기로 팝업만 닫고 이번 바퀴를 끝낸다
            AutoMoveAccessibilityService.pressBack()
            faPost(gen, FA_AFTER_CLOSE_MS) { faFinish("다이아 보호로 공격 취소 · 확인 팝업 닫음") }
            return
        }
        when (screen) {
            CrumbsBotEngine.Screen.BATTLE_RESULT -> {
                val pt = AutoMoveAccessibilityService.advancePoint(screenW.toFloat(), screenH.toFloat())
                if (!faTapPoint(pt, gen)) return
                faSetStatus("전투 결과 화면 · 다음 화면 기다리는 중")
                faSuccessPolls = 0
                faRetries = 0
                faPost(gen, 1300) { faFullProbe(gen, 0, FaState.SUCCESS_WAIT) }
            }
            CrumbsBotEngine.Screen.PREP -> {
                if (faRetries < 1) {
                    faRetries++
                    faTapAttack(gen)
                } else {
                    faRetries = 0
                    faSkipCandidate(gen)
                }
            }
            CrumbsBotEngine.Screen.MAP -> {
                faRetries = 0
                faFinish("공격 후 지도로 돌아옴")
            }
            else -> {
                if (faBattlePolls >= FA_BATTLE_MAX_POLLS) {
                    val pt = AutoMoveAccessibilityService.advancePoint(screenW.toFloat(), screenH.toFloat())
                    AutoMoveAccessibilityService.tap(pt.x.toFloat(), pt.y.toFloat())
                    faFinish("전투 대기 시간 초과(90초) · 넘기기 시도")
                } else {
                    faBattlePolls++
                    faFullProbe(gen, FA_BATTLE_POLL_MS, FaState.BATTLE_WAIT)
                }
            }
        }
    }

    private fun faOnSuccessWait(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        when (screen) {
            CrumbsBotEngine.Screen.SUCCESS_PANEL -> {
                faRetries = 0
                faSuccessReadStart(gen)
            }
            CrumbsBotEngine.Screen.REWARD_POPUP -> {
                faRetries = 0
                faCloseXThen(gen, 800, FaState.DONE_CHECK)
            }
            CrumbsBotEngine.Screen.CONFIRM_POPUP -> {
                faRetries = 0
                faFullProbe(gen, 300, FaState.SUCCESS_CONFIRM)
            }
            CrumbsBotEngine.Screen.MAP, CrumbsBotEngine.Screen.OTHER -> {
                if (faSuccessPolls >= FA_SUCCESS_MAX_POLLS) {
                    if (screen == CrumbsBotEngine.Screen.MAP) faFinish("공격 성공 · 포탈 선택 패널 없음")
                    else faFinish("공격 결과 확인 완료")
                } else {
                    faSuccessPolls++
                    faFullProbe(gen, FA_SUCCESS_POLL_MS, FaState.SUCCESS_WAIT)
                }
            }
            else -> {
                if (faSuccessPolls >= FA_SUCCESS_MAX_POLLS) {
                    faFinish("공격 결과 확인 완료")
                } else {
                    faSuccessPolls++
                    faFullProbe(gen, FA_SUCCESS_POLL_MS, FaState.SUCCESS_WAIT)
                }
            }
        }
    }

    // ---- 포탈 공격 성공! 비교 (교체 vs 넘어가기) ----

    private fun faSuccessReadStart(gen: Int) {
        if (!faIsActive(gen)) return
        faNewCard = null
        faCurCard = null
        faSlots = emptyList()
        faWeakIdx = -1
        faReselected = false
        faRetries = 0
        faState = FaState.SUCCESS_READ
        faSetStatus("포탈 공격 성공! 비교 중")
        faSuccessReadLeftTop(gen)
    }

    private fun faSuccessReadLeftTop(gen: Int) {
        if (!faIsActive(gen)) return
        val r = faRect(
            FA_SUCCESS_LEFT_X0, FA_SUCCESS_TOP_FROM_BOTTOM_TOP,
            FA_SUCCESS_LEFT_X1, FA_SUCCESS_TOP_FROM_BOTTOM_BOTTOM
        )
        faProbeRegion(gen, 0, r[0], r[1], r[2], r[3], 2) { text ->
            if (!faIsActive(gen)) return@faProbeRegion
            faLeftTopText = text
            faSuccessReadLeftMid(gen)
        }
    }

    private fun faSuccessReadLeftMid(gen: Int) {
        if (!faIsActive(gen)) return
        val r = faRect(
            FA_SUCCESS_LEFT_X0, FA_SUCCESS_MID_FROM_BOTTOM_TOP,
            FA_SUCCESS_LEFT_X1, FA_SUCCESS_MID_FROM_BOTTOM_BOTTOM
        )
        faProbeRegion(gen, 0, r[0], r[1], r[2], r[3], 2) { text ->
            if (!faIsActive(gen)) return@faProbeRegion
            faLeftMidText = text
            faSuccessReadRightTop(gen)
        }
    }

    private fun faSuccessReadRightTop(gen: Int) {
        if (!faIsActive(gen)) return
        val r = faRect(
            FA_SUCCESS_RIGHT_X0, FA_SUCCESS_TOP_FROM_BOTTOM_TOP,
            FA_SUCCESS_RIGHT_X1, FA_SUCCESS_TOP_FROM_BOTTOM_BOTTOM
        )
        faProbeRegion(gen, 0, r[0], r[1], r[2], r[3], 2) { text ->
            if (!faIsActive(gen)) return@faProbeRegion
            faRightTopText = text
            faSuccessReadRightMid(gen)
        }
    }

    private fun faSuccessReadRightMid(gen: Int) {
        if (!faIsActive(gen)) return
        val r = faRect(
            FA_SUCCESS_RIGHT_X0, FA_SUCCESS_MID_FROM_BOTTOM_TOP,
            FA_SUCCESS_RIGHT_X1, FA_SUCCESS_MID_FROM_BOTTOM_BOTTOM
        )
        faProbeRegion(gen, 0, r[0], r[1], r[2], r[3], 2) { text ->
            if (!faIsActive(gen)) return@faProbeRegion
            faRightMidText = text
            faSuccessReadSlots(gen)
        }
    }

    private fun faSuccessReadSlots(gen: Int) {
        if (!faIsActive(gen)) return
        val r = faRect(
            FA_SUCCESS_SLOTS_X0, FA_SUCCESS_SLOTS_FROM_BOTTOM_TOP,
            FA_SUCCESS_SLOTS_X1, FA_SUCCESS_SLOTS_FROM_BOTTOM_BOTTOM
        )
        faProbeRegion(gen, 0, r[0], r[1], r[2], r[3], 1) { text ->
            if (!faIsActive(gen)) return@faProbeRegion
            faCurCard = CrumbsBotEngine.parseCard(faLeftTopText, faLeftMidText)
            faNewCard = CrumbsBotEngine.parseCard(faRightTopText, faRightMidText)
            faSlots = CrumbsBotEngine.parseSlots(text)
            faSuccessEvaluate(gen)
        }
    }

    private fun faSuccessEvaluate(gen: Int) {
        if (!faIsActive(gen)) return
        val newP = faNewCard
        val cur = faCurCard
        if (newP == null || cur == null) {
            if (faRetries < 1) {
                faRetries++
                faSuccessReadLeftTop(gen)
            } else {
                faRetries = 0
                faDoSkip(gen, "카드 못 읽음 · 안전하게 넘어가기")
            }
            return
        }
        if (!Prefs.isCrumbsAutoReplaceEnabled(prefs)) {
            faDoSkip(gen, "자동 교체 꺼짐 · 넘어가기")
            return
        }
        val slots = faSlots
        if (slots.size >= 4 && !faReselected) {
            val weak = CrumbsBotEngine.weakestSlotIndex(slots) ?: 0
            faWeakIdx = weak
            if (!CrumbsBotEngine.slotMatchesCard(slots[weak], cur)) {
                faReselected = true
                val pt = AutoMoveAccessibilityService.successSlotPoint(
                    weak + 1, screenW.toFloat(), screenH.toFloat()
                )
                if (!faTapPoint(pt, gen)) return
                faSetStatus("가장 약한 슬롯 선택 (" + (weak + 1) + "번)")
                faSuccessReselectRead(gen)
                return
            }
        }
        val replace = CrumbsBotEngine.shouldReplace(newP, cur)
        if (replace) {
            faDoReplace(gen, cur, newP)
        } else {
            faDoSkip(
                gen,
                "새 포탈이 더 좋지 않음 · 넘어가기 (" + CrumbsBotEngine.describeCard(newP) +
                    " vs " + CrumbsBotEngine.describeCard(cur) + ")"
            )
        }
    }

    /** 가장 약한 슬롯을 탭한 뒤 왼쪽 카드(지금 점령 중인 포탈)를 다시 읽는다. */
    private fun faSuccessReselectRead(gen: Int) {
        if (!faIsActive(gen)) return
        val r1 = faRect(
            FA_SUCCESS_LEFT_X0, FA_SUCCESS_TOP_FROM_BOTTOM_TOP,
            FA_SUCCESS_LEFT_X1, FA_SUCCESS_TOP_FROM_BOTTOM_BOTTOM
        )
        faProbeRegion(gen, 700, r1[0], r1[1], r1[2], r1[3], 2) { top ->
            if (!faIsActive(gen)) return@faProbeRegion
            val r2 = faRect(
                FA_SUCCESS_LEFT_X0, FA_SUCCESS_MID_FROM_BOTTOM_TOP,
                FA_SUCCESS_LEFT_X1, FA_SUCCESS_MID_FROM_BOTTOM_BOTTOM
            )
            faProbeRegion(gen, 0, r2[0], r2[1], r2[2], r2[3], 2) { mid ->
                if (!faIsActive(gen)) return@faProbeRegion
                val parsed = CrumbsBotEngine.parseCard(top, mid)
                if (parsed != null) {
                    faCurCard = parsed
                } else if (faWeakIdx in faSlots.indices) {
                    val s = faSlots[faWeakIdx]
                    faCurCard = CrumbsBotEngine.CardInfo(s.tier, s.level, s.remainPct, null)
                }
                faSuccessEvaluate(gen)
            }
        }
    }

    private fun faDoSkip(gen: Int, reason: String) {
        if (!faIsActive(gen)) return
        faPendingButton = "skip"
        cntSkipped++
        faSetStatus(reason)
        val pt = AutoMoveAccessibilityService.successSkipPoint(screenW.toFloat(), screenH.toFloat())
        if (!faTapPoint(pt, gen)) return
        faRetries = 0
        faFullProbe(gen, FA_AFTER_TAP_MS, FaState.SUCCESS_CONFIRM)
    }

    private fun faDoReplace(gen: Int, cur: CrumbsBotEngine.CardInfo, newP: CrumbsBotEngine.CardInfo) {
        if (!faIsActive(gen)) return
        faPendingButton = "replace"
        faSetStatus("교체하기! (" + CrumbsBotEngine.describeCard(cur) + " → " + CrumbsBotEngine.describeCard(newP) + ")")
        val pt = AutoMoveAccessibilityService.successReplacePoint(screenW.toFloat(), screenH.toFloat())
        if (!faTapPoint(pt, gen)) return
        faRetries = 0
        faFullProbe(gen, FA_AFTER_TAP_MS, FaState.SUCCESS_CONFIRM)
    }

    private fun faOnSuccessConfirm(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        when (screen) {
            CrumbsBotEngine.Screen.CONFIRM_POPUP -> {
                // "넘어갈까요?" / "교체할까요?" → 주황 확인 버튼
                val pt = AutoMoveAccessibilityService.confirmPoint(screenW.toFloat(), screenH.toFloat())
                if (!faTapPoint(pt, gen)) return
                faRetries = 0
                faFullProbe(gen, 1100, FaState.REWARD_WAIT)
            }
            CrumbsBotEngine.Screen.REWARD_POPUP -> {
                faRetries = 0
                faCloseXThen(gen, 800, FaState.DONE_CHECK)
            }
            CrumbsBotEngine.Screen.MAP -> {
                faRetries = 0
                faAttackScanStart(gen)
            }
            CrumbsBotEngine.Screen.SUCCESS_PANEL -> {
                if (faRetries < 2) {
                    faRetries++
                    val pt = if (faPendingButton == "replace") {
                        AutoMoveAccessibilityService.successReplacePoint(screenW.toFloat(), screenH.toFloat())
                    } else {
                        AutoMoveAccessibilityService.successSkipPoint(screenW.toFloat(), screenH.toFloat())
                    }
                    if (!faTapPoint(pt, gen)) return
                    faFullProbe(gen, FA_AFTER_TAP_MS, FaState.SUCCESS_CONFIRM)
                } else {
                    faRetries = 0
                    faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.DONE_CHECK)
                }
            }
            CrumbsBotEngine.Screen.OTHER -> {
                if (faRetries < 2) {
                    faRetries++
                    faFullProbe(gen, 800, FaState.SUCCESS_CONFIRM)
                } else {
                    faRetries = 0
                    faFinish("포탈 선택 결과 확인 완료")
                }
            }
            else -> {
                if (faIsCloseableScreen(screen) && faRetries < 2) {
                    faRetries++
                    faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.DONE_CHECK)
                } else {
                    faRetries = 0
                    faAttackScanStart(gen)
                }
            }
        }
    }

    private fun faOnRewardWait(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        when (screen) {
            CrumbsBotEngine.Screen.REWARD_POPUP -> {
                faRetries = 0
                faCloseXThen(gen, 800, FaState.DONE_CHECK)
            }
            CrumbsBotEngine.Screen.MAP -> {
                faRetries = 0
                faAttackScanStart(gen)
            }
            CrumbsBotEngine.Screen.OTHER -> {
                if (faRetries < 2) {
                    faRetries++
                    faFullProbe(gen, 700, FaState.REWARD_WAIT)
                } else {
                    faRetries = 0
                    faAttackScanStart(gen)
                }
            }
            else -> {
                if (faIsCloseableScreen(screen) && faRetries < 2) {
                    faRetries++
                    faCloseXThen(gen, 800, FaState.DONE_CHECK)
                } else {
                    faRetries = 0
                    faAttackScanStart(gen)
                }
            }
        }
    }

    private fun faOnDoneCheck(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        when {
            screen == CrumbsBotEngine.Screen.MAP -> {
                faRetries = 0
                faAttackScanStart(gen)
            }
            screen == CrumbsBotEngine.Screen.OTHER -> {
                if (faLooksLikeMapHud(text)) {
                    faRetries = 0
                    faAttackScanStart(gen)
                } else if (faRetries < 1) {
                    faRetries++
                    faFullProbe(gen, 600, FaState.DONE_CHECK)
                } else {
                    faRetries = 0
                    faAttackScanStart(gen)
                }
            }
            else -> {
                if (faIsCloseableScreen(screen) && faRetries < 2) {
                    faRetries++
                    faCloseXThen(gen, 700, FaState.DONE_CHECK)
                } else {
                    faRetries = 0
                    faAttackScanStart(gen)
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // v7.4: 공격할 포탈이 없을 때 아르바이트로 연계
    //   ① 정찰 현황이 4/4 미만이고 아직 안 보냈으면 Auto → 아르바이트 정찰 일괄 보내기
    //   ② 지도의 갈색 다이아 큰 "정찰 완료!" 배지(공격 스캔에서 모아 둔 faScoutQueue)를 탭
    //   ③ 열린 화면이 POSTER 등 아르바이트 화면이면 PartTimeBotEngine 흐름으로 이관(startPartTimePass)
    //      PREP(상대 포탈)이면 기존 공격 규칙 · LOCKED_PANEL 이면 봉인 해제 · 그 밖이면 닫고 다음 후보
    // ---------------------------------------------------------------------

    private fun isPartTimeFlowScreen(s: PartTimeBotEngine.Screen): Boolean =
        s == PartTimeBotEngine.Screen.POSTER || s == PartTimeBotEngine.Screen.SELECT ||
            s == PartTimeBotEngine.Screen.FILTER || s == PartTimeBotEngine.Screen.PLAYING ||
            s == PartTimeBotEngine.Screen.RESULT

    /** 공격 스캔이 끝났는데 공격할 포탈이 없을 때 — 설정(기본 ON)이면 아르바이트 연계로 넘긴다. */
    private fun faFinishOrChain(gen: Int) {
        if (!faIsActive(gen)) return
        if (!Prefs.isCrumbsChainPartTimeEnabled(prefs)) {
            faFinish("공격 가능한 포탈 없음 · 대기")
            return
        }
        diag(
            "FA",
            "공격 가능한 포탈 없음 → 아르바이트 연계 확인 (알바 배지 후보 " + faScoutQueue.size +
                "개 · 정찰시도=" + faScoutTried + ")"
        )
        faSetStatus("공격할 포탈 없음 → 아르바이트 연계 확인")
        faChainProbeScout(gen)
    }

    /** 연계 첫 단계 — "정찰 현황 N/4" 전용 박스로 남은 정찰 슬롯을 확인한다. */
    private fun faChainProbeScout(gen: Int) {
        if (!faIsActive(gen)) return
        val w = screenW
        val h = screenH
        if (w <= 0 || h <= 0) {
            faFinish("화면 크기 없음")
            return
        }
        val sb = scoutHudBox(w, h)
        faProbeRegion(gen, 150, sb[0], sb[1], sb[2], sb[3], 2) { text ->
            if (!faIsActive(gen)) return@faProbeRegion
            val scout = CrumbsBotEngine.parseScoutCount(text)
            diag(
                "FA",
                "연계 정찰 확인: 정찰=" + (scout ?: "?") + "/" + CRUMBS_MAX_SLOTS +
                    " tried=" + faScoutTried + " auto=" + Prefs.isCrumbsAutoRefreshEnabled(prefs) +
                    " · ocr=" + CrumbsBotEngine.sanitizeDiagSnippet(text, 24)
            )
            if (scout != null && scout < CRUMBS_MAX_SLOTS && !faScoutTried && Prefs.isCrumbsAutoRefreshEnabled(prefs)) {
                faScoutTried = true
                val pt = AutoMoveAccessibilityService.crumbsAutoPoint(w.toFloat(), h.toFloat())
                if (!faTapPoint(pt, gen)) return@faProbeRegion
                faRetries = 0
                faSetStatus("연계: 자동 정찰 설정 열기 (정찰 " + scout + "/" + CRUMBS_MAX_SLOTS + ")")
                faFullProbe(gen, 1000, FaState.CHAIN_MODAL)
            } else {
                faChainTapScout(gen)
            }
        }
    }

    private fun faOnChainModal(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        when {
            screen == CrumbsBotEngine.Screen.AUTO_MODAL -> {
                // v7.8: 모든 정찰 슬롯 사용중 → 보내기 불가 → 6시 X 로 닫고 알바 배지 연계로
                if (CrumbsBotEngine.isAutoModalScoutBusy(text)) {
                    diag("FA", "연계: 자동 진행 설정 모든 정찰 슬롯 사용중 → 6시 X 닫기")
                    faRetries = 0
                    faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.CHAIN_CLOSED)
                    return
                }
                val pt = AutoMoveAccessibilityService.scoutSendPoint(screenW.toFloat(), screenH.toFloat())
                if (!faTapPoint(pt, gen)) return
                faRetries = 0
                faSetStatus("연계: 아르바이트 정찰 일괄 보내기 탭")
                faFullProbe(gen, 1300, FaState.CHAIN_SENT)
            }
            screen == CrumbsBotEngine.Screen.MAP -> {
                faRetries = 0
                faChainTapScout(gen)
            }
            faIsCloseableScreen(screen) -> {
                faRetries = 0
                faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.CHAIN_CLOSED)
            }
            else -> {
                if (faRetries < 1) {
                    faRetries++
                    faFullProbe(gen, 700, FaState.CHAIN_MODAL)
                } else {
                    faRetries = 0
                    faChainTapScout(gen)
                }
            }
        }
    }

    private fun faOnChainSent(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        when (screen) {
            CrumbsBotEngine.Screen.AUTO_MODAL -> {
                if (faRetries < 2) {
                    faRetries++
                    faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.CHAIN_CLOSED)
                } else {
                    faRetries = 0
                    faChainTapScout(gen)
                }
            }
            CrumbsBotEngine.Screen.MAP -> {
                faRetries = 0
                faChainTapScout(gen)
            }
            CrumbsBotEngine.Screen.OTHER -> {
                if (faRetries < 2) {
                    faRetries++
                    faFullProbe(gen, 800, FaState.CHAIN_SENT)
                } else {
                    faRetries = 0
                    faChainTapScout(gen)
                }
            }
            else -> {
                if (faIsCloseableScreen(screen) && faRetries < 2) {
                    faRetries++
                    faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.CHAIN_CLOSED)
                } else {
                    faRetries = 0
                    faChainTapScout(gen)
                }
            }
        }
    }

    private fun faOnChainClosed(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        when {
            screen == CrumbsBotEngine.Screen.MAP || screen == CrumbsBotEngine.Screen.OTHER -> {
                if (screen == CrumbsBotEngine.Screen.OTHER && !faLooksLikeMapHud(text) && faRetries < 1) {
                    faRetries++
                    faFullProbe(gen, 500, FaState.CHAIN_CLOSED)
                } else {
                    faRetries = 0
                    faChainTapScout(gen)
                }
            }
            else -> {
                if (faIsCloseableScreen(screen) && faRetries < 1) {
                    faRetries++
                    faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.CHAIN_CLOSED)
                } else {
                    faRetries = 0
                    faChainTapScout(gen)
                }
            }
        }
    }

    /** 공격 스캔에서 모아 둔 갈색 다이아 "정찰 완료!" 배지를 하나씩 탭한다. 모두 비면 대기로 종료. */
    private fun faChainTapScout(gen: Int) {
        if (!faIsActive(gen)) return
        val now = System.currentTimeMillis()
        while (faScoutQueue.isNotEmpty()) {
            val pt = faScoutQueue.removeAt(0)
            // v7.6: PT 이관 뒤 오류 복귀로 돌아온 배지는 30초 동안 같은 좌표를 건너뛴다 (무한 루프 방지)
            val failPt = faChainFailPoint
            if (now < faChainCooldownUntil && failPt != null &&
                Math.abs(failPt.x - pt.x) <= 40 && Math.abs(failPt.y - pt.y) <= 40
            ) {
                diag("FA", "연계: 실패 쿨다운 중인 배지 건너뜀 (" + pt.x + "," + pt.y + ") · 남은 후보 " + faScoutQueue.size)
                continue
            }
            val ok = AutoMoveAccessibilityService.tap(pt.x.toFloat(), pt.y.toFloat())
            if (!ok) {
                faFinish(getString(R.string.crumbs_tap_failed))
                return
            }
            faChainTapPoint = pt
            faChainTapPhase = 0
            faRetries = 0
            faSetStatus("아르바이트 정찰 완료 배지 탭 (" + pt.x + "," + pt.y + ")")
            diag("FA", "연계: 알바 배지 탭 (말풍선 중심 " + pt.x + "," + pt.y + ") · 남은 후보 " + faScoutQueue.size + " · " + FA_CHAIN_WAIT_MS + "ms 대기")
            faFullProbe(gen, FA_CHAIN_WAIT_MS, FaState.CHAIN_TAP_WAIT)
            return
        }
        faFinish("공격 가능한 포탈 없음 · 아르바이트 없음 · 대기")
    }

    private fun faOnChainTapWait(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        val ptScreen = PartTimeBotEngine.classifyScreen(text)
        if (isPartTimeFlowScreen(ptScreen)) {
            faHandoverToPartTime(gen, ptScreen.name, text)
            return
        }
        when {
            screen == CrumbsBotEngine.Screen.PREP -> {
                faRetries = 0
                faPrepReadInfo(gen)
            }
            screen == CrumbsBotEngine.Screen.LOCKED_PANEL -> {
                faRetries = 0
                faUnlockStart(gen)
            }
            screen == CrumbsBotEngine.Screen.MAP || faLooksLikeMapHud(text) -> {
                val pt = faChainTapPoint
                if (faChainTapPhase == 0 && pt != null) {
                    // v7.5: 말풍선 중심을 1.8초 봐도 안 열리면 왼쪽에 붙은 갈색 다이아를 한 번 더 탭한다
                    faChainTapPhase = 1
                    val dx = (FA_CHAIN_DIAMOND_DX * screenW).toInt()
                    val ok = AutoMoveAccessibilityService.tap((pt.x - dx).toFloat(), pt.y.toFloat())
                    if (!ok) {
                        faFinish(getString(R.string.crumbs_tap_failed))
                        return
                    }
                    faRetries = 0
                    faSetStatus("아르바이트 정찰 완료 배지(다이아) 탭")
                    diag("FA", "연계: 알바 배지 왼쪽 갈색 다이아 탭 (" + (pt.x - dx) + "," + pt.y + ") · " + FA_CHAIN_WAIT_MS + "ms 대기")
                    faFullProbe(gen, FA_CHAIN_WAIT_MS, FaState.CHAIN_TAP_WAIT)
                } else {
                    faRetries = 0
                    faPost(gen, 150) { faChainTapScout(gen) }
                }
            }
            faRetries < 1 -> {
                faRetries++
                faFullProbe(gen, FA_CHAIN_WAIT_MS, FaState.CHAIN_TAP_WAIT)
            }
            else -> {
                faRetries = 0
                faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.CHAIN_CONTINUE)
            }
        }
    }

    private fun faOnChainContinue(gen: Int, text: String, screen: CrumbsBotEngine.Screen) {
        when {
            screen == CrumbsBotEngine.Screen.MAP || faLooksLikeMapHud(text) -> {
                faRetries = 0
                faPost(gen, 150) { faChainTapScout(gen) }
            }
            faIsCloseableScreen(screen) && faRetries < 2 -> {
                faRetries++
                faCloseXThen(gen, FA_AFTER_CLOSE_MS, FaState.CHAIN_CONTINUE)
            }
            faRetries < 2 -> {
                faRetries++
                faFullProbe(gen, 500, FaState.CHAIN_CONTINUE)
            }
            else -> {
                faRetries = 0
                faChainTapScout(gen)
            }
        }
    }

    /** v7.4: 아르바이트 화면(POSTER 등)이 열렸을 때 PartTimeBotEngine 흐름으로 넘긴다. */
    private fun faHandoverToPartTime(gen: Int, ptScreen: String, text: String) {
        if (!faIsActive(gen)) return
        diag(
            "FA",
            "아르바이트 화면(" + ptScreen + ") 감지 → 아르바이트 자동화로 이관 · ocr=" +
                CrumbsBotEngine.sanitizeDiagSnippet(text, 24)
        )
        faFinish("아르바이트 연계 · " + ptScreen + " 화면 → 아르바이트 자동화로 넘김")
        ptFromFaHandover = true
        mainHandler.post { startPartTimePass(false) }
    }

    // ---------------------------------------------------------------------
    // 아르바이트 자동화 (v5)
    //   포스터 → 동행쿠키 고르기 → 자격 요건 읽기 → 골라보기 필터 → 그리드에서 고르기 →
    //   아르바이트 시작 → 의뢰중 → CLEAR → 화면 탭 → X → 의뢰 지도.
    //   의뢰 지도에서는 Auto → 아르바이트 정찰 일괄 보내기(빈 정찰 슬롯이 있을 때만).
    // 모든 지연/캡처 콜백은 세대 토큰(gen)이 살아 있을 때만 이어 간다.
    // ---------------------------------------------------------------------

    private fun ptIsActive(gen: Int): Boolean = ptRunning && gen == ptGen

    private fun ptStatusLine(message: String): String {
        val time = SimpleDateFormat("HH:mm", Locale.KOREA).format(Date(System.currentTimeMillis()))
        return "선택 " + ptPickedLocal + "/3 · 완료 " + ptDoneCount + " · " + time + " " + message
    }

    private fun ptSetStatus(message: String) {
        try {
            Prefs.setPartTimeStatus(prefs, ptStatusLine(message))
        } catch (_: Throwable) {
        }
        diag("PT", "상태: " + message)
        refreshOverlay()
    }

    private fun ptPost(gen: Int, delayMs: Long, block: () -> Unit) {
        if (!ptIsActive(gen)) return
        mainHandler.postDelayed({
            if (ptIsActive(gen)) block()
        }, delayMs)
    }

    private fun ptTapPoint(pt: Point, gen: Int): Boolean {
        if (!ptIsActive(gen)) return false
        val ok = AutoMoveAccessibilityService.tap(pt.x.toFloat(), pt.y.toFloat())
        if (!ok) ptFinish(getString(R.string.crumbs_tap_failed))
        return ok
    }

    /** 5초 틱: 아르바이트 자동화가 켜져 있고 접근성·화면 인식이 준비됐으면 한 바퀴 시작 */
    private fun maybeAutoPartTime() {
        if (!running || ptRunning) return
        if (!Prefs.isPartTimeAutoEnabled(prefs)) return
        if (!AutoMoveAccessibilityService.isRunning()) return
        val now = System.currentTimeMillis()
        // v7.8: 정찰 진행 중 대기 중이면 다음 틱까지 기다린다 (불필요한 OCR·로그 반복 방지)
        if (ptMapWaitUntil > now) return
        if (ptLastAttemptAt > 0L && now - ptLastAttemptAt < PT_INTERVAL_MS) return
        ptFromFaHandover = false
        startPartTimePass(false)
    }

    /** 아르바이트 한 바퀴 시작 (manual=true 면 스위치와 상관없이 1회 테스트) */
    private fun startPartTimePass(manual: Boolean) {
        if (!running) {
            if (manual) setStatus(getString(R.string.crumbs_status_need_capture))
            return
        }
        if (ptRunning) return
        if (!AutoMoveAccessibilityService.isRunning()) {
            if (manual) {
                Prefs.setPartTimeStatus(prefs, getString(R.string.crumbs_need_accessibility))
                refreshOverlay()
            }
            return
        }
        if (!AutoMoveAccessibilityService.tryBeginSequence()) {
            Log.i(TAG, "parttime skipped: another sequence running")
            ptSetStatus("다른 동작 실행 중 · 잠시 후 다시")
            return
        }
        val w = screenW
        val h = screenH
        if (w <= 0 || h <= 0) {
            AutoMoveAccessibilityService.endSequence()
            return
        }
        ptRunning = true
        ptManual = manual
        ptGen++
        val gen = ptGen
        // v7.8: 수동 1회 테스트는 정찰 진행 중 대기도 무시하고 바로 확인한다
        if (manual) ptMapWaitUntil = 0L
        ptClearDiamonds()
        ptScoutModalBusy = false
        ptRetries = 0
        ptPolls = 0
        ptTileTaps = 0
        ptFillTried = 0
        ptPickedLocal = 0
        ptHeaderSatisfied = 0
        ptHeaderTotal = 0
        ptReqs = ArrayList()
        ptStatuses = ArrayList()
        ptCounters = ArrayList()
        ptCurrentRow = -1
        ptPlanNeed = 0
        ptTileMode = ""
        ptTileIndex = 0
        ptTilesLeft = 0
        ptFilterQueue = emptyList()
        ptFilterIdx = 0
        ptTapPendingRow = -1
        ptTapHaveBefore = -1
        ptMissTaps = 0
        ptSelectText = ""
        ptFallbackReqs = emptyList()
        ptRecoverReason = ""
        ptRecoverTaps = 0
        ptSetStatus(if (manual) "1회 테스트 시작 · 화면 확인" else "아르바이트 자동 시작 · 화면 확인")
        ptFullProbe(gen, OVERLAY_SETTLE_MS, PtState.START)
    }

    /** 즉시 중지: 진행 중인 바퀴를 끓고 시퀀스 잠금을 푼다. */
    private fun stopPartTime(reason: String) {
        val wasRunning = ptRunning
        ptRunning = false
        ptGen++
        ptState = PtState.IDLE
        ptClearDiamonds()
        if (wasRunning) AutoMoveAccessibilityService.endSequence()
        ptLastAttemptAt = System.currentTimeMillis()
        val prev = try {
            Prefs.partTimeStatus(prefs)
        } catch (_: Throwable) {
            ""
        }
        val stopMsg = stoppedWithPrev(reason, prev)
        try {
            Prefs.setPartTimeStatus(prefs, ptStatusLine(stopMsg))
        } catch (_: Throwable) {
        }
        diag("PT", "중지: " + reason + " | 직전 상태: " + if (prev.isEmpty()) "-" else prev.take(90))
        Log.i(TAG, "parttime stopped: " + reason)
        refreshOverlay()
    }

    /** 모든 종료 경로에서 부른다: 잠금 해제 + 상태 저장. */
    private fun ptFinish(message: String) {
        if (!ptRunning) return
        ptRunning = false
        ptGen++
        AutoMoveAccessibilityService.endSequence()
        ptState = PtState.IDLE
        ptLastAttemptAt = System.currentTimeMillis()
        ptClearDiamonds()
        try {
            Prefs.setPartTimeStatus(prefs, ptStatusLine(message))
        } catch (_: Throwable) {
        }
        diag("PT", "종료: " + message)
        Log.i(TAG, "parttime finished: " + ptStatusLine(message))
        refreshOverlay()
    }

    // ---------------------------------------------------------------------
    // v7.6: 오류 시 자동 복귀 → 의뢰 지도
    //   자격 요건을 못 읽음 / 필터 못 열림 / 쿠키 선택 실패 등으로 멈출 때 SELECT·POSTER 에서
    //   얼어붙지 않고, 하단 가운데 주황 ↩(ptClosePoint) 또는 시스템 뒤로가기를 최대 2회 눌러
    //   의뢰 지도(MAP)로 돌아간다. FA 가 넘겼으면 같은 배지 30초 쿨다운 · 그 좌표 1회 건너뛰기.
    // ---------------------------------------------------------------------

    private fun ptNoteErrorRecovered() {
        if (!ptFromFaHandover) return
        ptFromFaHandover = false
        faChainCooldownUntil = System.currentTimeMillis() + FA_CHAIN_FAIL_COOLDOWN_MS
        faChainFailPoint = faChainTapPoint?.let { Point(it.x, it.y) }
        diag(
            "FA",
            "연계 실패 쿨다운 " + (FA_CHAIN_FAIL_COOLDOWN_MS / 1000) + "초 · 배지 (" +
                (faChainFailPoint?.x ?: -1) + "," + (faChainFailPoint?.y ?: -1) + ") 1회 건너뜀"
        )
    }

    /** 오류로 멈출 때: 먼저 의뢰 지도로 돌아가도록 복귀를 시도한다 (최대 2회 뒤로가기). */
    private fun ptErrorRecover(gen: Int, reason: String) {
        if (!ptIsActive(gen)) return
        ptRecoverReason = reason
        ptRecoverTaps = 0
        diag("PT", "오류 복귀 → 의뢰 지도 이동 (" + reason + ")")
        ptSetStatus("오류 복귀 → 의뢰 지도 이동")
        ptRecoverStep(gen, false)
    }

    private fun ptRecoverStep(gen: Int, useSystemBack: Boolean) {
        if (!ptIsActive(gen)) return
        if (ptRecoverTaps >= 2) {
            ptNoteErrorRecovered()
            ptFinish("오류 복귀 실패 · 중지 (" + ptRecoverReason + ")")
            return
        }
        ptRecoverTaps++
        val type: String
        val ok: Boolean
        if (useSystemBack) {
            type = "시스템 뒤로가기"
            ok = AutoMoveAccessibilityService.pressBack()
        } else {
            type = "하단 주황 ↩"
            val pt = AutoMoveAccessibilityService.ptClosePoint(screenW.toFloat(), screenH.toFloat())
            ok = AutoMoveAccessibilityService.tap(pt.x.toFloat(), pt.y.toFloat())
        }
        diag("PT", "오류 복귀 " + ptRecoverTaps + "/2 · " + type + " tap=" + ok)
        ptFullProbe(gen, 900, PtState.ERROR_RECOVER)
    }

    private fun ptOnErrorRecover(gen: Int, text: String, screen: PartTimeBotEngine.Screen) {
        if (!ptIsActive(gen)) return
        if (screen == PartTimeBotEngine.Screen.MAP) {
            diag("PT", "오류 복귀 → 의뢰 지도 이동 완료 (" + ptRecoverReason + ")")
            ptNoteErrorRecovered()
            ptFinish("오류 복귀 완료 · 의뢰 지도")
            return
        }
        diag("PT", "오류 복귀 확인: 화면=" + screen + " · ocr=" + CrumbsBotEngine.sanitizeDiagSnippet(text, 28))
        // 의뢰중(PLAYING) 같이 하단 주황 ↩ 가 없는 화면은 두 번째에 시스템 뒤로가기를 쓴다
        ptRecoverStep(gen, screen == PartTimeBotEngine.Screen.PLAYING)
    }

    private fun ptProbeRegion(
        gen: Int,
        delayMs: Long,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        scale: Int,
        hideExpandedOverlay: Boolean = false,
        action: (String) -> Unit
    ) {
        if (!ptIsActive(gen)) return
        mainHandler.postDelayed({
            if (!ptIsActive(gen)) return@postDelayed
            captureRegionNow(x0, y0, x1, y1, scale, hideExpandedOverlay) { bmp ->
                ptOcrBitmap(bmp, gen) { text -> action(text) }
            }
        }, delayMs)
    }

    private fun ptOcrBitmap(bmp: Bitmap?, gen: Int, done: (String) -> Unit) {
        if (!ptIsActive(gen)) {
            bmp?.recycle()
            return
        }
        if (bmp == null) {
            done("")
            return
        }
        val rec = recognizer
        if (rec == null) {
            bmp.recycle()
            done("")
            return
        }
        // v7.8: LD플레이어 OCR 지연 개선 — 720 폭 초과 비트맵은 줄여서 넣는다
        val rawW = bmp.width
        val rawH = bmp.height
        val ocrBmp = limitOcrWidth(bmp)
        ptLastOcrRawW = rawW
        ptLastOcrRawH = rawH
        ptLastOcrOutW = ocrBmp.width
        ptLastOcrOutH = ocrBmp.height
        ptLastOcrMs = 0L
        val t0 = System.currentTimeMillis()
        try {
            rec.process(InputImage.fromBitmap(ocrBmp, 0))
                .addOnSuccessListener { result ->
                    ptLastOcrMs = System.currentTimeMillis() - t0
                    if (ptIsActive(gen)) done(result.text)
                }
                .addOnFailureListener { e ->
                    ptLastOcrMs = System.currentTimeMillis() - t0
                    Log.w(TAG, "pt region ocr failed", e)
                    if (ptIsActive(gen)) done("")
                }
                .addOnCompleteListener { ocrBmp.recycle() }
        } catch (t: Throwable) {
            Log.w(TAG, "pt region ocr start failed", t)
            ocrBmp.recycle()
            if (ptIsActive(gen)) done("")
        }
    }

    /** 화면 전체(위 0.06W ~ 아래 0.02W)를 OCR 해서 ptOnProbe 로 보낸다. */
    private fun ptFullProbe(gen: Int, delayMs: Long, state: PtState) {
        if (!ptIsActive(gen)) return
        ptState = state
        val w = screenW
        val h = screenH
        if (w <= 0 || h <= 0) {
            ptFinish("화면 크기 없음")
            return
        }
        val x0 = (PT_PROBE_X0 * w).toInt()
        val x1 = (PT_PROBE_X1 * w).toInt()
        val y0 = (PT_PROBE_Y0 * w).toInt()
        val y1 = (h - PT_PROBE_FROM_BOTTOM * w).toInt()
        // v7.2: 펼친 오버레이가 남아 있으면 캡처 동안만 잠깐 숨긴다 (풀자동과 동일)
        ptProbeRegion(gen, delayMs, x0, y0, x1, y1, 1, true) { text ->
            if (!ptIsActive(gen)) return@ptProbeRegion
            ptOnProbe(gen, text)
        }
    }

    private fun ptOnProbe(gen: Int, text: String) {
        if (!ptIsActive(gen)) return
        val screen = PartTimeBotEngine.classifyScreen(text)
        // v7.6: SELECT 화면 전체 OCR 글자를 보관한다 (머리글 박스 빈 글자일 때 요건 폴백 판독용)
        if (screen == PartTimeBotEngine.Screen.SELECT) ptSelectText = text
        diag("PT", "판별 " + ptState + " → " + screen + " · " + ptOcrInfo() + " · ocr=" + CrumbsBotEngine.sanitizeDiagSnippet(text))
        when (ptState) {
            PtState.START -> ptOnStart(gen, text, screen)
            PtState.FILTER_WAIT -> ptOnFilterWait(gen, text, screen)
            PtState.FILTER_CLOSE_WAIT -> ptOnFilterCloseWait(gen, text, screen)
            PtState.START_CHECK -> ptOnStartCheckProbe(gen, text, screen)
            PtState.PLAYING -> ptOnPlaying(gen, text, screen)
            PtState.RESULT_WAIT -> ptOnResultWait(gen, text, screen)
            PtState.EXIT_WAIT -> ptOnExitWait(gen, text, screen)
            PtState.SCOUT_OPEN -> ptOnScoutOpen(gen, text, screen)
            PtState.SCOUT_SEND -> ptOnScoutSend(gen, text, screen)
            PtState.SCOUT_CLOSED -> ptOnScoutClosed(gen, text, screen)
            PtState.DIAMOND_WAIT -> ptOnDiamondWait(gen, text, screen)
            PtState.ERROR_RECOVER -> ptOnErrorRecover(gen, text, screen)
            else -> ptFinish("알 수 없는 상태")
        }
    }

    private fun ptOnStart(gen: Int, text: String, screen: PartTimeBotEngine.Screen) {
        when (screen) {
            PartTimeBotEngine.Screen.POSTER -> {
                val pt = AutoMoveAccessibilityService.ptPickCookiePoint(screenW.toFloat(), screenH.toFloat())
                if (!ptTapPoint(pt, gen)) return
                ptRetries = 0
                ptSetStatus("동행쿠키 고르기 탭")
                ptFullProbe(gen, 900, PtState.START)
            }
            PartTimeBotEngine.Screen.SELECT -> {
                ptRetries = 0
                ptSetStatus("자격 요건 읽는 중")
                ptReadSelectInfo(gen, 150)
            }
            PartTimeBotEngine.Screen.FILTER -> {
                // 필터 팝업이 남아 있으면 바깥을 탭해 닫는다
                val pt = AutoMoveAccessibilityService.ptFilterDismissPoint(screenW.toFloat(), screenH.toFloat())
                if (!ptTapPoint(pt, gen)) return
                ptFullProbe(gen, 600, PtState.START)
            }
            PartTimeBotEngine.Screen.PLAYING -> {
                ptPolls = 0
                ptFullProbe(gen, PT_POLL_MS, PtState.PLAYING)
            }
            PartTimeBotEngine.Screen.RESULT -> {
                val pt = AutoMoveAccessibilityService.advancePoint(screenW.toFloat(), screenH.toFloat())
                if (!ptTapPoint(pt, gen)) return
                ptSetStatus("CLEAR 확인 · 화면 탭")
                ptFullProbe(gen, 1000, PtState.RESULT_WAIT)
            }
            PartTimeBotEngine.Screen.MAP -> ptOnMapIdle(gen)
            PartTimeBotEngine.Screen.OTHER -> {
                if (ptRetries < 2) {
                    ptRetries++
                    ptFullProbe(gen, 800, PtState.START)
                } else {
                    ptRetries = 0
                    diag("PT", "아르바이트 화면 미인식 · ocr=" + CrumbsBotEngine.sanitizeDiagSnippet(text))
                    ptErrorRecover(gen, "아르바이트 화면 아님 · 대기")
                }
            }
        }
    }

    /**
     * 의뢰 지도에 있을 때 (v7.8):
     *  ① 지도에 "정찰 완료!" 갈색 다이아(아르바이트 배지)가 있으면 먼저 탭해서 아르바이트를 한다
     *  ② 없고 빈 정찰 슬롯(정찰 현황 N/4, N<4)이 있으면 Auto → 아르바이트 정찰 일괄 보내기
     *  ③ 정찰이 진행 중(4/4 · 모든 슬롯 사용중 · M:SS 타이머)이면 "정찰 진행 중"으로 안내하고 잠시 후 재확인
     */
    private fun ptOnMapIdle(gen: Int) {
        if (!ptIsActive(gen)) return
        if (Prefs.isCrumbsFullAutoEnabled(prefs) || fullAutoRunning) {
            ptFinish("의뢰 지도 · 풀자동이 담당")
            return
        }
        val now = System.currentTimeMillis()
        if (ptMapWaitUntil > now) {
            val leftMs = ptMapWaitUntil - now
            val left = if (leftMs > 120000L) ((leftMs + 59999L) / 60000L).toString() + "분"
            else ((leftMs + 999L) / 1000L).toString() + "초"
            ptFinish("의뢰 지도 · " + (if (ptMapWaitMessage.isEmpty()) "대기" else ptMapWaitMessage) + " (" + left + " 뒤 재확인)")
            return
        }
        val w = screenW
        val h = screenH
        val mub = mapUtilBox(w, h)
        ptProbeRegion(gen, 0, mub[0], mub[1], mub[2], mub[3], 2) { text ->
            if (!ptIsActive(gen)) return@ptProbeRegion
            val scout = CrumbsBotEngine.parseScoutCount(text)
            ptLastScout = scout
            diag(
                "PT",
                "지도 util: 정찰=" + (scout ?: "?") + "/" + PartTimeBotEngine.SCOUT_SLOTS +
                    " · ocr=" + CrumbsBotEngine.sanitizeDiagSnippet(text, 32)
            )
            ptScanMapDiamonds(gen, scout, text)
        }
    }

    /** v7.8: 지도 전체를 훑어 갈색 다이아 + "정찰 완료!" 알약(아르바이트 배지) 후보를 찾는다 (작업 스레드). */
    private fun ptScanMapDiamonds(gen: Int, scout: Int?, utilText: String) {
        if (!ptIsActive(gen)) return
        ptDiamondScout = scout
        ptDiamondUtilText = utilText
        val worker = workerHandler
        if (worker == null) {
            ptOnMapNoDiamond(gen, scout, utilText)
            return
        }
        val w = screenW
        val h = screenH
        if (w <= 0 || h <= 0) {
            ptFinish("화면 크기 없음")
            return
        }
        ptSetStatus("의뢰 지도 · 아르바이트 정찰 완료 배지 확인")
        worker.post {
            val found = ArrayList<FaBadge>()
            var image: Image? = null
            for (attempt in 0 until 8) {
                if (!running) break
                image = try {
                    imageReader?.acquireLatestImage()
                } catch (t: Throwable) {
                    Log.w(TAG, "pt badge acquire failed", t)
                    null
                }
                if (image != null) break
                try {
                    Thread.sleep(100L)
                } catch (_: InterruptedException) {
                    break
                }
            }
            val img = image
            if (img != null) {
                try {
                    found.addAll(scanBadgeCandidates(img, "PT"))
                } catch (t: Throwable) {
                    Log.w(TAG, "pt badge scan failed", t)
                } finally {
                    try {
                        img.close()
                    } catch (_: Throwable) {
                    }
                }
            }
            mainHandler.post {
                if (!ptIsActive(gen)) {
                    for (b in found) {
                        try {
                            b.bitmap?.recycle()
                        } catch (_: Throwable) {
                        }
                    }
                    return@post
                }
                val diamonds = found.count { it.kind == CrumbsBotEngine.BADGE_KIND_DIAMOND && !it.ownPin }
                diag("PT", "지도 배지 스캔: 후보 " + found.size + "개 · 알바 다이아 " + diamonds + "개 · " + faScanSummary)
                if (diamonds > 0) {
                    ptDiamondCandidates = found
                    ptDiamondIndex = 0
                    ptTryNextDiamond(gen)
                } else {
                    for (b in found) {
                        try {
                            b.bitmap?.recycle()
                        } catch (_: Throwable) {
                        }
                    }
                    ptOnMapNoDiamond(gen, scout, utilText)
                }
            }
        }
    }

    /** v7.8: 아르바이트 배지 후보를 하나씩 OCR → "정찰 완료!" 이면 탭한다. */
    private fun ptTryNextDiamond(gen: Int) {
        if (!ptIsActive(gen)) {
            ptClearDiamonds()
            return
        }
        while (ptDiamondIndex < ptDiamondCandidates.size) {
            val cand = ptDiamondCandidates[ptDiamondIndex]
            ptDiamondIndex++
            if (cand.kind != CrumbsBotEngine.BADGE_KIND_DIAMOND || cand.ownPin) {
                try {
                    cand.bitmap?.recycle()
                } catch (_: Throwable) {
                }
                continue
            }
            val bmp = cand.bitmap ?: continue
            val rec = recognizer
            if (rec == null) {
                bmp.recycle()
                ptFinish("OCR 준비 안 됨")
                return
            }
            ptSetStatus("아르바이트 정찰 완료 배지 확인 " + ptDiamondIndex + "/" + ptDiamondCandidates.size)
            val t0 = System.currentTimeMillis()
            try {
                rec.process(InputImage.fromBitmap(bmp, 0))
                    .addOnSuccessListener { result ->
                        ptLastOcrMs = System.currentTimeMillis() - t0
                        if (ptIsActive(gen)) ptOnDiamondOcr(gen, cand, result.text)
                    }
                    .addOnFailureListener { e ->
                        ptLastOcrMs = System.currentTimeMillis() - t0
                        Log.w(TAG, "pt badge ocr failed", e)
                        if (ptIsActive(gen)) ptPost(gen, 120) { ptTryNextDiamond(gen) }
                    }
                    .addOnCompleteListener { bmp.recycle() }
            } catch (t: Throwable) {
                Log.w(TAG, "pt badge ocr start failed", t)
                bmp.recycle()
                ptPost(gen, 120) { ptTryNextDiamond(gen) }
            }
            return
        }
        ptClearDiamonds()
        ptOnMapNoDiamond(gen, ptDiamondScout, ptDiamondUtilText)
    }

    private fun ptOnDiamondOcr(gen: Int, cand: FaBadge, text: String) {
        if (!ptIsActive(gen)) return
        val snippet = CrumbsBotEngine.sanitizeDiagSnippet(text, 20)
        val attackable = CrumbsBotEngine.isAttackableBadgeText(text)
        val scoutDone = CrumbsBotEngine.isScoutDoneBadgeText(text)
        if (text.isBlank() || !scoutDone || attackable) {
            diag(
                "PT", "알바 배지 " + ptDiamondIndex + "/" + ptDiamondCandidates.size +
                    " '" + snippet + "' → 아르바이트 배지 아님 · 스킵"
            )
            ptPost(gen, 120) { ptTryNextDiamond(gen) }
            return
        }
        ptDiamondPoint = Point(cand.cx, cand.cy)
        ptDiamondPhase = 0
        val ok = AutoMoveAccessibilityService.tap(cand.cx.toFloat(), cand.cy.toFloat())
        if (!ok) {
            ptFinish(getString(R.string.crumbs_tap_failed))
            return
        }
        diag(
            "PT", "알바 배지 탭 (" + cand.cx + "," + cand.cy + ") '" + snippet +
                "' · 말풍선 중심 · " + FA_CHAIN_WAIT_MS + "ms 대기"
        )
        ptSetStatus("아르바이트 정찰 완료 배지 탭 (" + cand.cx + "," + cand.cy + ")")
        ptFullProbe(gen, FA_CHAIN_WAIT_MS, PtState.DIAMOND_WAIT)
    }

    /** v7.8: 아르바이트 배지를 탭한 뒤 — POSTER 등이 열렸으면 아르바이트 흐름으로, 지도 그대로면 왼쪽 갈색 다이아 탭. */
    private fun ptOnDiamondWait(gen: Int, text: String, screen: PartTimeBotEngine.Screen) {
        if (!ptIsActive(gen)) return
        if (isPartTimeFlowScreen(screen)) {
            // 말풍선 OCR 로 한 번 더 확인 — 광고 포스터가 열렸다 → 기존 아르바이트 흐름으로
            ptDiamondPoint = null
            ptClearDiamonds()
            ptRetries = 0
            ptOnStart(gen, text, screen)
            return
        }
        when {
            screen == PartTimeBotEngine.Screen.MAP -> {
                val pt = ptDiamondPoint
                if (ptDiamondPhase == 0 && pt != null) {
                    // v7.5 와 같은 규칙: 말풍선 중심을 1.8초 봐도 안 열리면 왼쪽 갈색 다이아(알약 중심 −0.085W)를 한 번 더 탭
                    ptDiamondPhase = 1
                    val dx = (FA_CHAIN_DIAMOND_DX * screenW).toInt()
                    val dp = Point(pt.x - dx, pt.y)
                    val ok = AutoMoveAccessibilityService.tap(dp.x.toFloat(), dp.y.toFloat())
                    if (!ok) {
                        ptFinish(getString(R.string.crumbs_tap_failed))
                        return
                    }
                    diag("PT", "알바 배지 왼쪽 갈색 다이아 탭 (" + dp.x + "," + dp.y + ") · " + FA_CHAIN_WAIT_MS + "ms 대기")
                    ptFullProbe(gen, FA_CHAIN_WAIT_MS, PtState.DIAMOND_WAIT)
                } else {
                    ptRetries = 0
                    ptPost(gen, 150) { ptTryNextDiamond(gen) }
                }
            }
            ptRetries < 1 -> {
                ptRetries++
                ptFullProbe(gen, FA_CHAIN_WAIT_MS, PtState.DIAMOND_WAIT)
            }
            else -> {
                ptRetries = 0
                ptPost(gen, 150) { ptTryNextDiamond(gen) }
            }
        }
    }

    /** v7.8: 아르바이트 배지 후보 정리 (남은 비트맵 재활용). */
    private fun ptClearDiamonds() {
        for (i in ptDiamondIndex until ptDiamondCandidates.size) {
            try {
                ptDiamondCandidates[i].bitmap?.recycle()
            } catch (_: Throwable) {
            }
        }
        ptDiamondCandidates = emptyList()
        ptDiamondIndex = 0
        ptDiamondPoint = null
        ptDiamondPhase = 0
    }

    /** v7.8: 완료된 아르바이트 배지가 없을 때 — 정찰 보내기 / 정찰 진행 중 대기 / 잠시 뒤 재확인 */
    private fun ptOnMapNoDiamond(gen: Int, scout: Int?, utilText: String) {
        if (!ptIsActive(gen)) return
        val busy = CrumbsBotEngine.hasScoutInProgressHint(utilText)
        val waitMin = (PT_SCOUT_RECHECK_MS / 60000).coerceAtLeast(1)
        when (PartTimeBotEngine.planMapAction(scout, 0, busy)) {
            PartTimeBotEngine.MapAction.SEND_SCOUTS -> {
                val pt = AutoMoveAccessibilityService.crumbsAutoPoint(screenW.toFloat(), screenH.toFloat())
                if (!ptTapPoint(pt, gen)) return
                ptSetStatus("자동 진행 설정 열기 (정찰 " + scout + "/" + PartTimeBotEngine.SCOUT_SLOTS + ")")
                ptFullProbe(gen, 1000, PtState.SCOUT_OPEN)
            }
            PartTimeBotEngine.MapAction.WAIT_SCOUTING -> {
                ptMapWaitUntil = System.currentTimeMillis() + PT_SCOUT_RECHECK_MS
                ptMapWaitMessage = "정찰 진행 중"
                val n = if (scout != null) "정찰 " + scout + "/" + PartTimeBotEngine.SCOUT_SLOTS + " · " else ""
                diag("PT", "정찰 진행 중 (" + n + "아르바이트 배지 0개) → " + waitMin + "분 뒤 재확인")
                ptSetStatus("정찰 진행 중 (" + n + waitMin + "분 뒤 재확인)")
                ptFinish("의뢰 지도 · 정찰 진행 중 (" + n + waitMin + "분 뒤 재확인)")
            }
            PartTimeBotEngine.MapAction.CHECK_AGAIN -> {
                ptMapWaitUntil = System.currentTimeMillis() + PT_MAP_UNKNOWN_RECHECK_MS
                ptMapWaitMessage = "정찰 현황 확인 대기"
                val waitSec = (PT_MAP_UNKNOWN_RECHECK_MS / 1000).coerceAtLeast(1)
                diag("PT", "정찰 현황 판독 불가 · 아르바이트 배지 0개 → " + waitSec + "초 뒤 재확인")
                ptFinish("의뢰 지도 · 정찰 현황 확인 대기 (" + waitSec + "초 뒤 재확인)")
            }
            else -> ptFinish("의뢰 지도 · 대기")
        }
    }

    private fun ptOnScoutOpen(gen: Int, text: String, screen: PartTimeBotEngine.Screen) {
        when {
            CrumbsBotEngine.classifyScreen(text) == CrumbsBotEngine.Screen.AUTO_MODAL -> {
                // v7.8: "모든 정찰 슬롯이 사용중입니다" → 보내기를 눌러도 소용없다 → 6시 X 로 닫고 정찰 진행 중 대기
                if (CrumbsBotEngine.isAutoModalScoutBusy(text)) {
                    diag(
                        "PT",
                        "자동 진행 설정: 모든 정찰 슬롯 사용중 → 보내지 않고 6시 X 닫기 · ocr=" +
                            CrumbsBotEngine.sanitizeDiagSnippet(text, 28)
                    )
                    ptScoutModalBusy = true
                    ptSetStatus("정찰 슬롯 사용중 · 6시 X 닫기")
                    ptCloseModalThenScoutDone(gen)
                    return
                }
                ptScoutModalBusy = false
                val pt = AutoMoveAccessibilityService.scoutSendPoint(screenW.toFloat(), screenH.toFloat())
                if (!ptTapPoint(pt, gen)) return
                ptSetStatus("아르바이트 정찰 일괄 보내기 탭")
                ptFullProbe(gen, 1200, PtState.SCOUT_SEND)
            }
            screen == PartTimeBotEngine.Screen.MAP -> ptFinish("의뢰 지도 · 대기")
            ptRetries < 1 -> {
                ptRetries++
                ptFullProbe(gen, 700, PtState.SCOUT_OPEN)
            }
            else -> ptCloseModalThenScoutDone(gen)
        }
    }

    private fun ptOnScoutSend(gen: Int, text: String, screen: PartTimeBotEngine.Screen) {
        when {
            CrumbsBotEngine.classifyScreen(text) == CrumbsBotEngine.Screen.AUTO_MODAL -> {
                // 정찰을 보낸 뒤 모달이 그대로면 X 로 닫는다
                ptCloseModalThenScoutDone(gen)
            }
            screen == PartTimeBotEngine.Screen.MAP -> {
                ptLastScoutAt = System.currentTimeMillis()
                // v7.8: 방금 정찰을 보냈으면 타이머가 끝날 때까지 잠시 후 재확인
                ptMapWaitUntil = System.currentTimeMillis() + PT_SCOUT_RECHECK_MS
                ptMapWaitMessage = "정찰 진행 중"
                ptFinish("아르바이트 정찰 일괄 보냄 (" + (PT_SCOUT_RECHECK_MS / 60000).coerceAtLeast(1) + "분 뒤 정찰 완료 확인)")
            }
            ptRetries < 1 -> {
                ptRetries++
                ptFullProbe(gen, 800, PtState.SCOUT_SEND)
            }
            else -> ptCloseModalThenScoutDone(gen)
        }
    }

    private fun ptCloseModalThenScoutDone(gen: Int) {
        val pt = AutoMoveAccessibilityService.crumbsClosePoint(screenW.toFloat(), screenH.toFloat())
        diag("PT", "6시 X 탭 (" + pt.x + "," + pt.y + ") · 자동 진행 설정 닫기")
        if (!ptTapPoint(pt, gen)) return
        ptFullProbe(gen, 700, PtState.SCOUT_CLOSED)
    }

    private fun ptOnScoutClosed(gen: Int, text: String, screen: PartTimeBotEngine.Screen) {
        if (CrumbsBotEngine.classifyScreen(text) == CrumbsBotEngine.Screen.AUTO_MODAL && ptRetries < 1) {
            ptRetries++
            ptCloseModalThenScoutDone(gen)
            return
        }
        ptLastScoutAt = System.currentTimeMillis()
        ptMapWaitUntil = System.currentTimeMillis() + PT_SCOUT_RECHECK_MS
        ptMapWaitMessage = "정찰 진행 중"
        val waitMin = (PT_SCOUT_RECHECK_MS / 60000).coerceAtLeast(1)
        if (ptScoutModalBusy) {
            ptScoutModalBusy = false
            ptFinish("의뢰 지도 · 정찰 진행 중 (모든 슬롯 사용중 · " + waitMin + "분 뒤 재확인)")
        } else {
            ptFinish("아르바이트 정찰 일괄 보냄 · 정찰 진행 중 (" + waitMin + "분 뒤 재확인)")
        }
    }

    // ---- 동행 쿠키 화면 읽기 (자격 요건 머리글 + 수퍼 클리어 확률 + 요건 줄) ----

    private fun ptReadSelectInfo(gen: Int, delayMs: Long) {
        if (!ptIsActive(gen)) return
        ptState = PtState.SELECT_INFO
        val w = screenW
        val h = screenH
        if (w <= 0 || h <= 0) {
            ptFinish("화면 크기 없음")
            return
        }
        val hdrRect = intArrayOf(
            (PT_HDR_X0 * w).toInt(), (PT_HDR_Y0 * w).toInt(),
            (PT_HDR_X1 * w).toInt(), (PT_HDR_Y1 * w).toInt()
        )
        val supRect = intArrayOf(
            (PT_SUPER_X0 * w).toInt(), (PT_SUPER_Y0 * w).toInt(),
            (PT_SUPER_X1 * w).toInt(), (PT_SUPER_Y1 * w).toInt()
        )
        mainHandler.postDelayed({
            if (!ptIsActive(gen)) return@postDelayed
            val worker = workerHandler
            if (worker == null) {
                ptFinish("캡처 준비 안 됨")
                return@postDelayed
            }
            worker.post {
                var hdr: Bitmap? = null
                var sup: Bitmap? = null
                val img = grabLatestImage()
                if (img != null) {
                    try {
                        val a = cropBand(img, hdrRect[0], hdrRect[1], hdrRect[2], hdrRect[3])
                        if (a != null) hdr = upscale2x(a)
                        val b = cropBand(img, supRect[0], supRect[1], supRect[2], supRect[3])
                        if (b != null) sup = upscale2x(b)
                    } catch (t: Throwable) {
                        Log.w(TAG, "pt header crop failed", t)
                    } finally {
                        try {
                            img.close()
                        } catch (_: Throwable) {
                        }
                    }
                }
                val hdrBmp = hdr
                val supBmp = sup
                mainHandler.post {
                    if (!ptIsActive(gen)) {
                        hdrBmp?.recycle()
                        supBmp?.recycle()
                        return@post
                    }
                    ptOcrBitmap(hdrBmp, gen) { hdrText ->
                        if (!ptIsActive(gen)) return@ptOcrBitmap
                        val boxHeader = PartTimeBotEngine.parseHeader(hdrText)
                        ptOcrBitmap(supBmp, gen) { supText ->
                            if (!ptIsActive(gen)) return@ptOcrBitmap
                            val sc = PartTimeBotEngine.parseSuperClear(supText)
                            if (sc != null) ptPickedLocal = sc.picked
                            // v7.6: 머리글 박스가 비었으면 방금 읽은 SELECT 전체 OCR 글자로 폴백한다
                            //   실기기 로그: hdr='(빈글자)' 인데 전체 OCR 에는 "방어형 쿠키 포함" 이 그대로 있었다
                            var fbHeader: PartTimeBotEngine.Header? = null
                            var fbReqs: List<PartTimeBotEngine.Requirement> = emptyList()
                            if (boxHeader == null) {
                                fbHeader = PartTimeBotEngine.parseHeader(ptSelectText)
                                fbReqs = PartTimeBotEngine.parseRequirementLines(ptSelectText)
                            }
                            val header = boxHeader ?: fbHeader
                            val headLabel = when {
                                header != null -> (if (boxHeader == null) "폴백 " else "") + header.satisfied + "/" + header.total
                                fbReqs.isNotEmpty() -> "폴백 요건 " + fbReqs.size + "줄"
                                else -> "못읽음"
                            }
                            diag(
                                "PT",
                                "자격요건 머리글=" + headLabel +
                                    " · hdr='" + CrumbsBotEngine.sanitizeDiagSnippet(hdrText, 24) +
                                    "' super='" + CrumbsBotEngine.sanitizeDiagSnippet(supText, 24) +
                                    "' picked=" + ptPickedLocal
                            )
                            if (boxHeader == null && (fbHeader != null || fbReqs.isNotEmpty())) {
                                diag(
                                    "PT",
                                    "자격요건 폴백 판독: '" + CrumbsBotEngine.sanitizeDiagSnippet(ptSelectText, 60) + "' → " +
                                        (if (fbHeader != null) "머리글 " + fbHeader.satisfied + "/" + fbHeader.total + " · " else "") +
                                        fbReqs.joinToString(" / ") { it.describe() }
                                )
                            }
                            if (header == null && fbReqs.isEmpty()) {
                                if (ptRetries < 2) {
                                    ptRetries++
                                    ptReadSelectInfo(gen, 400)
                                } else {
                                    ptRetries = 0
                                    ptErrorRecover(gen, "자격 요건을 못 읽음 · 중지")
                                }
                                return@ptOcrBitmap
                            }
                            ptRetries = 0
                            if (header != null) {
                                ptHeaderSatisfied = header.satisfied
                                ptHeaderTotal = header.total.coerceIn(1, PT_ROW_MAX)
                                ptFallbackReqs = if (fbReqs.isEmpty()) emptyList() else
                                    (0 until ptHeaderTotal).map { i -> fbReqs.getOrNull(i) }
                            } else {
                                ptFallbackReqs = fbReqs.take(PT_ROW_MAX).map { it as PartTimeBotEngine.Requirement? }
                                ptHeaderSatisfied = 0
                                ptHeaderTotal = ptFallbackReqs.size.coerceIn(1, PT_ROW_MAX)
                            }
                            ptReadRows(gen)
                        }
                    }
                }
            }
        }, delayMs)
    }

    /** 요건 줄마다: 제목 OCR + 카운터 OCR + ✓ 픽셀 비율을 한 번에 캴처해서 읽는다. */
    private fun ptReadRows(gen: Int) {
        if (!ptIsActive(gen)) return
        val w = screenW
        val n = ptHeaderTotal.coerceIn(1, PT_ROW_MAX)
        val worker = workerHandler
        if (worker == null) {
            ptFinish("캡처 준비 안 됨")
            return
        }
        worker.post {
            val caps = ArrayList<PtRowCap>()
            val img = grabLatestImage()
            if (img != null) {
                try {
                    for (i in 0 until n) {
                        val cy = PartTimeBotEngine.rowCenterW(n, i) * w
                        val y0 = (cy - PT_REQ_ROW_HALF * w).toInt()
                        val y1 = (cy + PT_REQ_ROW_HALF * w).toInt()
                        val checkBright = brightRatio(
                            img,
                            intArrayOf((PT_REQ_CHECK_X0 * w).toInt(), y0, (PT_REQ_CHECK_X1 * w).toInt(), y1),
                            150
                        )
                        val titleWhite = brightRatio(
                            img,
                            intArrayOf((PT_REQ_WHITE_X0 * w).toInt(), y0, (PT_REQ_WHITE_X1 * w).toInt(), y1),
                            170
                        )
                        val t = cropBand(img, (PT_REQ_TITLE_X0 * w).toInt(), y0, (PT_REQ_TITLE_X1 * w).toInt(), y1)
                            ?.let { upscale2x(it) }
                        val c = cropBand(img, (PT_REQ_CNT_X0 * w).toInt(), y0, (PT_REQ_CNT_X1 * w).toInt(), y1)
                            ?.let { upscale2x(it) }
                        caps.add(PtRowCap(t, c, checkBright, titleWhite))
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "pt rows capture failed", t)
                } finally {
                    try {
                        img.close()
                    } catch (_: Throwable) {
                    }
                }
            }
            mainHandler.post {
                if (!ptIsActive(gen)) {
                    for (c in caps) {
                        c.title?.recycle()
                        c.counter?.recycle()
                    }
                    return@post
                }
                val reqs = ArrayList<PartTimeBotEngine.Requirement?>()
                val statuses = ArrayList<Boolean?>()
                val counters = ArrayList<PartTimeBotEngine.ReqCounter?>()
                ptOcrRowsChain(gen, n, caps, 0, reqs, statuses, counters)
            }
        }
    }

    private fun ptOcrRowsChain(
        gen: Int,
        n: Int,
        caps: List<PtRowCap>,
        idx: Int,
        reqs: MutableList<PartTimeBotEngine.Requirement?>,
        statuses: MutableList<Boolean?>,
        counters: MutableList<PartTimeBotEngine.ReqCounter?>
    ) {
        if (!ptIsActive(gen)) {
            for (k in idx until caps.size) {
                caps[k].title?.recycle()
                caps[k].counter?.recycle()
            }
            return
        }
        if (idx >= n) {
            ptReqs = reqs
            ptStatuses = statuses
            ptCounters = counters
            ptOnSelectInfoDone(gen)
            return
        }
        val cap = caps[idx]
        val sat = PartTimeBotEngine.isRowSatisfied(cap.checkBright, cap.titleWhite)
        ptOcrBitmap(cap.title, gen) { titleText ->
            if (!ptIsActive(gen)) return@ptOcrBitmap
            var req = PartTimeBotEngine.parseRequirement(titleText)
            if ((req == null || req.category == PartTimeBotEngine.Category.UNKNOWN || req.values.isEmpty()) &&
                idx < ptFallbackReqs.size
            ) {
                val fb = ptFallbackReqs[idx]
                if (fb != null) {
                    diag(
                        "PT",
                        "요건 " + (idx + 1) + "/" + n + " 폴백 요건 사용: " + fb.describe() +
                            " · 박스 ocr='" + CrumbsBotEngine.sanitizeDiagSnippet(titleText, 20) + "'"
                    )
                    req = fb
                }
            }
            ptOcrBitmap(cap.counter, gen) { cntText ->
                if (!ptIsActive(gen)) return@ptOcrBitmap
                reqs.add(req)
                statuses.add(sat)
                counters.add(PartTimeBotEngine.parseCounter(cntText))
                diag(
                    "PT",
                    "요건 " + (idx + 1) + "/" + n + " 만족=" + sat +
                        " check=" + String.format(Locale.US, "%.3f", cap.checkBright) +
                        " white=" + String.format(Locale.US, "%.3f", cap.titleWhite) +
                        " → " + (req?.let { it.category.toString() + " " + it.values + " " + it.requiredCount + "명" } ?: "해석불가") +
                        " '" + CrumbsBotEngine.sanitizeDiagSnippet(titleText, 24) +
                        "' cnt='" + CrumbsBotEngine.sanitizeDiagSnippet(cntText, 10) + "'"
                )
                ptOcrRowsChain(gen, n, caps, idx + 1, reqs, statuses, counters)
            }
        }
    }

    private fun ptOnSelectInfoDone(gen: Int) {
        if (!ptIsActive(gen)) return
        val picked = ptPickedLocal
        val plan = PartTimeBotEngine.planSelect(ptReqs, ptStatuses, ptCounters, picked)
        Log.i(
            TAG, "pt plan: picked=" + picked + " kind=" + plan.kind + " row=" + plan.rowIndex +
                " need=" + plan.need + " statuses=" + ptStatuses + " counters=" + ptCounters
        )
        diag(
            "PT",
            "계획: picked=" + picked + " kind=" + plan.kind + " row=" + plan.rowIndex + " need=" + plan.need +
                " statuses=" + ptStatuses + " counters=" + ptCounters
        )
        // 이전 타일 탭이 요건을 진전시켰는지 확인
        if (ptTapPendingRow >= 0) {
            val progressed = when (plan.kind) {
                PartTimeBotEngine.PlanKind.ALL_SATISFIED -> true
                PartTimeBotEngine.PlanKind.PICK_FOR_ROW -> {
                    val st = ptStatuses.getOrNull(ptTapPendingRow)
                    val cur = ptCounters.getOrNull(ptTapPendingRow)?.have ?: -1
                    st == true || plan.rowIndex != ptTapPendingRow ||
                        (ptTapHaveBefore >= 0 && cur > ptTapHaveBefore)
                }
                else -> false
            }
            if (progressed) ptMissTaps = 0 else ptMissTaps++
            ptTapPendingRow = -1
            if (ptMissTaps >= 2) {
                ptErrorRecover(gen, "요건 진전 없음 · 중지")
                return
            }
        }
        when (plan.kind) {
            PartTimeBotEngine.PlanKind.ALL_SATISFIED -> ptGoStartCheck(gen)
            PartTimeBotEngine.PlanKind.UNREADABLE -> ptErrorRecover(gen, "자격 요건을 해석 못함 · 중지")
            PartTimeBotEngine.PlanKind.PICK_FOR_ROW -> {
                val req = plan.requirement
                if (req == null || plan.need <= 0 || ptTileTaps >= PT_MAX_TILE_TAPS) {
                    ptErrorRecover(gen, "쿠키를 더 고를 수 없어요 · 중지")
                    return
                }
                val deselect = PartTimeBotEngine.filterDeselectIds(req)
                if (deselect.isEmpty()) {
                    ptErrorRecover(gen, "요건을 필터로 찾을 수 없어요 · 중지")
                    return
                }
                ptCurrentRow = plan.rowIndex
                ptPlanNeed = plan.need
                ptSetStatus(
                    "요건 " + (plan.rowIndex + 1) + "/" + ptReqs.size + " " + req.describe() +
                        " · 골라보기 여는 중"
                )
                ptStartFilter(gen, deselect, "REQ", plan.need)
            }
        }
    }

    // ---- 골라보기 필터 ----

    private fun ptStartFilter(gen: Int, deselectIds: List<String>, mode: String, need: Int) {
        if (!ptIsActive(gen)) return
        ptTileMode = mode
        ptTilesLeft = need
        ptFilterQueue = deselectIds
        ptFilterIdx = 0
        diag("PT", "골라보기 필터 시작 mode=" + mode + " need=" + need + " 끌 id=" + deselectIds)
        val pt = AutoMoveAccessibilityService.ptFilterPoint(screenW.toFloat(), screenH.toFloat())
        if (!ptTapPoint(pt, gen)) return
        ptFullProbe(gen, 750, PtState.FILTER_WAIT)
    }

    private fun ptOnFilterWait(gen: Int, text: String, screen: PartTimeBotEngine.Screen) {
        diag("PT", "필터 대기: screen=" + screen + " · ocr=" + CrumbsBotEngine.sanitizeDiagSnippet(text, 32))
        when (screen) {
            PartTimeBotEngine.Screen.FILTER -> {
                ptRetries = 0
                val pt = AutoMoveAccessibilityService.ptFilterAllPoint(screenW.toFloat(), screenH.toFloat())
                if (!ptTapPoint(pt, gen)) return
                ptSetStatus("골라보기 · 모두 선택")
                ptFilterIdx = 0
                ptPost(gen, 500) { ptFilterTapNext(gen) }
            }
            else -> {
                if (ptRetries < 2) {
                    ptRetries++
                    val pt = AutoMoveAccessibilityService.ptFilterPoint(screenW.toFloat(), screenH.toFloat())
                    if (!ptTapPoint(pt, gen)) return
                    ptFullProbe(gen, 750, PtState.FILTER_WAIT)
                } else {
                    ptRetries = 0
                    diag("PT", "골라보기 필터 미인식 · ocr=" + CrumbsBotEngine.sanitizeDiagSnippet(text, 32))
                    ptErrorRecover(gen, "골라보기 필터를 열지 못했어요 · 중지")
                }
            }
        }
    }

    /** "모두 선택"(전체 선택) 뒤에 이 요건만 남기도록 해당 분류의 다른 버튼들을 차례로 끈다 */
    private fun ptFilterTapNext(gen: Int) {
        if (!ptIsActive(gen)) return
        if (ptFilterIdx < ptFilterQueue.size) {
            val id = ptFilterQueue[ptFilterIdx]
            val pt = AutoMoveAccessibilityService.ptFilterPoint(
                id, screenW.toFloat(), screenH.toFloat()
            )
            ptFilterIdx++
            val tapped = if (pt != null) AutoMoveAccessibilityService.tap(pt.x.toFloat(), pt.y.toFloat()) else false
            diag("PT", "필터 버튼 끔 " + id + " @(" + (pt?.x ?: -1) + "," + (pt?.y ?: -1) + ") tap=" + tapped)
            ptPost(gen, PT_FILTER_TAP_GAP_MS) { ptFilterTapNext(gen) }
        } else {
            val dp = AutoMoveAccessibilityService.ptFilterDismissPoint(screenW.toFloat(), screenH.toFloat())
            if (!ptTapPoint(dp, gen)) return
            ptSetStatus("필터 적용 · 팝업 닫기")
            ptFullProbe(gen, 750, PtState.FILTER_CLOSE_WAIT)
        }
    }

    private fun ptOnFilterCloseWait(gen: Int, text: String, screen: PartTimeBotEngine.Screen) {
        diag("PT", "필터 닫기 확인: screen=" + screen + " · ocr=" + CrumbsBotEngine.sanitizeDiagSnippet(text, 28))
        when (screen) {
            PartTimeBotEngine.Screen.FILTER -> {
                if (ptRetries < 2) {
                    ptRetries++
                    val dp = AutoMoveAccessibilityService.ptFilterDismissPoint(screenW.toFloat(), screenH.toFloat())
                    if (!ptTapPoint(dp, gen)) return
                    ptFullProbe(gen, 700, PtState.FILTER_CLOSE_WAIT)
                } else {
                    ptRetries = 0
                    ptErrorRecover(gen, "필터 팝업을 닫지 못했어요 · 중지")
                }
            }
            PartTimeBotEngine.Screen.SELECT -> {
                ptRetries = 0
                ptTileIndex = 0
                ptSetStatus(if (ptTileMode == "FILL") "빈 자리 쿠키 고르는 중" else "요건에 맞는 쿠키 고르는 중")
                ptScanTile(gen, 150)
            }
            else -> {
                if (ptRetries < 2) {
                    ptRetries++
                    ptFullProbe(gen, 600, PtState.FILTER_CLOSE_WAIT)
                } else {
                    ptRetries = 0
                    ptErrorRecover(gen, "동행 쿠키 화면을 확인하지 못했어요 · 중지")
                }
            }
        }
    }

    // ---- 그리드에서 쿠키 타일 고르기 ----

    private fun ptScanTile(gen: Int, delayMs: Long) {
        if (!ptIsActive(gen)) return
        ptState = PtState.TILE_SCAN
        if (ptTilesLeft <= 0) {
            ptTilePhaseDone(gen, 300)
            return
        }
        if (ptTileIndex >= PartTimeBotEngine.GRID_COLS * PartTimeBotEngine.GRID_ROWS) {
            ptTilePhaseDone(gen, 300)
            return
        }
        val idx = ptTileIndex
        ptTileIndex++
        val col = idx % PartTimeBotEngine.GRID_COLS
        val row = idx / PartTimeBotEngine.GRID_COLS
        mainHandler.postDelayed({
            if (!ptIsActive(gen)) return@postDelayed
            val worker = workerHandler
            if (worker == null) {
                ptFinish("캡처 준비 안 됨")
                return@postDelayed
            }
            val w = screenW
            val c = AutoMoveAccessibilityService.ptTilePoint(col, row, screenW.toFloat(), screenH.toFloat())
            val tileHalf: Float = if (ScreenProfile.isTablet(Prefs.deviceProfile(prefs), screenW.toFloat(), screenH.toFloat()))
                TabletGeometry.PT_TILE_HALF else PT_TILE_HALF.toFloat()
            val half = (tileHalf * w).toInt()
            worker.post {
                var out: Bitmap? = null
                val img = grabLatestImage()
                if (img != null) {
                    try {
                        val b = cropBand(img, c.x - half, c.y - half, c.x + half, c.y + half)
                        if (b != null) out = upscale2x(b)
                    } catch (t: Throwable) {
                        Log.w(TAG, "pt tile crop failed", t)
                    } finally {
                        try {
                            img.close()
                        } catch (_: Throwable) {
                        }
                    }
                }
                val bmp = out
                mainHandler.post {
                    if (!ptIsActive(gen)) {
                        bmp?.recycle()
                        return@post
                    }
                    ptOcrBitmap(bmp, gen) { text ->
                        if (!ptIsActive(gen)) return@ptOcrBitmap
                        if (PartTimeBotEngine.isPickedTileText(text)) {
                            // 이미 편성된 쿠키 → 건넌다
                            diag("PT", "타일 " + (idx + 1) + "/25 r" + (row + 1) + "c" + (col + 1) + " 이미 편성 → 건넘 '" + CrumbsBotEngine.sanitizeDiagSnippet(text, 14) + "'")
                            ptScanTile(gen, 40)
                            return@ptOcrBitmap
                        }
                        diag("PT", "타일 " + (idx + 1) + "/25 r" + (row + 1) + "c" + (col + 1) + " @(" + c.x + "," + c.y + ") 탭 · ocr='" + CrumbsBotEngine.sanitizeDiagSnippet(text, 18) + "'")
                        if (!AutoMoveAccessibilityService.tap(c.x.toFloat(), c.y.toFloat())) {
                            ptFinish(getString(R.string.crumbs_tap_failed))
                            return@ptOcrBitmap
                        }
                        ptTileTaps++
                        ptTilesLeft--
                        ptPickedLocal = (ptPickedLocal + 1).coerceAtMost(PartTimeBotEngine.MAX_SLOTS)
                        if (ptTileMode == "REQ") {
                            ptTapPendingRow = ptCurrentRow
                            ptTapHaveBefore = ptCounters.getOrNull(ptCurrentRow)?.have ?: -1
                        }
                        Log.i(TAG, "pt tap tile r" + row + " c" + col + " mode=" + ptTileMode + " picked=" + ptPickedLocal)
                        ptSetStatus("쿠키 선택 (" + (row + 1) + "행 " + (col + 1) + "열)")
                        if (ptTilesLeft <= 0) {
                            ptTilePhaseDone(gen, 900)
                        } else if (ptTileMode == "FILL") {
                            ptScanTile(gen, 700)
                        } else {
                            // 요건 모드: 한 장마다 다시 읽어 다음 판단 (다른 요건도 함께 채워졌는지 반영)
                            ptReadSelectInfo(gen, 900)
                        }
                    }
                }
            }
        }, delayMs)
    }

    private fun ptTilePhaseDone(gen: Int, delayMs: Long) {
        if (!ptIsActive(gen)) return
        if (ptTileMode == "FILL") {
            ptPost(gen, delayMs) { ptGoStartCheck(gen) }
        } else {
            ptPost(gen, delayMs) { ptReadSelectInfo(gen, 0) }
        }
    }

    // ---- 아르바이트 시작 버튼 확인 → 탭 ----

    private fun ptGoStartCheck(gen: Int) {
        if (!ptIsActive(gen)) return
        ptFullProbe(gen, 100, PtState.START_CHECK)
    }

    private fun ptOnStartCheckProbe(gen: Int, text: String, screen: PartTimeBotEngine.Screen) {
        when (screen) {
            PartTimeBotEngine.Screen.SELECT -> {
                ptRetries = 0
                val sc = PartTimeBotEngine.parseSuperClear(text)
                if (sc != null) ptPickedLocal = sc.picked
                val w = screenW
                val rect = intArrayOf(
                    (PT_STARTBOX_X0 * w).toInt(), (PT_STARTBOX_Y0 * w).toInt(),
                    (PT_STARTBOX_X1 * w).toInt(), (PT_STARTBOX_Y1 * w).toInt()
                )
                val worker = workerHandler
                if (worker == null) {
                    ptFinish("캡처 준비 안 됨")
                    return
                }
                worker.post {
                    var ratio = 0.0
                    val img = grabLatestImage()
                    if (img != null) {
                        try {
                            ratio = orangeRatio(img, rect)
                        } catch (t: Throwable) {
                            Log.w(TAG, "pt start button scan failed", t)
                        } finally {
                            try {
                                img.close()
                            } catch (_: Throwable) {
                            }
                        }
                    }
                    val r = ratio
                    mainHandler.post {
                        if (ptIsActive(gen)) ptOnStartButton(gen, r)
                    }
                }
            }
            PartTimeBotEngine.Screen.RESULT -> {
                val pt = AutoMoveAccessibilityService.advancePoint(screenW.toFloat(), screenH.toFloat())
                if (!ptTapPoint(pt, gen)) return
                ptFullProbe(gen, 1000, PtState.RESULT_WAIT)
            }
            else -> {
                if (ptRetries < 2) {
                    ptRetries++
                    ptFullProbe(gen, 600, PtState.START_CHECK)
                } else {
                    ptRetries = 0
                    ptErrorRecover(gen, "동행 쿠키 화면 아님 · 중지")
                }
            }
        }
    }

    private fun ptOnStartButton(gen: Int, orangeRatio: Double) {
        if (!ptIsActive(gen)) return
        val enabled = PartTimeBotEngine.isStartEnabled(orangeRatio)
        Log.i(
            TAG, "pt start button orange=" + String.format(Locale.US, "%.3f", orangeRatio) +
                " enabled=" + enabled + " picked=" + ptPickedLocal
        )
        diag("PT", "시작 버튼 주황=" + String.format(Locale.US, "%.3f", orangeRatio) + " 활성=" + enabled + " picked=" + ptPickedLocal)
        if (enabled) {
            val pt = AutoMoveAccessibilityService.ptStartPoint(screenW.toFloat(), screenH.toFloat())
            if (!ptTapPoint(pt, gen)) return
            ptPolls = 0
            ptSetStatus("아르바이트 시작 탭")
            ptFullProbe(gen, 1200, PtState.PLAYING)
            return
        }
        val fill = PartTimeBotEngine.fillCount(ptPickedLocal)
        if (fill > 0 && ptFillTried < 1 && ptTileTaps < PT_MAX_TILE_TAPS) {
            ptFillTried++
            ptSetStatus("시작 버튼 비활성 · 남은 " + fill + "자리 채우기")
            // 필터 초기화(모두 선택) 후 아무 쿠키나 채운다
            ptStartFilter(gen, emptyList(), "FILL", fill)
            return
        }
        ptErrorRecover(gen, "아르바이트 시작 버튼이 비활성 · 중지")
    }

    private fun ptOnPlaying(gen: Int, text: String, screen: PartTimeBotEngine.Screen) {
        when (screen) {
            PartTimeBotEngine.Screen.RESULT -> {
                ptDoneCount++
                ptSetStatus("CLEAR 확인")
                val pt = AutoMoveAccessibilityService.advancePoint(screenW.toFloat(), screenH.toFloat())
                if (!ptTapPoint(pt, gen)) return
                ptFullProbe(gen, 1000, PtState.RESULT_WAIT)
            }
            PartTimeBotEngine.Screen.SELECT -> {
                ptRetries = 0
                ptFullProbe(gen, 400, PtState.START)
            }
            else -> {
                if (ptPolls >= PT_MAX_POLLS) {
                    ptErrorRecover(gen, "의뢰 결과 대기 시간 초과 · 중지")
                } else {
                    ptPolls++
                    ptFullProbe(gen, PT_POLL_MS, PtState.PLAYING)
                }
            }
        }
    }

    private fun ptOnResultWait(gen: Int, text: String, screen: PartTimeBotEngine.Screen) {
        when (screen) {
            PartTimeBotEngine.Screen.SELECT, PartTimeBotEngine.Screen.POSTER -> {
                ptRetries = 0
                val pt = AutoMoveAccessibilityService.ptClosePoint(screenW.toFloat(), screenH.toFloat())
                if (!ptTapPoint(pt, gen)) return
                ptSetStatus("결과 확인 · 의뢰 지도로 나가기")
                ptFullProbe(gen, 800, PtState.EXIT_WAIT)
            }
            PartTimeBotEngine.Screen.RESULT -> {
                if (ptRetries < 2) {
                    ptRetries++
                    val pt = AutoMoveAccessibilityService.advancePoint(screenW.toFloat(), screenH.toFloat())
                    if (!ptTapPoint(pt, gen)) return
                    ptFullProbe(gen, 1000, PtState.RESULT_WAIT)
                } else {
                    ptRetries = 0
                    ptErrorRecover(gen, "결과 화면을 닫지 못했어요 · 중지")
                }
            }
            else -> {
                if (ptRetries < 3) {
                    ptRetries++
                    ptFullProbe(gen, 700, PtState.RESULT_WAIT)
                } else {
                    ptRetries = 0
                    ptFinish("아르바이트 완료")
                }
            }
        }
    }

    private fun ptOnExitWait(gen: Int, text: String, screen: PartTimeBotEngine.Screen) {
        when (screen) {
            PartTimeBotEngine.Screen.MAP -> ptFinish("아르바이트 완료 · 의뢰 지도 복귀")
            PartTimeBotEngine.Screen.SELECT, PartTimeBotEngine.Screen.POSTER -> {
                if (ptRetries < 2) {
                    ptRetries++
                    val pt = AutoMoveAccessibilityService.ptClosePoint(screenW.toFloat(), screenH.toFloat())
                    if (!ptTapPoint(pt, gen)) return
                    ptFullProbe(gen, 800, PtState.EXIT_WAIT)
                } else {
                    ptRetries = 0
                    ptFinish("아르바이트 완료")
                }
            }
            else -> {
                if (CrumbsBotEngine.containsAny(text, "의뢰지도", "부스러기", "교환소")) {
                    ptFinish("아르바이트 완료 · 의뢰 지도 복귀")
                } else if (ptRetries < 2) {
                    ptRetries++
                    ptFullProbe(gen, 700, PtState.EXIT_WAIT)
                } else {
                    ptRetries = 0
                    ptFinish("아르바이트 완료")
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // 아레나 자동 도전 (v5)
    // ---------------------------------------------------------------------

    private fun arIsActive(gen: Int): Boolean = arRunning && gen == arGen

    private fun arStatusLine(message: String): String {
        val time = SimpleDateFormat("HH:mm", Locale.KOREA).format(Date(System.currentTimeMillis()))
        // v7.1: 화면에 보이는 "85/6" 처럼 분모까지 그대로 보여 준다 (없으면 예전처럼 숫자/물음표)
        val tickets = when {
            arTicketLabel.isNotEmpty() -> arTicketLabel
            arTickets >= 0 -> arTickets.toString()
            else -> "?"
        }
        return "도전 " + arChallenges + " · 승리 " + arWins + " · 새로고침 " +
            (arFreeRefreshes + arPaidRefreshes) + " · 티켓 " + tickets + " · " + time + " " + message
    }

    private fun arSetStatus(message: String) {
        try {
            Prefs.setArenaStatus(prefs, arStatusLine(message))
        } catch (_: Throwable) {
        }
        diag("AR", "상태: " + message)
        refreshOverlay()
    }

    private fun arTapPoint(pt: Point, gen: Int): Boolean {
        if (!arIsActive(gen)) return false
        val ok = AutoMoveAccessibilityService.tap(pt.x.toFloat(), pt.y.toFloat())
        if (!ok) arFinish(getString(R.string.crumbs_tap_failed))
        return ok
    }

    private fun arPowerText(v: Double?): String {
        if (v == null) return "?"
        return CpParser.formatPower(v.roundToLong())
    }

    /** 5초 틱: 아레나 자동 도전이 켜져 있고 접근성·화면 인식이 준비됐으면 한 바퀴 시작 */
    private fun maybeAutoArena() {
        if (!running || arRunning) return
        if (!Prefs.isArenaAutoEnabled(prefs)) return
        if (!AutoMoveAccessibilityService.isRunning()) return
        val now = System.currentTimeMillis()
        if (arLastAttemptAt > 0L && now - arLastAttemptAt < AR_INTERVAL_MS) return
        startArenaPass(false)
    }

    private fun startArenaPass(manual: Boolean) {
        if (!running) {
            if (manual) setStatus(getString(R.string.crumbs_status_need_capture))
            return
        }
        if (arRunning) return
        if (!AutoMoveAccessibilityService.isRunning()) {
            if (manual) {
                Prefs.setArenaStatus(prefs, getString(R.string.crumbs_need_accessibility))
                refreshOverlay()
            }
            return
        }
        if (!AutoMoveAccessibilityService.tryBeginSequence()) {
            Log.i(TAG, "arena skipped: another sequence running")
            arSetStatus("다른 동작 실행 중 · 잠시 후 다시")
            return
        }
        val w = screenW
        val h = screenH
        if (w <= 0 || h <= 0) {
            AutoMoveAccessibilityService.endSequence()
            return
        }
        arRunning = true
        arGen++
        val gen = arGen
        arRetries = 0
        arBattlePolls = 0
        arChallenges = 0
        arWins = 0
        arPaidRefreshes = 0
        arFreeRefreshes = 0
        arTickets = -1
        arTicketLabel = ""
        arSetStatus(if (manual) "1회 테스트 시작 · 아레나 확인" else "아레나 자동 시작 · 화면 확인")
        arFullProbe(gen, OVERLAY_SETTLE_MS, ArState.START)
    }

    /** 즉시 중지: 진행 중인 바퀴를 끓고 시퀀스 잠금을 푼다. */
    private fun stopArena(reason: String) {
        val wasRunning = arRunning
        arRunning = false
        arGen++
        if (wasRunning) AutoMoveAccessibilityService.endSequence()
        arLastAttemptAt = System.currentTimeMillis()
        val prev = try {
            Prefs.arenaStatus(prefs)
        } catch (_: Throwable) {
            ""
        }
        val stopMsg = stoppedWithPrev(reason, prev)
        try {
            Prefs.setArenaStatus(prefs, arStatusLine(stopMsg))
        } catch (_: Throwable) {
        }
        diag("AR", "중지: " + reason + " | 직전 상태: " + if (prev.isEmpty()) "-" else prev.take(90))
        Log.i(TAG, "arena stopped: " + reason)
        refreshOverlay()
    }

    private fun arFinish(message: String) {
        if (!arRunning) return
        arRunning = false
        arGen++
        AutoMoveAccessibilityService.endSequence()
        arLastAttemptAt = System.currentTimeMillis()
        try {
            Prefs.setArenaStatus(prefs, arStatusLine(message))
        } catch (_: Throwable) {
        }
        diag("AR", "종료: " + message)
        Log.i(TAG, "arena finished: " + arStatusLine(message))
        refreshOverlay()
    }

    private fun arProbeRegion(
        gen: Int,
        delayMs: Long,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        scale: Int,
        action: (String) -> Unit
    ) {
        if (!arIsActive(gen)) return
        mainHandler.postDelayed({
            if (!arIsActive(gen)) return@postDelayed
            captureRegionNow(x0, y0, x1, y1, scale) { bmp ->
                arOcrBitmap(bmp, gen) { text -> action(text) }
            }
        }, delayMs)
    }

    private fun arOcrBitmap(bmp: Bitmap?, gen: Int, done: (String) -> Unit) {
        if (!arIsActive(gen)) {
            bmp?.recycle()
            return
        }
        if (bmp == null) {
            done("")
            return
        }
        val rec = recognizer
        if (rec == null) {
            bmp.recycle()
            done("")
            return
        }
        try {
            rec.process(InputImage.fromBitmap(bmp, 0))
                .addOnSuccessListener { result -> if (arIsActive(gen)) done(result.text) }
                .addOnFailureListener { e ->
                    Log.w(TAG, "arena region ocr failed", e)
                    if (arIsActive(gen)) done("")
                }
                .addOnCompleteListener { bmp.recycle() }
        } catch (t: Throwable) {
            Log.w(TAG, "arena region ocr start failed", t)
            bmp.recycle()
            if (arIsActive(gen)) done("")
        }
    }

    private fun arFullProbe(gen: Int, delayMs: Long, state: ArState) {
        if (!arIsActive(gen)) return
        arState = state
        val w = screenW
        val h = screenH
        if (w <= 0 || h <= 0) {
            arFinish("화면 크기 없음")
            return
        }
        val x0 = (FA_PROBE_X0 * w).toInt()
        val x1 = (FA_PROBE_X1 * w).toInt()
        val y0 = (FA_PROBE_Y0 * w).toInt()
        val y1 = (h - FA_PROBE_FROM_BOTTOM * w).toInt()
        arProbeRegion(gen, delayMs, x0, y0, x1, y1, 1) { text ->
            if (!arIsActive(gen)) return@arProbeRegion
            arOnProbe(gen, text)
        }
    }

    private fun arOnProbe(gen: Int, text: String) {
        if (!arIsActive(gen)) return
        val screen = ArenaBotEngine.classifyScreen(text)
        when (arState) {
            ArState.START -> arOnStart(gen, text, screen)
            else -> arFinish("알 수 없는 상태")
        }
    }

    private fun arOnStart(gen: Int, text: String, screen: ArenaBotEngine.Screen) {
        when (screen) {
            ArenaBotEngine.Screen.ARENA -> {
                arRetries = 0
                arBattlePolls = 0
                arReadInfo(gen, 120)
            }
            ArenaBotEngine.Screen.CONFIRM -> {
                val pt = AutoMoveAccessibilityService.arenaConfirmPoint(screenW.toFloat(), screenH.toFloat())
                if (!arTapPoint(pt, gen)) return
                arSetStatus("크리스탈 사용 확인 탭")
                arFullProbe(gen, AR_AFTER_TAP_MS, ArState.START)
            }
            ArenaBotEngine.Screen.RESULT -> {
                val res = ArenaBotEngine.parseResult(text)
                if (res == "WIN") arWins++
                Log.i(TAG, "arena result: " + res)
                val pt = AutoMoveAccessibilityService.arenaResultNextPoint(screenW.toFloat(), screenH.toFloat())
                if (!arTapPoint(pt, gen)) return
                arSetStatus(if (res == "WIN") "승리! 다음 상대 도전" else "결과 확인 · 다음 상대 도전")
                arFullProbe(gen, AR_AFTER_CHALLENGE_MS, ArState.START)
            }
            ArenaBotEngine.Screen.BATTLE -> {
                if (arBattlePolls >= ArenaBotEngine.BATTLE_MAX_POLLS) {
                    arFinish("전투 대기 시간 초과 · 중지")
                    return
                }
                arBattlePolls++
                arFullProbe(gen, AR_BATTLE_POLL_MS, ArState.START)
            }
            ArenaBotEngine.Screen.OTHER -> {
                if (arChallenges > 0 && arBattlePolls < ArenaBotEngine.BATTLE_MAX_POLLS) {
                    // 도전 직후 전투/전환 화면은 잠시 기다린다
                    arBattlePolls++
                    arFullProbe(gen, AR_BATTLE_POLL_MS, ArState.START)
                } else if (arRetries < 2) {
                    arRetries++
                    arFullProbe(gen, 800, ArState.START)
                } else {
                    arRetries = 0
                    arFinish("아레나 화면 아님 · 대기")
                }
            }
        }
    }

    /** 도전 상대 화면에서: 상대 글자색(빨강/흰) + 상대·내 투력 OCR + 티켓 + 오른쪽 버튼 글자를 한 번에 캴처 */
    private fun arReadInfo(gen: Int, delayMs: Long) {
        if (!arIsActive(gen)) return
        arState = ArState.INFO
        val w = screenW
        val h = screenH
        if (w <= 0 || h <= 0) {
            arFinish("화면 크기 없음")
            return
        }
        mainHandler.postDelayed({
            if (!arIsActive(gen)) return@postDelayed
            val worker = workerHandler
            if (worker == null) {
                arFinish("캡처 준비 안 됨")
                return@postDelayed
            }
            worker.post {
                val arTab = ScreenProfile.isTablet(Prefs.deviceProfile(prefs), w.toFloat(), h.toFloat())
                val oppRect = if (arTab) tabBox(TabletGeometry.arOppBox(w.toFloat()))
                    else intArrayOf((AR_OPP_X0 * w).toInt(), (AR_OPP_Y0 * w).toInt(), (AR_OPP_X1 * w).toInt(), (AR_OPP_Y1 * w).toInt())
                val myRect = if (arTab) tabBox(TabletGeometry.arMyBox(w.toFloat()))
                    else intArrayOf((AR_MY_X0 * w).toInt(), (AR_MY_Y0 * w).toInt(), (AR_MY_X1 * w).toInt(), (AR_MY_Y1 * w).toInt())
                val tkRect = if (arTab) tabBox(TabletGeometry.arTicketBox(w.toFloat()))
                    else intArrayOf((AR_TICKET_X0 * w).toInt(), (AR_TICKET_Y0 * w).toInt(), (AR_TICKET_X1 * w).toInt(), (AR_TICKET_Y1 * w).toInt())
                val btRect = if (arTab) tabBox(TabletGeometry.arRbtnBox(w.toFloat()))
                    else intArrayOf((AR_RBTN_X0 * w).toInt(), (AR_RBTN_Y0 * w).toInt(), (AR_RBTN_X1 * w).toInt(), (AR_RBTN_Y1 * w).toInt())
                var oppBmp: Bitmap? = null
                var myBmp: Bitmap? = null
                var tkBmp: Bitmap? = null
                var btBmp: Bitmap? = null
                var red = 0.0
                var white = 0.0
                val img = grabLatestImage()
                if (img != null) {
                    try {
                        red = redPowerRatio(img, oppRect)
                        white = whitePowerRatio(img, oppRect)
                        oppBmp = cropBand(img, oppRect[0], oppRect[1], oppRect[2], oppRect[3])?.let { upscaleFactor(it, 3) }
                        myBmp = cropBand(img, myRect[0], myRect[1], myRect[2], myRect[3])?.let { upscale2x(it) }
                        tkBmp = cropBand(img, tkRect[0], tkRect[1], tkRect[2], tkRect[3])?.let { upscale2x(it) }
                        btBmp = cropBand(img, btRect[0], btRect[1], btRect[2], btRect[3])?.let { upscale2x(it) }
                    } catch (t: Throwable) {
                        Log.w(TAG, "arena info capture failed", t)
                    } finally {
                        try {
                            img.close()
                        } catch (_: Throwable) {
                        }
                    }
                }
                val o = oppBmp
                val m = myBmp
                val tk = tkBmp
                val bt = btBmp
                mainHandler.post {
                    if (!arIsActive(gen)) {
                        o?.recycle()
                        m?.recycle()
                        tk?.recycle()
                        bt?.recycle()
                        return@post
                    }
                    arInfoRed = red
                    arInfoWhite = white
                    arOcrBitmap(o, gen) { oppText ->
                        if (!arIsActive(gen)) return@arOcrBitmap
                        arInfoOppText = oppText
                        arOcrBitmap(m, gen) { myText ->
                            if (!arIsActive(gen)) return@arOcrBitmap
                            arInfoMyText = myText
                            arOcrBitmap(tk, gen) { tkText ->
                                if (!arIsActive(gen)) return@arOcrBitmap
                                arInfoTicketText = tkText
                                arOcrBitmap(bt, gen) { btText ->
                                    if (!arIsActive(gen)) return@arOcrBitmap
                                    arInfoBtnText = btText
                                    arDecide(gen)
                                }
                            }
                        }
                    }
                }
            }
        }, delayMs)
    }

    private fun arDecide(gen: Int) {
        if (!arIsActive(gen)) return
        val tickets = ArenaBotEngine.parseTickets(arInfoTicketText)
        if (tickets != null) arTickets = tickets
        // v7.1: 티켓 표시는 "85/6" 처럼 분모까지 (· 분모 1..9 검증은 ArenaBotEngine.parseTicketsPair)
        val ticketLabel = ArenaBotEngine.formatTickets(arInfoTicketText)
        if (ticketLabel != null) arTicketLabel = ticketLabel
        val myPower = CrumbsBotEngine.parsePower(arInfoMyText)
        val enemyPower = CrumbsBotEngine.parsePower(arInfoOppText)
        val color = ArenaBotEngine.opponentColor(arInfoRed, arInfoWhite)
        val stronger = ArenaBotEngine.isOpponentStronger(color, enemyPower, myPower)
        val kind = ArenaBotEngine.classifyRefreshButton(arInfoBtnText)
        Log.i(
            TAG, "arena info: tickets=" + tickets + " color=" + color +
                " red=" + String.format(Locale.US, "%.3f", arInfoRed) +
                " white=" + String.format(Locale.US, "%.3f", arInfoWhite) +
                " my=" + myPower + " enemy=" + enemyPower + " stronger=" + stronger + " btn=" + kind
        )
        if (ArenaBotEngine.isTicketsEmpty(tickets)) {
            arFinish("티켓 소진 · 완료")
            return
        }
        if (stronger == null) {
            if (arRetries < 2) {
                arRetries++
                arReadInfo(gen, 500)
            } else {
                arRetries = 0
                arFinish("상대 전투력을 판별하지 못했어요 · 안전 중지")
            }
            return
        }
        arRetries = 0
        if (stronger) {
            val useDiamond = Prefs.isArenaUseDiamondEnabled(prefs)
            val maxRefresh = Prefs.arenaMaxRefresh(prefs)
            val decision = ArenaBotEngine.decideRefresh(useDiamond, maxRefresh, arPaidRefreshes, kind)
            when (decision) {
                ArenaBotEngine.RefreshDecision.STOP_LIMIT -> {
                    arFinish("새로고침 안전 한도(" + ArenaBotEngine.limitLabel(maxRefresh) + ") 도달 · 중지")
                    return
                }
                ArenaBotEngine.RefreshDecision.STOP_DIAMOND_OFF -> {
                    arFinish("강한 상대 · 다이아 새로고침 꺼짐 · 중지")
                    return
                }
                ArenaBotEngine.RefreshDecision.TAP_FREE,
                ArenaBotEngine.RefreshDecision.TAP_PAID -> {
                    if (decision == ArenaBotEngine.RefreshDecision.TAP_PAID) {
                        arPaidRefreshes++
                    } else {
                        arFreeRefreshes++
                    }
                    val pt = AutoMoveAccessibilityService.arenaRefreshPoint(screenW.toFloat(), screenH.toFloat())
                    if (!arTapPoint(pt, gen)) return
                    arSetStatus(
                        "강한 상대(" + arPowerText(enemyPower) + " > " + arPowerText(myPower) + ") · " +
                            (if (kind == ArenaBotEngine.RefreshKind.FREE) "다음 상대" else "새로고침") + " 탭"
                    )
                    arFullProbe(gen, AR_AFTER_REFRESH_MS, ArState.START)
                }
            }
            return
        }
        if (arChallenges >= ArenaBotEngine.MAX_CHALLENGES) {
            arFinish("도전 상한(" + ArenaBotEngine.MAX_CHALLENGES + "회) 도달 · 중지")
            return
        }
        val pt = AutoMoveAccessibilityService.arenaChallengePoint(screenW.toFloat(), screenH.toFloat())
        if (!arTapPoint(pt, gen)) return
        arChallenges++
        arBattlePolls = 0
        arSetStatus("도전하기 탭 (나 " + arPowerText(myPower) + " ≥ 상대 " + arPowerText(enemyPower) + ")")
        arFullProbe(gen, AR_AFTER_CHALLENGE_MS, ArState.START)
    }

    // ---------------------------------------------------------------------
    // 길드 토벌전 자동 재도전 (v7.3 · v7.4 속도 개선)
    //   START(화면 확인) → 도전하기! 탭 → BATTLE_WAIT(2.0초 폴링 · BATTLE OVER! 대기)
    //   → RESULT_SETTLE(0.6초 대기 · X 버튼은 e_03 에서 이미 보임) → X 탭
    //   → AFTER_CLOSE(0.45초 대기 · 로비 복귀 확인) → 다시 도전하기! … 스위치 OFF 까지
    //   * 실측 좌표·문구는 GuildRaidBotEngine (420×902 f_01 · 320×687 e_03~e_12)
    // ---------------------------------------------------------------------

    private fun grIsActive(gen: Int): Boolean = grRunning && gen == grGen

    private fun grStatusLine(message: String): String {
        val time = SimpleDateFormat("HH:mm", Locale.KOREA).format(Date(System.currentTimeMillis()))
        return GuildRaidBotEngine.formatStatusLine(Prefs.guildRaidCount(prefs), time, message)
    }

    private fun grSetStatus(message: String) {
        try {
            Prefs.setGuildRaidStatus(prefs, grStatusLine(message))
        } catch (_: Throwable) {
        }
        diag("토벌전", "상태: " + message)
        refreshOverlay()
    }

    private fun grTapPoint(pt: Point, gen: Int): Boolean {
        if (!grIsActive(gen)) return false
        val ok = AutoMoveAccessibilityService.tap(pt.x.toFloat(), pt.y.toFloat())
        if (!ok) grFinish(getString(R.string.crumbs_tap_failed))
        return ok
    }

    /** 5초 틱: 길드 토벌전 자동 재도전이 켜져 있고 접근성·화면 인식이 준비됐으면 한 바퀴 시작 */
    private fun maybeAutoGuildRaid() {
        if (!running || grRunning) return
        if (!Prefs.isGuildRaidEnabled(prefs)) return
        if (!AutoMoveAccessibilityService.isRunning()) return
        val now = System.currentTimeMillis()
        if (grLastAttemptAt > 0L && now - grLastAttemptAt < GuildRaidBotEngine.INTERVAL_MS) return
        startGuildRaidPass(false)
    }

    /** 길드 토벌전 자동 재도전 시작 (manual=true 면 스위치와 상관없이 1회 테스트) */
    private fun startGuildRaidPass(manual: Boolean) {
        if (!running) {
            if (manual) setStatus(getString(R.string.crumbs_status_need_capture))
            return
        }
        if (grRunning) return
        if (!AutoMoveAccessibilityService.isRunning()) {
            if (manual) {
                Prefs.setGuildRaidStatus(prefs, getString(R.string.crumbs_need_accessibility))
                refreshOverlay()
            }
            return
        }
        if (!AutoMoveAccessibilityService.tryBeginSequence()) {
            Log.i(TAG, "guild raid skipped: another sequence running")
            grSetStatus("다른 동작 실행 중 · 잠시 후 다시")
            return
        }
        val w = screenW
        val h = screenH
        if (w <= 0 || h <= 0) {
            AutoMoveAccessibilityService.endSequence()
            return
        }
        grRunning = true
        grGen++
        val gen = grGen
        grBattlePolls = 0
        grTapCount = 0
        grLobbyMisses = 0
        grCloseRetries = 0
        grAfterCloseMisses = 0
        grStartMisses = 0
        grScoreRecordedForRun = false
        grPendingTextScore = null
        grSetStatus(if (manual) "1회 테스트 시작 · 화면 확인" else "길드 토벌전 자동 시작 · 화면 확인")
        grFullProbe(gen, OVERLAY_SETTLE_MS, GrState.START)
    }

    /** 즉시 중지: 진행 중인 바퀴를 끊고 시퀀스 잠금을 푼다. 직전 사유를 "직전:" 으로 보존 */
    private fun stopGuildRaid(reason: String) {
        val wasRunning = grRunning
        grRunning = false
        grGen++
        grState = GrState.IDLE
        if (wasRunning) AutoMoveAccessibilityService.endSequence()
        grLastAttemptAt = System.currentTimeMillis()
        val prev = try {
            Prefs.guildRaidStatus(prefs)
        } catch (_: Throwable) {
            ""
        }
        // 이미 멈춘 상태에서 한 번 더 불린 경우(오버레이 OFF 와 스위치 변경 알림이 겹칠 때) 직전 사유를 덮어쓰지 않는다
        if (!wasRunning && statusTailMessage(prev).startsWith("중지")) {
            diag("토벌전", "이미 중지 상태 · " + reason)
            refreshOverlay()
            return
        }
        val stopMsg = stoppedWithPrev(reason, prev)
        try {
            Prefs.setGuildRaidStatus(prefs, grStatusLine(stopMsg))
        } catch (_: Throwable) {
        }
        diag("토벌전", "중지: " + reason + " | 직전 상태: " + if (prev.isEmpty()) "-" else prev.take(90))
        Log.i(TAG, "guild raid stopped: " + reason)
        refreshOverlay()
    }

    /** 모든 종료 경로에서 부른다: 잠금 해제 + 상태 저장 */
    private fun grFinish(message: String) {
        if (!grRunning) return
        grRunning = false
        grGen++
        AutoMoveAccessibilityService.endSequence()
        grState = GrState.IDLE
        grLastAttemptAt = System.currentTimeMillis()
        try {
            Prefs.setGuildRaidStatus(prefs, grStatusLine(message))
        } catch (_: Throwable) {
        }
        diag("토벌전", "종료: " + message)
        Log.i(TAG, "guild raid finished: " + grStatusLine(message))
        refreshOverlay()
    }

    private fun grProbeRegion(
        gen: Int,
        delayMs: Long,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        action: (String) -> Unit
    ) {
        if (!grIsActive(gen)) return
        mainHandler.postDelayed({
            if (!grIsActive(gen)) return@postDelayed
            // 펼친 오버레이가 있어도 캡처 동안만 잠깐 숨긴다 (알바 전체 판별과 동일)
            captureRegionNow(x0, y0, x1, y1, 1, true) { bmp ->
                grOcrBitmap(bmp, gen) { text -> action(text) }
            }
        }, delayMs)
    }

    private fun grOcrBitmap(bmp: Bitmap?, gen: Int, done: (String) -> Unit) {
        if (!grIsActive(gen)) {
            bmp?.recycle()
            return
        }
        if (bmp == null) {
            done("")
            return
        }
        val rec = recognizer
        if (rec == null) {
            bmp.recycle()
            done("")
            return
        }
        try {
            rec.process(InputImage.fromBitmap(bmp, 0))
                .addOnSuccessListener { result -> if (grIsActive(gen)) done(result.text) }
                .addOnFailureListener { e ->
                    Log.w(TAG, "guild raid region ocr failed", e)
                    if (grIsActive(gen)) done("")
                }
                .addOnCompleteListener { bmp.recycle() }
        } catch (t: Throwable) {
            Log.w(TAG, "guild raid region ocr start failed", t)
            bmp.recycle()
            if (grIsActive(gen)) done("")
        }
    }

    private fun grFullProbe(gen: Int, delayMs: Long, state: GrState) {
        if (!grIsActive(gen)) return
        grState = state
        val w = screenW
        val h = screenH
        if (w <= 0 || h <= 0) {
            grFinish("화면 크기 없음")
            return
        }
        val x0 = (FA_PROBE_X0 * w).toInt()
        val x1 = (FA_PROBE_X1 * w).toInt()
        val y0 = (FA_PROBE_Y0 * w).toInt()
        val y1 = (h - FA_PROBE_FROM_BOTTOM * w).toInt()
        grProbeRegion(gen, delayMs, x0, y0, x1, y1) { text ->
            if (!grIsActive(gen)) return@grProbeRegion
            grOnProbe(gen, text)
        }
    }

    private fun grOnProbe(gen: Int, text: String) {
        if (!grIsActive(gen)) return
        val screen = GuildRaidBotEngine.classifyScreen(text)
        val blocked = GuildRaidBotEngine.blockedReason(text)
        Log.i(TAG, "guild raid probe: state=" + grState + " screen=" + screen + " blocked=" + blocked)
        diag("토벌전", "판별 " + grState + " → " + screen + " · ocr=" + CrumbsBotEngine.sanitizeDiagSnippet(text, 30))
        if (blocked != null) {
            grFinish(blocked)
            return
        }
        when (grState) {
            GrState.START -> grOnStart(gen, text, screen)
            GrState.BATTLE_WAIT -> grOnBattleWait(gen, text, screen)
            GrState.AFTER_CLOSE -> grOnAfterClose(gen, text, screen)
            else -> grFinish("알 수 없는 상태")
        }
    }

    /** 로비(또는 복귀 확인한 화면)에서 도전하기! 탭 */
    private fun grTapChallenge(gen: Int) {
        if (!grIsActive(gen)) return
        val pt = AutoMoveAccessibilityService.guildRaidChallengePoint(screenW.toFloat(), screenH.toFloat())
        if (!grTapPoint(pt, gen)) return
        grTapCount++
        grLobbyMisses = 0
        grBattlePolls = 0
        // v7.6: 새 한 판 시작 — 이번 판의 점수 기록 가드를 푼다 (도전하기! 탭 시 false 리셋)
        grScoreRecordedForRun = false
        grPendingTextScore = null
        grSetStatus("도전하기! 탭 → 전투 시작 기다리는 중")
        grFullProbe(gen, GuildRaidBotEngine.AFTER_TAP_MS, GrState.BATTLE_WAIT)
    }

    // ---- v7.6: 결과 화면 최종 점수 기록 (결과 크롭 OCR 우선 · 전체 텍스트 폴백) ----

    /** 결과 화면 점수 크롭: x 0.02..0.98W · 위에서부터 0.93..1.05W (e_03~e_06 320×687 실측) */
    private fun grScoreRect(): IntArray {
        val w = screenW
        val h = screenH
        return intArrayOf(
            (GuildRaidBotEngine.SCORE_X0 * w).toInt(),
            (GuildRaidBotEngine.SCORE_Y0 * w).toInt(),
            (GuildRaidBotEngine.SCORE_X1 * w).toInt(),
            minOf(h, (GuildRaidBotEngine.SCORE_Y1 * w).toInt())
        )
    }

    private fun grRecordScore(gen: Int, score: Long, source: String) {
        if (!grIsActive(gen)) return
        if (grScoreRecordedForRun) return
        if (score <= 0L) return
        grScoreRecordedForRun = true
        val count = Prefs.addGuildRaidScore(prefs, score)
        val avg = GuildRaidBotEngine.averageScore(Prefs.guildRaidScoreSum(prefs), count)
        val minScore = Prefs.guildRaidScoreMin(prefs)
        diag(
            "토벌전",
            "점수 기록 #" + count + ": " + GuildRaidBotEngine.formatScore(score) +
                " · 평균 " + GuildRaidBotEngine.formatScore(avg) +
                " · 최저 " + GuildRaidBotEngine.formatScore(minScore) + " (" + source + ")"
        )
        refreshOverlay()
    }

    /**
     * RESULT 진입: ① 전체 OCR 글자에서 점수를 먼저 뽑아 두고 ② 점수 크롭 OCR 을 곧바로 병행 시작한다.
     * 결과 화면이 닫히기 전(RESULT_SETTLE_MS 0.6초) X 탭을 늦추지 않도록 캡처를 바로 걸어 둔다.
     */
    private fun grOnResultDetected(gen: Int, text: String) {
        if (!grIsActive(gen)) return
        val textScore = GuildRaidBotEngine.parseResultScore(text)
        if (textScore != null) grPendingTextScore = textScore
        if (grScoreRecordedForRun) return
        val r = grScoreRect()
        if (r[2] <= r[0] || r[3] <= r[1]) return
        mainHandler.post {
            if (!grIsActive(gen)) return@post
            // 오버레이를 숨기는 대기(약 0.24초) 없이 바로 캡처한다 — 점수 줄은 화면 가운데라 접힌 알약과 겹치지 않는다
            captureRegionNow(r[0], r[1], r[2], r[3], 1, false) { bmp ->
                grOcrBitmap(bmp, gen) { cropText ->
                    if (!grIsActive(gen)) return@grOcrBitmap
                    val cropScore = GuildRaidBotEngine.parseResultScore(cropText)
                    diag(
                        "토벌전",
                        "점수 크롭 ocr='" + CrumbsBotEngine.sanitizeDiagSnippet(cropText, 30) + "' → " +
                            (cropScore?.let { GuildRaidBotEngine.formatScore(it) } ?: "?")
                    )
                    val score = cropScore ?: grPendingTextScore
                    if (score != null) {
                        grRecordScore(gen, score, if (cropScore != null) "결과 크롭" else "전체 텍스트 폴백")
                    }
                }
            }
        }
    }

    /**
     * BATTLE OVER! 결과 화면: (완료 횟수 +1) → delayMs 대기(점수 카운트 완료·X 표시 보장)
     * → 아래 가운데 주황 X 탭 → AFTER_CLOSE 프로브
     */
    private fun grCloseResult(gen: Int, delayMs: Long, countThis: Boolean) {
        if (!grIsActive(gen)) return
        grState = GrState.RESULT_SETTLE
        if (countThis) {
            val next = Prefs.guildRaidCount(prefs) + 1
            Prefs.setGuildRaidCount(prefs, next)
            grSetStatus("BATTLE OVER! 완료 " + next + "회 · 결과 화면 닫기 준비")
        }
        mainHandler.postDelayed({
            if (!grIsActive(gen)) return@postDelayed
            // v7.6: 점수 크롭 OCR 이 X 탭 전에 끝나지 않았으면, 결과 화면에서 이미 읽어 둔 전체 텍스트 점수로 기록한다
            if (!grScoreRecordedForRun) {
                val pending = grPendingTextScore
                if (pending != null) grRecordScore(gen, pending, "전체 텍스트 폴백")
            }
            val pt = AutoMoveAccessibilityService.guildRaidClosePoint(screenW.toFloat(), screenH.toFloat())
            if (!grTapPoint(pt, gen)) return@postDelayed
            grSetStatus("결과 화면 X 탭 → 길드 토벌전 복귀 확인")
            grFullProbe(gen, GuildRaidBotEngine.AFTER_CLOSE_MS, GrState.AFTER_CLOSE)
        }, delayMs)
    }

    private fun grOnStart(gen: Int, text: String, screen: GuildRaidBotEngine.Screen) {
        when (screen) {
            GuildRaidBotEngine.Screen.LOBBY -> {
                if (GuildRaidBotEngine.hasChallengeButton(text)) {
                    grStartMisses = 0
                    grTapCount = 0
                    grLobbyMisses = 0
                    val season = GuildRaidBotEngine.parseSeasonRemaining(text)
                    if (season != null) diag("토벌전", "시즌 종료까지 " + season + " 남음")
                    grTapChallenge(gen)
                } else {
                    // 도전하기! 글자를 못 읽었거나 시즌 종료/도전 불가 화면일 수 있다 — 다시 확인
                    if (grStartMisses < GuildRaidBotEngine.MAX_START_RETRIES) {
                        grStartMisses++
                        grSetStatus("도전하기 버튼 확인 중… (" + grStartMisses + "/" + GuildRaidBotEngine.MAX_START_RETRIES + ")")
                        grFullProbe(gen, GuildRaidBotEngine.START_MISS_MS, GrState.START)
                    } else {
                        grFinish("도전하기 버튼이 보이지 않아요 · 시즌 종료/도전 불가 확인")
                    }
                }
            }
            GuildRaidBotEngine.Screen.RESULT -> {
                // 결과 화면에서 켠 경우: 점수 카운트·X 표시를 기다렸다가 닫고 로비로 (횟수는 세지 않음)
                grSetStatus("BATTLE OVER! 결과 화면 · X 닫기 준비")
                grOnResultDetected(gen, text)
                grCloseResult(gen, GuildRaidBotEngine.RESULT_SETTLE_MS, false)
            }
            GuildRaidBotEngine.Screen.BATTLE -> {
                // 전투 중에 켠 경우: 결과가 뜰 때까지 기다린다
                grBattlePolls = 0
                grTapCount = 0
                grLobbyMisses = 0
                grSetStatus("이미 전투 중 · 결과 기다리는 중")
                grFullProbe(gen, GuildRaidBotEngine.BATTLE_POLL_MS, GrState.BATTLE_WAIT)
            }
            GuildRaidBotEngine.Screen.OTHER -> {
                if (grStartMisses < GuildRaidBotEngine.MAX_START_RETRIES) {
                    grStartMisses++
                    grFullProbe(gen, GuildRaidBotEngine.START_MISS_MS, GrState.START)
                } else {
                    grFinish("길드 토벌전 화면이 아니에요 · 입장/결과 화면에서 켜 주세요")
                }
            }
        }
    }

    private fun grOnBattleWait(gen: Int, text: String, screen: GuildRaidBotEngine.Screen) {
        when (screen) {
            GuildRaidBotEngine.Screen.RESULT -> {
                grOnResultDetected(gen, text)
                grCloseResult(gen, GuildRaidBotEngine.RESULT_SETTLE_MS, true)
            }
            GuildRaidBotEngine.Screen.LOBBY -> {
                // 도전하기! 를 눌렀는데 로비가 그대로 — 화면 전환 지연일 수 있어 한 번 더 확인
                // v7.4: 지금 시간과 로비 OCR 문구를 DIAG 로그에 남긴다
                diag(
                    "토벌전",
                    "도전하기! 탭 뒤 로비 유지 · " + SimpleDateFormat("HH:mm:ss", Locale.KOREA).format(Date()) +
                        " · 탭 " + grTapCount + "회 확인 " + grLobbyMisses + "회 · ocr=" +
                        CrumbsBotEngine.sanitizeDiagSnippet(text, 30)
                )
                if (!GuildRaidBotEngine.hasChallengeButton(text)) {
                    grFinish("도전하기 버튼이 보이지 않아요 · 시즌 종료/도전 불가 확인")
                    return
                }
                when (GuildRaidBotEngine.decideLobbyRepeat(grLobbyMisses, grTapCount)) {
                    GuildRaidBotEngine.LobbyRepeat.RETRY_PROBE -> {
                        grLobbyMisses++
                        grSetStatus("도전하기! 탭 확인 중…")
                        grFullProbe(gen, GuildRaidBotEngine.CLOSE_MISS_MS, GrState.BATTLE_WAIT)
                    }
                    GuildRaidBotEngine.LobbyRepeat.RETAP_CHALLENGE -> {
                        grSetStatus("도전하기! 다시 탭")
                        grTapChallenge(gen)
                    }
                    GuildRaidBotEngine.LobbyRepeat.STOP -> {
                        grFinish("도전하기를 눌렀는데 전투가 시작되지 않았어요 · 중지")
                    }
                }
            }
            else -> {
                grBattlePolls++
                if (GuildRaidBotEngine.battleTimeout(grBattlePolls)) {
                    grFinish("전투 결과 대기 시간 초과(" + GuildRaidBotEngine.maxBattleWaitSeconds() + "초) · 중지")
                    return
                }
                if (grBattlePolls % 8 == 0) {
                    grSetStatus("전투 진행 중… (" + GuildRaidBotEngine.battleSeconds(grBattlePolls) + "초)")
                }
                grFullProbe(gen, GuildRaidBotEngine.BATTLE_POLL_MS, GrState.BATTLE_WAIT)
            }
        }
    }

    private fun grOnAfterClose(gen: Int, text: String, screen: GuildRaidBotEngine.Screen) {
        val action = GuildRaidBotEngine.decideAfterClose(
            screen, grCloseRetries, grAfterCloseMisses, GuildRaidBotEngine.hasChallengeButton(text)
        )
        when (action) {
            GuildRaidBotEngine.AfterClose.TAP_CHALLENGE -> {
                grCloseRetries = 0
                grAfterCloseMisses = 0
                grTapCount = 0
                grLobbyMisses = 0
                grTapChallenge(gen)   // 로비 복귀 확인 → 바로 다시 도전하기!
            }
            GuildRaidBotEngine.AfterClose.RETRY_CLOSE -> {
                grCloseRetries++
                grSetStatus("X 탭 후에도 결과 화면 · 다시 닫기 (" + grCloseRetries + "/" + GuildRaidBotEngine.MAX_CLOSE_RETRIES + ")")
                grCloseResult(gen, GuildRaidBotEngine.CLOSE_RETRY_MS, false)
            }
            GuildRaidBotEngine.AfterClose.RETRY_PROBE -> {
                grAfterCloseMisses++
                grFullProbe(gen, GuildRaidBotEngine.CLOSE_MISS_MS, GrState.AFTER_CLOSE)
            }
            GuildRaidBotEngine.AfterClose.STOP_NO_BUTTON -> {
                grFinish("도전하기 버튼이 보이지 않아요 · 시즌 종료/도전 불가 확인")
            }
            GuildRaidBotEngine.AfterClose.STOP_CLOSE_FAILED -> {
                grFinish("결과 화면을 닫지 못했어요 · 중지")
            }
            GuildRaidBotEngine.AfterClose.STOP_MISSED -> {
                grFinish("X 닫은 뒤 길드 토벌전 화면을 확인하지 못했어요 · 중지")
            }
        }
    }

    // ---- v5 공용 픽셀 비율 · 캡처 도우미 ----

    /** ImageReader 의 최신 프레임을 잡는다 (작업 스레드 전용). 없으면 짧게 몇 번 기다린다. */
    private fun grabLatestImage(): Image? {
        val reader = imageReader ?: return null
        for (attempt in 0 until 10) {
            if (!running) return null
            val img: Image? = try {
                reader.acquireLatestImage()
            } catch (t: Throwable) {
                Log.w(TAG, "acquireLatestImage failed", t)
                null
            }
            if (img != null) return img
            try {
                Thread.sleep(120L)
            } catch (_: InterruptedException) {
                break
            }
        }
        return null
    }

    /** RGBA_8888 버퍼의 [x0,y0)-(x1,y1) 영역에서 조건을 만족하는 픽셀 비율 (step 만큼 건넌다). */
    private fun pxRatio(
        image: Image,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        step: Int,
        pred: (Int, Int, Int) -> Boolean
    ): Double {
        val w = image.width
        val h = image.height
        if (w <= 0 || h <= 0) return 0.0
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        if (pixelStride != 4) return 0.0
        val limit = buffer.limit()
        val ax = x0.coerceIn(0, w - 1)
        val bx = x1.coerceIn(ax + 1, w)
        val ay = y0.coerceIn(0, h - 1)
        val by = y1.coerceIn(ay + 1, h)
        var total = 0
        var hit = 0
        var y = ay
        while (y < by) {
            val row = y * rowStride
            var x = ax
            while (x < bx) {
                val idx = row + x * 4
                if (idx + 3 < limit) {
                    val r = buffer.get(idx).toInt() and 0xFF
                    val g = buffer.get(idx + 1).toInt() and 0xFF
                    val b = buffer.get(idx + 2).toInt() and 0xFF
                    total++
                    if (pred(r, g, b)) hit++
                }
                x += step
            }
            y += step
        }
        return if (total > 0) hit.toDouble() / total.toDouble() else 0.0
    }

    /** r·g·b 모두 minCh 이상인 밝은(흰/청록) 픽셀 비율 */
    private fun brightRatio(image: Image, rect: IntArray, minCh: Int): Double =
        pxRatio(image, rect[0], rect[1], rect[2], rect[3], 2) { r, g, b ->
            r >= minCh && g >= minCh && b >= minCh
        }

    /** "아르바이트 시작" 활성 주황 픽셀 비율 */
    private fun orangeRatio(image: Image, rect: IntArray): Double =
        pxRatio(image, rect[0], rect[1], rect[2], rect[3], 2) { r, g, b ->
            r >= 210 && g >= 110 && g <= 195 && b <= 80
        }

    /** 상대 전투력 "빨간 글자" 픽셀 비율 (나보다 셀 때 나오는 주황·빨강) */
    private fun redPowerRatio(image: Image, rect: IntArray): Double =
        pxRatio(image, rect[0], rect[1], rect[2], rect[3], 1) { r, g, b ->
            r >= 200 && g >= 70 && g <= 205 && b <= 130 && (r - b) >= 110
        }

    /** 상대 전투력 "흰 글자" 픽셀 비율 (나보다 약하거나 같을 때) */
    private fun whitePowerRatio(image: Image, rect: IntArray): Double =
        pxRatio(image, rect[0], rect[1], rect[2], rect[3], 1) { r, g, b ->
            r >= 200 && g >= 200 && b >= 200
        }

    // ---------------------------------------------------------------------
    // 쿠키 레벨 백업 · 공격력 1~40위 세팅 · 크럼블 던전 자동 · 원래대로 복구 (v6)
    //   모든 지연/캡처 콜백은 세대 토큰(gen)이 살아 있을 때만 이어 간다.
    // ---------------------------------------------------------------------

    private fun vdIsActive(gen: Int): Boolean = vdRunning && gen == vdGen

    private fun vdStatusLine(message: String): String {
        val time = SimpleDateFormat("HH:mm", Locale.KOREA).format(Date(System.currentTimeMillis()))
        return "백업 " + vdBackupCount + " · 세팅 " + vdRankDone + "/40 · 던전 " + vdDungeonRuns +
            "회 · 복구 " + vdRestoreChanged + " · " + time + " " + message
    }

    private fun vdSetStatus(message: String) {
        try {
            Prefs.setCookieRankStatus(prefs, vdStatusLine(message))
        } catch (_: Throwable) {
        }
        diag("VD", "상태: " + message)
        refreshOverlay()
    }

    /** OCR 박스 (화면 위에서부터 W 비율) */
    private fun vdBoxTop(x0: Double, y0: Double, x1: Double, y1: Double): IntArray {
        val w = screenW
        return intArrayOf((x0 * w).toInt(), (y0 * w).toInt(), (x1 * w).toInt(), (y1 * w).toInt())
    }

    /** OCR 박스 (화면 아래에서부터 k·W 비율) */
    private fun vdBoxBottom(x0: Double, kTop: Double, x1: Double, kBot: Double): IntArray {
        val w = screenW
        val h = screenH
        return intArrayOf((x0 * w).toInt(), (h - kTop * w).toInt(), (x1 * w).toInt(), (h - kBot * w).toInt())
    }

    private fun vdTapPoint(pt: Point, gen: Int): Boolean {
        if (!vdIsActive(gen)) return false
        val ok = AutoMoveAccessibilityService.tap(pt.x.toFloat(), pt.y.toFloat())
        if (!ok) vdFinish(getString(R.string.crumbs_tap_failed))
        return ok
    }

    private fun vdOcrBox(
        gen: Int,
        delayMs: Long,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        scale: Int,
        action: (String) -> Unit
    ) {
        if (!vdIsActive(gen)) return
        mainHandler.postDelayed({
            if (!vdIsActive(gen)) return@postDelayed
            captureRegionNow(x0, y0, x1, y1, scale) { bmp ->
                vdOcrRaw(bmp, gen) { text -> action(text) }
            }
        }, delayMs)
    }

    private fun vdOcrRaw(bmp: Bitmap?, gen: Int, done: (String) -> Unit) {
        if (!vdIsActive(gen)) {
            bmp?.recycle()
            return
        }
        if (bmp == null) {
            done("")
            return
        }
        val rec = recognizer
        if (rec == null) {
            bmp.recycle()
            done("")
            return
        }
        try {
            rec.process(InputImage.fromBitmap(bmp, 0))
                .addOnSuccessListener { result -> if (vdIsActive(gen)) done(result.text) }
                .addOnFailureListener { e ->
                    Log.w(TAG, "v6 region ocr failed", e)
                    if (vdIsActive(gen)) done("")
                }
                .addOnCompleteListener { bmp.recycle() }
        } catch (t: Throwable) {
            Log.w(TAG, "v6 region ocr start failed", t)
            bmp.recycle()
            if (vdIsActive(gen)) done("")
        }
    }

    private fun vdReadBox(gen: Int, delayMs: Long, box: IntArray, scale: Int, done: (String) -> Unit) {
        vdOcrBox(gen, delayMs, box[0], box[1], box[2], box[3], scale, done)
    }

    /** 쿠키 이름 배너만 OCR (순위 찾기용) — v7.1: 못 읽으면 상세 패널 전체로 폴백 */
    private fun vdNameProbe(gen: Int, delayMs: Long, done: (String) -> Unit) {
        if (!vdIsActive(gen)) return
        val box = vdNameBoxPx()
        vdReadBox(gen, delayMs, box, 2) { text ->
            if (!vdIsActive(gen)) return@vdReadBox
            val name = CookieRankEngine.cleanRawName(text)
            if (name.length >= 2) {
                done(name)
            } else {
                Log.w(TAG, "vd name miss: '" + text.replace("\n", " ") + "' → full panel fallback")
                vdFullDetailProbe(gen, 60) { fname, _, _ -> if (vdIsActive(gen)) done(fname) }
            }
        }
    }

    /**
     * v7.4: 영역을 캡처해 OCR — binarize=true 면 흰색·밝은 하늘색 글씨만 강조한 고대비 흑백 bitmap 으로 한 번 더 읽는다.
     */
    private fun vdCaptureOcrBox(
        gen: Int,
        delayMs: Long,
        box: IntArray,
        scale: Int,
        binarize: Boolean,
        done: (String) -> Unit
    ) {
        if (!vdIsActive(gen)) return
        mainHandler.postDelayed({
            if (!vdIsActive(gen)) return@postDelayed
            captureRegionNow(box[0], box[1], box[2], box[3], scale) { bmp ->
                if (!vdIsActive(gen)) {
                    bmp?.recycle()
                    return@captureRegionNow
                }
                if (bmp == null) {
                    done("")
                    return@captureRegionNow
                }
                val target = if (binarize) vdBinarizeLevelText(bmp) else bmp
                if (target !== bmp) bmp.recycle()
                vdOcrRaw(target, gen) { text -> done(text) }
            }
        }, delayMs)
    }

    /** v7.4: Level 글씨(흰색 '1' · 밝은 하늘색 'Level/140')만 검은 글씨로, 배경은 흰색으로 (고대비 흑백) */
    private fun vdBinarizeLevelText(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        for (i in px.indices) {
            val c = px[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            out[i] = if (CookieRankEngine.isLevelTextPixel(r, g, b)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        val res = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        res.setPixels(out, 0, w, 0, 0, w, h)
        return res
    }

    /**
     * v7.4: Level 행 OCR — ① 원본 크롭 → 결과가 없으면 ② 이진화 크롭으로 한 번 더.
     *  실기기 로그(백업 실패 lvl=-1)처럼 큰 '1' 을 원본 OCR 이 I/l 로 읽거나 놓칠 때 대비. done(원본글자, 이진화글자)
     */
    private fun vdReadLevelText(gen: Int, delayMs: Long, box: IntArray, done: (String, String) -> Unit) {
        if (!vdIsActive(gen)) return
        vdCaptureOcrBox(gen, delayMs, box, 3, false) { text ->
            if (!vdIsActive(gen)) return@vdCaptureOcrBox
            if (CookieRankEngine.parseLevel(text) != null) {
                done(text, "")
            } else {
                Log.w(TAG, "vd level raw miss: '" + text.replace("\n", " ") + "' → binarized retry")
                diag("VD", "Level 원본 OCR 실패 → 이진화 재시도 · raw='" + CrumbsBotEngine.sanitizeDiagSnippet(text, 20) + "'")
                vdCaptureOcrBox(gen, 80, box, 3, true) { btext ->
                    if (!vdIsActive(gen)) return@vdCaptureOcrBox
                    Log.i(TAG, "vd level binarized OCR: '" + btext.replace("\n", "|") + "'")
                    done(text, btext)
                }
            }
        }
    }

    /** Level 행만 OCR → 현재 레벨 (못 읽으면 -1) — v7.4: 원본 → 이진화 2차 → 상세 패널 전체 폴백 */
    private fun vdLevelProbe(gen: Int, delayMs: Long, done: (Int) -> Unit) {
        if (!vdIsActive(gen)) return
        val box = vdLevelBoxPx()
        vdReadLevelText(gen, delayMs, box) { raw, bin ->
            if (!vdIsActive(gen)) return@vdReadLevelText
            val ltext = raw + "\n" + bin
            val lvl = CookieRankEngine.parseLevel(ltext)
            if (lvl != null) {
                done(lvl)
            } else {
                Log.w(TAG, "vd level miss: '" + ltext.replace("\n", " ") + "' → full panel fallback")
                diag("VD", "Level 원본·이진화 모두 실패 → 전체 패널 폴백 · raw='" + CrumbsBotEngine.sanitizeDiagSnippet(raw, 18) + "' bin='" + CrumbsBotEngine.sanitizeDiagSnippet(bin, 18) + "'")
                vdFullDetailProbe(gen, 60) { _, flvl, _ -> if (vdIsActive(gen)) done(if (flvl in 1..CookieRankEngine.MAX_LEVEL) flvl else -1) }
            }
        }
    }

    /** Level 행 + 공격력 행 OCR → (레벨, 공격력) — v7.4: Level 은 원본 → 이진화, 못 읽으면 상세 패널 전체로 폴백 */
    private fun vdAtkLevelProbe(gen: Int, delayMs: Long, done: (Int, Double?) -> Unit) {
        if (!vdIsActive(gen)) return
        val lbox = vdLevelBoxPx()
        vdReadLevelText(gen, delayMs, lbox) { lraw, lbin ->
            if (!vdIsActive(gen)) return@vdReadLevelText
            val ltext = lraw + "\n" + lbin
            val lvl = CookieRankEngine.parseLevel(ltext) ?: -1
            val abox = vdAtkBoxPx()
            vdReadBox(gen, 60, abox, 3) { atext ->
                if (!vdIsActive(gen)) return@vdReadBox
                val atk = CookieRankEngine.parseAttack(atext)
                if (lvl in 1..CookieRankEngine.MAX_LEVEL) {
                    done(lvl, atk)
                } else {
                    Log.w(TAG, "vd level miss (atk probe): '" + ltext.replace("\n", " ") + "' → full panel fallback")
                    vdFullDetailProbe(gen, 60) { _, flvl, fatk ->
                        if (vdIsActive(gen)) done(if (flvl in 1..CookieRankEngine.MAX_LEVEL) flvl else -1, atk ?: fatk)
                    }
                }
            }
        }
    }

    /** 쿠키 상세 화면: 이름 + 레벨 + 공격력 OCR (백업·복구용) — v7.4: Level 원본 → 이진화, 하나라도 못 읽으면 전체 패널로 폴백 */
    private fun vdDetailProbe(gen: Int, delayMs: Long, done: (String, Int, Double?) -> Unit) {
        if (!vdIsActive(gen)) return
        val nbox = vdNameBoxPx()
        vdReadBox(gen, delayMs, nbox, 2) { ntext ->
            if (!vdIsActive(gen)) return@vdReadBox
            val name = CookieRankEngine.cleanRawName(ntext)
            val lbox = vdLevelBoxPx()
            vdReadLevelText(gen, 50, lbox) { lraw, lbin ->
                if (!vdIsActive(gen)) return@vdReadLevelText
                val ltext = lraw + "\n" + lbin
                val lvl = CookieRankEngine.parseLevel(ltext) ?: -1
                val abox = vdAtkBoxPx()
                vdReadBox(gen, 50, abox, 3) { atext ->
                    if (!vdIsActive(gen)) return@vdReadBox
                    val atk = CookieRankEngine.parseAttack(atext)
                    if (name.length >= 2 && lvl in 1..CookieRankEngine.MAX_LEVEL && atk != null) {
                        done(name, lvl, atk)
                    } else {
                        Log.w(
                            TAG,
                            "vd detail miss: name='" + ntext.replace("\n", " ") +
                                "' lvl='" + ltext.replace("\n", " ") +
                                "' atk='" + atext.replace("\n", " ") + "' → full panel fallback"
                        )
                        vdFullDetailProbe(gen, 60) { fname, flvl, fatk ->
                            if (!vdIsActive(gen)) return@vdFullDetailProbe
                            val finalName = if (name.length >= 2) name else fname
                            val finalLvl = if (lvl in 1..CookieRankEngine.MAX_LEVEL) lvl else flvl
                            done(finalName, finalLvl, atk ?: fatk)
                        }
                    }
                }
            }
        }
    }

    /** v7.1: 쿠키 상세 패널 전체(이름 배너 + Level + 공격력 줄)를 한 번에 OCR 하는 폴백 */
    private fun vdFullDetailProbe(gen: Int, delayMs: Long, done: (String, Int, Double?) -> Unit) {
        if (!vdIsActive(gen)) return
        val box = vdBoxTop(VD_FULL_X0, VD_FULL_Y0, VD_FULL_X1, VD_FULL_Y1)
        vdReadBox(gen, delayMs, box, 1) { text ->
            if (!vdIsActive(gen)) return@vdReadBox
            val name = CookieRankEngine.pickCookieName(text)
            val lvl = CookieRankEngine.parseLevel(text) ?: -1
            val atk = CookieRankEngine.parseAttack(text)
            Log.i(TAG, "vd full panel OCR: name='" + name + "' lvl=" + lvl + " atk=" + atk + " raw=" + text.replace("\n", "|").take(160))
            done(name, lvl, atk)
        }
    }

    /** 5초 틱: 크럼블 던전 자동이 켜져 있고 접근성·화면 인식이 준비됐으면 한 바퀴 시작 */
    private fun maybeAutoDungeon() {
        if (!running || vdRunning) return
        if (!Prefs.isCrumbleDungeonAutoEnabled(prefs)) return
        if (!AutoMoveAccessibilityService.isRunning()) return
        // v7.4: 다른 봇(토벌전·알바·아레나·쟁탈전 수거/풀자동)이 ON 이거나 실행 중이면 조용히 건너뛴다.
        //   (스위치가 켜져 있는 채로 다른 화면(길드 토벌전·쿠키 상세)에 있을 때 10초마다 끼어들어
        //    '[VD] ③ 크럼블 던전 화면 아님' 으로 진단 로그를 도배하던 문제)
        if (otherBotsOnOrRunning()) return
        val now = System.currentTimeMillis()
        if (vdLastAttemptAt > 0L && now - vdLastAttemptAt < VD_INTERVAL_MS) return
        startVdJob(VdJob.DUNGEON, false)
    }

    /** v7.4: 크럼블 던전 자동 틱이 끼어들지 말아야 할 다른 봇이 ON·실행 중인가 */
    private fun otherBotsOnOrRunning(): Boolean =
        grRunning || Prefs.isGuildRaidEnabled(prefs) ||
            ptRunning || Prefs.isPartTimeAutoEnabled(prefs) ||
            arRunning || Prefs.isArenaAutoEnabled(prefs) ||
            fullAutoRunning || Prefs.isCrumbsFullAutoEnabled(prefs) ||
            crumbsRunning || Prefs.isCrumbsAutoCollectEnabled(prefs)

    private fun startVdJob(job: VdJob, manual: Boolean) {
        if (!running) {
            if (manual) setStatus(getString(R.string.crumbs_status_need_capture))
            return
        }
        if (vdRunning) return
        if (!AutoMoveAccessibilityService.isRunning()) {
            if (manual) vdSetStatus(getString(R.string.crumbs_need_accessibility))
            return
        }
        if ((job == VdJob.APPLY || job == VdJob.RESTORE) &&
            !CookieRankEngine.isValidBackup(Prefs.cookieRankBackup(prefs))
        ) {
            vdSetStatus(getString(R.string.vd_need_backup))
            return
        }
        if (!AutoMoveAccessibilityService.tryBeginSequence()) {
            Log.i(TAG, "v6 skipped: another sequence running")
            if (manual) vdSetStatus(getString(R.string.crumbs_sequence_busy))
            return
        }
        if (screenW <= 0 || screenH <= 0) {
            AutoMoveAccessibilityService.endSequence()
            return
        }
        vdRunning = true
        vdJob = job
        vdPhase = VdPhase.IDLE
        vdGen++
        val gen = vdGen
        vdRetries = 0
        vdFindTaps = 0
        vdSteps = 0
        vdRank = 1
        vdRankDone = 0
        vdRestoreDone = 0
        vdRestoreChanged = 0
        vdDungeonRuns = 0
        vdChallengeTapped = false
        vdBattlePolls = 0
        vdDungeonRetries = 0
        vdVisitedNames.clear()
        vdLastNorm = ""
        vdDupStreak = 0
        vdDupOther = 0
        vdBackupFailStreak = 0
        vdBackupSkipTotal = 0
        vdBackupMap = LinkedHashMap(Prefs.cookieRankBackup(prefs))
        vdBackupCount = vdBackupMap.size
        diag("VD", "작업 시작 " + job + " manual=" + manual + " · 불러온 백업 " + vdBackupCount + "명 · 화면 " + screenW + "x" + screenH)
        when (job) {
            VdJob.BACKUP -> {
                vdPhase = VdPhase.BACKUP
                vdBackupMap = LinkedHashMap()
                vdBackupCount = 0
                vdSetStatus("① 레벨 백업 시작 · 쿠키 상세 화면 확인")
                vdBackupProbe(gen, OVERLAY_SETTLE_MS)
            }
            VdJob.APPLY -> {
                vdSetStatus("② 1~40위 세팅 시작")
                vdBeginApply(gen)
            }
            VdJob.RESTORE -> {
                vdSetStatus("⑤ 원래 레벨 복구 시작")
                vdBeginRestore(gen)
            }
            VdJob.DUNGEON -> {
                if (vdBackupMap.isNotEmpty()) {
                    vdSetStatus("③ 던전 자동 시작 (백업 " + vdBackupCount + "명 유지) · 던전 입장 화면 확인")
                } else {
                    vdSetStatus("③ 던전 자동 시작 · 던전 입장 화면 확인")
                }
                vdBeginDungeon(gen)
            }
            VdJob.FULL -> {
                vdPhase = VdPhase.BACKUP
                vdBackupMap = LinkedHashMap()
                vdBackupCount = 0
                vdSetStatus("④ 풀코스 시작 · ① 레벨 백업")
                vdBackupProbe(gen, OVERLAY_SETTLE_MS)
            }
            else -> {
                AutoMoveAccessibilityService.endSequence()
                vdRunning = false
            }
        }
    }

    /** 즉시 중지: 진행 중인 작업을 끊고 시퀀스 잠금을 푼다. */
    private fun stopVd(reason: String) {
        val wasRunning = vdRunning
        vdRunning = false
        vdGen++
        vdPhase = VdPhase.IDLE
        vdJob = VdJob.NONE
        if (wasRunning) AutoMoveAccessibilityService.endSequence()
        vdLastAttemptAt = System.currentTimeMillis()
        val prev = try {
            Prefs.cookieRankStatus(prefs)
        } catch (_: Throwable) {
            ""
        }
        val stopMsg = stoppedWithPrev(reason, prev)
        try {
            Prefs.setCookieRankStatus(prefs, vdStatusLine(stopMsg))
        } catch (_: Throwable) {
        }
        diag("VD", "중지: " + reason + " | 직전 상태: " + if (prev.isEmpty()) "-" else prev.take(90))
        Log.i(TAG, "v6 stopped: " + reason)
        refreshOverlay()
    }

    private fun vdFinish(message: String) {
        if (!vdRunning) return
        vdRunning = false
        vdGen++
        vdPhase = VdPhase.IDLE
        vdJob = VdJob.NONE
        AutoMoveAccessibilityService.endSequence()
        vdLastAttemptAt = System.currentTimeMillis()
        try {
            Prefs.setCookieRankStatus(prefs, vdStatusLine(message))
        } catch (_: Throwable) {
        }
        diag("VD", "종료: " + message)
        Log.i(TAG, "v6 finished: " + vdStatusLine(message))
        refreshOverlay()
    }

    /** 한 단계(백업/세팅/던전/복구)가 끝났을 때. 풀코스면 ok 일 때만 다음 단계로 이어 간다. */
    private fun vdPhaseDone(gen: Int, message: String, ok: Boolean = true) {
        if (!vdIsActive(gen)) return
        if (ok && vdJob == VdJob.FULL) {
            when (vdPhase) {
                VdPhase.BACKUP -> {
                    vdSetStatus(message + " → ② 1~40위 세팅")
                    vdBeginApply(gen)
                    return
                }
                VdPhase.APPLY -> {
                    vdSetStatus(message + " → ③ 크럼블 던전")
                    vdBeginDungeon(gen)
                    return
                }
                VdPhase.DUNGEON -> {
                    vdSetStatus(message + " → ⑤ 원래 레벨 복구")
                    vdBeginRestore(gen)
                    return
                }
                else -> {
                }
            }
        }
        vdFinish(message)
    }

    // ---- ① 백업 ----

    private fun vdBackupProbe(gen: Int, delayMs: Long) {
        if (!vdIsActive(gen)) return
        vdDetailProbe(gen, delayMs) { name, level, atk ->
            if (!vdIsActive(gen)) return@vdDetailProbe
            val matched = CookieRankEngine.matchCookie(name)
            val key = if (matched != null) matched.name else CookieRankEngine.cleanRawName(name)
            Log.i(
                TAG,
                "v6 backup probe: name=" + name + " rank=" + (matched?.rank ?: 0) + " level=" + level + " atk=" + atk
            )
            if (key.length < 2 || level !in 1..CookieRankEngine.MAX_LEVEL) {
                Log.w(TAG, "vd backup fail name='" + name + "' lvl=" + level + " atk=" + atk + " key='" + key + "'")
                val failNo = vdBackupMap.size + 1
                diag(
                    "VD",
                    "① 백업 OCR 실패 #" + failNo + " raw name='" + name.take(24) + "' lvl=" + level +
                        " atk=" + atk + " · 재시도 " + vdRetries + "/" + VD_OCR_RETRIES
                )
                if (vdRetries < VD_OCR_RETRIES) {
                    vdRetries++
                    vdBackupProbe(gen, 600)
                    return@vdDetailProbe
                }
                // v7.4: 한 마리를 못 읽어도 전체 백업을 끝내지 않는다 — '스킵 #N' 을 남기고 > 로 다음 쿠키로.
                //   단 연속 3마리 실패(다른 화면으로 벗어난 경우)나 백업이 한 명도 없을 때만 안전하게 중단.
                vdRetries = 0
                vdBackupFailStreak++
                vdBackupSkipTotal++
                if (CookieRankEngine.shouldStopBackupAfterFailures(vdBackupFailStreak) || vdBackupMap.isEmpty()) {
                    if (vdBackupMap.isEmpty()) {
                        diag("VD", "① 백업 실패 연속 " + vdBackupFailStreak + "마리 · 백업 0명 → 안전 중단")
                        vdPhaseDone(
                            gen,
                            "쿠키 상세 화면이 아니거나 이름·레벨을 못 읽음 · 쿠키 상세 화면을 열고 다시 시도해 주세요",
                            false
                        )
                    } else {
                        Prefs.saveCookieRankBackup(prefs, vdBackupMap)
                        vdBackupCount = vdBackupMap.size
                        diag("VD", "① 백업 연속 " + vdBackupFailStreak + "마리 실패 → 다른 화면으로 판단 · 안전 중단")
                        vdPhaseDone(
                            gen,
                            "① 쿠키 " + vdBackupCount + "명 백업 완료 · 연속 " + CookieRankEngine.BACKUP_MAX_FAIL_STREAK + "마리 실패 → 안전 중단",
                            false
                        )
                    }
                    return@vdDetailProbe
                }
                diag(
                    "VD",
                    "① 백업 스킵 #" + vdBackupSkipTotal + " (연속 " + vdBackupFailStreak + "/" +
                        CookieRankEngine.BACKUP_MAX_FAIL_STREAK + ") raw name='" + name.take(20) +
                        "' lvl=" + level + " → > 다음 쿠키"
                )
                vdSetStatus("① 백업 스킵 #" + vdBackupSkipTotal + " → > 다음 쿠키")
                val pt = AutoMoveAccessibilityService.cookieNextPoint(screenW.toFloat(), screenH.toFloat())
                if (!vdTapPoint(pt, gen)) return@vdDetailProbe
                vdBackupProbe(gen, VD_AFTER_NEXT_MS + 250)
                return@vdDetailProbe
            }
            vdRetries = 0
            vdBackupFailStreak = 0
            val norm = CookieRankEngine.normalizeName(key)
            val visited = vdVisitedNames.contains(norm)
            val decision = CookieRankEngine.decideBackupVisit(
                visited, norm == vdLastNorm, vdDupStreak, vdDupOther
            )
            // v7.2: 이미 본 이름이 한 번 나왔다고 바로 끝내지 않고, > 를 다시 눌러 넘어가 본다.
            //   같은 이름 연속 3회(마지막 쿠키) 또는 다른 이름 중복 2회(한 바퀴)일 때만 종료.
            if (decision.action == CookieRankEngine.BackupDupAction.RETRY_NEXT) {
                vdDupStreak = decision.dupStreak
                vdDupOther = decision.dupOther
                diag(
                    "VD",
                    "① 백업 이름 중복 '" + key.take(16) + "' Lv." + level + " #" + (vdBackupMap.size + 1) +
                        (if (CookieRankEngine.isShortNorm(norm)) " (짧은 이름)" else "") +
                        " → " + decision.reason
                )
                val pt = AutoMoveAccessibilityService.cookieNextPoint(screenW.toFloat(), screenH.toFloat())
                if (!vdTapPoint(pt, gen)) return@vdDetailProbe
                vdBackupProbe(gen, VD_AFTER_NEXT_MS + 250)
                return@vdDetailProbe
            }
            if (decision.action == CookieRankEngine.BackupDupAction.FINISH) {
                diag(
                    "VD",
                    "① 백업 완료 판단: '" + key.take(16) + "' #" + (vdBackupMap.size + 1) +
                        (if (CookieRankEngine.isShortNorm(norm)) " (짧은 이름 중복 의심)" else "") +
                        " · " + decision.reason
                )
                Prefs.saveCookieRankBackup(prefs, vdBackupMap)
                vdBackupCount = vdBackupMap.size
                vdPhaseDone(gen, "① 쿠키 " + vdBackupCount + "명 백업 완료 · " + decision.reason)
                return@vdDetailProbe
            }
            vdLastNorm = norm
            vdDupStreak = 0
            vdDupOther = 0
            vdVisitedNames.add(norm)
            vdBackupMap[key] = level
            vdBackupCount = vdBackupMap.size
            if (CookieRankEngine.isShortNorm(norm)) diag("VD", "① 백업 #" + vdBackupCount + " 짧은 이름 '" + key.take(16) + "' Lv." + level)
            vdSetStatus("① 백업 " + vdBackupCount + "명 · " + name.take(14) + " Lv." + level)
            if (vdBackupCount >= VD_MAX_TRAVERSE) {
                Prefs.saveCookieRankBackup(prefs, vdBackupMap)
                vdPhaseDone(gen, "① 쿠키 " + vdBackupCount + "명 백업 완료")
                return@vdDetailProbe
            }
            val pt = AutoMoveAccessibilityService.cookieNextPoint(screenW.toFloat(), screenH.toFloat())
            if (!vdTapPoint(pt, gen)) return@vdDetailProbe
            vdBackupProbe(gen, VD_AFTER_NEXT_MS)
        }
    }
    // ---- ② 1~40위 세팅 ----

    private fun vdBeginApply(gen: Int) {
        if (!vdIsActive(gen)) return
        vdPhase = VdPhase.APPLY
        vdRank = 1
        vdRankDone = 0
        vdPrevAtk = null
        vdFindTaps = 0
        vdVisitedNames.clear()
        vdLastNorm = ""
        vdDupStreak = 0
        vdDupOther = 0
        vdRetries = 0
        vdSetStatus("② 1~40위 세팅 시작 · 1위 쿠키 찾기")
        vdApplyFind(gen, OVERLAY_SETTLE_MS)
    }

    private fun vdApplyFind(gen: Int, delayMs: Long) {
        if (!vdIsActive(gen)) return
        if (vdRank > CookieRankEngine.RANK_COUNT) {
            vdPhaseDone(gen, "② 1~40위 세팅 완료")
            return
        }
        vdNameProbe(gen, delayMs) { name ->
            if (!vdIsActive(gen)) return@vdNameProbe
            val norm = CookieRankEngine.normalizeName(name)
            if (norm.length < 2) {
                if (vdRetries < VD_OCR_RETRIES) {
                    vdRetries++
                    vdApplyFind(gen, 500)
                } else {
                    vdPhaseDone(gen, "② 쿠키 이름을 못 읽어 멈춤 · 쿠키 상세 화면을 확인해 주세요", false)
                }
                return@vdNameProbe
            }
            vdRetries = 0
            val rank = CookieRankEngine.rankOf(name)
            if (rank == vdRank) {
                vdFindTaps = 0
                vdVisitedNames.clear()
                vdSetStatus("② " + vdRank + "위 " + CookieRankEngine.nameByRank(vdRank) + " 찾음 · Lv.1 초기화")
                vdApplyReset(gen, 120)
                return@vdNameProbe
            }
            if (vdVisitedNames.contains(norm)) {
                val decision = CookieRankEngine.decideBackupVisit(true, norm == vdLastNorm, vdDupStreak, vdDupOther)
                if (decision.action == CookieRankEngine.BackupDupAction.RETRY_NEXT && vdFindTaps < VD_MAX_TRAVERSE) {
                    vdDupStreak = decision.dupStreak
                    vdDupOther = decision.dupOther
                    vdFindTaps++
                    diag("VD", "② " + vdRank + "위 찾기 이름 중복 '" + name.take(16) + "' → " + decision.reason)
                    val pt = AutoMoveAccessibilityService.cookieNextPoint(screenW.toFloat(), screenH.toFloat())
                    if (!vdTapPoint(pt, gen)) return@vdNameProbe
                    vdApplyFind(gen, VD_AFTER_NEXT_MS)
                    return@vdNameProbe
                }
                diag("VD", "② " + vdRank + "위 쿠키 못 찾음 · 목록 한 바퀴 · " + decision.reason)
                vdPhaseDone(gen, "② " + vdRank + "위 쿠키가 목록에 없어 멈춤 (" + vdRankDone + "/40 완료)", false)
                return@vdNameProbe
            }
            vdVisitedNames.add(norm)
            vdLastNorm = norm
            vdDupStreak = 0
            vdDupOther = 0
            if (vdFindTaps >= VD_MAX_TRAVERSE) {
                vdPhaseDone(gen, "② " + vdRank + "위 쿠키를 찾지 못해 멈춤 (" + vdRankDone + "/40 완료)", false)
                return@vdNameProbe
            }
            vdFindTaps++
            val pt = AutoMoveAccessibilityService.cookieNextPoint(screenW.toFloat(), screenH.toFloat())
            if (!vdTapPoint(pt, gen)) return@vdNameProbe
            vdApplyFind(gen, VD_AFTER_NEXT_MS)
        }
    }

    /** 고른 쿠키를 Lv.1 로 초기화하고 (Lv 아이콘 → 팝업 확인) 레벨·공격력을 다시 읽는다. */
    private fun vdApplyReset(gen: Int, delayMs: Long) {
        if (!vdIsActive(gen)) return
        vdResetTapAndConfirm(gen, delayMs, 0) { ok ->
            if (!vdIsActive(gen)) return@vdResetTapAndConfirm
            if (!ok) {
                vdPhaseDone(gen, "② 레벨 초기화 팝업을 찾지 못해 멈춤", false)
                return@vdResetTapAndConfirm
            }
            vdAtkLevelProbe(gen, 120) { level, atk ->
                if (!vdIsActive(gen)) return@vdAtkLevelProbe
                Log.i(TAG, "v6 reset done rank=" + vdRank + " level=" + level + " atk=" + atk)
                if (level > 1 && vdResetTries < 1) {
                    vdResetTries++
                    vdApplyReset(gen, 250)
                    return@vdAtkLevelProbe
                }
                vdResetTries = 0
                vdCurLevel = if (level in 1..CookieRankEngine.MAX_LEVEL) level else 1
                vdCurAtk = atk
                vdLastGoodLevel = 0
                vdStepSize = CookieRankEngine.STEP_COARSE
                vdSteps = 0
                vdRetries = 0
                vdSetStatus(
                    "② " + vdRank + "위 Lv." + vdCurLevel + " · 공격력 " +
                        CookieRankEngine.formatPower(atk) + " → 목표 계산"
                )
                vdApplyStep(gen, 120)
            }
        }
    }

    /** Lv 초기화 아이콘을 누르고 레벨 초기화 팝업(쿠키 레벨 초기화)이 뜨면 확인 버튼을 누른다. */
    private fun vdResetTapAndConfirm(gen: Int, delayMs: Long, attempt: Int, done: (Boolean) -> Unit) {
        if (!vdIsActive(gen)) return
        mainHandler.postDelayed({
            if (!vdIsActive(gen)) return@postDelayed
            val pt = AutoMoveAccessibilityService.cookieLvResetPoint(screenW.toFloat(), screenH.toFloat())
            if (!vdTapPoint(pt, gen)) return@postDelayed
            val pbox = vdBoxBottom(VD_POPUP_X0, VD_POPUP_KTOP, VD_POPUP_X1, VD_POPUP_KBOT)
            vdReadBox(gen, VD_AFTER_RESET_ICON_MS, pbox, 1) { text ->
                if (!vdIsActive(gen)) return@vdReadBox
                if (CookieRankEngine.isResetPopupText(text)) {
                    val cpt = AutoMoveAccessibilityService.cookieResetConfirmPoint(screenW.toFloat(), screenH.toFloat())
                    if (!vdTapPoint(cpt, gen)) return@vdReadBox
                    mainHandler.postDelayed({
                        if (vdIsActive(gen)) done(true)
                    }, VD_AFTER_RESET_CONFIRM_MS)
                } else if (attempt < 1) {
                    Log.i(TAG, "v6 reset popup not found (attempt " + attempt + "): " + text.replace("\n", "|"))
                    vdResetTapAndConfirm(gen, 350, attempt + 1, done)
                } else {
                    done(false)
                }
            }
        }, delayMs)
    }

    /** 레벨·공격력을 읽고 CookieRankEngine.planStep 으로 다음 행동을 정한다. */
    private fun vdApplyStep(gen: Int, delayMs: Long) {
        if (!vdIsActive(gen)) return
        vdAtkLevelProbe(gen, delayMs) { level, atk ->
            if (!vdIsActive(gen)) return@vdAtkLevelProbe
            if (level in 1..CookieRankEngine.MAX_LEVEL) vdCurLevel = level
            if (atk != null) vdCurAtk = atk
            val prev = vdPrevAtk
            if (prev != null && vdCurAtk != null && vdCurAtk!! < prev) {
                vdLastGoodLevel = maxOf(vdLastGoodLevel, vdCurLevel)
            }
            val plan = CookieRankEngine.planStep(vdCurLevel, vdCurAtk, prev, vdLastGoodLevel, vdStepSize)
            Log.i(
                TAG,
                "v6 apply rank=" + vdRank + " level=" + vdCurLevel + " atk=" + vdCurAtk + " prev=" + prev +
                    " lastGood=" + vdLastGoodLevel + " step=" + vdStepSize + " → " + plan.action +
                    " delta=" + plan.deltaLevels + " target=" + plan.targetLevel
            )
            vdSteps++
            if (vdSteps > VD_MAX_STEPS_PER_COOKIE) {
                vdPhaseDone(gen, "② " + vdRank + "위 세팅 반복 한도 초과 · 안전 중지", false)
                return@vdAtkLevelProbe
            }
            when (plan.action) {
                CookieRankEngine.StepAction.RAISE -> {
                    vdSetStatus(
                        "② " + vdRank + "위 Lv." + vdCurLevel + " (" + CookieRankEngine.formatPower(vdCurAtk) +
                            ") · " + plan.note
                    )
                    val nextStep = plan.nextStep
                    vdStepRaise(gen, plan.deltaLevels, vdCurLevel + plan.deltaLevels) { ok ->
                        if (!vdIsActive(gen)) return@vdStepRaise
                        if (!ok) {
                            vdPhaseDone(gen, "② " + vdRank + "위 레벨업 입력 실패 · 안전 중지", false)
                            return@vdStepRaise
                        }
                        vdStepSize = nextStep
                        vdApplyStep(gen, 180)
                    }
                }
                CookieRankEngine.StepAction.RESET_TO_FINE -> {
                    vdSetStatus("② " + vdRank + "위 오버슈트 → Lv.1부터 " + plan.targetLevel + "레벨로 되돌리기")
                    val nextStep = plan.nextStep
                    vdResetAndRaise(gen, plan.targetLevel) { ok ->
                        if (!vdIsActive(gen)) return@vdResetAndRaise
                        if (!ok) {
                            vdPhaseDone(gen, "② " + vdRank + "위 레벨 되돌리기 실패 · 안전 중지", false)
                            return@vdResetAndRaise
                        }
                        vdLastGoodLevel = plan.targetLevel
                        vdStepSize = nextStep
                        vdApplyStep(gen, 180)
                    }
                }
                CookieRankEngine.StepAction.RESET_FINAL -> {
                    vdSetStatus("② " + vdRank + "위 미세조정 확정 → " + plan.targetLevel + "레벨")
                    val finalTarget = plan.targetLevel
                    vdResetAndRaise(gen, finalTarget) { ok ->
                        if (!vdIsActive(gen)) return@vdResetAndRaise
                        if (!ok) {
                            vdPhaseDone(gen, "② " + vdRank + "위 최종 레벨 적용 실패 · 안전 중지", false)
                            return@vdResetAndRaise
                        }
                        vdAtkLevelProbe(gen, 150) { flvl, fatk ->
                            if (!vdIsActive(gen)) return@vdAtkLevelProbe
                            val finalLevel = if (flvl in 1..CookieRankEngine.MAX_LEVEL) flvl else finalTarget
                            vdRankComplete(gen, finalLevel, fatk ?: vdCurAtk)
                        }
                    }
                }
                CookieRankEngine.StepAction.DONE -> {
                    val finalLevel = if (plan.finalLevel > 0) plan.finalLevel else plan.targetLevel
                    vdRankComplete(gen, finalLevel, vdCurAtk)
                }
                CookieRankEngine.StepAction.UNREADABLE -> {
                    if (vdRetries < VD_OCR_RETRIES) {
                        vdRetries++
                        vdApplyStep(gen, 600)
                    } else {
                        vdPhaseDone(gen, "② " + vdRank + "위 공격력을 읽지 못해 안전 중지", false)
                    }
                }
            }
        }
    }

    private fun vdRankComplete(gen: Int, finalLevel: Int, finalAtk: Double?) {
        if (!vdIsActive(gen)) return
        if (finalAtk == null) {
            vdPhaseDone(gen, "② " + vdRank + "위 공격력을 읽지 못해 안전 중지 (" + vdRankDone + "/40 완료)", false)
            return
        }
        vdPrevAtk = finalAtk
        vdRankDone++
        vdSetStatus(
            "② " + vdRank + "위 완료 · Lv." + finalLevel + " · 공격력 " + CookieRankEngine.formatPower(finalAtk) +
                " (아래 순위는 이보다 낮게)"
        )
        vdRank++
        vdFindTaps = 0
        vdVisitedNames.clear()
        vdLastNorm = ""
        vdDupStreak = 0
        vdDupOther = 0
        vdRetries = 0
        vdApplyFind(gen, 250)
    }

    /** Lv.1 로 초기화한 뒤 targetLevel 까지 한 번에 올린다 (targetLevel <= 1 이면 초기화만). */
    private fun vdResetAndRaise(gen: Int, targetLevel: Int, done: (Boolean) -> Unit) {
        if (!vdIsActive(gen)) return
        vdResetTapAndConfirm(gen, 0, 0) { ok ->
            if (!vdIsActive(gen)) return@vdResetTapAndConfirm
            if (!ok) {
                done(false)
                return@vdResetTapAndConfirm
            }
            vdCurLevel = 1
            if (targetLevel <= 1) {
                done(true)
                return@vdResetTapAndConfirm
            }
            vdStepRaise(gen, targetLevel - 1, targetLevel) { ok2 ->
                if (!vdIsActive(gen)) return@vdStepRaise
                done(ok2)
            }
        }
    }

    // ---- 레벨업 스테퍼 (길게 누르기 → 숫자 입력/± → 레벨업) ----

    /** '레벨업' 을 1.15초 이상 길게 눌러 스테퍼를 연 뒤 delta 레벨을 올린다. expectLevel 은 폴링 목표 레벨. */
    private fun vdStepRaise(gen: Int, delta: Int, expectLevel: Int, done: (Boolean) -> Unit) {
        if (!vdIsActive(gen)) return
        if (delta <= 0) {
            done(true)
            return
        }
        val w = screenW.toFloat()
        val h = screenH.toFloat()
        val lvlUp = AutoMoveAccessibilityService.cookieLevelUpPoint(w, h)
        val ok = AutoMoveAccessibilityService.longPress(
            lvlUp.x.toFloat(), lvlUp.y.toFloat(), VD_LONG_PRESS_MS
        )
        if (!ok) {
            done(false)
            return
        }
        mainHandler.postDelayed({
            if (!vdIsActive(gen)) return@postDelayed
            val sbox = vdBoxBottom(VD_STEPPER_X0, VD_STEPPER_KTOP, VD_STEPPER_X1, VD_STEPPER_KBOT)
            vdReadBox(gen, 0, sbox, 2) { text ->
                if (!vdIsActive(gen)) return@vdReadBox
                val curVal = CookieRankEngine.parseStepperNumber(text) ?: VD_STEPPER_DEFAULT
                Log.i(
                    TAG,
                    "v6 stepper open: ocr=" + text.replace("\n", "|") + " value=" + curVal + " delta=" + delta
                )
                vdSetStepper(gen, curVal, delta, expectLevel, done)
            }
        }, VD_AFTER_STEPPER_OPEN_MS)
    }

    private fun vdSetStepper(gen: Int, curVal: Int, delta: Int, expectLevel: Int, done: (Boolean) -> Unit) {
        if (!vdIsActive(gen)) return
        if (curVal == delta) {
            vdTapLevelUpAndWait(gen, expectLevel, done)
            return
        }
        // 1) 숫자 칸을 눌러 키보드를 띄우고 ACTION_SET_TEXT 로 정확히 입력한다
        val fieldPt = AutoMoveAccessibilityService.cookieStepNumberPoint(screenW.toFloat(), screenH.toFloat())
        if (!vdTapPoint(fieldPt, gen)) return
        mainHandler.postDelayed({
            if (!vdIsActive(gen)) return@postDelayed
            val typed = AutoMoveAccessibilityService.setTextOnFocusedInput(delta.toString())
            Log.i(TAG, "v6 stepper ACTION_SET_TEXT typed=" + typed + " delta=" + delta)
            mainHandler.postDelayed({
                if (!vdIsActive(gen)) return@postDelayed
                val clicked = AutoMoveAccessibilityService.clickNodeWithText("확인")
                if (!clicked) {
                    val cpt = AutoMoveAccessibilityService.cookieKeypadConfirmPoint(screenW.toFloat(), screenH.toFloat())
                    vdTapPoint(cpt, gen)
                }
                mainHandler.postDelayed({
                    if (!vdIsActive(gen)) return@postDelayed
                    val sbox = vdBoxBottom(VD_STEPPER_X0, VD_STEPPER_KTOP, VD_STEPPER_X1, VD_STEPPER_KBOT)
                    vdReadBox(gen, 0, sbox, 2) { text ->
                        if (!vdIsActive(gen)) return@vdReadBox
                        val nowVal = CookieRankEngine.parseStepperNumber(text)
                        Log.i(
                            TAG,
                            "v6 stepper after input: ocr=" + text.replace("\n", "|") + " value=" + nowVal + " delta=" + delta
                        )
                        if (nowVal == delta) {
                            vdTapLevelUpAndWait(gen, expectLevel, done)
                        } else {
                            // 2) 폴백: 스테퍼 + / − 버튼으로 맞춘다
                            val base = nowVal ?: curVal
                            vdStepperTapFallback(gen, base, delta, expectLevel, done)
                        }
                    }
                }, VD_AFTER_CONFIRM_MS)
            }, 280L)
        }, VD_AFTER_FIELD_TAP_MS)
    }

    /** 키보드 입력이 안 되면 스테퍼 + / − 버튼을 눌러 delta 에 맞춘다. */
    private fun vdStepperTapFallback(gen: Int, base: Int, delta: Int, expectLevel: Int, done: (Boolean) -> Unit) {
        if (!vdIsActive(gen)) return
        val diff = delta - base
        val taps = kotlin.math.abs(diff)
        if (taps > VD_STEPPER_MAX_TAPS) {
            Log.i(TAG, "v6 stepper fallback too many taps: " + taps)
            done(false)
            return
        }
        vdStepperTapLeft = taps
        vdStepperTapDir = if (diff > 0) 1 else -1
        vdStepperTapNext(gen, expectLevel, done)
    }

    private fun vdStepperTapNext(gen: Int, expectLevel: Int, done: (Boolean) -> Unit) {
        if (!vdIsActive(gen)) return
        if (vdStepperTapLeft <= 0) {
            vdTapLevelUpAndWait(gen, expectLevel, done)
            return
        }
        val w = screenW.toFloat()
        val h = screenH.toFloat()
        val pt = if (vdStepperTapDir > 0) {
            AutoMoveAccessibilityService.cookieStepPlusPoint(w, h)
        } else {
            AutoMoveAccessibilityService.cookieStepMinusPoint(w, h)
        }
        if (!vdTapPoint(pt, gen)) return
        vdStepperTapLeft--
        mainHandler.postDelayed({
            if (vdIsActive(gen)) vdStepperTapNext(gen, expectLevel, done)
        }, 110L)
    }

    private fun vdTapLevelUpAndWait(gen: Int, expectLevel: Int, done: (Boolean) -> Unit) {
        if (!vdIsActive(gen)) return
        val pt = AutoMoveAccessibilityService.cookieLevelUpPoint(screenW.toFloat(), screenH.toFloat())
        if (!vdTapPoint(pt, gen)) return
        vdWaitFromLevel = vdCurLevel
        vdWaitLevel = expectLevel
        vdLevelPolls = 0
        mainHandler.postDelayed({
            if (vdIsActive(gen)) vdPollLevelUp(gen, done)
        }, VD_AFTER_LEVELUP_MS)
    }

    private fun vdPollLevelUp(gen: Int, done: (Boolean) -> Unit) {
        if (!vdIsActive(gen)) return
        vdLevelProbe(gen, 0) { lvl ->
            if (!vdIsActive(gen)) return@vdLevelProbe
            Log.i(TAG, "v6 level poll: lvl=" + lvl + " from=" + vdWaitFromLevel + " expect=" + vdWaitLevel + " poll=" + vdLevelPolls)
            if (lvl > 0 && lvl != vdWaitFromLevel) {
                vdCurLevel = lvl
                done(true)
                return@vdLevelProbe
            }
            if (vdLevelPolls < VD_LEVELUP_MAX_POLLS) {
                vdLevelPolls++
                mainHandler.postDelayed({
                    if (vdIsActive(gen)) vdPollLevelUp(gen, done)
                }, VD_LEVELUP_POLL_MS)
            } else {
                if (lvl > 0) vdCurLevel = lvl
                done(false)
            }
        }
    }

    // ---- ⑤ 원래 레벨 복구 ----

    private fun vdBeginRestore(gen: Int) {
        if (!vdIsActive(gen)) return
        val backup = Prefs.cookieRankBackup(prefs)
        if (!CookieRankEngine.isValidBackup(backup)) {
            vdPhaseDone(gen, getString(R.string.vd_need_backup), false)
            return
        }
        vdPhase = VdPhase.RESTORE
        vdBackupMap = LinkedHashMap(backup)
        vdBackupCount = vdBackupMap.size
        vdVisitedNames.clear()
        vdLastNorm = ""
        vdDupStreak = 0
        vdDupOther = 0
        vdRestoreDone = 0
        vdRestoreChanged = 0
        vdRetries = 0
        vdSetStatus("⑤ 원래 레벨 복구 시작 · 백업 " + vdBackupCount + "명")
        vdRestoreProbe(gen, OVERLAY_SETTLE_MS)
    }

    private fun vdRestoreProbe(gen: Int, delayMs: Long) {
        if (!vdIsActive(gen)) return
        vdDetailProbe(gen, delayMs) { name, level, _ ->
            if (!vdIsActive(gen)) return@vdDetailProbe
            val norm = CookieRankEngine.normalizeName(name)
            if (norm.length < 2 || level !in 1..CookieRankEngine.MAX_LEVEL) {
                if (vdRetries < VD_OCR_RETRIES) {
                    vdRetries++
                    vdRestoreProbe(gen, 600)
                } else {
                    vdPhaseDone(
                        gen,
                        "⑤ 복구 " + vdRestoreChanged + "명 완료 · 쿠키 " + vdRestoreDone + "명 확인 (이름/레벨을 못 읽어 멈춤)"
                    )
                }
                return@vdDetailProbe
            }
            vdRetries = 0
            val visited = vdVisitedNames.contains(norm)
            val decision = CookieRankEngine.decideBackupVisit(visited, norm == vdLastNorm, vdDupStreak, vdDupOther)
            if (decision.action == CookieRankEngine.BackupDupAction.RETRY_NEXT) {
                vdDupStreak = decision.dupStreak
                vdDupOther = decision.dupOther
                diag("VD", "⑤ 복구 이름 중복 '" + name.take(16) + "' Lv." + level + " → " + decision.reason)
                val pt = AutoMoveAccessibilityService.cookieNextPoint(screenW.toFloat(), screenH.toFloat())
                if (!vdTapPoint(pt, gen)) return@vdDetailProbe
                vdRestoreProbe(gen, VD_AFTER_NEXT_MS + 250)
                return@vdDetailProbe
            }
            if (decision.action == CookieRankEngine.BackupDupAction.FINISH) {
                diag("VD", "⑤ 복구 완료 판단: '" + name.take(16) + "' · " + decision.reason)
                vdPhaseDone(
                    gen,
                    "⑤ 원래 레벨 복구 완료 · " + vdRestoreDone + "명 확인 · " + vdRestoreChanged + "명 복구"
                )
                return@vdDetailProbe
            }
            vdVisitedNames.add(norm)
            vdLastNorm = norm
            vdDupStreak = 0
            vdDupOther = 0
            vdRestoreDone++
            val target = CookieRankEngine.backupLevelFor(vdBackupMap, name)
            if (target == null || target == level) {
                vdSetStatus("⑤ 복구 확인 " + vdRestoreDone + "명 · " + name.take(12) + " Lv." + level + " (변경 없음)")
                vdRestoreNext(gen)
                return@vdDetailProbe
            }
            vdCurLevel = level
            if (target > level) {
                vdSetStatus("⑤ 복구 " + name.take(12) + " Lv." + level + " → Lv." + target)
                vdStepRaise(gen, target - level, target) { ok ->
                    if (!vdIsActive(gen)) return@vdStepRaise
                    if (!ok) {
                        vdPhaseDone(
                            gen,
                            "⑤ " + name.take(12) + " 레벨업 실패 · 안전 중지 (" + vdRestoreChanged + "명 복구)",
                            false
                        )
                        return@vdStepRaise
                    }
                    vdRestoreChanged++
                    vdRestoreNext(gen)
                }
            } else {
                vdSetStatus("⑤ 복구 " + name.take(12) + " Lv." + level + " → Lv." + target + " (초기화 후 재레벨업)")
                vdResetAndRaise(gen, target) { ok ->
                    if (!vdIsActive(gen)) return@vdResetAndRaise
                    if (!ok) {
                        vdPhaseDone(
                            gen,
                            "⑤ " + name.take(12) + " 레벨 되돌리기 실패 · 안전 중지 (" + vdRestoreChanged + "명 복구)",
                            false
                        )
                        return@vdResetAndRaise
                    }
                    vdRestoreChanged++
                    vdRestoreNext(gen)
                }
            }
        }
    }

    private fun vdRestoreNext(gen: Int) {
        if (!vdIsActive(gen)) return
        val pt = AutoMoveAccessibilityService.cookieNextPoint(screenW.toFloat(), screenH.toFloat())
        if (!vdTapPoint(pt, gen)) return
        vdRestoreProbe(gen, VD_AFTER_NEXT_MS)
    }

    // ---- ③ 크럼블 던전 자동 (열쇠 0/5까지) ----

    private fun vdBeginDungeon(gen: Int) {
        if (!vdIsActive(gen)) return
        vdPhase = VdPhase.DUNGEON
        vdDungeonRuns = 0
        vdBattlePolls = 0
        vdChallengeTapped = false
        vdDungeonRetries = 0
        diag("VD", "③ 던전 자동 시작 · 유지 중인 백업 " + vdBackupMap.size + "명")
        vdSetStatus("③ 크럼블 던전 자동 시작 · 던전 입장 화면 확인")
        vdDungeonProbe(gen, OVERLAY_SETTLE_MS)
    }

    private fun vdDungeonProbe(gen: Int, delayMs: Long) {
        if (!vdIsActive(gen)) return
        val w = screenW
        val h = screenH
        val x0 = (FA_PROBE_X0 * w).toInt()
        val x1 = (FA_PROBE_X1 * w).toInt()
        val y0 = (FA_PROBE_Y0 * w).toInt()
        val y1 = (h - FA_PROBE_FROM_BOTTOM * w).toInt()
        vdOcrBox(gen, delayMs, x0, y0, x1, y1, 1) { text ->
            if (!vdIsActive(gen)) return@vdOcrBox
            val screen = CookieRankEngine.classifyDungeon(text)
            Log.i(TAG, "v6 dungeon probe: screen=" + screen)
            diag("VD", "③ 던전 판별 " + screen + " · ocr=" + CrumbsBotEngine.sanitizeDiagSnippet(text, 26))
            when (screen) {
                CookieRankEngine.DungeonScreen.RESULT -> {
                    val pt = AutoMoveAccessibilityService.dungeonClosePoint(w.toFloat(), h.toFloat())
                    if (!vdTapPoint(pt, gen)) return@vdOcrBox
                    vdDungeonRuns++
                    vdBattlePolls = 0
                    vdChallengeTapped = false
                    vdDungeonRetries = 0
                    vdSetStatus("③ 던전 " + vdDungeonRuns + "회차 완료 · 결과 닫기 → 열쇠 확인")
                    vdDungeonProbe(gen, VD_AFTER_RESET_CONFIRM_MS)
                }
                CookieRankEngine.DungeonScreen.ENTRY -> {
                    val kbox = vdBoxBottom(VD_KEYS_X0, VD_KEYS_KTOP, VD_KEYS_X1, VD_KEYS_KBOT)
                    vdReadBox(gen, 120, kbox, 2) { ktext ->
                        if (!vdIsActive(gen)) return@vdReadBox
                        val keys = CookieRankEngine.parseDungeonKeys(ktext)
                        Log.i(TAG, "v6 dungeon keys: ocr=" + ktext.replace("\n", "|") + " keys=" + keys)
                        if (keys == null) {
                            if (vdDungeonRetries < VD_DUNGEON_RETRIES) {
                                vdDungeonRetries++
                                vdDungeonProbe(gen, 600)
                            } else {
                                vdDungeonRetries = 0
                                vdPhaseDone(gen, "③ 던전 열쇠 수를 읽지 못해 멈춤", false)
                            }
                            return@vdReadBox
                        }
                        vdDungeonRetries = 0
                        if (CookieRankEngine.isDungeonKeysEmpty(keys)) {
                            vdPhaseDone(gen, "③ 크럼블 던전 열쇠 소진 (0/5) · 완료")
                            return@vdReadBox
                        }
                        val pt = AutoMoveAccessibilityService.dungeonStartPoint(w.toFloat(), h.toFloat())
                        if (!vdTapPoint(pt, gen)) return@vdReadBox
                        vdChallengeTapped = true
                        vdBattlePolls = 0
                        vdSetStatus("③ 도전하기 탭 (열쇠 " + keys + "/5) · 전투 결과 기다리는 중")
                        vdDungeonProbe(gen, VD_BATTLE_POLL_MS)
                    }
                }
                CookieRankEngine.DungeonScreen.MENU -> {
                    val pt = AutoMoveAccessibilityService.dungeonBannerPoint(w.toFloat(), h.toFloat())
                    if (!vdTapPoint(pt, gen)) return@vdOcrBox
                    vdSetStatus("③ 던전 배너 탭 → 입장 화면 여는 중")
                    vdDungeonProbe(gen, VD_AFTER_RESET_CONFIRM_MS)
                }
                CookieRankEngine.DungeonScreen.OTHER -> {
                    if (vdChallengeTapped) {
                        if (vdBattlePolls >= VD_BATTLE_MAX_POLLS) {
                            vdPhaseDone(gen, "③ 전투 대기 시간 초과 · 안전 중지", false)
                            return@vdOcrBox
                        }
                        vdBattlePolls++
                        if (vdBattlePolls % 8 == 0) {
                            vdSetStatus("③ 전투 진행 중… (" + (vdBattlePolls * VD_BATTLE_POLL_MS / 1000) + "초)")
                        }
                        vdDungeonProbe(gen, VD_BATTLE_POLL_MS)
                    } else if (vdDungeonRetries < VD_DUNGEON_RETRIES) {
                        vdDungeonRetries++
                        vdDungeonProbe(gen, 900)
                    } else {
                        vdDungeonRetries = 0
                        diag("VD", "③ 던전 화면 아님 (OTHER) · ocr=" + CrumbsBotEngine.sanitizeDiagSnippet(text, 30))
                        vdPhaseDone(gen, "③ 크럼블 던전 화면 아님 · 던전 입장 화면에서 켜 주세요", false)
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // 오버레이 표시
    // ---------------------------------------------------------------------

    private fun refreshOverlay() {
        val view = overlayView ?: return
        val d = data ?: return
        val now = System.currentTimeMillis()
        val choice = CpCalculator.resolve(d, now, mode, manualRiftStage, lastRiftStage, mainStage)
        val cp = lastCp
        val cut = choice.cut
        val ratio = if (cp != null && cut != null) CpCalculator.ratioPercent(cp, cut) else null
        val dmg = if (cp != null && cut != null) {
            CpCalculator.damagePercent(cp, cut, choice.dmg, choice.floor)
        } else {
            null
        }

        val near = ArrayList<NearRow>()
        if (choice.index > 0) {
            val from = (choice.index - 2).coerceAtLeast(1)
            val to = (choice.index + 2).coerceAtMost(choice.maxIndex)
            for (i in from..to) {
                val rowCut = CpCalculator.cutAt(d, choice.mode, choice.set, i) ?: continue
                val rowRatio = if (cp != null) CpCalculator.ratioPercent(cp, rowCut) else null
                val rowDmg = if (cp != null) {
                    CpCalculator.damagePercent(cp, rowCut, choice.dmg, choice.floor)
                } else {
                    null
                }
                near.add(
                    NearRow(
                        stage = i,
                        label = CpCalculator.labelAt(d, choice.mode, i),
                        ratioPct = rowRatio,
                        dmg = rowDmg,
                        current = i == choice.index
                    )
                )
            }
        }

        val model = OverlayModel(
            mode = choice.mode,
            stageIndex = choice.index,
            stageLabel = choice.shortLabel,
            fullLabel = choice.label,
            manual = choice.manual,
            cut = cut,
            cutText = cut?.let { CpParser.formatPower(it) } ?: "-",
            ratioPct = ratio,
            dmg = dmg,
            cpText = lastCpText,
            near = near,
            set = choice.set,
            bossAuto = Prefs.isBossAutoMoveEnabled(prefs),
            bossMoveMs = Prefs.bossMoveMs(prefs),
            bossVisible = bossVisible,
            accessibilityReady = AutoMoveAccessibilityService.isRunning(),
            presetAuto = Prefs.isBossPresetAutoEnabled(prefs),
            lastBossName = Prefs.lastBossName(prefs),
            crumbsAuto = Prefs.isCrumbsAutoCollectEnabled(prefs),
            crumbsLast = Prefs.lastCrumbsCollect(prefs),
            crumbsIntervalMin = Prefs.crumbsIntervalMin(prefs),
            crumbsBusy = crumbsRunning,
            crumbsFull = Prefs.isCrumbsFullAutoEnabled(prefs),
            crumbsFullStatus = Prefs.crumbsFullStatus(prefs),
            partTime = Prefs.isPartTimeAutoEnabled(prefs),
            partTimeStatus = Prefs.partTimeStatus(prefs),
            arenaAuto = Prefs.isArenaAutoEnabled(prefs),
            arenaStatus = Prefs.arenaStatus(prefs),
            guildRaid = Prefs.isGuildRaidEnabled(prefs),
            guildRaidStatus = Prefs.guildRaidStatus(prefs),
            guildRaidScoreCount = Prefs.guildRaidScoreCount(prefs),
            guildRaidScoreSum = Prefs.guildRaidScoreSum(prefs),
            guildRaidScoreLast = Prefs.guildRaidScoreLast(prefs),
            cookieDungeon = Prefs.isCrumbleDungeonAutoEnabled(prefs),
            cookieStatus = Prefs.cookieRankStatus(prefs)
        )
        view.render(model)
    }
}
