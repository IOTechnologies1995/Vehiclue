package com.example.data

import android.graphics.Bitmap
import android.util.Log
import com.example.model.DetectedVehicle
import com.example.model.SimilarVehicle
import com.example.model.VehicleScanResult
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.roundToInt

private const val TAG = "VehicleAiRepo"
private const val AI_TIMEOUT_MS = 60_000L
private const val MAX_IMAGE_DIM = 1280

class VehicleAiRepository {

    private val similarVehicleSchema = Schema.obj(
        properties = mapOf(
            "make" to Schema.string(description = "Manufacturer of the comparable vehicle"),
            "model" to Schema.string(description = "Model name of the comparable vehicle"),
            "year" to Schema.string(description = "Typical comparable model year or range"),
            "reason" to Schema.string(description = "Brief reason why this vehicle is comparable"),
            "estimatedMarketValue" to Schema.string(description = "Typical used/market price range in USD"),
            "fuelEfficiency" to Schema.string(description = "Typical MPG or MPGe rating")
        )
    )

    private val detectedVehicleSchema = Schema.obj(
        properties = mapOf(
            "make" to Schema.string(description = "Manufacturer (e.g., Porsche, Toyota, Ford)"),
            "model" to Schema.string(description = "Model name (e.g., 911 Carrera, RAV4 Hybrid)"),
            "year" to Schema.string(description = "Detected model year or tight year range (e.g., 2023 or 2021-2023)"),
            "trim" to Schema.string(description = "Likely trim or body style (e.g., XLE AWD SUV)"),
            "confidence" to Schema.string(description = "Confidence level and percentage (e.g., High (92%))"),
            "estimatedMarketValue" to Schema.string(description = "Estimated current market value range in USD (e.g., $28,400 - $33,900)"),
            "fuelEfficiency" to Schema.string(description = "Average fuel efficiency (e.g., 28 MPG City / 35 MPG Hwy / 31 MPG Combined, or EV MPGe + range)"),
            "fuelType" to Schema.string(description = "Powertrain / fuel type (e.g., Regular Gasoline, Hybrid, Electric)"),
            "tireSize" to Schema.string(description = "Standard OEM tire size(s) (e.g., 225/60R18)"),
            "oilType" to Schema.string(description = "Recommended oil viscosity and capacity, or N/A (Electric Drive) for EVs"),
            "wiperType" to Schema.string(description = "Windshield wiper blade lengths and connector type (e.g., 26\" / 16\" J-Hook Beam)"),
            "batteryType" to Schema.string(description = "12V battery group size and CCA (e.g., Group 47 (H5) AGM • 600 CCA)"),
            "summary" to Schema.string(description = "1-2 sentence identification note citing visual cues observed in the image"),
            "similarVehicles" to Schema.array(
                items = similarVehicleSchema,
                description = "3 to 4 similar competing vehicles in the same class and price bracket"
            )
        )
    )

    private val scanResponseSchema = Schema.obj(
        properties = mapOf(
            "isVehicleDetected" to Schema.boolean(description = "True if one or more motor vehicles are clearly visible"),
            "scanNotice" to Schema.string(description = "Helpful notice if no vehicle is detected or image is ambiguous, otherwise empty string"),
            "detectedVehicles" to Schema.array(
                items = detectedVehicleSchema,
                description = "List of up to 3 detected vehicles ordered by visual prominence"
            )
        )
    )

