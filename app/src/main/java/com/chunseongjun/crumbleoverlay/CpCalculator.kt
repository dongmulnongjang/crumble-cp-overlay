package com.chunseongjun.crumbleoverlay

import kotlin.math.ceil

/** 피해 배율 단계: 컷 대비 ratio(예: 0.75 = 75%) 이상이면 dmg% */
data class DmgStep(val ratio: Double, val dmg: Int)

/** 차원의 이면 시즌: [시즌 번호, 시작 ms, 끝 ms, 적용 세트] */
data class RiftSeason(val no: Int, val startMs: Long, val endMs: Long, val set: Int)

/** 세트별 1~100단계 컷 목록 (cp[단계-1]) */
class RiftSet(val no: Int, val cp: LongArray)

class RiftData(
    val floor: Int,
    val dmg: List<DmgStep>,
    val seasons: List<RiftSeason>,
    val sets: Map<Int, RiftSet>
)

/** 일반 스테이지: 챕터당 per개 스테이지, 전체 cp 목록 */
class MainData(
    val per: Int,
    val floor: Int,
    val dmg: List<DmgStep>,
    val cp: LongArray
)

class CrumbleData(
    val version: String,
    val rift: RiftData,
    val main: MainData
)

/** 지금 계산에 쓰는 모드·단계 선택 결과 */
data class StageChoice(
    val mode: String,
    val index: Int,
    val label: String,
    val shortLabel: String,
    val cut: Long?,
    val manual: Boolean,
    val set: Int,
    val dmg: List<DmgStep>,
    val floor: Int,
    val maxIndex: Int
)

data class CalcResult(
    val ratioPct: Double,
    val damagePct: Int,
    val cut: Long,
    val nextRatio: Double?,
    val nextDamage: Int?,
    val gapToNext: Long?
)

/**
 * miniapps/crumble-stages/index.html 과 똑같은 계산을 옮긴 것.
 *  - need(cut, ratio) = ceil(round(cut * ratio * 1e6) / 1e6)
 *  - 피해 % = ratio 문턱을 만족하는 가장 높은 단계, 아무것도 못 넘으면 floor(1%)
 *  - 시즌 표에 지금 시각이 들어가는 시즌의 세트를 쓰고,
 *    시즌 전이면 다음 시즌 세트, 표가 끝났으면 마지막 세트를 쓴다.
 */
object CpCalculator {

    const val MODE_RIFT = "rift"
    const val MODE_MAIN = "main"
    const val RIFT_MAX_STAGE = 100

    fun currentSeason(rift: RiftData, nowMs: Long): RiftSeason? =
        rift.seasons.firstOrNull { it.startMs <= nowMs && nowMs < it.endMs }

    fun nextSeason(rift: RiftData, nowMs: Long): RiftSeason? =
        rift.seasons.filter { it.startMs > nowMs }.minByOrNull { it.startMs }

    fun activeRiftSet(rift: RiftData, nowMs: Long): Int {
        currentSeason(rift, nowMs)?.let { return it.set }
        nextSeason(rift, nowMs)?.let { return it.set }
        return rift.seasons.maxByOrNull { it.endMs }?.set ?: 7
    }

    /**
     * 필요한 투력. Double 연산으로 처리해 수십 T 컷에서도 Long 범위를 넘지 않는다.
     * (JS Math.round(x) 는 양수에서 floor(x + 0.5) 와 같다)
     */
    fun need(cut: Long, ratio: Double): Double {
        val scaled = cut.toDouble() * ratio * 1e6
        val rounded = Math.floor(scaled + 0.5)
        return ceil(rounded / 1e6)
    }

    fun ratioPercent(cp: Double, cut: Long): Double =
        if (cut <= 0L) 0.0 else cp / cut.toDouble() * 100.0

    fun damagePercent(cp: Double, cut: Long, dmg: List<DmgStep>, floor: Int): Int {
        var result = floor
        for (step in dmg) {
            if (cp >= need(cut, step.ratio)) result = step.dmg
        }
        return result
    }

