package com.example

import com.example.service.CachedTilePayload
import com.example.service.ResilientTileFetchCoordinator
import com.example.service.TileBackoffPolicy
import com.example.service.TileCacheKeys
import com.example.service.TileFailureBackoffTracker
import com.example.service.TileFetchFailureKind
import com.example.service.TileFetchOutcome
import com.example.service.TileMemoryLruCache
import com.example.service.TileNetworkRequest
import com.example.service.TilePayloadRejectionReason
import com.example.service.TilePayloadValidator
import com.example.service.TileTransport
import com.example.service.TileWireResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class TileFetchRuntimeTest {

    private fun pngLikePayload(size: Int = 256): ByteArray {
        val bytes = ByteArray(size) { index -> (index % 31).toByte() }
        bytes[0] = 0x89.toByte()
        bytes[1] = 0x50
        bytes[2] = 0x4E
        bytes[3] = 0x47
        return bytes
    }

    private fun request(url: String): TileNetworkRequest = TileNetworkRequest(
        url = url,
        cacheKey = TileCacheKeys.memoryKey("TomTomSatelliteMain", 12345L),
        cacheTtlMs = 60_000L
    )

    @Test
    fun `cache keys are provider style coordinate zoom and revision scoped without raw URL secrets`() {
        val zoom4xy = (4L shl 58) or (9L shl 29) or 7L
        val same = TileCacheKeys.memoryKey("TomTomSatelliteMain", zoom4xy)
        assertEquals(same, TileCacheKeys.memoryKey("tomtomsatellitemain", zoom4xy))
        assertNotEquals(same, TileCacheKeys.memoryKey("esri_world_imagery_satellite", zoom4xy))
        assertNotEquals(same, TileCacheKeys.memoryKey("TomTomSatelliteMain", zoom4xy + 1L))
        assertNotEquals(same, TileCacheKeys.memoryKey("TomTomSatelliteMain", zoom4xy, "other-revision"))

        val secretUrl = "https://api.example.test/4/9/7.jpg?key=SECRET_TOKEN"
        val dedupeA = TileCacheKeys.dedupeKeyForUrl(secretUrl)
        assertEquals(dedupeA, TileCacheKeys.dedupeKeyForUrl(secretUrl))
        assertNotEquals(dedupeA, TileCacheKeys.dedupeKeyForUrl(secretUrl.replace("SECRET_TOKEN", "OTHER_TOKEN")))
        assertFalse(dedupeA.contains("SECRET_TOKEN"))
        assertFalse(dedupeA.contains("api.example.test"))
    }

    @Test
    fun `memory LRU evicts least recently used entry with byte exact accounting`() {
        val cache = TileMemoryLruCache(maxEntries = 10, maxBytes = 100)
        fun payload(size: Int) = CachedTilePayload(ByteArray(size), expiresAtMs = 10_000L)

        assertTrue(cache.put("a", payload(40)))
        assertTrue(cache.put("b", payload(50)))
        assertEquals(90L, cache.stats().usedBytes)

        // Refresh A so B becomes the least-recently-used victim.
        assertTrue(cache.get("a", nowMs = 1_000L) != null)
        assertTrue(cache.put("c", payload(30)))

        assertTrue(cache.get("b", nowMs = 1_001L) == null)
        assertTrue(cache.get("a", nowMs = 1_001L) != null)
        assertTrue(cache.get("c", nowMs = 1_001L) != null)
        val stats = cache.stats()
        assertEquals(2, stats.entryCount)
        assertEquals(70L, stats.usedBytes)
        assertEquals(1L, stats.evictionCount)
        assertEquals(50L, stats.evictedBytes)
    }

    @Test
    fun `memory LRU expires entries instead of serving stale tiles`() {
        val cache = TileMemoryLruCache(maxEntries = 4, maxBytes = 1_024)
        cache.put("live", CachedTilePayload(ByteArray(128), expiresAtMs = 2_000L))
        assertTrue(cache.get("live", nowMs = 1_999L) != null)
        assertTrue(cache.get("live", nowMs = 2_000L) == null)
        assertEquals(0L, cache.stats().usedBytes)
    }

    @Test
    fun `retry backoff is exponential capped jittered and finite`() {
        assertEquals(300L, TileBackoffPolicy.computeRetryDelayMs(0, randomUnit = 0.5))
        assertEquals(600L, TileBackoffPolicy.computeRetryDelayMs(1, randomUnit = 0.5))
        assertEquals(1_200L, TileBackoffPolicy.computeRetryDelayMs(2, randomUnit = 0.5))
        assertEquals(2_000L, TileBackoffPolicy.computeRetryDelayMs(3, randomUnit = 0.5))
        assertEquals(2_000L, TileBackoffPolicy.computeRetryDelayMs(30, randomUnit = 0.5))

        val low = TileBackoffPolicy.computeRetryDelayMs(0, randomUnit = 0.0)
        val high = TileBackoffPolicy.computeRetryDelayMs(0, randomUnit = 1.0)
        assertEquals(225L, low)
        assertEquals(375L, high)
        assertTrue(TileBackoffPolicy.isRetryableHttpStatus(408))
        assertTrue(TileBackoffPolicy.isRetryableHttpStatus(429))
        assertTrue(TileBackoffPolicy.isRetryableHttpStatus(503))
        assertFalse(TileBackoffPolicy.isRetryableHttpStatus(401))
        assertFalse(TileBackoffPolicy.isRetryableHttpStatus(403))
        assertFalse(TileBackoffPolicy.isRetryableHttpStatus(404))
    }

    @Test
    fun `negative failure backoff throttles redraw loops then recovers after cooldown`() {
        val tracker = TileFailureBackoffTracker(
            initialDelayMs = 2_000L,
            maxDelayMs = 8_000L,
            randomUnitProvider = { 0.5 }
        )
        val key = "tile-key"
        assertTrue(tracker.shouldAttempt(key, nowMs = 1_000L))
        val firstDelay = tracker.recordFailure(key, nowMs = 1_000L)
        assertEquals(2_000L, firstDelay)
        assertFalse(tracker.shouldAttempt(key, nowMs = 2_999L))
        assertTrue(tracker.shouldAttempt(key, nowMs = 3_000L))

        val secondDelay = tracker.recordFailure(key, nowMs = 3_000L)
        assertEquals(4_000L, secondDelay)
        assertEquals(7_000L, tracker.nextRetryAtMs(key))
        tracker.recordSuccess(key)
        assertTrue(tracker.shouldAttempt(key, nowMs = 3_001L))
        assertEquals(0, tracker.failureCount(key))
    }

    @Test
    fun `payload validator rejects corrupt blank tiny oversized and error documents before caching`() {
        assertTrue(TilePayloadValidator.validate(pngLikePayload(), "image/png").accepted)

        assertEquals(
            TilePayloadRejectionReason.EMPTY,
            TilePayloadValidator.validate(ByteArray(0), "image/png").rejectionReason
        )
        assertEquals(
            TilePayloadRejectionReason.TOO_SMALL,
            TilePayloadValidator.validate(pngLikePayload(40), "image/png").rejectionReason
        )
        assertEquals(
            TilePayloadRejectionReason.NON_IMAGE_CONTENT_TYPE,
            TilePayloadValidator.validate(pngLikePayload(), "text/html").rejectionReason
        )
        val html = "<html><body>forbidden developer inactive</body></html>".toByteArray() + ByteArray(100)
        assertEquals(
            TilePayloadRejectionReason.ERROR_DOCUMENT,
            TilePayloadValidator.validate(html).rejectionReason
        )
        assertEquals(
            TilePayloadRejectionReason.UNKNOWN_IMAGE_FORMAT,
            TilePayloadValidator.validate(ByteArray(256) { 0x5A }, "image/png").rejectionReason
        )
        assertEquals(
            TilePayloadRejectionReason.TOO_LARGE,
            TilePayloadValidator.validate(ByteArray(TilePayloadValidator.MAX_TILE_BYTES + 1), "image/png").rejectionReason
        )
    }

    @Test
    fun `coordinator de-duplicates concurrent identical URLs into one network call`() {
        val transportStarted = CountDownLatch(1)
        val releaseTransport = CountDownLatch(1)
        val transportCalls = AtomicInteger(0)
        val transport = TileTransport { _, _ ->
            transportCalls.incrementAndGet()
            transportStarted.countDown()
            releaseTransport.await(2L, TimeUnit.SECONDS)
            TileWireResponse(
                httpCode = 200,
                bytes = pngLikePayload(),
                contentType = "image/png"
            )
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val coordinator = ResilientTileFetchCoordinator(
            transport = transport,
            failureBackoff = TileFailureBackoffTracker(randomUnitProvider = { 0.5 }),
            scope = scope,
            maxParallelNetworkFetches = 4,
            maxAttempts = 1
        )
        val url = "https://tiles.example.test/4/9/7.png"
        val outcomes = Collections.synchronizedList(mutableListOf<TileFetchOutcome>())
        val threads = (1..8).map {
            Thread {
                outcomes.add(coordinator.fetchBlocking(request(url)))
            }.apply { start() }
        }

        assertTrue(transportStarted.await(5L, TimeUnit.SECONDS))
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10L)
        while (coordinator.consumerCountForTest(url) < 8 && System.nanoTime() < deadline) {
            Thread.sleep(5L)
        }
        assertEquals(8, coordinator.consumerCountForTest(url))
        releaseTransport.countDown()
        threads.forEach { it.join(5_000L) }

        assertEquals(1, transportCalls.get())
        assertEquals(8, outcomes.size)
        assertTrue(outcomes.all { it is TileFetchOutcome.Success })
        assertEquals(
            1,
            outcomes.filterIsInstance<TileFetchOutcome.Success>().count { it.claimPostProcess() }
        )
        assertEquals(0, coordinator.inFlightCountForTest())
        scope.cancel()
    }

    @Test
    fun `coordinator cancellation detaches consumer and propagates into transport cancellation`() {
        val transportStarted = CountDownLatch(1)
        val sawCancellation = AtomicBoolean(false)
        val transport = TileTransport { _, isCancellationRequested ->
            transportStarted.countDown()
            val deadlineMs = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < deadlineMs) {
                if (isCancellationRequested()) {
                    sawCancellation.set(true)
                    return@TileTransport TileWireResponse(cancelled = true)
                }
                Thread.sleep(5L)
            }
            TileWireResponse(httpCode = 200, bytes = pngLikePayload(), contentType = "image/png")
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val coordinator = ResilientTileFetchCoordinator(
            transport = transport,
            failureBackoff = TileFailureBackoffTracker(randomUnitProvider = { 0.5 }),
            scope = scope,
            maxParallelNetworkFetches = 1,
            maxAttempts = 1
        )
        val wanted = AtomicBoolean(true)
        val outcomeRef = AtomicReference<TileFetchOutcome?>(null)
        val worker = Thread {
            outcomeRef.set(
                coordinator.fetchBlocking(
                    request("https://tiles.example.test/cancel/4/9/7.png"),
                    isWanted = { wanted.get() }
                )
            )
        }
        worker.start()
        assertTrue(transportStarted.await(5L, TimeUnit.SECONDS))
        wanted.set(false)
        worker.join(5_000L)

        assertFalse(worker.isAlive)
        assertTrue(outcomeRef.get() is TileFetchOutcome.Cancelled)
        val cancellationDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5L)
        while (!sawCancellation.get() && System.nanoTime() < cancellationDeadline) {
            Thread.sleep(10L)
        }
        assertTrue(sawCancellation.get())
        scope.cancel()
    }

    @Test
    fun `coordinator uses bounded retries then negative backoff instead of infinite retry loops`() {
        val transportCalls = AtomicInteger(0)
        val transport = TileTransport { _, _ ->
            transportCalls.incrementAndGet()
            TileWireResponse(errorMessage = "simulated cellular dropout")
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val coordinator = ResilientTileFetchCoordinator(
            transport = transport,
            failureBackoff = TileFailureBackoffTracker(
                initialDelayMs = 10_000L,
                maxDelayMs = 10_000L,
                randomUnitProvider = { 0.5 }
            ),
            scope = scope,
            maxParallelNetworkFetches = 1,
            maxAttempts = 1
        )
        val url = "https://tiles.example.test/failure/4/9/7.png"
        val first = coordinator.fetchBlocking(request(url))
        assertTrue(first is TileFetchOutcome.Failure)
        assertEquals(TileFetchFailureKind.NETWORK_ERROR, (first as TileFetchOutcome.Failure).kind)
        assertEquals(1, transportCalls.get())

        val second = coordinator.fetchBlocking(request(url))
        assertTrue(second is TileFetchOutcome.Failure)
        assertEquals(TileFetchFailureKind.NEGATIVE_BACKOFF, (second as TileFetchOutcome.Failure).kind)
        assertEquals(1, transportCalls.get())
        scope.cancel()
    }

    @Test
    fun `rejected transport successful imagery enters bounded negative backoff`() {
        val transportCalls = AtomicInteger(0)
        val transport = TileTransport { _, _ ->
            transportCalls.incrementAndGet()
            TileWireResponse(httpCode = 200, bytes = pngLikePayload(), contentType = "image/png")
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val coordinator = ResilientTileFetchCoordinator(
            transport = transport,
            failureBackoff = TileFailureBackoffTracker(
                initialDelayMs = 10_000L,
                maxDelayMs = 10_000L,
                randomUnitProvider = { 0.5 }
            ),
            scope = scope,
            maxParallelNetworkFetches = 1,
            maxAttempts = 1
        )
        val url = "https://tiles.example.test/blank/4/9/7.png"
        coordinator.recordRejectedTileForUrl(url)

        val outcome = coordinator.fetchBlocking(request(url))
        assertTrue(outcome is TileFetchOutcome.Failure)
        assertEquals(TileFetchFailureKind.NEGATIVE_BACKOFF, (outcome as TileFetchOutcome.Failure).kind)
        assertEquals(0, transportCalls.get())
        scope.cancel()
    }

    @Test
    fun `repeatable proxy benchmark memory hits versus simulated network fetches`() {
        val cache = TileMemoryLruCache(maxEntries = 16, maxBytes = 1024 * 1024)
        val payload = CachedTilePayload(pngLikePayload(), expiresAtMs = Long.MAX_VALUE)
        cache.put("bench", payload)
        repeat(1_000) { cache.get("bench", nowMs = 1L) }

        val memoryStart = System.nanoTime()
        repeat(10_000) { cache.get("bench", nowMs = 1L) }
        val memoryNs = System.nanoTime() - memoryStart

        val networkStart = System.nanoTime()
        repeat(25) { Thread.sleep(1L) }
        val simulatedNetworkNs = System.nanoTime() - networkStart
        val perMemoryHitNs = memoryNs / 10_000.0
        val perNetworkFetchNs = simulatedNetworkNs / 25.0
        println(
            "TILEPIPELINE_PROXY_BENCH memoryHitNs=%.0f simulatedNetworkNs=%.0f speedup=%.1fx".format(
                perMemoryHitNs,
                perNetworkFetchNs,
                perNetworkFetchNs / perMemoryHitNs.coerceAtLeast(1.0)
            )
        )
        assertTrue(perMemoryHitNs < perNetworkFetchNs)
    }
}
