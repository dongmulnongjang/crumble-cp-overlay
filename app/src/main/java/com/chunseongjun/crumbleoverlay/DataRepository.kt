package com.chunseongjun.crumbleoverlay

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * assets/crumble_data.json 을 읽어 CrumbleData 로 바꾼다.
 * org.json(안드로이드 내장)만 사용한다.
 */
object DataRepository {

    private const val ASSET_NAME = "crumble_data.json"

    @Volatile
    private var cached: CrumbleData? = null

    fun load(context: Context): CrumbleData {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val text = context.applicationContext.assets
                .open(ASSET_NAME)
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
            val parsed = parse(text)
            cached = parsed
            return parsed
        }
    }

    fun parse(text: String): CrumbleData {
        val root = JSONObject(text)
        val version = root.optString("version", "")

        val riftObj = root.getJSONObject("rift")
        val rift = RiftData(
            floor = riftObj.optInt("floor", 1),
            dmg = parseDmg(riftObj.optJSONArray("dmg")),
            seasons = parseSeasons(riftObj.optJSONArray("seasons")),
            sets = parseSets(riftObj.optJSONObject("sets"))
        )

        val mainObj = root.getJSONObject("main")
        val main = MainData(
            per = mainObj.optInt("per", 30),
            floor = mainObj.optInt("floor", 1),
            dmg = parseDmg(mainObj.optJSONArray("dmg")),
            cp = parseLongArray(mainObj.optJSONArray("cp"))
        )

        return CrumbleData(version = version, rift = rift, main = main)
    }

    private fun parseDmg(arr: JSONArray?): List<DmgStep> {
        val out = ArrayList<DmgStep>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val pair = arr.optJSONArray(i) ?: continue
                val ratio = pair.optDouble(0, Double.NaN)
                val dmg = pair.optInt(1, -1)
                if (!ratio.isNaN() && dmg >= 0) out.add(DmgStep(ratio, dmg))
            }
        }
        out.sortBy { it.ratio }
        return out
    }

    private fun parseSeasons(arr: JSONArray?): List<RiftSeason> {
        val out = ArrayList<RiftSeason>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val row = arr.optJSONArray(i) ?: continue
                if (row.length() < 4) continue
                out.add(
                    RiftSeason(
                        no = row.optInt(0),
                        startMs = row.optLong(1),
                        endMs = row.optLong(2),
                        set = row.optInt(3)
                    )
                )
            }
        }
        out.sortBy { it.startMs }
        return out
    }

    private fun parseSets(obj: JSONObject?): Map<Int, RiftSet> {
        val out = HashMap<Int, RiftSet>()
        if (obj != null) {
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val no = key.toIntOrNull() ?: continue
                val setObj = obj.optJSONObject(key) ?: continue
                out[no] = RiftSet(no, parseLongArray(setObj.optJSONArray("cp")))
            }
        }
        return out
    }

    private fun parseLongArray(arr: JSONArray?): LongArray {
        if (arr == null) return LongArray(0)
        val out = LongArray(arr.length())
        for (i in 0 until arr.length()) out[i] = arr.optLong(i, 0L)
        return out
    }
}