    /** 다음 피해 문턱까지 남은 투력. 이미 최고 배율이면 null */
    fun nextStep(cp: Double, cut: Long, dmg: List<DmgStep>): Pair<DmgStep, Long>? {
        for (step in dmg) {
            val required = need(cut, step.ratio)
            if (cp < required) {
                val gap = required - cp
                return step to Math.round(gap)
            }
        }
        return null
    }

    /** 일반 스테이지 번호 -> "챕터-스테이지" (예: 7515 -> "251-15") */
    fun mainLabel(idx: Int, per: Int): String {
        if (idx < 1 || per < 1) return "?"
        return "${(idx - 1) / per + 1}-${(idx - 1) % per + 1}"
    }

    fun cutAt(data: CrumbleData, mode: String, set: Int, idx: Int): Long? {
        if (mode == MODE_MAIN) return data.main.cp.getOrNull(idx - 1)
        val setData = data.rift.sets[set] ?: return null
        return setData.cp.getOrNull(idx - 1)
    }

    fun labelAt(data: CrumbleData, mode: String, idx: Int): String =
        if (mode == MODE_MAIN) mainLabel(idx, data.main.per) else "${idx}단계"

    fun shortLabelAt(data: CrumbleData, mode: String, idx: Int): String =
        if (mode == MODE_MAIN) mainLabel(idx, data.main.per) else "${idx}단"

    /**
     * 지금 화면에 보여줄 단계를 정한다.
     *  - 차원의 이면: 수동 단계(manualRiftStage >= 1)가 있으면 그것, 없으면 OCR이 마지막으로 읽은 단계
     *  - 일반 스테이지: 항상 수동(mainStage)
     */
    fun resolve(
        data: CrumbleData,
        nowMs: Long,
        mode: String,
        manualRiftStage: Int,
        lastRiftStage: Int,
        mainStage: Int
    ): StageChoice {
        if (mode == MODE_MAIN) {
            val maxIdx = data.main.cp.size.coerceAtLeast(1)
            val idx = mainStage.coerceIn(1, maxIdx)
            val label = mainLabel(idx, data.main.per)
            return StageChoice(
                mode = MODE_MAIN,
                index = idx,
                label = label,
                shortLabel = label,
                cut = data.main.cp.getOrNull(idx - 1),
                manual = true,
                set = 0,
                dmg = data.main.dmg,
                floor = data.main.floor,
                maxIndex = maxIdx
            )
        }

        val set = activeRiftSet(data.rift, nowMs)
        val setData = data.rift.sets[set] ?: data.rift.sets.values.maxByOrNull { it.no }
        val idx = if (manualRiftStage >= 1) {
            manualRiftStage.coerceIn(1, RIFT_MAX_STAGE)
        } else {
            lastRiftStage.coerceIn(0, RIFT_MAX_STAGE)
        }
        val cut = if (idx in 1..RIFT_MAX_STAGE) setData?.cp?.getOrNull(idx - 1) else null
        return StageChoice(
            mode = MODE_RIFT,
            index = idx,
            label = if (idx > 0) "${idx}단계" else "?",
            shortLabel = if (idx > 0) "${idx}단" else "?",
            cut = cut,
            manual = manualRiftStage >= 1,
            set = set,
            dmg = data.rift.dmg,
            floor = data.rift.floor,
            maxIndex = RIFT_MAX_STAGE
        )
    }

    fun calculate(cp: Double, cut: Long, dmg: List<DmgStep>, floor: Int): CalcResult {
        val ratio = ratioPercent(cp, cut)
        val damage = damagePercent(cp, cut, dmg, floor)
        val next = nextStep(cp, cut, dmg)
        return CalcResult(
            ratioPct = ratio,
            damagePct = damage,
            cut = cut,
            nextRatio = next?.first?.ratio,
            nextDamage = next?.first?.dmg,
            gapToNext = next?.second
        )
    }
}
