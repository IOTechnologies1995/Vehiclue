package com.example.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class SimilarVehicle(
    val make: String = "",
    val model: String = "",
    val year: String = "",
    val reason: String = "",
    val estimatedMarketValue: String = "",
    val fuelEfficiency: String = ""
) {
    fun toMap(): Map<String, Any> = mapOf(
        "make" to make.take(80),
        "model" to model.take(100),
        "year" to year.take(40),
        "reason" to reason.take(240),
        "estimatedMarketValue" to estimatedMarketValue.take(100),
        "fuelEfficiency" to fuelEfficiency.take(150)
    )
}

data class DetectedVehicle(
    val make: String,
    val model: String,
    val year: String,
    val trim: String = "",
    val confidence: String = "",
    val estimatedMarketValue: String,
    val fuelEfficiency: String,
    val fuelType: String = "",
    val tireSize: String,
    val oilType: String,
    val wiperType: String,
    val batteryType: String,
    val summary: String = "",
    val similarVehicles: List<SimilarVehicle> = emptyList()
) {
    val displayTitle: String
        get() = listOf(year, make, model).filter { it.isNotBlank() }.joinToString(" ")
}

data class VehicleScanResult(
    val isVehicleDetected: Boolean,
    val scanNotice: String,
    val detectedVehicles: List<DetectedVehicle>
)

@Keep
@IgnoreExtraProperties
data class SavedVehicle(
    @DocumentId val id: String = "",
    val userId: String = "",
    val make: String = "",
    val model: String = "",
    val year: String = "",
    val trim: String = "",
    val estimatedMarketValue: String = "",
    val fuelEfficiency: String = "",
    val fuelType: String = "",
    val tireSize: String = "",
    val oilType: String = "",
    val wiperType: String = "",
    val batteryType: String = "",
    val summary: String = "",
    val confidence: String = "",
    val userNote: String = "",
    val similarVehicles: List<SimilarVehicle> = emptyList(),
    val starred: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val displayTitle: String
        get() = listOf(year, make, model).filter { it.isNotBlank() }.joinToString(" ")

    fun toDetectedVehicle(): DetectedVehicle = DetectedVehicle(
        make = make,
        model = model,
        year = year,
        trim = trim,
        confidence = confidence,
        estimatedMarketValue = estimatedMarketValue,
        fuelEfficiency = fuelEfficiency,
        fuelType = fuelType,
        tireSize = tireSize,
        oilType = oilType,
        wiperType = wiperType,
        batteryType = batteryType,
        summary = summary,
        similarVehicles = similarVehicles
    )

    companion object {
        fun buildCreatePayload(
            uid: String,
            vehicle: DetectedVehicle,
            userNote: String = "",
            starred: Boolean = false
        ): Map<String, Any> {
            return mapOf(
                "userId" to uid.take(128),
                "make" to vehicle.make.ifBlank { "Unknown" }.take(80),
                "model" to vehicle.model.ifBlank { "Vehicle" }.take(100),
                "year" to vehicle.year.ifBlank { "Unknown" }.take(40),
                "trim" to vehicle.trim.take(100),
                "estimatedMarketValue" to vehicle.estimatedMarketValue.ifBlank { "Unavailable" }.take(100),
                "fuelEfficiency" to vehicle.fuelEfficiency.ifBlank { "Unavailable" }.take(150),
                "fuelType" to vehicle.fuelType.take(60),
                "tireSize" to vehicle.tireSize.ifBlank { "Unavailable" }.take(120),
                "oilType" to vehicle.oilType.ifBlank { "Unavailable" }.take(120),
                "wiperType" to vehicle.wiperType.ifBlank { "Unavailable" }.take(120),
                "batteryType" to vehicle.batteryType.ifBlank { "Unavailable" }.take(120),
                "summary" to vehicle.summary.take(500),
                "confidence" to vehicle.confidence.take(60),
                "userNote" to userNote.trim().take(300),
                "similarVehicles" to vehicle.similarVehicles.take(6).map { it.toMap() },
                "starred" to starred,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        }
    }
}

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}
