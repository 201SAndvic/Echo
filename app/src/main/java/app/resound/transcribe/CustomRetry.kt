package app.resound.transcribe

/** maxRetries 不含首次请求，-1 表示不限次数。 */
data class CustomRetry(val minutes: Int = 5, val maxRetries: Int = 4) {
    init {
        require(minutes in 1..1440 && maxRetries in -1..999)
    }

    val attemptLimit get() = if (maxRetries == -1) Int.MAX_VALUE else maxRetries + 1
    fun deadline(now: Long) = now + minutes * 60_000L

    fun next(error: AsrError, attempts: Int, now: Long): Long? {
        if (attempts >= attemptLimit || maxRetries == 0) return null
        if (!error.retryable && error != AsrError.Protocol) return null
        return deadline(now)
    }
}
