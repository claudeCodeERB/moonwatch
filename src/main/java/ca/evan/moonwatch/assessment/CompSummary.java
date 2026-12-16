package ca.evan.moonwatch.assessment;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

public record CompSummary(int count, BigDecimal median, BigDecimal mean, BigDecimal min, BigDecimal max, BigDecimal anchor) {

    public static final int SERIES_WEIGHT = 2;

    public static CompSummary of(List<BigDecimal> cadPrices, BigDecimal seriesMedian) {
        if (cadPrices.isEmpty()) {
            return new CompSummary(0, null, null, null, null, seriesMedian);
        }
        List<BigDecimal> sorted = cadPrices.stream().sorted().toList();
        BigDecimal median = median(sorted);
        BigDecimal mean = sorted.stream().reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(sorted.size()), 2, RoundingMode.HALF_UP);
        BigDecimal anchor = seriesMedian == null ? median
                : median.multiply(BigDecimal.valueOf(sorted.size())).add(seriesMedian.multiply(BigDecimal.valueOf(SERIES_WEIGHT)))
                .divide(BigDecimal.valueOf(sorted.size() + SERIES_WEIGHT), 2, RoundingMode.HALF_UP);
        return new CompSummary(sorted.size(), median, mean, sorted.getFirst(), sorted.getLast(), anchor);
    }

    public static BigDecimal median(List<BigDecimal> values) {
        if (values.isEmpty()) {
            return null;
        }
        List<BigDecimal> sorted = values.stream().sorted().toList();
        int middle = sorted.size() / 2;
        return sorted.size() % 2 == 1 ? sorted.get(middle).setScale(2, RoundingMode.HALF_UP)
                : sorted.get(middle - 1).add(sorted.get(middle)).divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
    }
}
