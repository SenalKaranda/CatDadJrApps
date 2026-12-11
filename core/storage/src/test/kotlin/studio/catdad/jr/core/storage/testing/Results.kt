package studio.catdad.jr.core.storage.testing

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import studio.catdad.jr.core.storage.Rejection
import studio.catdad.jr.core.storage.StorageError
import studio.catdad.jr.core.storage.StorageResult
import studio.catdad.jr.core.storage.errorOrNull

/** The value of a success; fails the test with the error otherwise. */
fun <T> StorageResult<T>.success(): T = when (this) {
    is StorageResult.Success -> value
    is StorageResult.Failure -> fail("expected success, got $error") as Nothing
}

/** Asserts a [StorageError.Rejected] with [expected]. */
fun StorageResult<*>.assertRejected(expected: Rejection) {
    assertEquals(StorageError.Rejected(expected), errorOrNull())
}

/** Asserts a [StorageError.Quarantined] with [expected]; returns the quarantine item id. */
fun StorageResult<*>.assertQuarantined(expected: Rejection): String {
    val error = errorOrNull()
    if (error !is StorageError.Quarantined) fail("expected quarantine for $expected, got $error")
    error as StorageError.Quarantined
    assertEquals(expected, error.reason)
    return error.itemId
}
