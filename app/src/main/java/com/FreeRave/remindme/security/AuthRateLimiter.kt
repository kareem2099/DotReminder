package com.FreeRave.remindme.security

import android.content.Context
import android.content.SharedPreferences
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthException
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min

internal fun AuthRateLimiter.recordAuthFailure(
    action: RateLimitAction,
    error: Exception,
    passwordAttempt: Boolean
): Boolean = recordAuthFailure(
    action,
    passwordAttempt,
    firebaseErrorCode = (error as? FirebaseAuthException)?.errorCode,
    throttledByFirebase = error is FirebaseTooManyRequestsException
)

internal fun AuthRateLimiter.recordAuthFailure(
    action: RateLimitAction,
    passwordAttempt: Boolean,
    firebaseErrorCode: String?,
    throttledByFirebase: Boolean = false
): Boolean = when {
    throttledByFirebase -> recordServerRateLimit(action) > 0L
    !passwordAttempt -> false
    firebaseErrorCode in rejectedPasswordCodes -> recordFailure(action) > 0L
    action == RateLimitAction.LOGIN && firebaseErrorCode == "ERROR_USER_NOT_FOUND" -> recordFailure(action) > 0L
    else -> false
}

private val rejectedPasswordCodes = setOf(
    "ERROR_WRONG_PASSWORD",
    "ERROR_INVALID_CREDENTIAL",
    "ERROR_INVALID_LOGIN_CREDENTIALS"
)

private const val DAY_MILLIS = 24L * 60L * 60L * 1_000L
private const val FUTURE_SKEW_TOLERANCE_MILLIS = 60_000L

enum class RateLimitAction(
    val key: String,
    val minIntervalMillis: Long,
    val windowMillis: Long,
    val maxInWindow: Int,
    val dailyLimit: Int,
    val baseLockoutMillis: Long,
    val maxLockoutMillis: Long,
    val failureBackoffOnly: Boolean = false
) {
    /** Throttle new account creation per device alongside Firebase Sign-up quota. */
    SIGN_UP(
        key = "sign_up",
        minIntervalMillis = 5_000L,
        windowMillis = 60L * 60_000L,
        maxInWindow = 5,
        dailyLimit = 10,
        baseLockoutMillis = 15L * 60_000L,
        maxLockoutMillis = 60L * 60_000L
    ),
    PASSWORD_RESET(
        key = "password_reset",
        minIntervalMillis = 60_000L,
        windowMillis = 60L * 60_000L,
        maxInWindow = 3,
        dailyLimit = 6,
        baseLockoutMillis = 15L * 60_000L,
        maxLockoutMillis = 60L * 60_000L
    ),
    EMAIL_VERIFICATION(
        key = "email_verification",
        minIntervalMillis = 60_000L,
        windowMillis = 60L * 60_000L,
        maxInWindow = 5,
        dailyLimit = 10,
        baseLockoutMillis = 15L * 60_000L,
        maxLockoutMillis = 60L * 60_000L
    ),
    LOGIN(
        key = "login",
        minIntervalMillis = 0L,
        windowMillis = 5L * 60_000L,
        maxInWindow = 5,
        dailyLimit = 30,
        baseLockoutMillis = 30_000L,
        maxLockoutMillis = 15L * 60_000L,
        failureBackoffOnly = true
    ),
    MFA_VERIFY(
        key = "mfa_verify",
        minIntervalMillis = 0L,
        windowMillis = 5L * 60_000L,
        maxInWindow = 5,
        dailyLimit = 25,
        baseLockoutMillis = 30_000L,
        maxLockoutMillis = 15L * 60_000L,
        failureBackoffOnly = true
    ),
    PASSWORD_CHANGE(
        key = "password_change",
        minIntervalMillis = 0L,
        windowMillis = 10L * 60_000L,
        maxInWindow = 5,
        dailyLimit = 15,
        baseLockoutMillis = 2L * 60_000L,
        maxLockoutMillis = 15L * 60_000L,
        failureBackoffOnly = true
    ),
    AI_REQUEST(
        key = "ai_request",
        minIntervalMillis = 2_000L,
        windowMillis = 5L * 60_000L,
        maxInWindow = 15,
        dailyLimit = 100,
        baseLockoutMillis = 30_000L,
        maxLockoutMillis = 5L * 60_000L
    )
}

