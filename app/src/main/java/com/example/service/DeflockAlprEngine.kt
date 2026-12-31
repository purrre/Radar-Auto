package com.example.service

import com.example.state.AlprCamera
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.roundToInt

/** Spatial bounding-box coverage for one persisted DeFlock/Overpass ALPR download. */
data class AlprCoverage(
    val centerLat: Double,
    val centerLng: Double,
    val radiusMeters: Double,
    val south: Double,
    val west: Double,
    val north: Double,
    val east: Double,
    val fetchedAtMs: Long
)

/** JSON-on-disk cache snapshot. The stored center is already privacy-rounded by [DeflockAlprCachePolicy]. */
data class AlprDiskCacheSnapshot(
    val cameras: List<AlprCamera>,
    val coverage: AlprCoverage?
)

/** Pure spatial/TTL cache policy for the bounded regional ALPR download. */
object DeflockAlprCachePolicy {
    const val DEFAULT_FETCH_RADIUS_METERS: Double = 16_000.0
    const val DEFAULT_CACHE_TTL_MS: Long = 6L * 60L * 60L * 1_000L
    const val PRIVACY_CENTER_STEP_DEGREES: Double = 0.01

    enum class RefreshReason {
        NONE,
        EMPTY_CACHE,
        STALE_CACHE,
        OUTSIDE_COVERAGE
    }

    data class RefreshDecision(
        val shouldRefresh: Boolean,
        val reason: RefreshReason
    )

    fun privacyRoundedCoordinate(value: Double): Double =
        round(value / PRIVACY_CENTER_STEP_DEGREES) * PRIVACY_CENTER_STEP_DEGREES

    fun boundingBoxFor(
        centerLat: Double,
        centerLng: Double,
        radiusMeters: Double = DEFAULT_FETCH_RADIUS_METERS
    ): AlprCoverage {
        val safeLat = centerLat.coerceIn(-84.0, 84.0)
        val safeLng = centerLng.coerceIn(-180.0, 180.0)
        val safeRadius = radiusMeters.coerceIn(1_000.0, 30_000.0)
        val latDelta = safeRadius / 111_132.92
        val lngScale = cos(Math.toRadians(safeLat)).coerceAtLeast(0.08)
        val lngDelta = safeRadius / (111_412.84 * lngScale)
        return AlprCoverage(
            centerLat = safeLat,
            centerLng = safeLng,
            radiusMeters = safeRadius,
            south = (safeLat - latDelta).coerceIn(-85.0, 85.0),
            west = (safeLng - lngDelta).coerceIn(-180.0, 180.0),
            north = (safeLat + latDelta).coerceIn(-85.0, 85.0),
            east = (safeLng + lngDelta).coerceIn(-180.0, 180.0),
            fetchedAtMs = 0L
        )
    }

    fun contains(coverage: AlprCoverage, lat: Double, lng: Double): Boolean {
        return lat >= coverage.south && lat <= coverage.north &&
            lng >= coverage.west && lng <= coverage.east
    }

    fun decideRefresh(
        coverage: AlprCoverage?,
        lat: Double,
        lng: Double,
        nowMs: Long,
        ttlMs: Long = DEFAULT_CACHE_TTL_MS
    ): RefreshDecision {
        if (coverage == null) {
            return RefreshDecision(true, RefreshReason.EMPTY_CACHE)
        }
        val ageMs = nowMs - coverage.fetchedAtMs
        if (ageMs < 0L || ageMs >= ttlMs) {
            return RefreshDecision(true, RefreshReason.STALE_CACHE)
        }
        if (!contains(coverage, lat, lng)) {
            return RefreshDecision(true, RefreshReason.OUTSIDE_COVERAGE)
        }
        return RefreshDecision(false, RefreshReason.NONE)
    }

    fun haversineMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = kotlin.math.sin(dLat / 2.0) * kotlin.math.sin(dLat / 2.0) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            kotlin.math.sin(dLng / 2.0) * kotlin.math.sin(dLng / 2.0)
        return 2.0 * r * kotlin.math.atan2(kotlin.math.sqrt(a), kotlin.math.sqrt(1.0 - a))
    }
}

