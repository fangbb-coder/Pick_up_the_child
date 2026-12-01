package com.fbb.pickup.data

import android.content.Context
import com.fbb.pickup.core.BeaconTarget
import com.fbb.pickup.core.DistanceModel
import com.fbb.pickup.core.ProximityConfig
import org.json.JSONArray
import org.json.JSONObject

/** SharedPreferences + JSON 持久化，不引入额外依赖 */
class Store(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("pickup_store", Context.MODE_PRIVATE)

    fun loadBindings(): List<Binding> {
        val arr = JSONArray(prefs.getString(KEY_BINDINGS, "[]") ?: "[]")
        val out = ArrayList<Binding>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val target = BeaconTarget.parse(o.optString("target")) ?: continue
            out.add(
                Binding(
                    id = o.optString("id"),
                    childName = o.optString("childName"),
                    target = target,
                    enabled = o.optBoolean("enabled", true),
                    createdAt = o.optLong("createdAt", 0L),
                )
            )
        }
        return out
    }

    fun saveBindings(list: List<Binding>) {
        val arr = JSONArray()
        list.forEach { b ->
            arr.put(
                JSONObject()
                    .put("id", b.id)
                    .put("childName", b.childName)
                    .put("target", b.target.serialize())
                    .put("enabled", b.enabled)
                    .put("createdAt", b.createdAt)
            )
        }
        prefs.edit().putString(KEY_BINDINGS, arr.toString()).apply()
    }

    fun loadConfig(): ProximityConfig {
        val o = prefs.getString(KEY_CONFIG, null) ?: return ProximityConfig()
        return try {
            val j = JSONObject(o)
            ProximityConfig(
                warnMeters = j.optDouble("warn", 50.0),
                closeMeters = j.optDouble("close", 15.0),
                hysteresisMeters = j.optDouble("hyst", 5.0),
                hitCount = j.optInt("hit", 2),
                missCount = j.optInt("miss", 3),
                cooldownMs = j.optLong("cooldown", 60_000L),
                staleTimeoutMs = j.optLong("stale", 8_000L),
            )
        } catch (e: Exception) {
            ProximityConfig()
        }
    }

    fun saveConfig(c: ProximityConfig) {
        val j = JSONObject()
            .put("warn", c.warnMeters)
            .put("close", c.closeMeters)
            .put("hyst", c.hysteresisMeters)
            .put("hit", c.hitCount)
            .put("miss", c.missCount)
            .put("cooldown", c.cooldownMs)
            .put("stale", c.staleTimeoutMs)
        prefs.edit().putString(KEY_CONFIG, j.toString()).apply()
    }

    fun loadModel(): DistanceModel {
        val o = prefs.getString(KEY_MODEL, null) ?: return DistanceModel()
        return try {
            val j = JSONObject(o)
            DistanceModel(
                measuredPowerDbm = j.optInt("tx", -61),
                pathLossExponent = j.optDouble("n", 2.2),
            )
        } catch (e: Exception) {
            DistanceModel()
        }
    }

    fun saveModel(m: DistanceModel) {
        val j = JSONObject().put("tx", m.measuredPowerDbm).put("n", m.pathLossExponent)
        prefs.edit().putString(KEY_MODEL, j.toString()).apply()
    }

    fun loadRecords(): List<ArrivalRecord> {
        val arr = JSONArray(prefs.getString(KEY_RECORDS, "[]") ?: "[]")
        val out = ArrayList<ArrivalRecord>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val kind = runCatching { ArrivalRecord.Kind.valueOf(o.optString("kind")) }
                .getOrDefault(ArrivalRecord.Kind.APPROACH)
            out.add(
                ArrivalRecord(
                    ts = o.optLong("ts"),
                    bindingId = o.optString("bindingId"),
                    childName = o.optString("childName"),
                    kind = kind,
                    text = o.optString("text"),
                )
            )
        }
        return out
    }

    fun saveRecords(list: List<ArrivalRecord>) {
        val arr = JSONArray()
        list.takeLast(200).forEach { r ->
            arr.put(
                JSONObject()
                    .put("ts", r.ts)
                    .put("bindingId", r.bindingId)
                    .put("childName", r.childName)
                    .put("kind", r.kind.name)
                    .put("text", r.text)
            )
        }
        prefs.edit().putString(KEY_RECORDS, arr.toString()).apply()
    }

    fun loadFlags(): AppFlags {
        return AppFlags(
            soundEnabled = prefs.getBoolean(KEY_SOUND, true),
            vibrateEnabled = prefs.getBoolean(KEY_VIBRATE, true),
            monitorOnLaunch = prefs.getBoolean(KEY_AUTO, true),
            targetedScan = prefs.getBoolean(KEY_TARGETED, false),
            scanMode = prefs.getInt(KEY_SCANMODE_V3, 9),
            targetMacs = prefs.getString(KEY_TARGETMACS, "D9:4B:54:01:1C:01") ?: "",
        )
    }

    fun saveFlags(f: AppFlags) {
        prefs.edit()
            .putBoolean(KEY_SOUND, f.soundEnabled)
            .putBoolean(KEY_VIBRATE, f.vibrateEnabled)
            .putBoolean(KEY_AUTO, f.monitorOnLaunch)
            .putBoolean(KEY_TARGETED, f.targetedScan)
            .putInt(KEY_SCANMODE, f.scanMode)
            .putString(KEY_TARGETMACS, f.targetMacs)
            .apply()
    }

    private companion object {
        const val KEY_BINDINGS = "bindings"
        const val KEY_CONFIG = "config"
        const val KEY_MODEL = "model"
        const val KEY_RECORDS = "records"
        const val KEY_SOUND = "sound"
        const val KEY_VIBRATE = "vibrate"
        // 换键：老版本里存的 monitorOnLaunch=false 不该继续压着新装的这版，
        // 新键首次读取走默认值 true（打开 App 自动开始监听）。
        const val KEY_AUTO = "auto_v2"
        const val KEY_TARGETED = "targeted"
        const val KEY_SCANMODE = "scanmode"
        const val KEY_SCANMODE_V2 = "scanmode_v2"
        const val KEY_SCANMODE_V3 = "scanmode_v3"
        const val KEY_TARGETMACS = "targetmacs"
    }
}
