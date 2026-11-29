package com.savsir.skylayer.domain.model

enum class DataFreshness { NONE, FRESH, STALE, OFFLINE }

object Freshness {
    /** Weather older than this many sync intervals counts as outdated. */
    const val STALE_AFTER_MISSED_SYNCS = 3

    fun of(
        updatedAtMillis: Long,
        nowMillis: Long,
        syncInterval: SyncInterval,
        isOnline: Boolean
    ): DataFreshness = when {
        // Never fetched: the stored values are only placeholders
        updatedAtMillis <= 0L -> DataFreshness.NONE
        !isOnline -> DataFreshness.OFFLINE
        nowMillis - updatedAtMillis > syncInterval.minutes * STALE_AFTER_MISSED_SYNCS * 60_000L ->
            DataFreshness.STALE
        else -> DataFreshness.FRESH
    }
}