/** Small atomic JSON disk cache for the bounded regional ALPR dataset. */
class DeflockAlprDiskCache(private val cacheFile: File) {

    @Synchronized
    fun load(): AlprDiskCacheSnapshot? {
        if (!cacheFile.exists() || !cacheFile.isFile) return null
        return runCatching {
            val root = JSONObject(cacheFile.readText(Charsets.UTF_8))
            val coverageObj = root.optJSONObject("coverage")
            val coverage = coverageObj?.let { obj ->
                AlprCoverage(
                    centerLat = obj.optDouble("centerLat"),
                    centerLng = obj.optDouble("centerLng"),
                    radiusMeters = obj.optDouble("radiusMeters"),
                    south = obj.optDouble("south"),
                    west = obj.optDouble("west"),
                    north = obj.optDouble("north"),
                    east = obj.optDouble("east"),
                    fetchedAtMs = obj.optLong("fetchedAtMs")
                ).takeIf {
                    it.centerLat.isFinite() && it.centerLng.isFinite() &&
                        it.south.isFinite() && it.west.isFinite() &&
                        it.north.isFinite() && it.east.isFinite()
                }
            }
            val array = root.optJSONArray("cameras")
            val cameras = ArrayList<AlprCamera>(array?.length() ?: 0)
            if (array != null) {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val lat = obj.optDouble("lat", Double.NaN)
                    val lng = obj.optDouble("lng", Double.NaN)
                    if (id.isBlank() || !lat.isFinite() || !lng.isFinite()) continue
                    cameras.add(
                        AlprCamera(
                            id = id,
                            lat = lat,
                            lng = lng,
                            bearingDeg = if (obj.has("bearingDeg")) obj.optDouble("bearingDeg") else null,
                            manufacturer = obj.optString("manufacturer").trim(),
                            operatorName = obj.optString("operatorName").trim(),
                            source = obj.optString("source").ifBlank { "OSM/DeFlock" },
                            updatedAtMs = obj.optLong("updatedAtMs")
                        )
                    )
                }
            }
            AlprDiskCacheSnapshot(cameras = cameras, coverage = coverage)
        }.getOrNull()
    }

    @Synchronized
    fun save(snapshot: AlprDiskCacheSnapshot) {
        val root = JSONObject()
        root.put("version", 1)
        snapshot.coverage?.let { coverage ->
            root.put(
                "coverage",
                JSONObject()
                    .put("centerLat", coverage.centerLat)
                    .put("centerLng", coverage.centerLng)
                    .put("radiusMeters", coverage.radiusMeters)
                    .put("south", coverage.south)
                    .put("west", coverage.west)
                    .put("north", coverage.north)
                    .put("east", coverage.east)
                    .put("fetchedAtMs", coverage.fetchedAtMs)
            )
        }
        val array = org.json.JSONArray()
        snapshot.cameras.forEach { cam ->
            val obj = JSONObject()
                .put("id", cam.id)
                .put("lat", cam.lat)
                .put("lng", cam.lng)
                .put("manufacturer", cam.manufacturer)
                .put("operatorName", cam.operatorName)
                .put("source", cam.source)
                .put("updatedAtMs", cam.updatedAtMs)
            cam.bearingDeg?.let { obj.put("bearingDeg", it) }
            array.put(obj)
        }
        root.put("cameras", array)

        cacheFile.parentFile?.mkdirs()
        val tmpFile = File(cacheFile.parentFile, cacheFile.name + ".tmp")
        runCatching {
            tmpFile.writeText(root.toString(), Charsets.UTF_8)
            if (!tmpFile.renameTo(cacheFile)) {
                cacheFile.delete()
                tmpFile.renameTo(cacheFile)
            }
        }.onFailure {
            runCatching { tmpFile.delete() }
        }
    }
}

/** Network outcome preserving mirror diagnostics while keeping the stale disk cache fail-closed. */
data class DeflockAlprFetchOutcome(
    val success: Boolean,
    val cameras: List<AlprCamera> = emptyList(),
    val mirrorUsed: String? = null,
    val mirrorLabel: String? = null,
    val httpStatusCode: Int? = null,
    val attempts: List<OverpassMirrorAttempt> = emptyList(),
    val errorMessage: String? = null
)

