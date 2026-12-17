package ca.evan.moonwatch.config;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

public record AppConfig(
        @JsonProperty("notify") Notify notification,
        List<String> searchTerms,
        List<String> relevanceTerms,
        List<String> noiseTerms,
        Filter filter,
        Cost cost,
        Analysis analysis,
        Decision decision,
        Digest digest,
        Fetch fetch,
        Comps comps,
        String zone) {

    public record Notify(String to, String subjectPrefix) {
    }

    public record Filter(BigDecimal maxPriceCad, int dhashMaxDistance, int expireAfterDays,
                         BigDecimal reassessDropPct) {
    }

    public record Cost(BigDecimal hstPct, BigDecimal dutyPct, Map<String, BigDecimal> shippingCad) {

        public BigDecimal shippingFor(String country) {
            BigDecimal value = country == null ? null : shippingCad.get(country);
            return value != null ? value : shippingCad.getOrDefault("default", BigDecimal.ZERO);
        }
    }

    public record Analysis(int maxPerRun, int maxPerDay, int maxImages, int promptVersion, int imageLongEdge,
                           int prescreenMinComps) {
    }

    public record Decision(BigDecimal alertRatio, BigDecimal ownedAlertRatio,
                           Map<String, BigDecimal> conditionFactors, Map<String, BigDecimal> publisherMarginFactors,
                           Map<String, BigDecimal> impressionFactors, Map<String, BigDecimal> trimmedFactors) {

        public Decision {
            publisherMarginFactors = publisherMarginFactors == null ? Map.of() : Map.copyOf(publisherMarginFactors);
            impressionFactors = impressionFactors == null ? Map.of() : Map.copyOf(impressionFactors);
            trimmedFactors = trimmedFactors == null ? Map.of() : Map.copyOf(trimmedFactors);
        }
    }

    public record Comps(Map<String, BigDecimal> observedWeights, BigDecimal minQualityFactor) {

        public Comps {
            observedWeights = observedWeights == null ? Map.of() : Map.copyOf(observedWeights);
            minQualityFactor = minQualityFactor == null ? BigDecimal.ZERO : minQualityFactor;
        }
    }

    public Comps compsOrDefault() {
        return comps == null ? new Comps(null, null) : comps;
    }

    public record Digest(boolean enabled, DayOfWeek day, LocalTime after) {
    }

    public record Fetch(String userAgent, long minDelayMillis, int timeoutSeconds) {
    }

    public ZoneId zoneId() {
        return ZoneId.of(zone);
    }

    public boolean notifyConfigured() {
        return notification != null && notification.to() != null && notification.to().contains("@");
    }
}
