package ca.evan.moonwatch.assessment;

import ca.evan.moonwatch.assessment.ObservedComps.Observation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public record CompSummary(int count, int observed, BigDecimal median, BigDecimal mean, BigDecimal min, BigDecimal max,
                          BigDecimal liveAskCap, BigDecimal anchor) {

    public static final int SERIES_WEIGHT = 2;

    private record Point(BigDecimal cad, BigDecimal weight) {
    }

    public static CompSummary of(List<BigDecimal> cadPrices, BigDecimal seriesMedian) {
        return of(cadPrices, List.of(), seriesMedian);
    }

    public static CompSummary of(List<BigDecimal> cadPrices, List<Observation> observations, BigDecimal seriesMedian) {
        List<Point> points = new ArrayList<>();
        cadPrices.forEach(p -> points.add(new Point(p, BigDecimal.ONE)));
        observations.stream().filter(o -> !o.liveAsk() && o.weight().signum() > 0)
                .forEach(o -> points.add(new Point(o.normalizedCad(), o.weight())));
        List<BigDecimal> asks = observations.stream().filter(Observation::liveAsk).map(Observation::normalizedCad).sorted().toList();
        BigDecimal liveAskCap = asks.size() < 2 ? null : asks.get(1);
        int observed = points.size() - cadPrices.size();
        if (points.isEmpty()) {
            return new CompSummary(0, 0, null, null, null, null, liveAskCap, cap(seriesMedian, liveAskCap));
        }
        points.sort(Comparator.comparing(Point::cad));
        BigDecimal totalWeight = points.stream().map(Point::weight).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal median = weightedMedian(points, totalWeight);
        BigDecimal mean = points.stream().map(p -> p.cad().multiply(p.weight())).reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(totalWeight, 2, RoundingMode.HALF_UP);
        BigDecimal anchor = seriesMedian == null ? median
                : median.multiply(totalWeight).add(seriesMedian.multiply(BigDecimal.valueOf(SERIES_WEIGHT)))
                .divide(totalWeight.add(BigDecimal.valueOf(SERIES_WEIGHT)), 2, RoundingMode.HALF_UP);
        return new CompSummary(cadPrices.size(), observed, median, mean, points.getFirst().cad(), points.getLast().cad(),
                liveAskCap, cap(anchor, liveAskCap));
    }

    public static BigDecimal median(List<BigDecimal> values) {
        if (values.isEmpty()) {
            return null;
        }
        List<Point> points = values.stream().sorted().map(v -> new Point(v, BigDecimal.ONE)).toList();
        return weightedMedian(points, BigDecimal.valueOf(points.size()));
    }

    private static BigDecimal weightedMedian(List<Point> sorted, BigDecimal totalWeight) {
        BigDecimal half = totalWeight.divide(BigDecimal.valueOf(2));
        BigDecimal cumulative = BigDecimal.ZERO;
        for (int i = 0; i < sorted.size(); i++) {
            cumulative = cumulative.add(sorted.get(i).weight());
            int comparison = cumulative.compareTo(half);
            if (comparison == 0 && i + 1 < sorted.size()) {
                return sorted.get(i).cad().add(sorted.get(i + 1).cad()).divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
            }
            if (comparison >= 0) {
                return sorted.get(i).cad().setScale(2, RoundingMode.HALF_UP);
            }
        }
        return sorted.getLast().cad().setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal cap(BigDecimal anchor, BigDecimal liveAskCap) {
        if (anchor == null || liveAskCap == null) {
            return anchor;
        }
        return anchor.min(liveAskCap.setScale(2, RoundingMode.HALF_UP));
    }
}
