package com.example.service

import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Cache-key helpers for the resilient raster tile pipeline.
 *
 * Memory/disk lookups are intentionally keyed by provider/style namespace + osmdroid z/x/y index
 * plus an explicit schema revision rather than by raw URL. Raw URLs can contain API keys and query
 * parameters that are not part of the immutable imagery identity. Network de-duplication is keyed
 * by a hash of the exact URL so identical in-flight URLs coalesce while key/entitlement variants
 * remain distinct and secrets are never retained as plain-text map keys.
 */
internal object TileCacheKeys {
    const val SCHEMA_REVISION: String = "radar-tile-v2"

    fun memoryKey(
        sourceName: String,
        mapTileIndex: Long,
        schemaRevision: String = SCHEMA_REVISION
    ): String {
        val normalizedSource = sourceName.trim().lowercase(Locale.US)
        return "$schemaRevision|$normalizedSource|$mapTileIndex"
    }

    fun dedupeKeyForUrl(url: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(url.trim().toByteArray(Charsets.UTF_8))
        return digest.joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xFF) }
    }
}

internal data class CachedTilePayload(
    val bytes: ByteArray,
    val expiresAtMs: Long
)

internal data class TileMemoryCacheStats(
    val entryCount: Int = 0,
    val usedBytes: Long = 0L,
    val maxBytes: Long = 0L,
    val evictionCount: Long = 0L,
    val evictedBytes: Long = 0L,
    val hitCount: Long = 0L,
    val missCount: Long = 0L
)

/**
 * Thread-safe byte-exact LRU memory cache for compressed tile payloads.
 *
 * osmdroid has per-map bitmap caches, but they are neither shared across Phone/Android Auto nor
 * strictly LRU. This small shared compressed-payload LRU sits in front of SQLite and is bounded by
 * both bytes and entries. Eviction accounting is exact: removing an entry subtracts precisely the
 * compressed payload byte count that inserting it added.
 */
internal class TileMemoryLruCache(
    private val maxEntries: Int = 192,
    maxBytes: Long = 12L * 1024L * 1024L
) {
    private data class Entry(
        val payload: CachedTilePayload,
        val sizeBytes: Long
    )

    private val lock = Any()
    private val maxBytesInternal = maxBytes.coerceAtLeast(0L)
    private val entries = LinkedHashMap<String, Entry>(32, 0.75f, true)
    private var usedBytesInternal = 0L
    private var evictionCountInternal = 0L
    private var evictedBytesInternal = 0L
    private var hitCountInternal = 0L
    private var missCountInternal = 0L

    fun get(key: String, nowMs: Long = System.currentTimeMillis()): CachedTilePayload? {
        synchronized(lock) {
            val entry = entries[key]
            if (entry == null) {
                missCountInternal++
                return null
            }
            if (entry.payload.expiresAtMs in 1..nowMs) {
                removeEntryLocked(key, countAsEviction = false)
                missCountInternal++
                return null
            }
            hitCountInternal++
            return entry.payload
        }
    }

    fun put(key: String, payload: CachedTilePayload): Boolean {
        val size = payload.bytes.size.toLong().coerceAtLeast(0L)
        synchronized(lock) {
            removeEntryLocked(key, countAsEviction = false)
            if (size > maxBytesInternal || maxEntries <= 0) {
                return false
            }
            entries[key] = Entry(payload, size)
            usedBytesInternal += size
            evictWhileOverBudgetLocked()
            return true
        }
    }

    fun remove(key: String): Boolean = synchronized(lock) {
        removeEntryLocked(key, countAsEviction = false)
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            usedBytesInternal = 0L
        }
    }

    fun stats(): TileMemoryCacheStats = synchronized(lock) {
        TileMemoryCacheStats(
            entryCount = entries.size,
            usedBytes = usedBytesInternal,
            maxBytes = maxBytesInternal,
            evictionCount = evictionCountInternal,
            evictedBytes = evictedBytesInternal,
            hitCount = hitCountInternal,
            missCount = missCountInternal
        )
    }

    private fun evictWhileOverBudgetLocked() {
        while ((entries.size > maxEntries || usedBytesInternal > maxBytesInternal) && entries.isNotEmpty()) {
            val eldestKey = entries.entries.first().key
            removeEntryLocked(eldestKey, countAsEviction = true)
        }
    }

    private fun removeEntryLocked(key: String, countAsEviction: Boolean): Boolean {
        val removed = entries.remove(key) ?: return false
        usedBytesInternal = (usedBytesInternal - removed.sizeBytes).coerceAtLeast(0L)
        if (countAsEviction) {
            evictionCountInternal++
            evictedBytesInternal += removed.sizeBytes
        }
        return true
    }
}

