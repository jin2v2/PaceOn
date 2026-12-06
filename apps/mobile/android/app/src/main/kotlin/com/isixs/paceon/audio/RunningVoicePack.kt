package com.isixs.paceon.audio

import android.content.Context
import com.isixs.paceon.BuildConfig
import org.json.JSONObject
import java.security.MessageDigest

data class VoiceClip(val id: String, val path: String)
data class VoiceSelection(val clips: List<VoiceClip>, val reason: String? = null,
    val gapAfterMs: List<Long> = emptyList())

internal fun elapsedClipIds(activeDurationSeconds: Long): List<String> {
    val minutes = activeDurationSeconds / 60
    if (minutes < 1 || minutes > 600) return emptyList()
    if (minutes < 60) return listOf("elapsed_m_$minutes")
    val hours = minutes / 60
    val remainingMinutes = minutes % 60
    return if (remainingMinutes == 0L) listOf("elapsed_h_$hours")
        else listOf("elapsed_seq_h_$hours", "elapsed_seq_m_$remainingMinutes")
}

/** Select complete utterances from the approved manifest; never synthesize. */
class RunningVoicePack(private val context: Context) {
    private val manifest = context.assets.open("voice/manifest_opus_48k.json").bufferedReader().use { JSONObject(it.readText()) }
    val version = manifest.getString("voicePackVersion").toInt()
    private val playback = manifest.getJSONObject("playback").getJSONObject("splitCompleted")
    val gapMs = playback.getLong("gapMs")
    private val elapsedGapMs = manifest.getJSONObject("playback").getJSONObject("elapsedTime").getLong("gapMs")
    private val entries = manifest.getJSONArray("clips").let { clips ->
        (0 until clips.length()).map { clips.getJSONObject(it) }.associateBy { it.getString("id") }
    }
    init {
        require(version == BuildConfig.VOICE_PACK_VERSION && manifest.getJSONObject("review").getString("status") == "approved")
        val required = manifest.getJSONArray("requiredClipIds")
        require((0 until required.length()).all { entries.containsKey(required.getString(it)) })
    }
    private val verified = mutableMapOf<String, VoiceClip?>()
    fun clip(id: String): VoiceClip? = verified.getOrPut(id) {
        runCatching {
            val entry = entries[id] ?: return@getOrPut null
            val path = entry.getString("path")
            require(path.startsWith("opus_48k/") && !path.contains(".."))
            val checksum = MessageDigest.getInstance("SHA-256")
            context.assets.open("voice/$path").use { stream ->
                val buffer = ByteArray(8192)
                var count = stream.read(buffer)
                while (count > 0) { checksum.update(buffer, 0, count); count = stream.read(buffer) }
            }
            require(checksum.digest().joinToString("") { "%02x".format(it) } == entry.getJSONObject("checksum").getString("value"))
            VoiceClip(id, "voice/$path")
        }.getOrNull()
    }
    fun distance(reminder: DistanceReminder, activeDurationSeconds: Long): VoiceSelection {
        // Resolve actual manifest values, not duplicated numeric range constants.
        val wanted = listOfNotNull(
            findNumeric("SPLIT_COMPLETED_DISTANCE", reminder.distanceMeters.toDouble()),
            reminder.paceSeconds?.let { findNumeric("SPLIT_COMPLETED_PACE", it.toDouble()) },
        )
        val valid = wanted.mapNotNull(::clip)
        val distanceClips = if (valid.isEmpty()) listOfNotNull(clip(playback.getString("fallbackClipId"))) else valid
        val elapsedIds = elapsedClipIds(activeDurationSeconds)
        // The hour/minute fragments form one sentence and must both exist.
        val elapsedClips = elapsedIds.mapNotNull(::clip).takeIf { it.size == elapsedIds.size }.orEmpty()
        val heartRateId = reminder.heartRateBpm?.let { bpm ->
            manifest.getJSONArray("idRules").let { rules ->
                (0 until rules.length()).map { rules.getJSONObject(it) }.firstOrNull {
                    it.getString("event") == "SPLIT_HEART_RATE" &&
                        bpm in it.getJSONObject("range").getInt("fromBpm")..it.getJSONObject("range").getInt("toBpm")
                }?.getString("pattern")?.replace("{B}", bpm.toString())
            }
        }
        val heartRateClip = heartRateId?.let(::clip)
        val clips = mutableListOf<VoiceClip>()
        val gaps = mutableListOf<Long>()
        fun append(group: List<VoiceClip>, internalGapMs: Long = gapMs) {
            if (group.isEmpty()) return
            if (clips.isNotEmpty()) gaps.add(gapMs)
            group.forEachIndexed { index, item ->
                if (index > 0) gaps.add(internalGapMs)
                clips.add(item)
            }
        }
        append(distanceClips)
        append(elapsedClips, elapsedGapMs)
        append(listOfNotNull(heartRateClip))
        val missing = valid.size < wanted.size || (valid.isEmpty() && distanceClips.isEmpty()) ||
            (elapsedIds.isNotEmpty() && elapsedClips.isEmpty()) || (heartRateId != null && heartRateClip == null)
        val reason = if (missing) "CLIP_MISSING" else if (wanted.size < 2) "OUT_OF_RANGE" else null
        return VoiceSelection(clips, reason, gaps)
    }
    private fun findNumeric(event: String, value: Double): String? {
        // Manifest ids are governed by idRules; expand the pattern and require
        // its declared range and an actual entry before selecting a clip.
        val rules = manifest.getJSONArray("idRules")
        for (i in 0 until rules.length()) {
            val rule = rules.getJSONObject(i)
            if (rule.getString("event") != event) continue
            val range = rule.getJSONObject("range")
            val km = range.has("fromKm")
            val unit = if (km) "Km" else if (range.has("fromMeters")) "Meters" else "Seconds"
            val number = if (km) value / 1000 else value
            val step = range.getDouble("step$unit")
            val steps = (number - range.getDouble("from$unit")) / step
            if (number < range.getDouble("from$unit") || number > range.getDouble("to$unit") || kotlin.math.abs(steps - kotlin.math.round(steps)) > .000001) continue
            val whole = value.toInt()
            val id = rule.getString("pattern")
                .replace("{X}", (whole / 100).toString())
                .replace("{N}", (whole / 1000).toString())
                .replace("{D}", ((whole % 1000) / 100).toString())
                .replace("{M}", (whole / 60).toString())
                .replace("{S}", (whole % 60).toString())
            if (entries.containsKey(id)) return id
        }
        return null
    }
}
