package com.savsir.skylayer

import com.savsir.skylayer.domain.model.DataFreshness
import com.savsir.skylayer.domain.model.Freshness
import com.savsir.skylayer.domain.model.SyncInterval
import org.junit.Assert.assertEquals
import org.junit.Test

class DataFreshnessTest {
    private val hour = 3_600_000L

    @Test fun `no data`() =
        assertEquals(DataFreshness.NONE, Freshness.of(0L, 10 * hour, SyncInterval.ONE_HOUR, true))

    @Test fun `fresh within three missed syncs`() =
        assertEquals(DataFreshness.FRESH, Freshness.of(hour, 3 * hour, SyncInterval.ONE_HOUR, true))

    @Test fun `stale after three missed syncs`() =
        assertEquals(DataFreshness.STALE, Freshness.of(hour, 4 * hour + 1, SyncInterval.ONE_HOUR, true))

    @Test fun `offline wins over stale`() =
        assertEquals(DataFreshness.OFFLINE, Freshness.of(hour, 10 * hour, SyncInterval.ONE_HOUR, false))

    @Test fun `offline with no data is none`() =
        assertEquals(DataFreshness.NONE, Freshness.of(0L, hour, SyncInterval.ONE_HOUR, false))
}
