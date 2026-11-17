package com.example.data

import com.example.firebase.OperationType
import com.example.firebase.handleFirestoreError
import com.example.model.DetectedVehicle
import com.example.model.SavedVehicle
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.tasks.await

class SavedVehicleRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Saved Garage.")
    }

    fun observeSavedVehicles(userId: String): Flow<List<SavedVehicle>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Authenticated user mismatch." }
        val path = "users/$uid/savedVehicles"
        emitAll(
            db.collection("users").document(uid).collection("savedVehicles")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        SavedVehicle::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun saveVehicle(
        userId: String,
        vehicle: DetectedVehicle,
        userNote: String = ""
    ): Result<String> {
        var docPath = "users/$userId/savedVehicles"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            val docRef = db.collection("users").document(uid).collection("savedVehicles").document()
            docPath = docRef.path
            val payload = SavedVehicle.buildCreatePayload(
                uid = uid,
                vehicle = vehicle,
                userNote = userNote,
                starred = false
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateStarred(userId: String, vehicleId: String, starred: Boolean): Result<Unit> {
        var docPath = "users/$userId/savedVehicles/$vehicleId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            require(vehicleId.isNotBlank()) { "Vehicle ID must not be blank" }
            val docRef = db.collection("users").document(uid).collection("savedVehicles").document(vehicleId)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "starred" to starred,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateNote(userId: String, vehicleId: String, userNote: String): Result<Unit> {
        var docPath = "users/$userId/savedVehicles/$vehicleId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            require(vehicleId.isNotBlank()) { "Vehicle ID must not be blank" }
            val docRef = db.collection("users").document(uid).collection("savedVehicles").document(vehicleId)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "userNote" to userNote.trim().take(300),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteVehicle(userId: String, vehicleId: String): Result<Unit> {
        var docPath = "users/$userId/savedVehicles/$vehicleId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user delete." }
            require(vehicleId.isNotBlank()) { "Vehicle ID must not be blank" }
            val docRef = db.collection("users").document(uid).collection("savedVehicles").document(vehicleId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }
}