/** Bounded retry/backoff policy for one tile fetch operation. */
internal object TileBackoffPolicy {
    const val MAX_ATTEMPTS: Int = 3
    const val DEFAULT_BASE_DELAY_MS: Long = 300L
    const val DEFAULT_MAX_DELAY_MS: Long = 2_000L
    const val DEFAULT_JITTER_RATIO: Double = 0.25

    fun computeRetryDelayMs(
        retryIndex: Int,
        baseDelayMs: Long = DEFAULT_BASE_DELAY_MS,
        maxDelayMs: Long = DEFAULT_MAX_DELAY_MS,
        jitterRatio: Double = DEFAULT_JITTER_RATIO,
        randomUnit: Double = 0.5
    ): Long {
        var exponential = baseDelayMs.coerceAtLeast(1L)
        repeat(retryIndex.coerceAtLeast(0)) {
            if (exponential >= maxDelayMs) {
                exponential = maxDelayMs
                return@repeat
            }
            exponential = if (exponential > maxDelayMs / 2L) maxDelayMs else exponential * 2L
        }
        val capped = exponential.coerceAtMost(maxDelayMs).coerceAtLeast(0L)
        val boundedRandom = randomUnit.coerceIn(0.0, 1.0)
        val jitterMultiplier = 1.0 + ((boundedRandom * 2.0 - 1.0) * jitterRatio.coerceIn(0.0, 1.0))
        return (capped * jitterMultiplier).roundToLong().coerceIn(0L, maxDelayMs)
    }

    fun isRetryableHttpStatus(httpCode: Int?): Boolean {
        if (httpCode == null) return true
        return httpCode == 408 || httpCode == 429 || httpCode in 500..599
    }
}

/**
 * Negative-result backoff. Failed tile URLs are not cached as successful imagery, but they are
 * temporarily throttled so osmdroid's every-frame redraw cannot create an infinite network loop.
 * Success removes the failure record, so recovery is automatic as soon as connectivity returns.
 */
internal class TileFailureBackoffTracker(
    private val initialDelayMs: Long = 2_000L,
    private val maxDelayMs: Long = 60_000L,
    private val maxEntries: Int = 512,
    private val randomUnitProvider: () -> Double = { java.util.concurrent.ThreadLocalRandom.current().nextDouble() }
) {
    private data class FailureRecord(
        val failureCount: Int,
        val nextRetryAtMs: Long
    )

    private val lock = Any()
    private val records = LinkedHashMap<String, FailureRecord>(64, 0.75f, true)


    fun shouldAttempt(key: String, nowMs: Long = System.currentTimeMillis()): Boolean = synchronized(lock) {
        val record = records[key] ?: return true
        return nowMs >= record.nextRetryAtMs
    }

    fun recordFailure(key: String, nowMs: Long = System.currentTimeMillis()): Long {
        synchronized(lock) {
            val nextCount = (records[key]?.failureCount ?: 0) + 1
            val delayMs = TileBackoffPolicy.computeRetryDelayMs(
                retryIndex = nextCount - 1,
                baseDelayMs = initialDelayMs,
                maxDelayMs = maxDelayMs,
                jitterRatio = 0.20,
                randomUnit = randomUnitProvider().coerceIn(0.0, 1.0)
            )
            records[key] = FailureRecord(nextCount, nowMs + delayMs)
            while (records.size > maxEntries) {
                val eldest = records.entries.firstOrNull()?.key ?: break
                records.remove(eldest)
            }
            return delayMs
        }
    }

    fun recordSuccess(key: String) {
        synchronized(lock) { records.remove(key) }
    }

    fun nextRetryAtMs(key: String): Long? = synchronized(lock) { records[key]?.nextRetryAtMs }

    fun failureCount(key: String): Int = synchronized(lock) { records[key]?.failureCount ?: 0 }

    fun clear() = synchronized(lock) { records.clear() }
}

