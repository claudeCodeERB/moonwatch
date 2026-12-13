package ca.evan.moonwatch.config;

import java.math.BigDecimal;
import java.util.Map;

public record SourceConfig(
        String code,
        String name,
        String adapter,
        int tier,
        Cadence cadence,
        boolean enabled,
        String country,
        String currency,
        BigDecimal buyersPremiumPct,
        String note,
        Map<String, String> settings) {

    public SourceConfig {
        settings = settings == null ? Map.of() : Map.copyOf(settings);
        buyersPremiumPct = buyersPremiumPct == null ? BigDecimal.ZERO : buyersPremiumPct;
        cadence = cadence == null ? Cadence.EVERY_RUN : cadence;
    }

    public String setting(String key) {
        String value = settings.get(key);
        if (value == null) {
            throw new IllegalStateException("Source " + code + " needs setting '" + key + "'");
        }
        return value;
    }

    public String setting(String key, String fallback) {
        return settings.getOrDefault(key, fallback);
    }

    public enum Cadence {
        EVERY_RUN,
        DAILY,
        WEEKLY;

        public long hours() {
            return switch (this) {
                case EVERY_RUN -> 0;
                case DAILY -> 20;
                case WEEKLY -> 160;
            };
        }
    }
}