    private val scanModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = scanResponseSchema
            }
        )
    }

    private val lookupModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = detectedVehicleSchema
            }
        )
    }

    suspend fun scanVehicleImage(bitmap: Bitmap): VehicleScanResult {
        val scaledBitmap = withContext(Dispatchers.Default) {
            downscaleIfNeeded(bitmap)
        }

        val prompt = """
            Analyze this image and identify every visible motor vehicle (up to 3 most prominent vehicles).
            If no vehicle is visible or the photo is too blurry/obscured to identify any vehicle, set isVehicleDetected to false, explain concisely in scanNotice, and return an empty detectedVehicles array.
            For each detected vehicle, provide accurate, practical automotive intelligence:
            - Make, Model, estimated Year (or tight generation year range), and likely Trim/Body Style.
            - Estimated current US market value range.
            - Average fuel efficiency ratings (City / Highway / Combined MPG, or MPGe and range for EVs) and Fuel Type.
            - Standard OEM Tire Size, recommended Engine Oil Type & viscosity (or Electric Drive note for EVs), Windshield Wiper Blade sizes & hook/connector type, and 12V Battery group size & CCA.
            - 3 to 4 similar vehicles in the same segment with brief comparison reasons, estimated market values, and fuel efficiency.
        """.trimIndent()

        val response = withTimeout(AI_TIMEOUT_MS) {
            scanModel.generateContent(
                content {
                    image(scaledBitmap)
                    text(prompt)
                }
            )
        }

        val rawJson = response.text
        if (rawJson.isNullOrBlank()) {
            throw IllegalStateException("Vehicle scanner returned an empty response.")
        }

        return try {
            parseScanResult(rawJson)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse vehicle scan JSON", e)
            throw IllegalStateException("Could not parse vehicle details. Please try scanning again.")
        }
    }

    suspend fun lookupVehicleSpecs(make: String, model: String, year: String): DetectedVehicle {
        val prompt = """
            Provide complete automotive market value, fuel efficiency, maintenance specs, and similar vehicles for:
            $year $make $model.
            Include accurate OEM tire size, engine oil viscosity and approximate capacity (or Electric Drive note if EV), wiper blade sizes and attachment type, 12V battery group size & CCA, estimated US market value range, City/Highway/Combined MPG (or MPGe), and 3 to 4 similar comparable vehicles.
        """.trimIndent()

        val response = withTimeout(AI_TIMEOUT_MS) {
            lookupModel.generateContent(prompt)
        }

        val rawJson = response.text
        if (rawJson.isNullOrBlank()) {
            throw IllegalStateException("Model returned an empty specification response.")
        }

        return try {
            parseDetectedVehicle(JSONObject(rawJson))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse similar vehicle JSON", e)
            throw IllegalStateException("Could not load specifications for $year $make $model.")
        }
    }

    private fun parseScanResult(jsonString: String): VehicleScanResult {
        val root = JSONObject(jsonString)
        val isDetected = root.optBoolean("isVehicleDetected", false)
        val scanNotice = root.optString("scanNotice", "")
        val vehiclesArray = root.optJSONArray("detectedVehicles") ?: JSONArray()
        val vehicles = (0 until vehiclesArray.length()).mapNotNull { idx ->
            vehiclesArray.optJSONObject(idx)?.let(::parseDetectedVehicle)
        }
        return VehicleScanResult(
            isVehicleDetected = isDetected && vehicles.isNotEmpty(),
            scanNotice = scanNotice,
            detectedVehicles = vehicles
        )
    }

    private fun parseDetectedVehicle(obj: JSONObject): DetectedVehicle {
        val similarArr = obj.optJSONArray("similarVehicles") ?: JSONArray()
        val similarList = (0 until similarArr.length()).mapNotNull { idx ->
            similarArr.optJSONObject(idx)?.let { item ->
                SimilarVehicle(
                    make = item.optString("make", ""),
                    model = item.optString("model", ""),
                    year = item.optString("year", ""),
                    reason = item.optString("reason", ""),
                    estimatedMarketValue = item.optString("estimatedMarketValue", ""),
                    fuelEfficiency = item.optString("fuelEfficiency", "")
                )
            }
        }

        return DetectedVehicle(
            make = obj.optString("make", "Unknown"),
            model = obj.optString("model", "Vehicle"),
            year = obj.optString("year", "Unknown"),
            trim = obj.optString("trim", ""),
            confidence = obj.optString("confidence", ""),
            estimatedMarketValue = obj.optString("estimatedMarketValue", "Unavailable"),
            fuelEfficiency = obj.optString("fuelEfficiency", "Unavailable"),
            fuelType = obj.optString("fuelType", ""),
            tireSize = obj.optString("tireSize", "Unavailable"),
            oilType = obj.optString("oilType", "Unavailable"),
            wiperType = obj.optString("wiperType", "Unavailable"),
            batteryType = obj.optString("batteryType", "Unavailable"),
            summary = obj.optString("summary", ""),
            similarVehicles = similarList
        )
    }

    private fun downscaleIfNeeded(bitmap: Bitmap): Bitmap {
        val maxSide = max(bitmap.width, bitmap.height)
        if (maxSide <= MAX_IMAGE_DIM) return bitmap
        val scale = MAX_IMAGE_DIM.toFloat() / maxSide.toFloat()
        val targetW = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
        val targetH = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }
}
