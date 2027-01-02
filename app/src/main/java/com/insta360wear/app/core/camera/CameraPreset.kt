package com.insta360wear.app.core.camera

import android.content.SharedPreferences
import com.insta360wear.app.core.data.DeviceUiState
import com.insta360wear.app.core.protocol.CameraSettings
import com.insta360wear.app.core.protocol.ModeProfile
import com.insta360wear.app.core.protocol.ProfileSettings
import org.json.JSONArray
import java.security.MessageDigest
import java.util.Base64

/** Only photography controls shown for this lens and mode. Never contains switches, shutter or lens commands. */
internal data class CameraPreset(val scope: String, val fields: Map<Int, Field>) {
    data class Field(val value: Int, val label: String)

    init {
        require(fields.isNotEmpty() && fields.keys.all { it in CameraSettings.advancedLabels })
        require(fields.values.all { it.label.length in 1..96 && it.label.none(Char::isISOControl) })
    }

    fun matches(values: Map<Int, Int>) = fields.all { (id, field) -> values[id] == field.value }

    /** Validate the final combination first. Then find an order that only uses available choices at each step. */
    fun plan(profile: ModeProfile, live: Map<Int, Int>): List<Int>? {
        if (!live.keys.containsAll(fields.keys)) return null
        val target = live + fields.mapValues { it.value.value }
        val final = ProfileSettings.choices(profile, target, includeCurrent = false)
        if (fields.any { (id, field) -> final[id]?.get(field.value) != field.label }) return null

        val simulated = live.toMutableMap()
        val pending = CameraSettings.advancedLabels.keys.filter { it in fields && simulated[it] != target[it] }.toMutableList()
        val order = mutableListOf<Int>()
        while (pending.isNotEmpty()) {
            val available = ProfileSettings.choices(profile, simulated, includeCurrent = false)
            val next = pending.firstOrNull { id -> target[id] in available[id].orEmpty() } ?: return null
            simulated[next] = target.getValue(next)
            order.add(next)
            pending.remove(next)
        }
        return order
    }

    fun encode(): String = JSONArray().apply {
        for ((id, field) in fields) put(JSONArray().put(id).put(field.value).put(field.label))
    }.toString()

    companion object {
        fun scope(st: DeviceUiState): String? {
            if (!st.initialized || !st.wifi || !st.profiled || st.activeSensor !in 1..3 || st.model.isBlank()) return null
            val identity = st.cameraIdentity ?: return null
            val key = listOf(st.model, identity, st.firmware, st.activeSensor.toString(), st.mode.name)
                .joinToString("") { "${it.length}:$it" }
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(key.toByteArray()))
        }

        fun current(st: DeviceUiState): CameraPreset? {
            val scope = scope(st) ?: return null
            val options = buildMap {
                for (id in CameraSettings.advancedLabels.keys) {
                    val choices = st.settingChoices[id] ?: continue
                    val actual = st.properties[id] ?: continue
                    val label = choices[actual] ?: continue
                    if (choices.size > 1 && !label.startsWith('#')) put(id, Field(actual, label))
                }
            }
            return if (options.isEmpty()) null else CameraPreset(scope, options)
        }

        fun decode(scope: String, value: String?): CameraPreset? {
            if (value.isNullOrEmpty() || value.length > 8192) return null
            return runCatching {
                val data = JSONArray(value)
                require(data.length() in 1..CameraSettings.advancedLabels.size)
                val fields = linkedMapOf<Int, Field>()
                repeat(data.length()) { i ->
                    val row = data.getJSONArray(i)
                    require(row.length() == 3)
                    val id = row.get(0) as Int
                    val field = Field(row.get(1) as Int, row.get(2) as String)
                    require(fields.put(id, field) == null)
                }
                CameraPreset(scope, fields)
            }.getOrNull()
        }
    }
}

/** Three manually managed slots. Keys contain an opaque camera scope instead of raw identifiers. */
internal class PresetStore(private val preferences: SharedPreferences, private val scope: String) {
    private fun key(slot: Int): String {
        require(slot in 1..3)
        return "v1.$scope.$slot"
    }

    fun load(slot: Int) = CameraPreset.decode(scope, preferences.getString(key(slot), null))

    fun save(slot: Int, preset: CameraPreset?): Boolean {
        require(preset == null || preset.scope == scope)
        return preferences.edit().putString(key(slot), preset?.encode()).commit()
    }
}