fun interface DeflockAlprNetworkFetcher {
    suspend fun fetch(
        centerLat: Double,
        centerLng: Double,
        coverage: AlprCoverage,
        customEndpointUrl: String?
    ): DeflockAlprFetchOutcome
}

/**
 * Machine-readable DeFlock/OpenStreetMap Overpass client. DeFlock's own Overpass-compatible mirror
 * is attempted first, followed by the app's existing polite regional Overpass failover policy. It
 * never scrapes HTML; XML/HTML error bodies are detected before JSON parsing.
 */
class DeflockAlprOverpassClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(22, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()
) : DeflockAlprNetworkFetcher {

    companion object {
        const val DEFLOCK_OVERPASS_URL: String = "https://overpass.deflock.org/api/interpreter"
        const val DEFLOCK_MIRROR_LABEL: String = "DeFlock"
        const val QUERY_TIMEOUT_SECONDS: Int = 25
        const val MAX_RESULTS: Int = 1600
        internal const val REQUEST_HARD_TIMEOUT_MS: Long = 28_000L

        fun buildAlprOverpassQuery(coverage: AlprCoverage): String {
            fun fmt(value: Double): String = String.format(Locale.US, "%.5f", value)
            return """
                [out:json][timeout:$QUERY_TIMEOUT_SECONDS];
                nwr["man_made"="surveillance"]["surveillance:type"~"^alpr$",i](${fmt(coverage.south)},${fmt(coverage.west)},${fmt(coverage.north)},${fmt(coverage.east)});
                out center $MAX_RESULTS;
            """.trimIndent()
        }

        fun endpointCandidates(
            centerLat: Double,
            centerLng: Double,
            customEndpointUrl: String?
        ): List<Pair<String, String>> {
            val custom = OverpassCameraClient.normalizeCustomEndpointUrl(customEndpointUrl)
            if (custom != null) {
                return listOf("Custom" to custom)
            }
            val prioritized = OverpassCameraClient.prioritizeMirrorsForCoordinates(centerLat, centerLng)
            val urls = LinkedHashSet<String>()
            urls.add(DEFLOCK_OVERPASS_URL)
            prioritized.take(2).forEach { urls.add(it) }
            return urls.toList().mapIndexed { idx, url ->
                val label = if (url.equals(DEFLOCK_OVERPASS_URL, ignoreCase = true)) {
                    DEFLOCK_MIRROR_LABEL
                } else {
                    OverpassCameraClient.friendlyLabelForMirror(url, idx)
                }
                label to url
            }
        }

        fun parseDirectionDegrees(rawValue: String?): Double? {
            val raw = rawValue?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            raw.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { return (it % 360.0 + 360.0) % 360.0 }
            return when (raw.uppercase(Locale.US).replace(".", "").replace(" ", "")) {
                "N" -> 0.0
                "NNE" -> 22.5
                "NE" -> 45.0
                "ENE" -> 67.5
                "E" -> 90.0
                "ESE" -> 112.5
                "SE" -> 135.0
                "SSE" -> 157.5
                "S" -> 180.0
                "SSW" -> 202.5
                "SW" -> 225.0
                "WSW" -> 247.5
                "W" -> 270.0
                "WNW" -> 292.5
                "NW" -> 315.0
                "NNW" -> 337.5
                else -> null
            }
        }

        /** Collapses multiple ALPR nodes mounted on the same pole/gantry into one map/alert object. */
        fun dedupeSpatially(
            cameras: List<AlprCamera>,
            radiusMeters: Double = 25.0
        ): List<AlprCamera> {
            if (cameras.size <= 1) return cameras
            fun richness(cam: AlprCamera): Int {
                var score = 0
                if (cam.manufacturer.isNotBlank()) score += 2
                if (cam.operatorName.isNotBlank()) score += 1
                if (cam.bearingDeg != null) score += 1
                return score
            }
            val sorted = cameras.sortedWith(
                compareByDescending<AlprCamera> { richness(it) }.thenBy { it.id }
            )
            val accepted = ArrayList<AlprCamera>(sorted.size)
            for (cam in sorted) {
                val overlaps = accepted.any { existing ->
                    DeflockAlprCachePolicy.haversineMeters(existing.lat, existing.lng, cam.lat, cam.lng) <= radiusMeters
                }
                if (!overlaps) accepted.add(cam)
            }
            return accepted.sortedBy { it.id }
        }

        fun parseCamerasFromOverpassJson(rawJson: String, nowMs: Long): List<AlprCamera> {
            val root = JSONObject(rawJson)
            val elements = root.optJSONArray("elements") ?: return emptyList()
            val parsed = ArrayList<AlprCamera>(elements.length())
            for (i in 0 until elements.length()) {
                val obj = elements.optJSONObject(i) ?: continue
                val type = obj.optString("type").trim().lowercase(Locale.US)
                val osmId = obj.optLong("id", -1L)
                if (osmId <= 0L || type.isBlank()) continue
                val tags = obj.optJSONObject("tags") ?: continue
                if (!tags.optString("man_made").equals("surveillance", ignoreCase = true)) continue
                if (!tags.optString("surveillance:type").equals("alpr", ignoreCase = true)) continue

                var lat = obj.optDouble("lat", Double.NaN)
                var lng = obj.optDouble("lon", Double.NaN)
                if (!lat.isFinite() || !lng.isFinite()) {
                    val center = obj.optJSONObject("center")
                    lat = center?.optDouble("lat", Double.NaN) ?: Double.NaN
                    lng = center?.optDouble("lon", Double.NaN) ?: Double.NaN
                }
                if (!lat.isFinite() || !lng.isFinite() || abs(lat) > 90.0 || abs(lng) > 180.0) continue

                val bearing = parseDirectionDegrees(tags.optString("camera:direction").ifBlank { null })
                    ?: parseDirectionDegrees(tags.optString("direction").ifBlank { null })
                val manufacturer = tags.optString("manufacturer").trim().take(80)
                val operator = tags.optString("operator").trim().take(100)
                parsed.add(
                    AlprCamera(
                        id = "deflock_${type}_$osmId",
                        lat = lat,
                        lng = lng,
                        bearingDeg = bearing,
                        manufacturer = manufacturer,
                        operatorName = operator,
                        source = "OSM/DeFlock",
                        updatedAtMs = nowMs
                    )
                )
            }
            return dedupeSpatially(parsed)
        }
    }

    override suspend fun fetch(
        centerLat: Double,
        centerLng: Double,
        coverage: AlprCoverage,
        customEndpointUrl: String?
    ): DeflockAlprFetchOutcome {
        val query = buildAlprOverpassQuery(coverage)
        val attempts = ArrayList<OverpassMirrorAttempt>(4)
        val endpoints = endpointCandidates(centerLat, centerLng, customEndpointUrl)
        endpoints.forEachIndexed { idx, (label, endpointUrl) ->
            val startedAtMs = System.currentTimeMillis()
            val cooldownReason = OverpassEndpointCircuitBreaker.activeCooldownReason(endpointUrl)
            if (cooldownReason != null) {
                attempts.add(
                    OverpassMirrorAttempt(
                        label = label,
                        url = endpointUrl,
                        succeeded = false,
                        httpStatusCode = OverpassEndpointCircuitBreaker.activeCooldownStatusCode(endpointUrl),
                        failureReason = cooldownReason,
                        latencyMs = 0L
                    )
                )
            } else {
                val execution = executeEndpoint(endpointUrl, label, query, startedAtMs)
                attempts.add(execution.toMirrorAttempt())
                if (execution.succeeded) {
                    val parsed = parseCamerasFromOverpassJson(execution.responseJson.orEmpty(), System.currentTimeMillis())
                    return DeflockAlprFetchOutcome(
                        success = true,
                        cameras = parsed,
                        mirrorUsed = endpointUrl,
                        mirrorLabel = label,
                        httpStatusCode = execution.httpStatusCode,
                        attempts = attempts
                    )
                }
                if (execution.httpStatusCode == 406 && idx < endpoints.lastIndex) {
                    delay(OverpassEndpointCircuitBreaker.computeHttp406FailoverBackoffMs(idx))
                }
            }
        }

        val preferredFailure = attempts.lastOrNull { it.httpStatusCode == 429 }
            ?: attempts.lastOrNull { it.httpStatusCode == 504 }
            ?: attempts.lastOrNull()
        return DeflockAlprFetchOutcome(
            success = false,
            httpStatusCode = preferredFailure?.httpStatusCode,
            attempts = attempts,
            errorMessage = preferredFailure?.failureReason ?: "No Overpass mirror was reachable"
        )
    }

    private data class EndpointExecution(
        val label: String,
        val url: String,
        val succeeded: Boolean,
        val httpStatusCode: Int? = null,
        val failureReason: String? = null,
        val latencyMs: Long = 0L,
        val responseJson: String? = null,
        val overpassRemark: String? = null
    ) {
        fun toMirrorAttempt(): OverpassMirrorAttempt = OverpassMirrorAttempt(
            label = label,
            url = url,
            succeeded = succeeded,
            httpStatusCode = httpStatusCode,
            failureReason = failureReason,
            latencyMs = latencyMs,
            overpassRemark = overpassRemark
        )
    }

    private suspend fun executeEndpoint(
        endpointUrl: String,
        label: String,
        query: String,
        startedAtMs: Long
    ): EndpointExecution {
        val request = OverpassEndpointCircuitBreaker.buildOverpassPostRequest(
            endpointUrl = endpointUrl,
            query = query
        )
        return try {
            val execution = withTimeoutOrNull(REQUEST_HARD_TIMEOUT_MS) {
                executeCancellable(httpClient.newCall(request))
            } ?: return EndpointExecution(
                label = label,
                url = endpointUrl,
                succeeded = false,
                failureReason = "Request timeout after ${REQUEST_HARD_TIMEOUT_MS / 1_000L}s",
                latencyMs = System.currentTimeMillis() - startedAtMs
            )

            execution.use { response ->
                val latencyMs = System.currentTimeMillis() - startedAtMs
                val status = response.code
                val body = response.body?.string().orEmpty()
                when {
                    status == 200 -> {
                        val structuredError = OverpassEndpointCircuitBreaker.preDetectLeadingXmlOrHtmlErrorBody(
                            rawBody = body,
                            httpStatusCode = status
                        )
                        if (structuredError != null) {
                            EndpointExecution(
                                label = label,
                                url = endpointUrl,
                                succeeded = false,
                                httpStatusCode = status,
                                failureReason = structuredError.structuredStatus,
                                latencyMs = latencyMs,
                                overpassRemark = structuredError.extractedRemark
                            )
                        } else {
                            OverpassEndpointCircuitBreaker.recordSuccess(endpointUrl)
                            EndpointExecution(
                                label = label,
                                url = endpointUrl,
                                succeeded = true,
                                httpStatusCode = status,
                                latencyMs = latencyMs,
                                responseJson = body
                            )
                        }
                    }
                    status == 429 -> {
                        val cooldownMs = OverpassEndpointCircuitBreaker.recordHttp429(
                            endpointUrl = endpointUrl,
                            retryAfterHeader = response.header("Retry-After")
                        )
                        EndpointExecution(
                            label = label,
                            url = endpointUrl,
                            succeeded = false,
                            httpStatusCode = status,
                            failureReason = "HTTP 429 rate limited (cooldown ${cooldownMs / 1_000L}s)",
                            latencyMs = latencyMs
                        )
                    }
                    status == 406 -> {
                        val cooldownMs = OverpassEndpointCircuitBreaker.recordHttp406(
                            endpointUrl = endpointUrl,
                            retryAfterHeader = response.header("Retry-After")
                        )
                        EndpointExecution(
                            label = label,
                            url = endpointUrl,
                            succeeded = false,
                            httpStatusCode = status,
                            failureReason = "HTTP 406 client rejected (cooldown ${cooldownMs / 3_600_000L}h)",
                            latencyMs = latencyMs
                        )
                    }
                    else -> {
                        val structuredError = OverpassEndpointCircuitBreaker.preDetectLeadingXmlOrHtmlErrorBody(
                            rawBody = body,
                            httpStatusCode = status
                        )
                        EndpointExecution(
                            label = label,
                            url = endpointUrl,
                            succeeded = false,
                            httpStatusCode = status,
                            failureReason = structuredError?.structuredStatus ?: "HTTP $status",
                            latencyMs = latencyMs,
                            overpassRemark = structuredError?.extractedRemark
                        )
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ioe: IOException) {
            EndpointExecution(
                label = label,
                url = endpointUrl,
                succeeded = false,
                failureReason = ioe.message ?: ioe.javaClass.simpleName,
                latencyMs = System.currentTimeMillis() - startedAtMs
            )
        }
    }

    private suspend fun executeCancellable(call: Call): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) {
                    cont.resume(response)
                } else {
                    response.close()
                }
            }
        })
    }
}