internal enum class TilePayloadRejectionReason {
    EMPTY,
    NON_IMAGE_CONTENT_TYPE,
    TOO_SMALL,
    TOO_LARGE,
    ERROR_DOCUMENT,
    UNKNOWN_IMAGE_FORMAT
}

internal data class TilePayloadValidation(
    val accepted: Boolean,
    val rejectionReason: TilePayloadRejectionReason? = null
)

/** Format/content validation that runs before a payload is allowed into memory or SQLite. */
internal object TilePayloadValidator {
    const val MIN_PLAUSIBLE_TILE_BYTES: Int = 96
    const val MAX_TILE_BYTES: Int = 2 * 1024 * 1024

    fun validate(bytes: ByteArray?, contentType: String? = null): TilePayloadValidation {
        if (bytes == null || bytes.isEmpty()) {
            return TilePayloadValidation(false, TilePayloadRejectionReason.EMPTY)
        }
        val normalizedContentType = contentType
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase(Locale.US)
            .orEmpty()
        if (normalizedContentType.isNotEmpty() &&
            !normalizedContentType.startsWith("image/") &&
            normalizedContentType != "application/octet-stream" &&
            normalizedContentType != "binary/octet-stream"
        ) {
            return TilePayloadValidation(false, TilePayloadRejectionReason.NON_IMAGE_CONTENT_TYPE)
        }
        if (bytes.size < MIN_PLAUSIBLE_TILE_BYTES) {
            return TilePayloadValidation(false, TilePayloadRejectionReason.TOO_SMALL)
        }
        if (bytes.size > MAX_TILE_BYTES) {
            return TilePayloadValidation(false, TilePayloadRejectionReason.TOO_LARGE)
        }
        if (looksLikeHttpErrorPayload(bytes)) {
            return TilePayloadValidation(false, TilePayloadRejectionReason.ERROR_DOCUMENT)
        }
        if (!hasSupportedImageMagic(bytes)) {
            return TilePayloadValidation(false, TilePayloadRejectionReason.UNKNOWN_IMAGE_FORMAT)
        }
        return TilePayloadValidation(true)
    }

    fun hasSupportedImageMagic(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        return (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47) || // PNG
            (b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF) || // JPEG
            (b0 == 0x52 && b1 == 0x49 && b2 == 0x46 && b3 == 0x46) || // RIFF/WebP
            (b0 == 0x47 && b1 == 0x49 && b2 == 0x46 && b3 == 0x38) // GIF
    }

    fun looksLikeHttpErrorPayload(bytes: ByteArray): Boolean {
        if (bytes.size > 8_192) return false
        if (hasSupportedImageMagic(bytes)) return false
        var firstNonWs = -1
        for (i in bytes.indices) {
            val c = bytes[i].toInt() and 0xFF
            if (c != 0x20 && c != 0x09 && c != 0x0A && c != 0x0D) {
                firstNonWs = c
                break
            }
        }
        if (firstNonWs == '{'.code || firstNonWs == '<'.code) {
            val preview = String(bytes, 0, minOf(bytes.size, 512), Charsets.UTF_8).lowercase(Locale.US)
            if (preview.contains("error") ||
                preview.contains("unauthorized") ||
                preview.contains("forbidden") ||
                preview.contains("developer inactive") ||
                preview.contains("<html") ||
                preview.contains("<!doctype") ||
                preview.contains("faultstring")
            ) {
                return true
            }
        }
        return false
    }
}

/**
 * Conservative blank/corrupt bitmap detection. Fully transparent or effectively zero-dimensional
 * tiles are never cached. Solid-color opaque tiles are not rejected because legitimate ocean/rural
 * raster tiles can be visually uniform.
 */
