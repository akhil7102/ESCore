package fun.endcore.escoins.util;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NumberFormatterTest {

    @BeforeEach
    void setup() {
        NumberFormatter.configure(",", 3);
    }

    @Test
    void testStandardFormatting() {
        assertEquals("0", NumberFormatter.format(0));
        assertEquals("500", NumberFormatter.format(500));
        assertEquals("1,000", NumberFormatter.format(1000));
        assertEquals("10,000", NumberFormatter.format(10000));
        assertEquals("1,000,000", NumberFormatter.format(1000000));
        assertEquals("1,234,567,890", NumberFormatter.format(1234567890L));
    }

    @Test
    void testLargeLongValues() {
        assertEquals("9,223,372,036,854,775,807", NumberFormatter.format(Long.MAX_VALUE));
    }

    @Test
    void testCustomSeparator() {
        NumberFormatter.configure(".", 3);
        assertEquals("1.000.000", NumberFormatter.format(1000000));

        NumberFormatter.configure(" ", 3);
        assertEquals("1 000 000", NumberFormatter.format(1000000));
    }

    @Test
    void testCompactCoinFormatting() {
        // Under 1000: plain numbers
        assertEquals("0", NumberFormatter.formatCoins(0));
        assertEquals("100", NumberFormatter.formatCoins(100));
        assertEquals("999", NumberFormatter.formatCoins(999));

        // Thousands with up to 2 decimals, no trailing zeros, no floating-point noise
        assertEquals("1k", NumberFormatter.formatCoins(1_000L));
        assertEquals("1k", NumberFormatter.formatCoins(1_001L));
        assertEquals("1k", NumberFormatter.formatCoins(1_009L));
        assertEquals("1.01k", NumberFormatter.formatCoins(1_010L));
        assertEquals("1.05k", NumberFormatter.formatCoins(1_050L));
        assertEquals("1.1k", NumberFormatter.formatCoins(1_100L));
        assertEquals("1.23k", NumberFormatter.formatCoins(1_234L));
        assertEquals("100k", NumberFormatter.formatCoins(100_000L));
        assertEquals("999.99k", NumberFormatter.formatCoins(999_999L));

        // Millions, Billions, Trillions, Quadrillions, Quintillions
        assertEquals("1m", NumberFormatter.formatCoins(1_000_000L));
        assertEquals("1.01m", NumberFormatter.formatCoins(1_010_000L));
        assertEquals("1.5m", NumberFormatter.formatCoins(1_500_000L));
        assertEquals("1b", NumberFormatter.formatCoins(1_000_000_000L));
        assertEquals("2.75b", NumberFormatter.formatCoins(2_750_000_000L));
        assertEquals("1t", NumberFormatter.formatCoins(1_000_000_000_000L));
        assertEquals("1q", NumberFormatter.formatCoins(1_000_000_000_000_000L));
        assertEquals("1qi", NumberFormatter.formatCoins(1_000_000_000_000_000_000L));
        assertEquals("9.22qi", NumberFormatter.formatCoins(Long.MAX_VALUE));

        // Negative values
        assertEquals("-100", NumberFormatter.formatCoins(-100L));
        assertEquals("-1k", NumberFormatter.formatCoins(-1_000L));
        assertEquals("-1.1k", NumberFormatter.formatCoins(-1_100L));
    }
}
