package com.example

import com.example.data.VehicleAiRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VehicleAiParsingTest {

    @Test
    fun `parseScanResult parses multi-vehicle structured JSON cleanly`() {
        val json = """
            {
              "isVehicleDetected": true,
              "scanNotice": "",
              "detectedVehicles": [
                {
                  "make": "Toyota",
                  "model": "RAV4 Hybrid",
                  "year": "2023",
                  "trim": "XLE AWD SUV",
                  "confidence": "High (94%)",
                  "estimatedMarketValue": "${'$'}31,200 - ${'$'}35,800",
                  "fuelEfficiency": "41 City / 38 Hwy / 40 Comb MPG",
                  "fuelType": "Hybrid",
                  "tireSize": "225/65R17",
                  "oilType": "0W-16 Full Synthetic (4.8 qt)",
                  "wiperType": "26\" / 16\" J-Hook Beam",
                  "batteryType": "Group 47 (H5) AGM • 600 CCA",
                  "summary": "Recognized by trapezoidal grille and angular LED headlights.",
                  "similarVehicles": [
                    {
                      "make": "Honda",
                      "model": "CR-V Hybrid",
                      "year": "2023",
                      "reason": "Direct compact hybrid SUV rival",
                      "estimatedMarketValue": "${'$'}32,000 - ${'$'}37,500",
                      "fuelEfficiency": "40 MPG Combined"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val result = VehicleAiRepository.parseScanResult(json)
        assertTrue(result.isVehicleDetected)
        assertEquals(1, result.detectedVehicles.size)
        val v = result.detectedVehicles.first()
        assertEquals("Toyota", v.make)
        assertEquals("RAV4 Hybrid", v.model)
        assertEquals("2023", v.year)
        assertEquals("225/65R17", v.tireSize)
        assertEquals("0W-16 Full Synthetic (4.8 qt)", v.oilType)
        assertEquals(1, v.similarVehicles.size)
        assertEquals("CR-V Hybrid", v.similarVehicles.first().model)
    }

    @Test
    fun `parseLookupVehicle sanitizes JSON null values and sets default confidence`() {
        val json = """
            {
              "make": "Ford",
              "model": "F-150",
              "year": "2021",
              "trim": null,
              "confidence": "",
              "estimatedMarketValue": "${'$'}34,000 - ${'$'}42,000",
              "fuelEfficiency": "20 City / 26 Hwy / 22 Comb MPG",
              "fuelType": "Regular Gasoline",
              "tireSize": "275/65R18",
              "oilType": "5W-30 Full Synthetic (6.0 qt)",
              "wiperType": "22\" / 22\" Pinch Tab",
              "batteryType": "Group 48 (H6) AGM • 760 CCA",
              "summary": "14th-generation half-tone pickup.",
              "similarVehicles": []
            }
        """.trimIndent()

        val parsed = VehicleAiRepository.parseLookupVehicle(json)
        assertEquals("Ford", parsed.make)
        assertEquals("F-150", parsed.model)
        assertEquals("", parsed.trim)
        assertEquals("Spec Lookup", parsed.confidence)
        assertFalse(parsed.trim.equals("null", ignoreCase = true))
    }

    @Test
    fun `parseScanResult handles no vehicle detected state`() {
        val json = """
            {
              "isVehicleDetected": false,
              "scanNotice": "No clear car or truck in frame.",
              "detectedVehicles": []
            }
        """.trimIndent()

        val result = VehicleAiRepository.parseScanResult(json)
        assertFalse(result.isVehicleDetected)
        assertEquals("No clear car or truck in frame.", result.scanNotice)
        assertTrue(result.detectedVehicles.isEmpty())
    }

    @Test
    fun `formatAiError preserves authentic exception and cause details`() {
        val error = IllegalStateException("PERMISSION_DENIED: App Check token is invalid.", RuntimeException("HTTP 403"))
        val formatted = VehicleAiRepository.formatAiError("Lookup for 2023 Toyota RAV4", error)
        assertTrue(formatted.contains("PERMISSION_DENIED"))
        assertTrue(formatted.contains("HTTP 403"))
    }
}