internal object TileImageBlanknessInspector {
    fun isClearlyBlankBitmap(bitmap: Bitmap?): Boolean {
        if (bitmap == null || bitmap.isRecycled) return true
        if (bitmap.width < 8 || bitmap.height < 8) return true
        val xSteps = 8
        val ySteps = 8
        var sawOpaquePixel = false
        for (yi in 0 until ySteps) {
            val y = ((bitmap.height - 1) * yi) / (ySteps - 1)
            for (xi in 0 until xSteps) {
                val x = ((bitmap.width - 1) * xi) / (xSteps - 1)
                val alpha = (bitmap.getPixel(x, y) ushr 24) and 0xFF
                if (alpha > 0) {
                    sawOpaquePixel = true
                    break
                }
            }
            if (sawOpaquePixel) break
        }
        return !sawOpaquePixel
    }
}

internal data class TileNetworkRequest(
    val url: String,
    val cacheKey: String,
    val cacheTtlMs: Long,
    val userAgent: String = MapsConfig.USER_AGENT
)

internal data class TileWireResponse(
    val httpCode: Int? = null,
    val bytes: ByteArray? = null,
    val contentType: String? = null,
    val retryAfterMs: Long? = null,
    val errorMessage: String? = null,
    val cancelled: Boolean = false
)

internal fun interface TileTransport {
    fun execute(
        request: TileNetworkRequest,
        isCancellationRequested: () -> Boolean
    ): TileWireResponse
}

/** OkHttp transport whose polling wait propagates cancellation into [Call.cancel]. */
internal class OkHttpTileTransport(
    private val client: OkHttpClient = defaultTileHttpClient()
) : TileTransport {
    override fun execute(
        request: TileNetworkRequest,
        isCancellationRequested: () -> Boolean
    ): TileWireResponse {
        val httpRequest = Request.Builder()
            .url(request.url)
            .get()
            .header("User-Agent", request.userAgent)
            .header("Accept", "image/png,image/jpeg,image/webp,image/*;q=0.8")
            .build()
        val call = client.newCall(httpRequest)
        val done = CountDownLatch(1)
        var responseCode: Int? = null
        var responseBytes: ByteArray? = null
        var responseContentType: String? = null
        var responseRetryAfterMs: Long? = null
        var responseError: String? = null
        var responseOversized = false

        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                responseError = e.message ?: e.javaClass.simpleName
                done.countDown()
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    responseCode = response.code
                    responseContentType = response.header("Content-Type")
                    responseRetryAfterMs = parseRetryAfterMs(response.header("Retry-After"))
                    if (response.isSuccessful) {
                        val body = response.body
                        if (body != null) {
                            val capped = readCapped(
                                body.byteStream(),
                                TilePayloadValidator.MAX_TILE_BYTES + 1
                            )
                            responseOversized = capped.second
                            responseBytes = capped.first
                        }
                    }
                } catch (io: IOException) {
                    responseError = io.message ?: io.javaClass.simpleName
                } catch (t: Throwable) {
                    responseError = t.message ?: t.javaClass.simpleName
                } finally {
                    response.close()
                    done.countDown()
                }
            }
        })

        while (true) {
            if (isCancellationRequested() || call.isCanceled()) {
                call.cancel()
                return TileWireResponse(cancelled = true, errorMessage = "cancelled")
            }
            try {
                if (done.await(20L, TimeUnit.MILLISECONDS)) break
            } catch (_: InterruptedException) {
                call.cancel()
                Thread.currentThread().interrupt()
                return TileWireResponse(cancelled = true, errorMessage = "interrupted")
            }
        }
        if (responseOversized) {
            return TileWireResponse(
                httpCode = responseCode,
                contentType = responseContentType,
                retryAfterMs = responseRetryAfterMs,
                errorMessage = "oversized tile payload"
            )
        }
        return TileWireResponse(
            httpCode = responseCode,
            bytes = responseBytes,
            contentType = responseContentType,
            retryAfterMs = responseRetryAfterMs,
            errorMessage = responseError
        )
    }

    private fun readCapped(input: java.io.InputStream, maxBytes: Int): Pair<ByteArray, Boolean> {
        val output = ByteArrayOutputStream(min(maxBytes, 64 * 1024))
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) {
                return output.toByteArray() to true
            }
            output.write(buffer, 0, read)
        }
        return output.toByteArray() to false
    }

    private fun parseRetryAfterMs(header: String?): Long? {
        val seconds = header?.trim()?.toLongOrNull() ?: return null
        return (seconds.coerceIn(0L, 120L)) * 1000L
    }
}

