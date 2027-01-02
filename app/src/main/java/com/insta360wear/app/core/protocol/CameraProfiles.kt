package com.insta360wear.app.core.protocol

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

/** Camera-supplied shooting menus. Only known modes and option IDs can produce a command. */
internal class CameraProfiles private constructor(private val profiles: Map<String, LensProfile>) {
    fun forLens(dual: Boolean): LensProfile? {
        val matching = profiles.filterKeys { key ->
            if (dual) key.startsWith("sphere", true)
            else key.startsWith("fisheye", true)
        }
        if (matching.size == 1) return matching.values.first()
        // A single named, non-interchangeable lens (e.g. a flat action camera).
        val only = profiles.keys.singleOrNull() ?: return null
        return profiles[only]?.takeUnless {
            only.startsWith("sphere", true) || only.startsWith("fisheye", true)
        }
    }

    companion object {
        private const val MAX_JSON = 512 * 1024
        private val modeKeys = mapOf(
            "PHOTO_SINGLE" to ShootingMode.PHOTO, "PHOTO_HDR" to ShootingMode.HDR_PHOTO,
            "PHOTO_BURST" to ShootingMode.BURST, "PHOTO_AEB_NIGHT" to ShootingMode.NIGHT,
            "PHOTO_INTERVAL" to ShootingMode.INTERVAL, "PHOTO_STARLAPSE" to ShootingMode.STARLAPSE,
            "VIDEO_NORMAL" to ShootingMode.VIDEO, "VIDEO_HDR" to ShootingMode.HDR_VIDEO,
            "VIDEO_TIMELAPSE" to ShootingMode.TIMELAPSE, "VIDEO_TIMESHIFT" to ShootingMode.TIME_SHIFT,
            "VIDEO_BULLETTIME" to ShootingMode.BULLET_TIME, "VIDEO_SUPER" to ShootingMode.SUPER_VIDEO,
            "VIDEO_LOOPRECORDING" to ShootingMode.LOOP, "VIDEO_SLOW_MOTION" to ShootingMode.SLOW_MOTION,
            "VIDEO_SELFIE" to ShootingMode.SELFIE, "VIDEO_PURE" to ShootingMode.PURE_VIDEO,
            "VIDEO_DASHCAM" to ShootingMode.DASH_CAM, "VIDEO_GIMBAL" to ShootingMode.GIMBAL,
        )

        fun parse(data: ByteArray): CameraProfiles? = try {
            val json = unpack(data)
            checkDepth(json)
            val root = JSONObject(json)
            val lenses = buildMap {
                if (root.has("video_sub_mode") || root.has("photo_sub_mode")) {
                    readLens(root)?.let { put("default", it) }
                } else for (name in root.keys().asSequence().take(12)) {
                    val lens = root.optJSONObject(name) ?: continue
                    readLens(lens)?.let { put(name, it) }
                }
            }
            if (lenses.isEmpty()) null else CameraProfiles(lenses)
        } catch (_: Exception) {
            null
        }

        private fun unpack(bytes: ByteArray): String {
            require(bytes.size in 2..MAX_JSON)
            if (bytes[0].toInt() != 80 || bytes[1].toInt() != 75) return bytes.toString(Charsets.UTF_8)
            // No file-system extraction. Enforce the limit on inflated bytes independently of the header.
            ZipInputStream(bytes.inputStream()).use { zip ->
                val entry = requireNotNull(zip.nextEntry)
                require(entry.name == "camera_params.json" && entry.size <= MAX_JSON)
                val buffer = ByteArray(8192)
                val out = ByteArrayOutputStream()
                while (true) {
                    val count = zip.read(buffer)
                    if (count < 0) break
                    require(out.size() + count <= MAX_JSON)
                    out.write(buffer, 0, count)
                }
                return out.toString("UTF-8")
            }
        }

        private fun checkDepth(input: String) {
            // Android's JSON reader recurses into arbitrary containers, so bound nesting before parsing.
            var inString = false
            var escaped = false
            var depth = 0
            var values = 0
            for (c in input) {
                if (escaped) { escaped = false; continue }
                if (inString && c == '\\') { escaped = true; continue }
                if (c == '"') { inString = !inString; continue }
                if (!inString) when (c) {
                    '{', '[' -> { require(++depth <= 16); require(++values < 40000) }
                    '}', ']' -> require(--depth >= 0)
                    ',' -> require(++values < 40000)
                    '/', '\'', '#', ';' -> error("Invalid camera profile")
                }
            }
            require(!inString && depth == 0)
        }

        private fun readLens(lens: JSONObject): LensProfile? {
            val modes = buildMap {
                for (group in listOf("photo_sub_mode", "video_sub_mode")) {
                    for (key in lens.optJSONArray(group).strings().distinct()) {
                        val mode = modeKeys[key] ?: continue
                        if (mode.isPhotoMode != (group == "photo_sub_mode")) continue
                        val node = lens.optJSONObject(key) ?: continue
                        val attributes = node.optJSONArray("support_attrs").strings()
                        val rules = buildMap {
                            for (attribute in attributes.distinct()) {
                                val rule = node.optJSONObject(attribute) ?: continue
                                val values = rule.optJSONObject("list") ?: continue
                                val dependencies = rule.optJSONArray("depend_on").strings()
                                val variants = values.keys().asSequence().take(384).associateWith {
                                    values.optJSONArray(it).strings()
                                }
                                put(attribute, ParameterRule(dependencies, variants))
                            }
                        }
                        put(mode, ModeProfile(rules))
                    }
                }
            }
            return if (ShootingMode.PHOTO in modes && ShootingMode.VIDEO in modes) LensProfile(modes) else null
        }

        private fun JSONArray?.strings(): List<String> {
            if (this == null) return emptyList()
            require(length() <= 256)
            return List(length()) { index -> getString(index).also { require(it.length <= 96) } }
        }
    }
}

internal class LensProfile(val modes: Map<ShootingMode, ModeProfile>)

internal class ParameterRule(val dependsOn: List<String>, val values: Map<String, List<String>>) {
    fun options(selection: Map<String, String>): List<String> {
        if (dependsOn.isNotEmpty()) {
            val key = dependsOn.joinToString("|") { selection[it].orEmpty() }
            values[key]?.let { return it }
        }
        return values["default"].orEmpty()
    }
}

internal class ModeProfile(private val rules: Map<String, ParameterRule>) {
    fun has(key: String) = key in rules
    fun options(key: String, selection: Map<String, String> = emptyMap()) = rules[key]?.options(selection).orEmpty()
}