enum class AlprRefreshStatus {
    CACHE_HIT,
    REFRESHED,
    STALE_REUSED,
    EMPTY_BACKOFF,
    EMPTY_ERROR
}

data class DeflockAlprRepositoryResult(
    val status: AlprRefreshStatus,
    val cameras: List<AlprCamera>,
    val coverage: AlprCoverage?,
    val errorMessage: String? = null,
    val networkAttempted: Boolean = false,
    val nextNetworkAllowedAtMs: Long = 0L
)

/**
 * Single-flight, fail-closed ALPR cache repository. Concurrent callers serialize through one mutex;
 * after the first network attempt finishes, followers re-evaluate the now-fresh spatial/TTL coverage
 * (or the recorded failure backoff) instead of issuing duplicate requests.
 */
class DeflockAlprRepository(
    private val diskCache: DeflockAlprDiskCache,
    private val networkFetcher: DeflockAlprNetworkFetcher = DeflockAlprOverpassClient(),
    private val fetchRadiusMeters: Double = DeflockAlprCachePolicy.DEFAULT_FETCH_RADIUS_METERS,
    private val cacheTtlMs: Long = DeflockAlprCachePolicy.DEFAULT_CACHE_TTL_MS,
    private val minNetworkAttemptIntervalMs: Long = 45_000L,
    private val nowProvider: () -> Long = System::currentTimeMillis,
    private val customEndpointProvider: () -> String? = { null }
) {
    companion object {
        const val MAX_FAILURE_BACKOFF_MS: Long = 30L * 60L * 1_000L

        fun computeFailureBackoffMs(consecutiveFailures: Int, httpStatusCode: Int? = null): Long {
            val baseMs = when {
                httpStatusCode == 406 -> OverpassEndpointCircuitBreaker.CLIENT_REJECTION_406_COOLDOWN_MS
                httpStatusCode == 429 -> 5L * 60L * 1_000L
                httpStatusCode == 504 -> 2L * 60L * 1_000L
                httpStatusCode != null && httpStatusCode in 500..599 -> 90_000L
                httpStatusCode != null -> 45_000L
                else -> 60_000L
            }
            val shift = (consecutiveFailures - 1).coerceIn(0, 4)
            val multiplier = 1L shl shift
            return (baseMs * multiplier).coerceAtMost(MAX_FAILURE_BACKOFF_MS)
        }
    }

    private val refreshMutex = Mutex()
    private var diskLoaded = false
    private var snapshot: AlprDiskCacheSnapshot? = null
    private var consecutiveFailures = 0
    private var nextNetworkAllowedAtMs = 0L

    suspend fun peekCachedCameras(): List<AlprCamera> = refreshMutex.withLock {
        ensureDiskLoadedLocked()
        snapshot?.cameras.orEmpty()
    }

    suspend fun ensureCamerasForLocation(
        lat: Double,
        lng: Double,
        forceRefresh: Boolean = false
    ): DeflockAlprRepositoryResult = refreshMutex.withLock {
        if (!lat.isFinite() || !lng.isFinite() || abs(lat) > 90.0 || abs(lng) > 180.0) {
            return@withLock DeflockAlprRepositoryResult(
                status = if (snapshot?.cameras.isNullOrEmpty()) AlprRefreshStatus.EMPTY_ERROR else AlprRefreshStatus.STALE_REUSED,
                cameras = snapshot?.cameras.orEmpty(),
                coverage = snapshot?.coverage,
                errorMessage = "Invalid GPS coordinate"
            )
        }
        ensureDiskLoadedLocked()
        val nowMs = nowProvider()
        val currentSnapshot = snapshot
        val decision = DeflockAlprCachePolicy.decideRefresh(
            coverage = currentSnapshot?.coverage,
            lat = lat,
            lng = lng,
            nowMs = nowMs,
            ttlMs = cacheTtlMs
        )
        val needsRefresh = forceRefresh || decision.shouldRefresh
        if (!needsRefresh) {
            return@withLock DeflockAlprRepositoryResult(
                status = AlprRefreshStatus.CACHE_HIT,
                cameras = currentSnapshot?.cameras.orEmpty(),
                coverage = currentSnapshot?.coverage,
                nextNetworkAllowedAtMs = nextNetworkAllowedAtMs
            )
        }

        if (nowMs < nextNetworkAllowedAtMs) {
            val hasCache = !currentSnapshot?.cameras.isNullOrEmpty()
            return@withLock DeflockAlprRepositoryResult(
                status = if (hasCache) AlprRefreshStatus.STALE_REUSED else AlprRefreshStatus.EMPTY_BACKOFF,
                cameras = currentSnapshot?.cameras.orEmpty(),
                coverage = currentSnapshot?.coverage,
                errorMessage = "ALPR refresh backoff active",
                networkAttempted = false,
                nextNetworkAllowedAtMs = nextNetworkAllowedAtMs
            )
        }

        val privacyLat = DeflockAlprCachePolicy.privacyRoundedCoordinate(lat)
        val privacyLng = DeflockAlprCachePolicy.privacyRoundedCoordinate(lng)
        val coverageBase = DeflockAlprCachePolicy.boundingBoxFor(
            centerLat = privacyLat,
            centerLng = privacyLng,
            radiusMeters = fetchRadiusMeters
        )
        val outcome = try {
            networkFetcher.fetch(
                centerLat = privacyLat,
                centerLng = privacyLng,
                coverage = coverageBase,
                customEndpointUrl = customEndpointProvider()
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            DeflockAlprFetchOutcome(
                success = false,
                errorMessage = t.message ?: t.javaClass.simpleName
            )
        }

        val completedAtMs = nowProvider()
        nextNetworkAllowedAtMs = maxOf(
            nextNetworkAllowedAtMs,
            completedAtMs + minNetworkAttemptIntervalMs
        )
        if (outcome.success) {
            consecutiveFailures = 0
            val coverage = coverageBase.copy(fetchedAtMs = completedAtMs)
            val nextSnapshot = AlprDiskCacheSnapshot(
                cameras = outcome.cameras,
                coverage = coverage
            )
            snapshot = nextSnapshot
            diskCache.save(nextSnapshot)
            DeflockAlprRepositoryResult(
                status = AlprRefreshStatus.REFRESHED,
                cameras = nextSnapshot.cameras,
                coverage = coverage,
                networkAttempted = true,
                nextNetworkAllowedAtMs = nextNetworkAllowedAtMs
            )
        } else {
            consecutiveFailures = (consecutiveFailures + 1).coerceAtMost(16)
            val backoffMs = computeFailureBackoffMs(consecutiveFailures, outcome.httpStatusCode)
            nextNetworkAllowedAtMs = maxOf(
                nextNetworkAllowedAtMs,
                completedAtMs + backoffMs
            )
            val hasCache = !currentSnapshot?.cameras.isNullOrEmpty()
            DeflockAlprRepositoryResult(
                status = if (hasCache) AlprRefreshStatus.STALE_REUSED else AlprRefreshStatus.EMPTY_ERROR,
                cameras = currentSnapshot?.cameras.orEmpty(),
                coverage = currentSnapshot?.coverage,
                errorMessage = outcome.errorMessage ?: "DeFlock/Overpass refresh failed",
                networkAttempted = true,
                nextNetworkAllowedAtMs = nextNetworkAllowedAtMs
            )
        }
    }

    private fun ensureDiskLoadedLocked() {
        if (diskLoaded) return
        snapshot = diskCache.load()
        diskLoaded = true
    }
}
