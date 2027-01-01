package com.clawchat.android.core.data.local

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId

class ServerInstantTest {
    private val seoul = ZoneId.of("Asia/Seoul")

    @Test
    fun `a day alone is due by its end here`() {
        assertEquals("2026-08-31T14:59:59Z", "2026-08-31".toServerInstant(seoul))
    }

    @Test
    fun `a bare time is this device's time`() {
        assertEquals("2026-08-31T14:59:00Z", "2026-08-31T23:59".toServerInstant(seoul))
    }

    @Test
    fun `an instant is left alone`() {
        assertEquals("2026-08-31T15:00:00Z", "2026-08-31T15:00:00Z".toServerInstant(seoul))
        assertEquals("2026-08-31T09:00+09:00", "2026-08-31T09:00+09:00".toServerInstant(seoul))
    }
}
