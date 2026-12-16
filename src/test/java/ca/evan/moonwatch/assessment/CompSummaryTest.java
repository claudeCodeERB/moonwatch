package ca.evan.moonwatch.assessment;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class CompSummaryTest {

    private static final BigDecimal SERIES = new BigDecimal("1800");

    @Test
    void TC01_singleHighComp_of_pullsAnchorTowardSeriesBaseline() {
        CompSummary summary = CompSummary.of(List.of(new BigDecimal("6900")), SERIES);

        assertEquals(new BigDecimal("6900.00"), summary.median());
        assertEquals(new BigDecimal("3500.00"), summary.anchor());
    }

    @Test
    void TC02_fourComps_of_reportsMedianMeanRangeAndLighterBlend() {
        CompSummary summary = CompSummary.of(List.of(new BigDecimal("3000"), new BigDecimal("1000"),
                new BigDecimal("1400"), new BigDecimal("2200")), SERIES);

        assertEquals(4, summary.count());
        assertEquals(new BigDecimal("1800.00"), summary.median());
        assertEquals(new BigDecimal("1900.00"), summary.mean());
        assertEquals(new BigDecimal("1000"), summary.min());
        assertEquals(new BigDecimal("3000"), summary.max());
        assertEquals(new BigDecimal("1800.00"), summary.anchor());
    }

    @Test
    void TC03_noComps_of_fallsBackToSeriesBaseline() {
        CompSummary summary = CompSummary.of(List.of(), SERIES);

        assertEquals(0, summary.count());
        assertEquals(SERIES, summary.anchor());
    }
}
