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

    @Test
    void TC04_observedPricesAndLiveAsks_of_weightsObservationsAndCapsAnchorAtSecondLowestAsk() {
        List<BigDecimal> comps = List.of(new BigDecimal("1000"), new BigDecimal("3000"));
        ObservedComps.Observation sold = observation(ObservedComps.DEALER_SOLD, "2000", "0.75");
        ObservedComps.Observation cheapest = observation(ObservedComps.LIVE_ASK, "900", "0");
        ObservedComps.Observation second = observation(ObservedComps.LIVE_ASK, "1500", "0");

        CompSummary uncapped = CompSummary.of(comps, List.of(sold, cheapest), SERIES);
        CompSummary capped = CompSummary.of(comps, List.of(sold, second, cheapest), SERIES);

        assertEquals(1, uncapped.observed());
        assertEquals(new BigDecimal("2000.00"), uncapped.median());
        assertEquals(new BigDecimal("1915.79"), uncapped.anchor());
        assertEquals(null, uncapped.liveAskCap());
        assertEquals(new BigDecimal("1500"), capped.liveAskCap());
        assertEquals(new BigDecimal("1500.00"), capped.anchor());
    }

    private static ObservedComps.Observation observation(String kind, String normalized, String weight) {
        return new ObservedComps.Observation("x", "x", 26, kind, "test", null, null, new BigDecimal(normalized), "",
                BigDecimal.ONE, new BigDecimal(normalized), new BigDecimal(weight));
    }
}