internal interface RateLimitStore {
    fun readTimestamps(key: String): List<Long>
    fun writeTimestamps(key: String, timestamps: List<Long>)
    fun readLockoutUntil(key: String): Long
    fun writeLockoutUntil(key: String, untilMillis: Long)
    fun readStrikes(key: String): Int
    fun writeStrikes(key: String, strikes: Int)
    fun clear(key: String)
}

internal class SharedPrefsRateLimitStore(private val prefs: SharedPreferences) : RateLimitStore {
    override fun readTimestamps(key: String): List<Long> =
        prefs.getString("${key}_ts", null)
            ?.split(',')
            ?.mapNotNull { it.toLongOrNull() }
            ?: emptyList()

    override fun writeTimestamps(key: String, timestamps: List<Long>) {
        prefs.edit().putString("${key}_ts", timestamps.joinToString(",")).apply()
    }

    override fun readLockoutUntil(key: String): Long = prefs.getLong("${key}_lock", 0L)

    override fun writeLockoutUntil(key: String, untilMillis: Long) {
        prefs.edit().putLong("${key}_lock", untilMillis).apply()
    }

    override fun readStrikes(key: String): Int = prefs.getInt("${key}_strikes", 0)

    override fun writeStrikes(key: String, strikes: Int) {
        prefs.edit().putInt("${key}_strikes", strikes).apply()
    }

    override fun clear(key: String) {
        prefs.edit()
            .remove("${key}_ts")
            .remove("${key}_lock")
            .remove("${key}_strikes")
            .apply()
    }
}

internal class InMemoryRateLimitStore : RateLimitStore {
    private val timestamps = mutableMapOf<String, List<Long>>()
    private val lockouts = mutableMapOf<String, Long>()
    private val strikes = mutableMapOf<String, Int>()
    override fun readTimestamps(key: String) = timestamps[key].orEmpty()
    override fun writeTimestamps(key: String, timestamps: List<Long>) { this.timestamps[key] = timestamps }
    override fun readLockoutUntil(key: String) = lockouts[key] ?: 0L
    override fun writeLockoutUntil(key: String, untilMillis: Long) { lockouts[key] = untilMillis }
    override fun readStrikes(key: String) = strikes[key] ?: 0
    override fun writeStrikes(key: String, strikes: Int) { this.strikes[key] = strikes }
    override fun clear(key: String) { timestamps.remove(key); lockouts.remove(key); strikes.remove(key) }
}

/**
 * Persistent per-device sliding-window and progressive-backoff rate limiter for billable and
 * security-sensitive actions. This complements (never replaces) server-side quotas and App Check.
 */
