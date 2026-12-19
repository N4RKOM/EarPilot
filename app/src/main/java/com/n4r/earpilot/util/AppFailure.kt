package com.n4r.earpilot.util

import java.io.IOException
import java.util.concurrent.TimeoutException
import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.contract
import kotlinx.coroutines.TimeoutCancellationException

/**
 * What kind of problem a failure is. The UI chooses its message from this value only;
 * exception text is diagnostic detail for the log and may be reworded freely.
 */
enum class FailureKind {
    PERMISSION,
    AUDIO,
    UNSUPPORTED,
    NO_RESPONSE,
    BLUETOOTH,
    CONNECTION,
    PROTOCOL,
    REFRESH_REQUIRED,

    /** The earbuds refuse this while they sit in the case. */
    EARBUDS_IN_CASE,
}

/** A failure that states its own [kind]. */
interface ClassifiedFailure {
    val kind: FailureKind
}

/** An ordinary command failure with an explicit [kind]; behaves like `check`/`error`. */
class AppFailure(
    override val kind: FailureKind,
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause), ClassifiedFailure

/** A transport I/O failure with an explicit [kind]; callers still treat it as an [IOException]. */
class AppIoFailure(
    override val kind: FailureKind,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause), ClassifiedFailure

/** Throws an [AppFailure], like [error] with a kind. */
fun fail(kind: FailureKind, message: String, cause: Throwable? = null): Nothing =
    throw AppFailure(kind, message, cause)

/** Like [check], but the failure carries [kind]. */
@OptIn(ExperimentalContracts::class)
inline fun ensure(value: Boolean, kind: FailureKind, lazyMessage: () -> String) {
    contract { returns() implies value }
    if (!value) throw AppFailure(kind, lazyMessage())
}

/**
 * Marks a transport failure as a lost or refused Bluetooth link. Failures that already
 * carry a kind, and permission failures, are kept as they are.
 */
fun Throwable.asConnectionFailure(): Throwable =
    if (this is ClassifiedFailure || this is SecurityException) {
        this
    } else {
        AppIoFailure(FailureKind.CONNECTION, message ?: javaClass.simpleName, this)
    }

/**
 * The kind of this failure: an explicit [ClassifiedFailure] anywhere in the cause chain wins,
 * then well-known exception types, outermost first. Null means "no specific category".
 * A plain [IOException] has no category: it may come from a file as well as from Bluetooth,
 * so transports mark their own failures with [asConnectionFailure].
 */
fun Throwable.failureKind(): FailureKind? {
    val chain = generateSequence(this) { current -> current.cause?.takeIf { it !== current } }
        .take(MAX_CAUSE_DEPTH)
        .toList()
    chain.firstNotNullOfOrNull { (it as? ClassifiedFailure)?.kind }?.let { return it }
    return chain.firstNotNullOfOrNull(::systemFailureKind)
}

private fun systemFailureKind(error: Throwable): FailureKind? = when (error) {
    is SecurityException -> FailureKind.PERMISSION
    is TimeoutException, is TimeoutCancellationException -> FailureKind.NO_RESPONSE
    is UnsupportedOperationException -> FailureKind.UNSUPPORTED
    else -> null
}

private const val MAX_CAUSE_DEPTH = 16
