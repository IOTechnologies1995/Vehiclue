package com.example.data

import android.graphics.Bitmap
import android.util.Log
import com.example.model.DetectedVehicle
import com.example.model.SimilarVehicle
import com.example.model.VehicleScanResult
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.FirebaseAIException
import com.google.firebase.ai.type.PromptBlockedException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseStoppedException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.SerializationException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

private const val TAG = "VehicleAiRepo"
const val VEHICLE_SCAN_TIMEOUT_MS = 60_000L
private const val MAX_IMAGE_DIM = 768
private const val JPEG_QUALITY = 82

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

    private val advancedScanModel by lazy {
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

    private val scanModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = scanResponseSchema
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
        )
    }

    private val lookupModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = detectedVehicleSchema
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
        )
    }

    suspend fun scanVehicleImage(bitmap: Bitmap): VehicleScanResult {
        val startMs = System.currentTimeMillis()
        val jpegBytes = withContext(Dispatchers.Default) {
            val scaledBitmap = downscaleIfNeeded(bitmap)
            ByteArrayOutputStream().use { out ->
                scaledBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                out.toByteArray()
            }
        }
        Log.d(TAG, "Starting scan with JPEG payload ${jpegBytes.size / 1024} KB")

        val prompt = """
            Identify the primary visible motor vehicle in this photo (or up to 2 if multiple vehicles are clearly prominent in the foreground).
            If no vehicle is clearly identifiable, set isVehicleDetected to false, write a short tip in scanNotice, and return an empty detectedVehicles array.
            For each detected vehicle, provide concise, accurate US specs:
            - Make, Model, Year (or tight generation range), Trim/Body Style, Confidence.
            - Estimated US market value range, Fuel Type, and City/Hwy/Combined MPG (or MPGe + range for EVs).
            - OEM Tire Size, Engine Oil Type & viscosity (or Electric Drive note), Windshield Wiper sizes & connector, 12V Battery group & CCA.
            - 2 to 3 similar vehicles in the same segment with brief reasons, market values, and fuel efficiency.
        """.trimIndent()

        val request = content {
            inlineData(jpegBytes, "image/jpeg")
            text(prompt)
        }
        val response = try {
            withTimeout(25_000L) { scanModel.generateContent(request) }
        } catch (e: TimeoutCancellationException) {
            Log.w(TAG, "Primary scan timed out; trying advanced fallback.")
            withTimeout(30_000L) { advancedScanModel.generateContent(request) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = generateSequence<Throwable>(e) { it.cause }
                .joinToString(" ") { it.message.orEmpty() }.lowercase()
            if (e !is RequestTimeoutException && listOf(
                    "high demand", "overloaded", "unavailable", "503", "429", "quota",
                    "resource exhausted", "resource_exhausted", "too many requests",
                    "timeout", "timed out", "unsupported", "not supported"
                ).none { msg.contains(it) }) throw e
            Log.w(TAG, "Primary scan unavailable; trying advanced fallback.")
            withTimeout(30_000L) { advancedScanModel.generateContent(request) }
        }

        val rawJson = response.text?.trim().orEmpty()
        Log.d(TAG, "Vehicle scan completed in ${System.currentTimeMillis() - startMs}ms (${rawJson.length} chars)")

        if (rawJson.isBlank()) {
            throw IllegalStateException("Vehicle scanner returned an empty response.")
        }

        return try {
            parseScanResult(rawJson)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse vehicle scan JSON: ${rawJson.take(300)}", e)
            throw IllegalStateException("Could not parse vehicle details (${e.message ?: "invalid JSON"}).", e)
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

        val response = withTimeout(VEHICLE_SCAN_TIMEOUT_MS) {
            lookupModel.generateContent(prompt)
        }

        val rawJson = response.text?.trim().orEmpty()
        Log.d(TAG, "Vehicle lookup completed in ${System.currentTimeMillis() - startMs}ms (${rawJson.length} chars)")

        if (rawJson.isBlank()) {
            throw IllegalStateException("Vehicle lookup returned an empty response for $vehicleQuery.")
        }

        return try {
            parseLookupVehicle(rawJson)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse vehicle lookup JSON: ${rawJson.take(300)}", e)
            throw IllegalStateException(
                "Could not parse specifications for $vehicleQuery (${e.message ?: "invalid JSON"}).",
                e
            )
        }
    }

    private fun downscaleIfNeeded(bitmap: Bitmap): Bitmap {
        val maxSide = max(bitmap.width, bitmap.height)
        if (maxSide <= MAX_IMAGE_DIM) return bitmap
        val scale = MAX_IMAGE_DIM.toFloat() / maxSide.toFloat()
        val targetW = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
        val targetH = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }

    companion object {
        internal fun parseScanResult(jsonString: String): VehicleScanResult {
            val root = JSONObject(jsonString.trim())
            val isDetected = root.optBoolean("isVehicleDetected", false)
            val scanNotice = root.optCleanString("scanNotice", "")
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

        internal fun parseLookupVehicle(jsonString: String): DetectedVehicle {
            val parsed = parseDetectedVehicle(JSONObject(jsonString.trim()))
            return parsed.copy(
                confidence = parsed.confidence.ifBlank { "Spec Lookup" }
            )
        }

        internal fun parseDetectedVehicle(obj: JSONObject): DetectedVehicle {
            val similarArr = obj.optJSONArray("similarVehicles") ?: JSONArray()
            val similarList = (0 until similarArr.length()).mapNotNull { idx ->
                similarArr.optJSONObject(idx)?.let { item ->
                    SimilarVehicle(
                        make = item.optCleanString("make", ""),
                        model = item.optCleanString("model", ""),
                        year = item.optCleanString("year", ""),
                        reason = item.optCleanString("reason", ""),
                        estimatedMarketValue = item.optCleanString("estimatedMarketValue", ""),
                        fuelEfficiency = item.optCleanString("fuelEfficiency", "")
                    )
                }
            }

            return DetectedVehicle(
                make = obj.optCleanString("make", "Unknown"),
                model = obj.optCleanString("model", "Vehicle"),
                year = obj.optCleanString("year", "Unknown"),
                trim = obj.optCleanString("trim", ""),
                confidence = obj.optCleanString("confidence", ""),
                estimatedMarketValue = obj.optCleanString("estimatedMarketValue", "Unavailable"),
                fuelEfficiency = obj.optCleanString("fuelEfficiency", "Unavailable"),
                fuelType = obj.optCleanString("fuelType", ""),
                tireSize = obj.optCleanString("tireSize", "Unavailable"),
                oilType = obj.optCleanString("oilType", "Unavailable"),
                wiperType = obj.optCleanString("wiperType", "Unavailable"),
                batteryType = obj.optCleanString("batteryType", "Unavailable"),
                summary = obj.optCleanString("summary", ""),
                similarVehicles = similarList
            )
        }

        private fun JSONObject.optCleanString(key: String, fallback: String): String {
            if (!has(key) || isNull(key)) return fallback
            val raw = optString(key, "").trim()
            return if (raw.isEmpty() || raw.equals("null", ignoreCase = true)) fallback else raw
        }

        internal fun formatAiError(actionLabel: String, error: Throwable): String {
            return when (error) {
                is RequestTimeoutException ->
                    "$actionLabel timed out waiting for the AI service. Please try again."
                is PromptBlockedException ->
                    "$actionLabel was blocked by safety filters. Try a clearer vehicle photo or query."
                is ResponseStoppedException ->
                    error.message?.takeIf { it.isNotBlank() }
                        ?: "$actionLabel stopped before completing. Please try again."
                is SerializationException ->
                    "$actionLabel received an unreadable response from the server (${error.localizedMessage ?: "serialization error"})."
                is FirebaseAIException -> {
                    val primary = error.localizedMessage?.trim().orEmpty()
                    val causeMsg = error.cause?.localizedMessage?.trim().orEmpty()
                    when {
                        primary.isNotBlank() && causeMsg.isNotBlank() && !primary.contains(causeMsg) ->
                            "$primary ($causeMsg)"
                        primary.isNotBlank() -> primary
                        causeMsg.isNotBlank() -> causeMsg
                        else -> "$actionLabel failed (${error.javaClass.simpleName})."
                    }
                }
                else -> {
                    val msg = error.localizedMessage?.trim().orEmpty()
                    val causeMsg = error.cause?.localizedMessage?.trim().orEmpty()
                    when {
                        msg.isNotBlank() && causeMsg.isNotBlank() && !msg.contains(causeMsg) ->
                            "$msg ($causeMsg)"
                        msg.isNotBlank() -> msg
                        causeMsg.isNotBlank() -> causeMsg
                        else -> "$actionLabel failed (${error.javaClass.simpleName})."
                    }
                }
            }
        }
    }
}