@Singleton
class AuthRateLimiter internal constructor(
    private val store: RateLimitStore,
    private val clockMillis: () -> Long
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        store = SharedPrefsRateLimitStore(
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        ),
        clockMillis = System::currentTimeMillis
    )

    private val lock = Any()

    /** Returns 0 if the action is allowed right now, or positive milliseconds remaining to wait. */
    fun remainingWaitMillis(action: RateLimitAction): Long = synchronized(lock) {
        val now = clockMillis()
        computeWaitLocked(action, now)
    }

    /**
     * Atomically checks and consumes one attempt for send-style actions (SMS, reset, verification, AI).
     * Returns 0 if allowed and consumed, or positive milliseconds remaining if throttled.
     */
    fun tryConsume(action: RateLimitAction): Long = synchronized(lock) {
        val now = clockMillis()
        val wait = computeWaitLocked(action, now)
        if (wait > 0L) return wait

        val pruned = prunedTimestampsLocked(action, now)
        val updated = (pruned + now).takeLast(action.dailyLimit)
        store.writeTimestamps(action.key, updated)
        0L
    }

    /**
     * Records a completed attempt without blocking beforehand (e.g. after a verification email succeeds),
     * while enforcing subsequent cooldowns and window caps.
     */
    fun recordAttempt(action: RateLimitAction) = synchronized(lock) {
        val now = clockMillis()
        val pruned = prunedTimestampsLocked(action, now)
        val updated = (pruned + now).takeLast(action.dailyLimit)
        store.writeTimestamps(action.key, updated)
    }

    /**
     * Records a failed attempt for brute-force-protected actions (login, MFA, password change).
     * Returns the newly active lockout duration in milliseconds (0 if not yet locked out).
     */
    fun recordFailure(action: RateLimitAction): Long = synchronized(lock) {
        val now = clockMillis()
        val pruned = prunedTimestampsLocked(action, now)
        val updated = (pruned + now).takeLast(action.dailyLimit)
        store.writeTimestamps(action.key, updated)

        val inWindow = updated.count { now - it < action.windowMillis }
        if (inWindow >= action.maxInWindow || updated.size >= action.dailyLimit) {
            val strikes = store.readStrikes(action.key)
            val backoff = progressiveLockout(action, strikes)
            store.writeStrikes(action.key, strikes + 1)
            val until = max(store.readLockoutUntil(action.key), now + backoff)
            store.writeLockoutUntil(action.key, until)
            return max(0L, until - now)
        }
        0L
    }

    /** Applies a persistent progressive cooldown when the backend reports rate-limiting or quota exhaustion. */
    fun recordServerRateLimit(action: RateLimitAction, minimumWaitMillis: Long = action.baseLockoutMillis): Long = synchronized(lock) {
        val now = clockMillis()
        val strikes = store.readStrikes(action.key)
        val backoff = max(minimumWaitMillis, progressiveLockout(action, strikes))
        store.writeStrikes(action.key, strikes + 1)
        val until = max(store.readLockoutUntil(action.key), now + backoff)
        store.writeLockoutUntil(action.key, until)
        max(0L, until - now)
    }

    /** Clears failure counters and lockouts after a verified success. */
    fun reset(action: RateLimitAction) = synchronized(lock) {
        store.clear(action.key)
    }

    private fun computeWaitLocked(action: RateLimitAction, now: Long): Long {
        val rawLockout = store.readLockoutUntil(action.key)
        val maxReasonableLockout = now + max(action.maxLockoutMillis, DAY_MILLIS) + FUTURE_SKEW_TOLERANCE_MILLIS
        val effectiveLockout = min(rawLockout, maxReasonableLockout)
        if (effectiveLockout != rawLockout) store.writeLockoutUntil(action.key, effectiveLockout)
        var wait = max(0L, effectiveLockout - now)

        val recent = prunedTimestampsLocked(action, now)
        if (recent.isNotEmpty()) {
            if (action.minIntervalMillis > 0L) {
                val sinceLast = now - recent.last()
                if (sinceLast < action.minIntervalMillis) {
                    wait = max(wait, action.minIntervalMillis - sinceLast)
                }
            }
            if (!action.failureBackoffOnly) {
                val windowEntries = recent.filter { now - it < action.windowMillis }
                if (windowEntries.size >= action.maxInWindow) {
                    val windowWait = action.windowMillis - (now - windowEntries.first())
                    wait = max(wait, windowWait)
                }
            }
            if (recent.size >= action.dailyLimit) {
                val dailyWait = DAY_MILLIS - (now - recent.first())
                wait = max(wait, dailyWait)
            }
        }
        return wait
    }

    private fun prunedTimestampsLocked(action: RateLimitAction, now: Long): List<Long> {
        val retention = max(action.windowMillis, DAY_MILLIS)
        val raw = store.readTimestamps(action.key)
        // If the device clock moved backwards, clamp future timestamps to `now` so limits cannot be bypassed.
        val normalized = raw
            .map { ts -> if (ts > now + FUTURE_SKEW_TOLERANCE_MILLIS) now else ts }
            .filter { ts -> now - ts < retention }
            .sorted()
        if (normalized != raw) store.writeTimestamps(action.key, normalized)
        return normalized
    }

    private fun progressiveLockout(action: RateLimitAction, strikes: Int): Long {
        val shift = strikes.coerceIn(0, 4)
        val scaled = action.baseLockoutMillis shl shift
        return scaled.coerceAtMost(action.maxLockoutMillis)
    }

    companion object {
        internal const val PREFS_NAME = "auth_rate_limits"
    }
}
