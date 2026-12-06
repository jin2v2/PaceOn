package com.isixs.paceon.wear

import android.content.Context
import androidx.room.Room
import java.util.concurrent.Executor
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/** Exercises the production DAO and repository against an isolated SQLite file. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class WearRunRepositoryTest {
    private lateinit var context: Context
    private lateinit var db: WearRunDatabase
    private lateinit var repository: WearRunRepository
    private val databaseName = "raw-cleanup-test.db"

    @Before fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(databaseName)
        openDatabase()
        (1L..31L).forEach { db.samples().insert(sample("run", it)) }
        db.samples().insert(sample("other", 1))
        db.documents().save(RunningDocument("other", "{\"sessionId\":\"other\"}", 10))
    }

    private fun openDatabase() {
        db = Room.databaseBuilder(context, WearRunDatabase::class.java, databaseName)
            .allowMainThreadQueries().build()
        repository = WearRunRepository(db, Executor { it.run() })
    }

    @After fun tearDown() {
        db.close()
        context.deleteDatabase(databaseName)
    }

    private fun sample(id: String, sequence: Long) = WearRunSample(
        sessionId = id, sequence = sequence, measuredAtEpochMs = sequence * 1000,
        displayAtEpochMs = sequence * 1000, heartRateBpm = 142.0,
        distanceMeters = 3020.0, speedMetersPerSecond = 2.7,
        paceMillisPerKilometer = 370000.0, averageHeartRateBpm = 138.0,
        averageSpeedMetersPerSecond = 2.65, averagePaceMillisPerKilometer = 378000.0,
        stepsPerMinute = 166, activeDurationSeconds = 1122,
        isMoving = true, isFinal = sequence == 31L,
        rawJson = "{\"state\":\"ENDED\",\"heartRate\":142}",
    )

    private fun document() = JSONObject()
        .put("sessionId", "run").put("phase", "ended")
        .put("postRunCompleted", true).put("endSent", true)
        .put("rpe", 6).put("photoSaved", true).put("viewedAt", 1234)
        .put("analysisReport", JSONObject().put("report_revision", 2))
        .put("durableAcked", JSONArray(listOf("run:1-30", "run:31-31")))
        .put("rawTransfer", JSONObject().put("durable", true).put("finalSequence", 31)
            .put("chunkKeys", JSONArray(listOf("run:1-30", "run:31-31"))))
        .put("localArtifacts", JSONObject().put("version", 1).put("finalSequence", 31)
            .put("routeStatus", "ready").put("route", JSONArray()
                .put(JSONObject().put("latitude", 37.0).put("longitude", 127.0).put("epochMs", 1000))
                .put(JSONObject().put("latitude", 37.001).put("longitude", 127.001).put("epochMs", 2000))))

    private fun save(document: JSONObject): Throwable? {
        var completed = false
        var failure: Throwable? = null
        repository.document("saveSession", document.toString(), null) { _, error ->
            completed = true
            failure = error
        }
        assertTrue(completed)
        return failure
    }

    private fun storedDocument() = JSONObject(db.documents().byId("run")!!.json)

    @Test fun rawSessionIncludesDurableDistanceUsedByTheResultUi() {
        repository.document("rawSession", null, "run") { json, error ->
            assertNull(error)
            val first = JSONArray(json!!).getJSONObject(0)
            assertEquals(1L, first.getLong("sequence"))
            assertEquals(1000L, first.getLong("measuredAtEpochMs"))
            assertEquals(3020.0, first.getDouble("distanceMeters"), 0.0)
            assertEquals(142, first.getJSONObject("raw").getInt("heartRate"))
        }
    }

    @Test fun singleSessionLookupReturnsOnlyTheRequestedDocumentOrNull() {
        // An unrelated malformed document would break listSessions JSON parsing.
        db.documents().save(RunningDocument("unrelated", "not-json", 99))
        repository.document("sessionById", null, "other") { json, error ->
            assertNull(error)
            assertEquals("other", JSONObject(json!!).getString("sessionId"))
        }
        repository.document("sessionById", null, "missing") { json, error ->
            assertNull(error)
            assertNull(json)
        }
    }

    private fun store(sample: WearRunSample) {
        var acknowledged = false
        repository.store(sample) { acknowledged = true }
        assertTrue(acknowledged)
    }

    @Test fun cleanupPreservesFinalSummaryArtifactsReportAndOtherSession() {
        val otherSamples = db.samples().allForSession("other")
        val otherDocument = db.documents().byId("other")
        val photo = context.filesDir.resolve("cleanup-test-photo.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val original = document()
        assertNull(save(original))
        val final = db.samples().allForSession("run").single()
        assertEquals(sample("run", 31).copy(rawJson = null, heartRateBpm = null,
            speedMetersPerSecond = null, paceMillisPerKilometer = null,
            stepsPerMinute = null, isMoving = false), final)
        val saved = storedDocument()
        for (key in listOf("localArtifacts", "analysisReport", "rpe", "photoSaved", "durableAcked")) {
            assertEquals(original.get(key).toString(), saved.get(key).toString())
        }
        assertEquals("deleted", saved.getJSONObject("rawCleanup").getString("state"))
        assertEquals(otherSamples, db.samples().allForSession("other"))
        assertEquals(otherDocument, db.documents().byId("other"))
        assertArrayEquals(byteArrayOf(1, 2, 3), photo.readBytes())
        photo.delete()
    }

    @Test fun rejectedDocumentWriteRollsBackRawDeletionAndFinalSanitization() {
        val before = db.samples().allForSession("run")
        db.openHelper.writableDatabase.execSQL("""
            CREATE TRIGGER reject_cleanup BEFORE INSERT ON running_documents
            WHEN NEW.id = 'run' BEGIN SELECT RAISE(ABORT, 'simulated storage failure'); END
        """)
        assertNotNull(save(document()))
        assertEquals(before, db.samples().allForSession("run"))
        assertNull(db.documents().byId("run"))
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_cleanup")
        assertNull(save(document()))
        assertEquals(1, db.samples().allForSession("run").size)
    }

    @Test fun reopenedDatabaseRetainsCleanupAndAllowsReportAndRpeUpdates() {
        assertNull(save(document()))
        db.close()
        openDatabase()
        val metadata = storedDocument()
        val marker = metadata.getJSONObject("rawCleanup").toString()
        val route = metadata.getJSONObject("localArtifacts").toString()
        // Simulate a stale client without native-owned fields or route cache.
        metadata.remove("rawCleanup")
        metadata.remove("localArtifacts")
        metadata.put("rpe", 8).put("analysisReport", JSONObject().put("report_revision", 3))
        assertNull(save(metadata))
        assertEquals(marker, storedDocument().getJSONObject("rawCleanup").toString())
        assertEquals(route, storedDocument().getJSONObject("localArtifacts").toString())
        assertEquals(8, storedDocument().getInt("rpe"))
        assertEquals(3, storedDocument().getJSONObject("analysisReport").getInt("report_revision"))
        var result: Map<String, Any?>? = null
        repository.getRunResult("run") { result = it }
        assertEquals(3020.0, result!!["distanceMeters"])
        assertEquals(1122L, result!!["activeDurationSeconds"])
        assertNull(db.samples().allForSession("run").single().rawJson)
    }

    @Test fun duplicateCleanupAndReplayedDataItemsDoNotResurrectRaw() {
        assertNull(save(document()))
        val marker = storedDocument().getJSONObject("rawCleanup").toString()
        (1L..31L).forEach { store(sample("run", it)) }
        assertNull(save(document()))
        assertEquals(1, db.samples().allForSession("run").size)
        assertNull(db.samples().allForSession("run").single().rawJson)
        assertEquals(marker, storedDocument().getJSONObject("rawCleanup").toString())
    }

    @Test fun unexpectedLaterRawIsPreservedAndNativeMarkerSurvivesStaleSave() {
        assertNull(save(document()))
        store(sample("run", 32))
        assertTrue(storedDocument().getBoolean("lateRawAfterCleanup"))
        assertNull(save(document()))
        assertTrue(storedDocument().getBoolean("lateRawAfterCleanup"))
        assertEquals(sample("run", 32), db.samples().allForSession("run").last())
    }

    @Test fun missingReceiptOrArtifactsLeaveActualRowsUntouched() {
        val before = db.samples().allForSession("run")
        val incompleteReceipt = document().put("durableAcked", JSONArray(listOf("run:1-30")))
        assertNull(save(incompleteReceipt))
        assertEquals(before, db.samples().allForSession("run"))
        val invalidArtifact = document().apply {
            getJSONObject("localArtifacts").put("routeStatus", "waiting")
        }
        assertNull(save(invalidArtifact))
        assertEquals(before, db.samples().allForSession("run"))
        assertFalse(storedDocument().has("rawCleanup"))
    }

    @Test fun recoveredTerminalSealsLatestSampleAndAnyLaterDelivery() {
        var finalized: WearRunSample? = null
        repository.finalizeRecoveredRun("run") { finalized = it }

        assertEquals(31L, finalized!!.sequence)
        assertTrue(finalized!!.isFinal)
        assertFalse(finalized!!.isMoving)
        assertEquals("sealed", storedDocument().getJSONObject("recoveredTerminal").getString("state"))

        var delivered: WearRunSample? = null
        repository.store(sample("run", 32).copy(isFinal = false)) { delivered = it }

        assertEquals(32L, delivered!!.sequence)
        assertTrue(delivered!!.isFinal)
        assertFalse(delivered!!.isMoving)
        assertEquals(32L, db.samples().latestForSession("run")!!.sequence)
    }

    @Test fun recoveredTerminalWaitsForAFirstLateSample() {
        var finalized: WearRunSample? = sample("missing", 99)
        repository.finalizeRecoveredRun("late") { finalized = it }

        assertNull(finalized)
        val pending = JSONObject(db.documents().byId("late")!!.json)
        assertEquals("pending", pending.getJSONObject("recoveredTerminal").getString("state"))

        var delivered: WearRunSample? = null
        repository.store(sample("late", 4).copy(isFinal = false)) { delivered = it }

        assertTrue(delivered!!.isFinal)
        assertEquals(4L, delivered!!.sequence)
    }
}
