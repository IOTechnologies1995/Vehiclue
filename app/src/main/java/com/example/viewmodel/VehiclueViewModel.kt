package com.example.viewmodel

import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.SavedVehicleRepository
import com.example.data.VEHICLE_SCAN_TIMEOUT_MS
import com.example.data.VehicleAiRepository
import com.example.model.DetectedVehicle
import com.example.model.SavedVehicle
import com.example.model.SimilarVehicle
import com.example.model.UiState
import com.example.model.VehicleScanResult
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface ScanUiState {
    data object Idle : ScanUiState
    data class Analyzing(
        val previewBitmap: Bitmap?,
        val analyzingLabel: String? = null
    ) : ScanUiState
    data class ResultReady(
        val previewBitmap: Bitmap?,
        val scanResult: VehicleScanResult,
        val selectedIndex: Int = 0,
        val isManualLookup: Boolean = false
    ) : ScanUiState
    data class NoVehicleFound(val previewBitmap: Bitmap, val notice: String) : ScanUiState
    data class Error(val previewBitmap: Bitmap?, val message: String) : ScanUiState
}

sealed interface SimilarLookupState {
    data object Idle : SimilarLookupState
    data class Loading(val title: String) : SimilarLookupState
    data class Loaded(val vehicle: DetectedVehicle, val isSaved: Boolean = false) : SimilarLookupState
    data class Error(val title: String, val message: String) : SimilarLookupState
}

enum class GarageFilter {
    ALL,
    STARRED
}