private fun defaultTileHttpClient(): OkHttpClient {
    val tileDispatcher = Dispatcher().apply {
        maxRequests = 4
        maxRequestsPerHost = 2
    }
    return SharedHttpClient.clientWithTimeouts(connectTimeoutSec = 4L, readTimeoutSec = 8L)
        .newBuilder()
        .dispatcher(tileDispatcher)
        .callTimeout(12L, TimeUnit.SECONDS)
        .build()
}

internal enum class TileFetchFailureKind {
    HTTP_ERROR,
    NETWORK_ERROR,
    INVALID_PAYLOAD,
    NEGATIVE_BACKOFF,
    UNKNOWN
}

internal sealed class TileFetchOutcome {
    data class Success(
        val bytes: ByteArray,
        val httpCode: Int
    ) : TileFetchOutcome() {
        private val postProcessClaimed = AtomicBoolean(false)

        /**
         * De-duplicated consumers share this outcome object. Exactly one consumer may perform
         * validation-driven memory/disk persistence and backoff accounting for the single network fetch.
         */
        internal fun claimPostProcess(): Boolean = postProcessClaimed.compareAndSet(false, true)
    }

    data class Failure(
        val kind: TileFetchFailureKind,
        val httpCode: Int? = null,
        val retryable: Boolean = false,
        val message: String? = null,
        val retryAfterMs: Long? = null
    ) : TileFetchOutcome()

    object Cancelled : TileFetchOutcome()
}

internal object TileResponseClassifier {
    fun classify(wire: TileWireResponse): TileFetchOutcome {
        if (wire.cancelled) return TileFetchOutcome.Cancelled
        val code = wire.httpCode
        if (code != null && code in 200..299) {
            val validation = TilePayloadValidator.validate(wire.bytes, wire.contentType)
            return if (validation.accepted && wire.bytes != null) {
                TileFetchOutcome.Success(wire.bytes, code)
            } else {
                TileFetchOutcome.Failure(
                    kind = TileFetchFailureKind.INVALID_PAYLOAD,
                    httpCode = code,
                    retryable = true,
                    message = validation.rejectionReason?.name ?: "invalid tile payload"
                )
            }
        }
        if (code == null) {
            return TileFetchOutcome.Failure(
                kind = TileFetchFailureKind.NETWORK_ERROR,
                retryable = true,
                message = wire.errorMessage ?: "network failure"
            )
        }
        return TileFetchOutcome.Failure(
            kind = TileFetchFailureKind.HTTP_ERROR,
            httpCode = code,
            retryable = TileBackoffPolicy.isRetryableHttpStatus(code),
            message = wire.errorMessage ?: "HTTP $code",
            retryAfterMs = wire.retryAfterMs
        )
    }
}

/**
 * App-wide bounded, de-duplicating, cancellable tile fetch coordinator.
 *
 * The coordinator deliberately sits below osmdroid's synchronous provider API: osmdroid worker
 * threads wait in [fetchBlocking], while the actual request executes once in a shared coroutine.
 * Duplicate consumers coalesce by exact URL hash. A consumer that becomes invisible detaches; when
 * the final consumer detaches the OkHttp call is cancelled through the transport callback.
 */
