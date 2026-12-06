package com.isixs.paceon.wear

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executor
import java.util.concurrent.Executors

@Entity(
    tableName = "wear_run_samples",
    primaryKeys = ["sessionId", "sequence"],
    indices = [Index(value = ["sessionId", "measuredAtEpochMs"])],
)
data class WearRunSample(
    val sessionId: String,
    val sequence: Long,
    val measuredAtEpochMs: Long,
    val displayAtEpochMs: Long,
    val heartRateBpm: Double?,
    val distanceMeters: Double,
    val speedMetersPerSecond: Double?,
    val paceMillisPerKilometer: Double?,
    val averageHeartRateBpm: Double?,
    val averageSpeedMetersPerSecond: Double?,
    val averagePaceMillisPerKilometer: Double?,
    val stepsPerMinute: Long?,
    val activeDurationSeconds: Long,
    val isMoving: Boolean,
    val isFinal: Boolean,
    val rawJson: String? = null,
) {
    fun toFlutterEvent(): Map<String, Any?> =
        mapOf(
            "type" to "metrics",
            "sessionId" to sessionId,
            "sequence" to sequence,
            "measuredAtEpochMs" to measuredAtEpochMs,
            "displayAtEpochMs" to displayAtEpochMs,
            "heartRateBpm" to heartRateBpm,
            "distanceMeters" to distanceMeters,
            "speedMetersPerSecond" to speedMetersPerSecond,
            "paceMillisPerKilometer" to paceMillisPerKilometer,
            "averageHeartRateBpm" to averageHeartRateBpm,
            "averageSpeedMetersPerSecond" to averageSpeedMetersPerSecond,
            "averagePaceMillisPerKilometer" to averagePaceMillisPerKilometer,
            "stepsPerMinute" to stepsPerMinute,
            "activeDurationSeconds" to activeDurationSeconds,
            "isMoving" to isMoving,
            "isFinal" to isFinal,
            "exerciseState" to rawJson?.let { JSONObject(it).optString("state") },
        )

    fun toRunResult(): Map<String, Any?> =
        mapOf(
            "sessionId" to sessionId,
            "sequence" to sequence,
            "measuredAtEpochMs" to measuredAtEpochMs,
            "distanceMeters" to distanceMeters,
            "averageHeartRateBpm" to averageHeartRateBpm,
            "averageSpeedMetersPerSecond" to averageSpeedMetersPerSecond,
            "averagePaceMillisPerKilometer" to averagePaceMillisPerKilometer,
            "activeDurationSeconds" to activeDurationSeconds,
            "isFinal" to isFinal,
        )
}

@Dao
interface WearRunSampleDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(sample: WearRunSample): Long

    @Query(
        """
        SELECT * FROM wear_run_samples
        WHERE sessionId = :sessionId
        ORDER BY isFinal DESC, sequence DESC
        LIMIT 1
        """,
    )
    fun latestForSession(sessionId: String): WearRunSample?

    @Query(
        """
        SELECT * FROM wear_run_samples
        WHERE isFinal = 1
        ORDER BY measuredAtEpochMs DESC, isFinal DESC, sequence DESC
        LIMIT 1
        """,
    )
    fun latest(): WearRunSample?

    @Query("SELECT * FROM wear_run_samples WHERE sessionId = :sessionId ORDER BY sequence")
    fun allForSession(sessionId: String): List<WearRunSample>

    @Query("SELECT sequence, isFinal, rawJson IS NOT NULL AS hasRaw FROM wear_run_samples WHERE sessionId = :sessionId ORDER BY sequence")
    fun indexesForSession(sessionId: String): List<RawSampleIndex>

    @Query(
        """
        UPDATE wear_run_samples
        SET isFinal = CASE
                WHEN sequence = (SELECT MAX(sequence) FROM wear_run_samples WHERE sessionId = :sessionId) THEN 1
                ELSE 0
            END,
            isMoving = CASE
                WHEN sequence = (SELECT MAX(sequence) FROM wear_run_samples WHERE sessionId = :sessionId) THEN 0
                ELSE isMoving
            END
        WHERE sessionId = :sessionId
        """,
    )
    fun sealLatestForRecovery(sessionId: String): Int

    @Query("DELETE FROM wear_run_samples WHERE sessionId = :sessionId AND sequence != :finalSequence")
    fun removeRawSamples(sessionId: String, finalSequence: Long)

    @Query("""UPDATE wear_run_samples SET rawJson = NULL, heartRateBpm = NULL,
        speedMetersPerSecond = NULL, paceMillisPerKilometer = NULL, stepsPerMinute = NULL,
        isMoving = 0 WHERE sessionId = :sessionId AND sequence = :finalSequence AND isFinal = 1""")
    fun retainFinalSummary(sessionId: String, finalSequence: Long)
}

