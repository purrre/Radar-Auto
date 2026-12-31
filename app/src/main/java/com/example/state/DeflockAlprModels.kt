package com.example.state

/**
 * Public OpenStreetMap automatic license-plate reader (ALPR) surveillance camera. This model is
 * intentionally separate from enforcement [TrafficCamera] semantics: ALPRs are privacy-awareness
 * objects, not speed/red-light enforcement cameras.
 */
data class AlprCamera(
    val id: String,
    val lat: Double,
    val lng: Double,
    val bearingDeg: Double? = null,
    val manufacturer: String = "",
    val operatorName: String = "",
    val source: String = "OSM/DeFlock",
    val updatedAtMs: Long = 0L
)

/** Continuous nearest-camera state while the vehicle remains inside the configured ALPR radius. */
data class ActiveAlprCameraAlert(
    val camera: AlprCamera,
    val distanceMeters: Double,
    val enteredAtMs: Long
)
