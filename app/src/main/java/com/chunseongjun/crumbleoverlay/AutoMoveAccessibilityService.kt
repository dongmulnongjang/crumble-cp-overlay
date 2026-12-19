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
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager

/**
 * 접근성 서비스 — 사용자가 폰 설정의 "접근성 > 설치된 서비스"에서 허용했을 때만 동작한다.
 *
 * 하는 일은 하나뿐이다:
 *   보스가 나타났을 때 "화면 가운데 -> 오른쪽"으로 손가락을 durationMs 동안 미는 제스처 한 번.
 * 화면 내용을 읽거나 밖으로 보내지 않는다. (화면 읽기는 MediaProjection + ML Kit 쪽에서 따로 한다.)
 */
class AutoMoveAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "CrumbleAutoMove"

        // 스와이프 시작/끝 위치 (화면 크기 대비 비율) — 화면 가운데 -> 오른쪽
        const val SWIPE_START_X = 0.50f
        const val SWIPE_END_X = 0.88f
        const val SWIPE_Y = 0.45f

        @Volatile
        private var instance: AutoMoveAccessibilityService? = null

        /** 접근성 서비스가 켜져서 실제로 제스처를 실행할 수 있는 상태인가? */
        fun isRunning(): Boolean = instance != null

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
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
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
        Log.i(TAG, "AutoMoveAccessibilityService unbound")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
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
}
