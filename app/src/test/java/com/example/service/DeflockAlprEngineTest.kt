package com.example.service

import com.example.state.AlprCamera
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DeflockAlprEngineTest {

    @Test
    fun `overpass query and parser use exact ALPR surveillance contract`() {
        val coverage = DeflockAlprCachePolicy.boundingBoxFor(40.0, -75.0, 16_000.0)
        val query = DeflockAlprOverpassClient.buildAlprOverpassQuery(coverage)

        assertTrue(query.contains("[out:json]"))
        assertTrue(query.contains("nwr[\"man_made\"=\"surveillance\"][\"surveillance:type\"~\"^alpr$\",i]"))
        assertTrue(query.contains("out center 1600"))
        assertTrue(query.contains("${"%.5f".format(coverage.south)},${"%.5f".format(coverage.west)}"))

        val rawJson = """
            {
              "elements": [
                {
                  "type": "node", "id": 101, "lat": 40.0, "lon": -75.0,
                  "tags": {
                    "man_made": "surveillance",
                    "surveillance:type": "ALPR",
                    "manufacturer": "Flock Safety",
                    "operator": "Example Police",
                    "camera:direction": "NE"
                  }
                },
                {
                  "type": "node", "id": 102, "lat": 40.00004, "lon": -75.00004,
                  "tags": {"man_made": "surveillance", "surveillance:type": "alpr"}
                },
                {
                  "type": "way", "id": 201,
                  "center": {"lat": 40.01, "lon": -75.01},
                  "tags": {"man_made": "surveillance", "surveillance:type": "alpr", "operator": "County"}
                },
                {
                  "type": "node", "id": 301, "lat": 40.02, "lon": -75.02,
                  "tags": {"man_made": "surveillance", "surveillance:type": "gunshot_detector"}
                },
                {
                  "type": "node", "id": 401, "lat": 40.03, "lon": -75.03,
                  "tags": {"surveillance:type": "alpr"}
                }
              ]
            }
        """.trimIndent()

        val parsed = DeflockAlprOverpassClient.parseCamerasFromOverpassJson(rawJson, nowMs = 1234L)
        assertEquals("Duplicate co-mounted node and invalid tags must collapse/filter", 2, parsed.size)
        assertTrue(parsed.any { it.id == "deflock_node_101" })
        assertTrue(parsed.any { it.id == "deflock_way_201" })
        assertFalse(parsed.any { it.id == "deflock_node_102" })
        val primary = parsed.first { it.id == "deflock_node_101" }
        assertEquals("Flock Safety", primary.manufacturer)
        assertEquals("Example Police", primary.operatorName)
        assertEquals(45.0, primary.bearingDeg ?: -1.0, 0.001)
        assertEquals(1234L, primary.updatedAtMs)
        assertEquals("OSM/DeFlock", primary.source)
    }

    @Test
    fun `cache policy rounds center and refreshes on ttl or leaving coverage`() {
        assertEquals(40.0, DeflockAlprCachePolicy.privacyRoundedCoordinate(40.0049), 0.0000001)
        assertEquals(40.01, DeflockAlprCachePolicy.privacyRoundedCoordinate(40.0051), 0.0000001)

        val coverage = DeflockAlprCachePolicy.boundingBoxFor(40.0, -75.0, 16_000.0)
            .copy(fetchedAtMs = 1_000L)
        val fresh = DeflockAlprCachePolicy.decideRefresh(coverage, 40.0, -75.0, nowMs = 2_000L)
        assertFalse(fresh.shouldRefresh)
        assertEquals(DeflockAlprCachePolicy.RefreshReason.NONE, fresh.reason)

        val stale = DeflockAlprCachePolicy.decideRefresh(
            coverage,
            40.0,
            -75.0,
            nowMs = 1_000L + DeflockAlprCachePolicy.DEFAULT_CACHE_TTL_MS
        )
        assertTrue(stale.shouldRefresh)
        assertEquals(DeflockAlprCachePolicy.RefreshReason.STALE_CACHE, stale.reason)

        val outside = DeflockAlprCachePolicy.decideRefresh(coverage, 41.0, -75.0, nowMs = 2_000L)
        assertTrue(outside.shouldRefresh)
        assertEquals(DeflockAlprCachePolicy.RefreshReason.OUTSIDE_COVERAGE, outside.reason)
    }

    @Test
    fun `repository privacy-rounds network center persists disk cache and single-flights followers`() = runBlocking {
        val cacheFile = File.createTempFile("deflock_alpr_test", ".json")
        cacheFile.delete()
        try {
            val fetchCount = AtomicInteger(0)
            var capturedLat = Double.NaN
            var capturedLng = Double.NaN
            val repository = DeflockAlprRepository(
                diskCache = DeflockAlprDiskCache(cacheFile),
                networkFetcher = DeflockAlprNetworkFetcher { centerLat, centerLng, _, _ ->
                    fetchCount.incrementAndGet()
                    capturedLat = centerLat
                    capturedLng = centerLng
                    DeflockAlprFetchOutcome(
                        success = true,
                        cameras = listOf(
                            AlprCamera(
                                id = "deflock_node_1",
                                lat = 40.0,
                                lng = -75.0,
                                manufacturer = "Flock Safety",
                                operatorName = "Example Police",
                                updatedAtMs = 10_000L
                            )
                        )
                    )
                },
                nowProvider = { 10_000L }
            )

            val first = async(Dispatchers.Default) {
                repository.ensureCamerasForLocation(40.0049, -75.0049)
            }
            val second = async(Dispatchers.Default) {
                repository.ensureCamerasForLocation(40.0049, -75.0049)
            }
            val firstResult = first.await()
            val secondResult = second.await()

            assertEquals(1, fetchCount.get())
            assertEquals(40.0, capturedLat, 0.0000001)
            assertEquals(-75.0, capturedLng, 0.0000001)
            assertTrue(
                setOf(firstResult.status, secondResult.status).containsAll(
                    setOf(AlprRefreshStatus.REFRESHED, AlprRefreshStatus.CACHE_HIT)
                )
            )
            assertEquals(1, firstResult.cameras.size)
            assertEquals(1, secondResult.cameras.size)
            assertNotNull(firstResult.coverage ?: secondResult.coverage)

            val reloaded = DeflockAlprDiskCache(cacheFile).load()
            assertNotNull(reloaded)
            assertEquals(1, reloaded?.cameras?.size)
            assertEquals(40.0, reloaded?.coverage?.centerLat ?: Double.NaN, 0.0000001)
        } finally {
            cacheFile.delete()
        }
    }

    @Test
    fun `repository applies fail-closed backoff without duplicate network attempts`() = runBlocking {
        val cacheFile = File.createTempFile("deflock_alpr_backoff_test", ".json")
        cacheFile.delete()
        try {
            val fetchCount = AtomicInteger(0)
            val repository = DeflockAlprRepository(
                diskCache = DeflockAlprDiskCache(cacheFile),
                networkFetcher = DeflockAlprNetworkFetcher { _, _, _, _ ->
                    fetchCount.incrementAndGet()
                    DeflockAlprFetchOutcome(
                        success = false,
                        httpStatusCode = 429,
                        errorMessage = "HTTP 429"
                    )
                },
                nowProvider = { 20_000L }
            )

            val first = repository.ensureCamerasForLocation(40.0, -75.0)
            assertEquals(AlprRefreshStatus.EMPTY_ERROR, first.status)
            assertTrue(first.networkAttempted)
            assertEquals(1, fetchCount.get())
            assertTrue(first.nextNetworkAllowedAtMs >= 20_000L + 5L * 60L * 1_000L)

            val second = repository.ensureCamerasForLocation(40.0, -75.0)
            assertEquals(AlprRefreshStatus.EMPTY_BACKOFF, second.status)
            assertFalse(second.networkAttempted)
            assertEquals(1, fetchCount.get())
            assertEquals(first.nextNetworkAllowedAtMs, second.nextNetworkAllowedAtMs)

            assertEquals(
                5L * 60L * 1_000L,
                DeflockAlprRepository.computeFailureBackoffMs(1, 429)
            )
            assertTrue(
                DeflockAlprRepository.computeFailureBackoffMs(8, 500) <=
                    DeflockAlprRepository.MAX_FAILURE_BACKOFF_MS
            )
        } finally {
            cacheFile.delete()
        }
    }

    @Test
    fun `disk cache round trip preserves camera metadata`() {
        val cacheFile = File.createTempFile("deflock_alpr_roundtrip", ".json")
        cacheFile.delete()
        try {
            val cache = DeflockAlprDiskCache(cacheFile)
            val coverage = DeflockAlprCachePolicy.boundingBoxFor(40.0, -75.0).copy(fetchedAtMs = 99L)
            val camera = AlprCamera(
                id = "deflock_node_9",
                lat = 40.1,
                lng = -75.1,
                bearingDeg = 225.0,
                manufacturer = "Flock Safety",
                operatorName = "Sheriff",
                updatedAtMs = 99L
            )
            cache.save(AlprDiskCacheSnapshot(listOf(camera), coverage))
            val loaded = cache.load()
            assertNotNull(loaded)
            assertEquals(1, loaded?.cameras?.size)
            assertEquals(camera, loaded?.cameras?.first())
            assertEquals(coverage.centerLat, loaded?.coverage?.centerLat ?: Double.NaN, 0.0000001)
            assertEquals(99L, loaded?.coverage?.fetchedAtMs ?: -1L)
        } finally {
            cacheFile.delete()
        }
    }
}