@Entity(tableName = "running_documents", primaryKeys = ["id"])
data class RunningDocument(val id: String, val json: String, val updatedAt: Long)

@Dao
interface RunningDocumentDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun save(document: RunningDocument)
    @Query("SELECT json FROM running_documents ORDER BY updatedAt DESC LIMIT 1")
    fun latest(): String?
    @Query("SELECT json FROM running_documents ORDER BY updatedAt DESC")
    fun all(): List<String>
    @Query("SELECT * FROM running_documents WHERE id = :id LIMIT 1")
    fun byId(id: String): RunningDocument?
}

@Database(
    entities = [WearRunSample::class, RunningDocument::class],
    version = 2,
    exportSchema = false,
)
abstract class WearRunDatabase : RoomDatabase() {
    abstract fun samples(): WearRunSampleDao
    abstract fun documents(): RunningDocumentDao
}

class WearRunRepository internal constructor(
    private val database: WearRunDatabase,
    private val executor: Executor = Executors.newSingleThreadExecutor(),
) {
    private constructor(context: Context) : this(
        Room.databaseBuilder(
            context.applicationContext,
            WearRunDatabase::class.java,
            DATABASE_NAME,
        ).addMigrations(object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE wear_run_samples ADD COLUMN rawJson TEXT")
                db.execSQL("CREATE TABLE IF NOT EXISTS running_documents (id TEXT NOT NULL, json TEXT NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(id))")
            }
        }).build(),
    )

    fun document(method: String, json: String?, sessionId: String?, callback: (String?, Throwable?) -> Unit) {
        executor.execute {
            try {
                val value = when (method) {
                    "saveSession" -> {
                        val parsed = JSONObject(requireNotNull(json))
                        val id = if (parsed.isNull("sessionId")) "draft" else parsed.getString("sessionId")
                        database.runInTransaction {
                            val existing = database.documents().byId(id)?.let { JSONObject(it.json) }
                            // Cleanup markers are native-owned and must survive stale Dart writes.
                            for (key in listOf("rawCleanup", "lateRawAfterCleanup", RECOVERED_TERMINAL_KEY)) {
                                if (existing?.has(key) == true) parsed.put(key, existing.get(key)) else parsed.remove(key)
                            }
                            if (existing?.optJSONObject("rawCleanup")?.optString("state") == "deleted") {
                                parsed.put("localArtifacts", existing.getJSONObject("localArtifacts"))
                            }
                            cleanupRawIfEligible(id, parsed)
                            database.documents().save(RunningDocument(id, parsed.toString(), parsed.optLong("viewedAt", System.currentTimeMillis())))
                        }
                        null
                    }
                    "listSessions" -> JSONArray(database.documents().all().map { JSONObject(it) }).toString()
                    "sessionById" -> database.documents().byId(requireNotNull(sessionId))?.json
                    "rawSession" -> JSONArray(database.samples().allForSession(requireNotNull(sessionId)).map { sample ->
                        // Upload the same cumulative distance that powers the watch/phone
                        // result UI. Health Services' raw DISTANCE_TOTAL point can be
                        // absent or carry a late aggregate window even when this durable
                        // top-level value is complete.
                        JSONObject().put("sequence", sample.sequence).put("isFinal", sample.isFinal)
                            .put("measuredAtEpochMs", sample.measuredAtEpochMs)
                            .put("distanceMeters", sample.distanceMeters)
                            .put("raw", sample.rawJson?.let { JSONObject(it) } ?: JSONObject.NULL)
                    }).toString()
                    else -> database.documents().latest()
                }
                callback(value, null)
            } catch (error: Throwable) { callback(null, error) }
        }
    }

    fun store(
        sample: WearRunSample,
        onStored: (WearRunSample) -> Unit,
    ) {
        executor.execute {
            var delivered = sample
            database.runInTransaction {
                val stored = database.documents().byId(sample.sessionId)
                val document = stored?.let { JSONObject(it.json) }
                val cleanup = document?.optJSONObject("rawCleanup")
                if (cleanup?.optString("state") == "deleted") {
                    // All sequences through the sealed final packet have durable receipts.
                    // Replayed DataItems are acknowledged without resurrecting deleted raw data.
                    if (sample.sequence > cleanup.getLong("finalSequence")) {
                        database.samples().insert(sample)
                        requireNotNull(document).put("lateRawAfterCleanup", true)
                        database.documents().save(requireNotNull(stored).copy(json = document.toString()))
                    }
                } else {
                    database.samples().insert(sample)
                }
                if (document?.has(RECOVERED_TERMINAL_KEY) == true) {
                    delivered =
                        sealRecoveredSession(
                            sessionId = sample.sessionId,
                            stored = requireNotNull(stored),
                            document = document,
                        ) ?: sample
                }
            }
            onStored(delivered)
        }
    }

    /**
     * Marks the most recent durable phone-side sample as final after the watch
     * reports that Health Services no longer owns the exercise. The native
     * marker is retained so packets delivered later from Data Layer are also
     * sealed instead of reopening an already recovered run.
     */
    fun finalizeRecoveredRun(
        sessionId: String,
        onFinalized: (WearRunSample?) -> Unit,
    ) {
        executor.execute {
            var finalSample: WearRunSample? = null
            database.runInTransaction {
                val stored = database.documents().byId(sessionId)
                finalSample =
                    sealRecoveredSession(
                        sessionId = sessionId,
                        stored = stored,
                        document =
                            stored?.let { JSONObject(it.json) }
                                ?: JSONObject().put("sessionId", sessionId),
                    )
            }
            onFinalized(finalSample)
        }
    }

    private fun sealRecoveredSession(
        sessionId: String,
        stored: RunningDocument?,
        document: JSONObject,
    ): WearRunSample? {
        database.samples().sealLatestForRecovery(sessionId)
        val finalSample = database.samples().latestForSession(sessionId)
        document.put(
            RECOVERED_TERMINAL_KEY,
            recoveredTerminal(finalSample?.sequence),
        )
        database.documents().save(
            RunningDocument(
                id = sessionId,
                json = document.toString(),
                updatedAt = stored?.updatedAt ?: System.currentTimeMillis(),
            ),
        )
        return finalSample
    }

    private fun recoveredTerminal(finalSequence: Long? = null): JSONObject =
        JSONObject()
            .put("state", if (finalSequence == null) "pending" else "sealed")
            .put("endedAt", System.currentTimeMillis())
            .apply { finalSequence?.let { put("finalSequence", it) } }

    private fun cleanupRawIfEligible(id: String, document: JSONObject) {
        if (document.optJSONObject("rawCleanup")?.optString("state") == "deleted") return
        val transfer = document.optJSONObject("rawTransfer") ?: return
        val artifacts = document.optJSONObject("localArtifacts") ?: return
        fun stringSet(array: JSONArray?): Set<String> =
            if (array == null) emptySet() else (0 until array.length()).map { array.optString(it) }.toSet()
        val route = artifacts.optJSONArray("route")
        val validRoute = route != null && (0 until route.length()).all { index ->
            val point = route.optJSONObject(index)
            point != null && point.optDouble("latitude").let { it.isFinite() && it in -90.0..90.0 } &&
                point.optDouble("longitude").let { it.isFinite() && it in -180.0..180.0 } && point.has("epochMs")
        }
        val stableRouteStatus = artifacts.optString("routeStatus") in setOf(
            "ready", "noCoordinates", "gpsUnavailable", "lowAccuracy",
            "permissionMissing", "locationDisabled", "unsupported")
        val sequence = transfer.optLong("finalSequence", -1L)
        if (!RunRawCleanupPolicy.eligible(
                id, document.optString("phase") == "ended", document.optBoolean("postRunCompleted"),
                document.optBoolean("endSent"), transfer.optBoolean("durable"), sequence,
                artifacts.optLong("finalSequence", -1L),
                artifacts.optInt("version") == 1 && validRoute && stableRouteStatus,
                stringSet(transfer.optJSONArray("chunkKeys")), stringSet(document.optJSONArray("durableAcked")),
                database.samples().indexesForSession(id),
            )) return
        // Only this session's sensor rows are removed. Preserve averaged final
        // metrics, display route, report, RPE, receipt metadata and all photos.
        database.samples().removeRawSamples(id, sequence)
        database.samples().retainFinalSummary(id, sequence)
        document.put("rawCleanup", JSONObject().put("state", "deleted")
            .put("finalSequence", sequence).put("deletedAt", System.currentTimeMillis()))
    }

    fun getRunResult(
        sessionId: String?,
        onResult: (Map<String, Any?>?) -> Unit,
    ) {
        executor.execute {
            val sample =
                if (sessionId == null) {
                    database.samples().latest()
                } else {
                    database.samples().latestForSession(sessionId)
                }
            onResult(sample?.toRunResult())
        }
    }

    companion object {
        private const val DATABASE_NAME = "paceon-runs.db"
        private const val RECOVERED_TERMINAL_KEY = "recoveredTerminal"

        @Volatile
        private var instance: WearRunRepository? = null

        fun get(context: Context): WearRunRepository =
            instance ?: synchronized(this) {
                instance ?: WearRunRepository(context).also { instance = it }
            }
    }
}
