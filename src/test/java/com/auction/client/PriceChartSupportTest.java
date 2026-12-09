package com.auction.client;

import com.auction.client.ui.PriceChartSupport;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PriceChartSupportTest {

    @Test
    void formatsIntraDayOffsetsAsClockTimestamps() {
        LocalDateTime base = LocalDateTime.of(2026, 12, 9, 19, 59, 0);
        LocalDateTime secondBid = base.plusSeconds(50);

        double offset = PriceChartSupport.offsetSeconds(base, secondBid);
        assertEquals(50.0, offset, 0.001);
        assertEquals("19:59:00", PriceChartSupport.formatOffset(base, 0.0, false));
        assertEquals("19:59:50", PriceChartSupport.formatOffset(base, offset, false));
        assertEquals("20:01:00", PriceChartSupport.formatOffset(base, 120.0, false));
    }

    @Test
    void formatsMultiDayOffsetsWithDateAndTime() {
        LocalDateTime base = LocalDateTime.of(2026, 12, 9, 10, 0, 0);
        LocalDateTime nextDay = base.plusHours(26).plusMinutes(15);

        double offset = PriceChartSupport.offsetSeconds(base, nextDay);
        assertEquals("10/12 12:15", PriceChartSupport.formatOffset(base, offset, true));
    }
}
