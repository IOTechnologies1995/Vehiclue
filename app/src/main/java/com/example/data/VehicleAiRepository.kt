package com.example.data

import android.graphics.Bitmap
import android.util.Log
import com.example.model.DetectedVehicle
import com.example.model.SimilarVehicle
import com.example.model.VehicleScanResult
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.roundToInt

private const val TAG = "VehicleAiRepo"
const val VEHICLE_SCAN_TIMEOUT_MS = 90_000L
private const val MAX_IMAGE_DIM = 768

class VehicleAiRepository {

    private val similarVehicleSchema = Schema.obj(
        properties = mapOf(
            "make" to Schema.string(description = "Manufacturer"),
            "model" to Schema.string(description = "Model name"),
            "year" to Schema.string(description = "Comparable model year or range"),
            "reason" to Schema.string(description = "Concise 6-12 word reason why comparable"),
            "estimatedMarketValue" to Schema.string(description = "Typical USD price range"),
            "fuelEfficiency" to Schema.string(description = "Typical MPG or MPGe")
        )
    )

    private val detectedVehicleSchema = Schema.obj(
        properties = mapOf(
            "make" to Schema.string(description = "Manufacturer (e.g., Porsche, Toyota, Ford)"),
            "model" to Schema.string(description = "Model name (e.g., 911 Carrera, RAV4 Hybrid)"),
            "year" to Schema.string(description = "Detected model year or tight year range (e.g., 2023 or 2021-2023)"),
            "trim" to Schema.string(description = "Likely trim or body style (e.g., XLE AWD SUV)"),
            "confidence" to Schema.string(description = "Confidence level and percentage (e.g., High (92%))"),
            "estimatedMarketValue" to Schema.string(description = "Estimated US market value range in USD (e.g., $28,400 - $33,900)"),
            "fuelEfficiency" to Schema.string(description = "Average fuel efficiency (e.g., 28 City / 35 Hwy / 31 Comb MPG, or MPGe + range)"),
            "fuelType" to Schema.string(description = "Powertrain / fuel type (e.g., Regular Gasoline, Hybrid, Electric)"),
            "tireSize" to Schema.string(description = "Standard OEM tire size(s) (e.g., 225/60R18)"),
            "oilType" to Schema.string(description = "Recommended oil viscosity & capacity, or N/A (Electric Drive) for EVs"),
            "wiperType" to Schema.string(description = "Windshield wiper blade lengths & connector type (e.g., 26\" / 16\" J-Hook Beam)"),
            "batteryType" to Schema.string(description = "12V battery group size & CCA (e.g., Group 47 (H5) AGM • 600 CCA)"),
            "summary" to Schema.string(description = "Concise 1-sentence ID note citing visible design cues"),
            "similarVehicles" to Schema.array(
                items = similarVehicleSchema,
                description = "2 to 3 similar competing vehicles in the same segment and price bracket"
            )
        )
    )

    private val scanResponseSchema = Schema.obj(
        properties = mapOf(
            "isVehicleDetected" to Schema.boolean(description = "True if one or more motor vehicles are clearly visible"),
            "scanNotice" to Schema.string(description = "Brief notice if no vehicle is detected or image is ambiguous, else empty string"),
            "detectedVehicles" to Schema.array(
                items = detectedVehicleSchema,
                description = "Primary visible vehicle, or up to 2 if multiple distinct vehicles are clearly prominent"
            )
        )
    )

    private val scanModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = scanResponseSchema
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.LOW
                }
            }
        )
    }

    private val lookupModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = detectedVehicleSchema
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.LOW
                }
            }
        )
    }

    suspend fun scanVehicleImage(bitmap: Bitmap): VehicleScanResult {
        val startMs = System.currentTimeMillis()
        val scaledBitmap = withContext(Dispatchers.Default) {
            downscaleIfNeeded(bitmap)
        }
        Log.d(TAG, "Starting scan with bitmap ${scaledBitmap.width}x${scaledBitmap.height}")

        val prompt = """
            Identify the primary visible motor vehicle in this photo (or up to 2 if multiple vehicles are clearly prominent in the foreground).
            If no vehicle is clearly identifiable, set isVehicleDetected to false, write a short tip in scanNotice, and return an empty detectedVehicles array.
            For each detected vehicle, provide concise, accurate US specs:
            - Make, Model, Year (or tight generation range), Trim/Body Style, Confidence.
            - Estimated US market value range, Fuel Type, and City/Hwy/Combined MPG (or MPGe + range for EVs).
            - OEM Tire Size, Engine Oil Type & viscosity (or Electric Drive note), Windshield Wiper sizes & connector, 12V Battery group & CCA.
            - 2 to 3 similar vehicles in the same segment with brief reasons, market values, and fuel efficiency.
        """.trimIndent()

        val rawJson = withTimeout(VEHICLE_SCAN_TIMEOUT_MS) {
            val builder = StringBuilder()
            var loggedFirstChunk = false
            scanModel.generateContentStream(
                content {
                    image(scaledBitmap)
                    text(prompt)
                }
            ).collect { chunk ->
                val text = chunk.text.orEmpty()
                if (text.isNotEmpty()) {
                    if (!loggedFirstChunk) {
                        loggedFirstChunk = true
                        Log.d(TAG, "First scan chunk arrived in ${System.currentTimeMillis() - startMs}ms")
                    }
                    builder.append(text)
                }
            }
            builder.toString().trim()
        }

        Log.d(TAG, "Vehicle scan stream completed in ${System.currentTimeMillis() - startMs}ms (${rawJson.length} chars)")

        if (rawJson.isBlank()) {
            throw IllegalStateException("Vehicle scanner returned an empty response.")
        }

        return try {
            parseScanResult(rawJson)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse vehicle scan JSON: ${rawJson.take(300)}", e)
            throw IllegalStateException("Could not parse vehicle details. Please try scanning again.")
        }
    }

    suspend fun lookupVehicleSpecs(make: String, model: String, year: String): DetectedVehicle {
        val startMs = System.currentTimeMillis()
        val cleanMake = make.trim()
        val cleanModel = model.trim()
        val cleanYear = year.trim()
        val vehicleQuery = if (cleanYear.isNotBlank()) {
            "$cleanYear $cleanMake $cleanModel"
        } else {
            "latest model year $cleanMake $cleanModel"
        }
        val prompt = """
            Provide concise automotive market value, fuel efficiency, maintenance specs, and 2 to 3 similar vehicles for:
            $vehicleQuery.
            Include the resolved model year, trim/body style, OEM tire size, engine oil viscosity & capacity (or Electric Drive note for EVs), wiper blade sizes & connector, 12V battery group & CCA, US market value range, and City/Hwy/Combined MPG (or MPGe).
        """.trimIndent()

        val rawJson = withTimeout(VEHICLE_SCAN_TIMEOUT_MS) {
            val builder = StringBuilder()
            lookupModel.generateContentStream(prompt).collect { chunk ->
                builder.append(chunk.text.orEmpty())
            }
            builder.toString().trim()
        }

        Log.d(TAG, "Vehicle lookup completed in ${System.currentTimeMillis() - startMs}ms")

        if (rawJson.isBlank()) {
            throw IllegalStateException("Model returned an empty specification response.")
        }

        return try {
            val parsed = parseDetectedVehicle(JSONObject(rawJson))
            parsed.copy(
                confidence = parsed.confidence.ifBlank { "Spec Lookup" }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse similar vehicle JSON: ${rawJson.take(300)}", e)
            throw IllegalStateException("Could not load specifications for $vehicleQuery.")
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