internal class ResilientTileFetchCoordinator(
    val memoryCache: TileMemoryLruCache = TileMemoryLruCache(),
    private val transport: TileTransport = OkHttpTileTransport(),
    private val failureBackoff: TileFailureBackoffTracker = TileFailureBackoffTracker(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    maxParallelNetworkFetches: Int = 4,
    private val maxAttempts: Int = TileBackoffPolicy.MAX_ATTEMPTS,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private inner class SharedFetch(
        val dedupeKey: String,
        val request: TileNetworkRequest
    ) {
        val consumerCount = AtomicInteger(0)
        lateinit var deferred: Deferred<TileFetchOutcome>

        fun hasConsumers(): Boolean = consumerCount.get() > 0
    }

    private val inFlightLock = Any()
    private val inFlight = mutableMapOf<String, SharedFetch>()
    private val networkPermits = Semaphore(maxParallelNetworkFetches.coerceAtLeast(1), true)

    fun fetchBlocking(
        request: TileNetworkRequest,
        isWanted: () -> Boolean = { true }
    ): TileFetchOutcome {
        if (request.url.isBlank()) {
            return TileFetchOutcome.Failure(
                kind = TileFetchFailureKind.UNKNOWN,
                retryable = false,
                message = "blank tile URL"
            )
        }
        val dedupeKey = TileCacheKeys.dedupeKeyForUrl(request.url)
        if (!failureBackoff.shouldAttempt(dedupeKey, clockMs())) {
            return TileFetchOutcome.Failure(
                kind = TileFetchFailureKind.NEGATIVE_BACKOFF,
                retryable = false,
                message = "tile URL is in failure backoff"
            )
        }
        val shared = registerConsumer(dedupeKey, request)
        try {
            while (!shared.deferred.isCompleted) {
                if (!isWanted()) return TileFetchOutcome.Cancelled
                try {
                    Thread.sleep(20L)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return TileFetchOutcome.Cancelled
                }
            }
            if (!isWanted()) return TileFetchOutcome.Cancelled
            return try {
                runBlocking { shared.deferred.await() }
            } catch (ce: CancellationException) {
                TileFetchOutcome.Cancelled
            } catch (t: Throwable) {
                TileFetchOutcome.Failure(
                    kind = TileFetchFailureKind.UNKNOWN,
                    retryable = false,
                    message = t.message
                )
            }
        } finally {
            releaseConsumer(shared)
        }
    }

    internal fun inFlightCountForTest(): Int = synchronized(inFlightLock) { inFlight.size }

    internal fun consumerCountForTest(url: String): Int {
        val key = TileCacheKeys.dedupeKeyForUrl(url)
        synchronized(inFlightLock) { return inFlight[key]?.consumerCount?.get() ?: 0 }
    }

    /**
     * Records a transport-successful payload that later failed bitmap decode/blankness validation.
     * The tile is not cached, but redraw loops are still throttled until the bounded negative
     * cooldown expires, at which point recovery is retried automatically.
     */
    internal fun recordRejectedTileForUrl(url: String, nowMs: Long = clockMs()) {
        if (url.isBlank()) return
        failureBackoff.recordFailure(TileCacheKeys.dedupeKeyForUrl(url), nowMs)
    }

    /** Clears negative backoff only after a fetched payload has decoded into usable imagery. */
    internal fun recordAcceptedTileForUrl(url: String) {
        if (url.isBlank()) return
        failureBackoff.recordSuccess(TileCacheKeys.dedupeKeyForUrl(url))
    }

    internal fun resetForTesting() {
        val jobs = synchronized(inFlightLock) {
            val values = inFlight.values.toList()
            inFlight.clear()
            values
        }
        jobs.forEach { shared ->
            if (!shared.deferred.isCompleted) shared.deferred.cancel()
        }
        failureBackoff.clear()
        memoryCache.clear()
    }

    private fun registerConsumer(dedupeKey: String, request: TileNetworkRequest): SharedFetch {
        synchronized(inFlightLock) {
            inFlight[dedupeKey]?.let { existing ->
                existing.consumerCount.incrementAndGet()
                return existing
            }
            val shared = SharedFetch(dedupeKey, request)
            shared.consumerCount.set(1)
            inFlight[dedupeKey] = shared
            shared.deferred = scope.async {
                executeSharedFetch(shared)
            }
            shared.deferred.invokeOnCompletion {
                synchronized(inFlightLock) {
                    if (inFlight[dedupeKey] === shared) {
                        inFlight.remove(dedupeKey)
                    }
                }
            }
            return shared
        }
    }

    private fun releaseConsumer(shared: SharedFetch) {
        // Deliberately do not cancel the shared deferred: another consumer may have
        // attached before this one released its reference. Once consumers reaches zero,
        // the transport polls that count and abandons the underlying HTTP exchange.
        shared.consumerCount.decrementAndGet()
    }

    private suspend fun executeSharedFetch(shared: SharedFetch): TileFetchOutcome {
        var lastFailure = TileFetchOutcome.Failure(
            kind = TileFetchFailureKind.UNKNOWN,
            retryable = false,
            message = "tile fetch did not complete"
        )
        var attempt = 0
        while (attempt < maxAttempts) {
            if (!shared.hasConsumers()) return TileFetchOutcome.Cancelled
            var permitAcquired = false
            try {
                while (!networkPermits.tryAcquire()) {
                    if (!shared.hasConsumers()) return TileFetchOutcome.Cancelled
                    delay(20L)
                }
                permitAcquired = true
                if (!shared.hasConsumers()) return TileFetchOutcome.Cancelled

                val wire = transport.execute(shared.request) { !shared.hasConsumers() }
                if (wire.cancelled || !shared.hasConsumers()) return TileFetchOutcome.Cancelled
                when (val outcome = TileResponseClassifier.classify(wire)) {
                    is TileFetchOutcome.Success -> {
                        // Do not insert into the shared memory cache here: transport validation can
                        // only inspect bytes/content type. The osmdroid integration caches the payload
                        // only after bitmap decode and blankness validation succeed.
                        return outcome
                    }
                    TileFetchOutcome.Cancelled -> return TileFetchOutcome.Cancelled
                    is TileFetchOutcome.Failure -> {
                        lastFailure = outcome
                        if (!outcome.retryable || attempt >= maxAttempts - 1) {
                            break
                        }
                        val backoffMs = TileBackoffPolicy.computeRetryDelayMs(
                            retryIndex = attempt,
                            randomUnit = java.util.concurrent.ThreadLocalRandom.current().nextDouble()
                        )
                        val retryAfterCapMs = outcome.retryAfterMs
                            ?.coerceAtMost(TileBackoffPolicy.DEFAULT_MAX_DELAY_MS)
                            ?: 0L
                        val sleepMs = maxOf(backoffMs, retryAfterCapMs)
                        if (!sleepWhileConsumersRemain(sleepMs, shared)) {
                            return TileFetchOutcome.Cancelled
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                lastFailure = TileFetchOutcome.Failure(
                    kind = TileFetchFailureKind.NETWORK_ERROR,
                    retryable = attempt < maxAttempts - 1,
                    message = t.message ?: t.javaClass.simpleName
                )
                if (attempt >= maxAttempts - 1) break
                val retryDelayMs = TileBackoffPolicy.computeRetryDelayMs(
                    retryIndex = attempt,
                    randomUnit = java.util.concurrent.ThreadLocalRandom.current().nextDouble()
                )
                if (!sleepWhileConsumersRemain(retryDelayMs, shared)) {
                    return TileFetchOutcome.Cancelled
                }
            } finally {
                if (permitAcquired) networkPermits.release()
            }
            attempt++
        }
        failureBackoff.recordFailure(shared.dedupeKey, clockMs())
        return lastFailure
    }

    private suspend fun sleepWhileConsumersRemain(durationMs: Long, shared: SharedFetch): Boolean {
        var remaining = durationMs.coerceAtLeast(0L)
        while (remaining > 0L) {
            if (!shared.hasConsumers()) return false
            val step = min(40L, remaining)
            delay(step)
            remaining -= step
        }
        return shared.hasConsumers()
    }

    companion object {
        val shared: ResilientTileFetchCoordinator by lazy { ResilientTileFetchCoordinator() }
    }
}
