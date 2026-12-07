package com.example.data

import android.util.Log
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.functions.FirebaseFunctionsException
import kotlinx.coroutines.CancellationException
import java.util.UUID

enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write")
}

enum class FirestoreArea {
    PLANS, SPOTS, SPLITS, CREW, CREW_JOIN
}

private val logSessionId = UUID.randomUUID()

fun handleFirestoreError(
    exception: Throwable,
    operationType: OperationType,
    area: FirestoreArea
) {
    val code = generateSequence(exception) { it.cause }.firstNotNullOfOrNull { cause ->
        when (cause) {
            is FirebaseFirestoreException -> cause.code.name
            is FirebaseFunctionsException -> cause.code.name
            else -> null
        }
    } ?: when (exception) {
        is IllegalArgumentException -> "INVALID_ARGUMENT"
        is IllegalStateException -> "INVALID_STATE"
        else -> "UNKNOWN"
    }

    Log.e("FirestoreError", "operation=${operationType.value} area=${area.name} code=$code session=$logSessionId")
}

fun unwrapFirestoreError(error: Throwable): Throwable? {
    val firestoreError = generateSequence(error) { it.cause }
        .filterIsInstance<FirebaseFirestoreException>()
        .firstOrNull()
    if (firestoreError == null && error is CancellationException) {
        return null // Pure coroutine cancellation — caller must rethrow
    }
    return firestoreError ?: error
}
