package com.isixs.paceon.health

import android.content.Context
import kotlinx.coroutines.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ImportedRunStoreTest {
    private lateinit var context: Context
    private lateinit var store: ImportedRunStore
    @Before fun setup() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase("health-imports.db")
        store = ImportedRunStore(context)
    }
    @After fun cleanup() { store.close(); context.deleteDatabase("health-imports.db") }
    private fun run(id: String, start: Long, distance: Double? = null) = JSONObject()
        .put("id", id).put("startedAt", start).put("distanceMeters", distance ?: JSONObject.NULL)

    @Test fun repeatImportUpdatesOriginalIdAndPersistsMissingValuesAcrossRestart() {
        store.mergeWindow(0, 100, listOf(run("one", 20)), 100)
        val result = store.mergeWindow(0, 100, listOf(run("one", 20, 2345.67)), 101)
        assertEquals(0, result["added"])
        assertEquals(1, result["updated"])
        store.close()
        store = ImportedRunStore(context)
        assertEquals(1, store.all().size)
        assertEquals(2345.67, JSONObject(store.all().single()).getDouble("distanceMeters"), .00001)
        store.mergeWindow(0, 100, listOf(run("one", 20)), 102)
        assertTrue(JSONObject(store.all().single()).isNull("distanceMeters"))
        assertEquals(102L, store.lastSync())
    }

    @Test fun partialWindowPreservesMissingRecordsAndOtherPeriods() {
        store.mergeWindow(0, 200, listOf(run("old", 10), run("deleted", 120), run("kept", 150)), 200)
        val result = store.mergeWindow(100, 200, listOf(run("kept", 150)), 201)
        assertEquals(0, result["removed"])
        assertEquals(setOf("old", "deleted", "kept"), store.all().map { JSONObject(it).getString("id") }.toSet())
    }

    @Test fun failedTransactionDoesNotEraseExistingRecordsOrAdvanceSyncTime() {
        store.mergeWindow(0, 100, listOf(run("one", 20)), 100)
        try {
            store.mergeWindow(0, 100, listOf(run("partial", 30), JSONObject().put("id", "broken")), 200)
            fail("Invalid row must fail")
        } catch (_: org.json.JSONException) { }
        assertEquals("one", JSONObject(store.all().single()).getString("id"))
        assertEquals(100L, store.lastSync())
    }

    @Test fun clearRemovesOnlyImportDatabaseRowsAndSyncState() {
        store.mergeWindow(0, 100, listOf(run("one", 20)), 100)
        store.clear()
        assertTrue(store.all().isEmpty())
        assertNull(store.lastSync())
    }

    @Test fun emptyFullHistoryResponsePreservesCachedRuns() {
        store.mergeWindow(0, 200, listOf(run("old", 10)), 200)
        val counts = store.mergeWindow(0, 300, emptyList(), 300)
        assertEquals(0, counts["removed"])
        assertEquals("old", JSONObject(store.all().single()).getString("id"))
        assertEquals(300L, store.lastSync())
    }

    @Test fun closeWaitsForTransactionCommit() = verifyCloseDuringTransaction(false)

    @Test fun closeWaitsForTransactionRollback() = verifyCloseDuringTransaction(true)

    private fun verifyCloseDuringTransaction(rollback: Boolean) = runBlocking {
        store.mergeWindow(0, 100, listOf(run("original", 20)), 100)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closes = AtomicInteger()
        val lifetime = HealthBridgeLifetime(Dispatchers.Default) {
            store.close()
            closes.incrementAndGet()
        }
        lifetime.scope.launch {
            withContext(Dispatchers.IO) {
                val db = store.writableDatabase
                db.beginTransaction()
                try {
                    db.delete("runs", null, null)
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    if (!rollback) db.setTransactionSuccessful()
                } finally { db.endTransaction() }
            }
        }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val closing = lifetime.close()
            assertTrue(lifetime.isClosed)
            assertSame(closing, lifetime.close())
            assertFalse(closing.isCompleted)
            assertEquals(0, closes.get())
            release.countDown()
            withTimeout(5000) { closing.join() }
            assertEquals(1, closes.get())
            store = ImportedRunStore(context)
            assertEquals(if (rollback) 1 else 0, store.all().size)
            assertEquals(100L, store.lastSync())
        } finally {
            release.countDown()
            withTimeout(5000) { lifetime.close().join() }
        }
    }

    @Test fun directImportAndClearPreserveHealthConnectDatabase() {
        store.mergeWindow(0, 100, listOf(run("hc", 20)), 100)
        val name = "samsung-health-imports.db"
        context.deleteDatabase(name)
        val direct = ImportedRunStore(context, name)
        try {
            direct.mergeWindow(0, 100, listOf(run("direct", 20, 3026.071)), 101)
            assertEquals("hc", JSONObject(store.all().single()).getString("id"))
            direct.clear()
            assertTrue(direct.all().isEmpty())
            assertEquals(100L, store.lastSync())
            assertEquals(1, store.all().size)
        } finally { direct.close(); context.deleteDatabase(name) }
    }
}