class VehiclueViewModel(
    private val aiRepository: VehicleAiRepository,
    private val savedRepository: SavedVehicleRepository,
    private val currentUserId: String
) : ViewModel() {

    private val _scanState = MutableStateFlow<ScanUiState>(ScanUiState.Idle)
    val scanState: StateFlow<ScanUiState> = _scanState.asStateFlow()

    private val _similarLookupState = MutableStateFlow<SimilarLookupState>(SimilarLookupState.Idle)
    val similarLookupState: StateFlow<SimilarLookupState> = _similarLookupState.asStateFlow()

    private val _savedModelKeys = MutableStateFlow<Set<String>>(emptySet())
    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _garageFilter = MutableStateFlow(GarageFilter.ALL)
    val garageFilter: StateFlow<GarageFilter> = _garageFilter.asStateFlow()

    private var scanJob: Job? = null
    private var similarLookupJob: Job? = null

    val savedVehiclesState: StateFlow<UiState<List<SavedVehicle>>> =
        savedRepository.observeSavedVehicles(currentUserId)
            .map<List<SavedVehicle>, UiState<List<SavedVehicle>>> { list ->
                _savedModelKeys.value = list.map { modelKey(it.year, it.make, it.model) }.toSet()
                UiState.Success(list)
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing saved vehicles", rootError)
                emit(UiState.Error(rootError.message ?: "Failed to load Saved Garage."))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000L),
                initialValue = UiState.Loading
            )

    val filteredSavedVehicles: StateFlow<UiState<List<SavedVehicle>>> =
        combine(savedVehiclesState, _searchQuery, _garageFilter) { state, query, filter ->
            when (state) {
                is UiState.Loading -> UiState.Loading
                is UiState.Error -> state
                is UiState.Success -> {
                    val trimmed = query.trim().lowercase()
                    val filtered = state.data.filter { item ->
                        val matchesFilter = filter == GarageFilter.ALL || item.starred
                        val matchesQuery = trimmed.isEmpty() ||
                            item.make.lowercase().contains(trimmed) ||
                            item.model.lowercase().contains(trimmed) ||
                            item.year.lowercase().contains(trimmed) ||
                            item.userNote.lowercase().contains(trimmed)
                        matchesFilter && matchesQuery
                    }
                    UiState.Success(filtered)
                }
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = UiState.Loading
        )

    fun scanVehicleBitmap(bitmap: Bitmap) {
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            _scanState.value = ScanUiState.Analyzing(bitmap)
            try {
                val result = aiRepository.scanVehicleImage(bitmap)
                if (result.isVehicleDetected && result.detectedVehicles.isNotEmpty()) {
                    _scanState.value = ScanUiState.ResultReady(
                        previewBitmap = bitmap,
                        scanResult = result,
                        selectedIndex = 0
                    )
                } else {
                    val notice = result.scanNotice.ifBlank {
                        "No vehicle clearly detected. Try capturing the full exterior or front/side profile in clear lighting."
                    }
                    _scanState.value = ScanUiState.NoVehicleFound(bitmap, notice)
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Vehicle scan timed out", e)
                val seconds = VEHICLE_SCAN_TIMEOUT_MS / 1000L
                _scanState.value = ScanUiState.Error(
                    bitmap,
                    "Scan timed out after $seconds seconds. Check your connection and try again."
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Vehicle scan failed", e)
                _scanState.value = ScanUiState.Error(
                    bitmap,
                    e.localizedMessage ?: "Failed to analyze vehicle photo."
                )
            }
        }
    }

    fun searchVehicleManually(year: String, make: String, model: String) {
        val cleanYear = year.trim()
        val cleanMake = make.trim()
        val cleanModel = model.trim()
        if (cleanMake.isBlank() || cleanModel.isBlank()) return

        val label = listOf(cleanYear, cleanMake, cleanModel)
            .filter { it.isNotBlank() }
            .joinToString(" ")

        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            _scanState.value = ScanUiState.Analyzing(
                previewBitmap = null,
                analyzingLabel = "Looking up $label…"
            )
            try {
                val detected = aiRepository.lookupVehicleSpecs(
                    make = cleanMake,
                    model = cleanModel,
                    year = cleanYear
                ).let { spec ->
                    spec.copy(confidence = "Manual Lookup")
                }
                val result = VehicleScanResult(
                    isVehicleDetected = true,
                    scanNotice = "",
                    detectedVehicles = listOf(detected)
                )
                _scanState.value = ScanUiState.ResultReady(
                    previewBitmap = null,
                    scanResult = result,
                    selectedIndex = 0,
                    isManualLookup = true
                )
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Manual vehicle lookup timed out", e)
                val seconds = VEHICLE_SCAN_TIMEOUT_MS / 1000L
                _scanState.value = ScanUiState.Error(
                    previewBitmap = null,
                    message = "Lookup for $label timed out after $seconds seconds. Check your connection and try again."
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Manual vehicle lookup failed", e)
                _scanState.value = ScanUiState.Error(
                    previewBitmap = null,
                    message = e.localizedMessage ?: "Failed to load specifications for $label."
                )
            }
        }
    }

    fun selectDetectedVehicle(index: Int) {
        val current = _scanState.value
        if (current is ScanUiState.ResultReady && index in current.scanResult.detectedVehicles.indices) {
            _scanState.value = current.copy(selectedIndex = index)
        }
    }

    fun resetScan() {
        scanJob?.cancel()
        scanJob = null
        _scanState.value = ScanUiState.Idle
    }

    fun isVehicleSaved(vehicle: DetectedVehicle): Boolean {
        return _savedModelKeys.value.contains(modelKey(vehicle.year, vehicle.make, vehicle.model))
    }

    fun saveDetectedVehicle(vehicle: DetectedVehicle, note: String = "") {
        if (_isSaving.value) return
        viewModelScope.launch {
            _isSaving.value = true
            val result = savedRepository.saveVehicle(currentUserId, vehicle, note)
            _isSaving.value = false
            result.onSuccess {
                val key = modelKey(vehicle.year, vehicle.make, vehicle.model)
                _savedModelKeys.value = _savedModelKeys.value + key
                val currentSimilar = _similarLookupState.value
                if (currentSimilar is SimilarLookupState.Loaded &&
                    modelKey(currentSimilar.vehicle.year, currentSimilar.vehicle.make, currentSimilar.vehicle.model) == key
                ) {
                    _similarLookupState.value = currentSimilar.copy(isSaved = true)
                }
                _toastMessage.value = "Saved ${vehicle.displayTitle} to Garage"
            }.onFailure { err ->
                _toastMessage.value = err.localizedMessage ?: "Could not save vehicle."
            }
        }
    }

    fun inspectSimilarVehicle(similar: SimilarVehicle) {
        val title = listOf(similar.year, similar.make, similar.model)
            .filter { it.isNotBlank() }
            .joinToString(" ")
        similarLookupJob?.cancel()
        similarLookupJob = viewModelScope.launch {
            _similarLookupState.value = SimilarLookupState.Loading(title)
            try {
                val fullSpecs = aiRepository.lookupVehicleSpecs(
                    make = similar.make,
                    model = similar.model,
                    year = similar.year
                )
                val alreadySaved = isVehicleSaved(fullSpecs)
                _similarLookupState.value = SimilarLookupState.Loaded(fullSpecs, alreadySaved)
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Similar vehicle lookup timed out", e)
                _similarLookupState.value = SimilarLookupState.Error(
                    title,
                    "Timed out loading specs for $title."
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Similar vehicle lookup failed", e)
                _similarLookupState.value = SimilarLookupState.Error(
                    title,
                    e.localizedMessage ?: "Failed to load specs for $title."
                )
            }
        }
    }

    fun dismissSimilarLookup() {
        similarLookupJob?.cancel()
        similarLookupJob = null
        _similarLookupState.value = SimilarLookupState.Idle
    }

    fun toggleStarred(vehicle: SavedVehicle) {
        viewModelScope.launch {
            val result = savedRepository.updateStarred(currentUserId, vehicle.id, !vehicle.starred)
            result.onFailure { err ->
                _toastMessage.value = err.localizedMessage ?: "Could not update favorite status."
            }
        }
    }

    fun updateVehicleNote(vehicleId: String, note: String) {
        viewModelScope.launch {
            val result = savedRepository.updateNote(currentUserId, vehicleId, note)
            result.onSuccess {
                _toastMessage.value = "Note updated"
            }.onFailure { err ->
                _toastMessage.value = err.localizedMessage ?: "Could not update note."
            }
        }
    }

    fun deleteSavedVehicle(vehicleId: String) {
        viewModelScope.launch {
            val result = savedRepository.deleteVehicle(currentUserId, vehicleId)
            result.onSuccess {
                _toastMessage.value = "Removed from Garage"
            }.onFailure { err ->
                _toastMessage.value = err.localizedMessage ?: "Could not delete vehicle."
            }
        }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setGarageFilter(filter: GarageFilter) {
        _garageFilter.value = filter
    }

    fun clearToastMessage() {
        _toastMessage.value = null
    }

    fun getSavedVehicleById(vehicleId: String): SavedVehicle? {
        val state = savedVehiclesState.value
        return if (state is UiState.Success) {
            state.data.firstOrNull { it.id == vehicleId }
        } else {
            null
        }
    }

    private fun modelKey(year: String, make: String, model: String): String {
        return "${year.trim().lowercase()}|${make.trim().lowercase()}|${model.trim().lowercase()}"
    }

    private companion object {
        const val TAG = "VehiclueVM"
    }
}
