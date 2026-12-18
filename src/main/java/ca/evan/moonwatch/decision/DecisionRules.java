package ca.evan.moonwatch.decision;

import ca.evan.moonwatch.config.AppConfig;
import ca.evan.moonwatch.cost.LandedCost;
import ca.evan.moonwatch.listing.ListingStatus;
import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Set;

public class DecisionRules {

    private static final Set<String> QUALIFYING_EDITIONS = Set.of("original_meiji", "later_meiji_printing");
    private static final Set<String> MARKS_CONFIRMABLE = Set.of("present", "framed");

    private final AppConfig.Decision config;

    public DecisionRules(AppConfig.Decision config) {
        this.config = config;
    }

    public Evaluation evaluate(JsonNode assessment, LandedCost cost, Set<Integer> owned) {
        String verdict = assessment.path("verdict").asText();
        String confidence = assessment.path("confidence").asText();
        String edition = assessment.path("edition").path("assessment").asText();
        String photos = assessment.path("condition").path("photo_quality").asText();
        BigDecimal fairMid = adjustedFairMid(assessment);
        BigDecimal ratio = cost == null || cost.totalCad().signum() == 0 ? null
                : fairMid.divide(cost.totalCad(), 3, RoundingMode.HALF_UP);
        ListingStatus fallback = verdict.equals("pass") ? ListingStatus.PASSED : ListingStatus.WATCHED;
        if (ratio == null) {
            return new Evaluation(null, fairMid, fallback, "no price yet");
        }
        boolean qualifying = QUALIFYING_EDITIONS.contains(edition);
        boolean trustworthy = !confidence.equals("low") && !photos.equals("insufficient");
        boolean alreadyOwned = ownsEveryDesign(assessment, owned);
        BigDecimal bar = alertBar(assessment, owned);
        boolean clearsBar = ratio.compareTo(bar) >= 0;
        if (verdict.equals("alert") && trustworthy && qualifying && clearsBar && marksConfirmable(assessment)) {
            return new Evaluation(ratio, fairMid, ListingStatus.ALERTED, alreadyOwned ? "exceptional deal on an owned design" : "strong deal");
        }
        String rule = clearsBar && !marksConfirmable(assessment) ? "publisher's marks not visible"
                : clearsBar ? "near miss" : alreadyOwned ? "owned design, below the owned bar" : "below threshold";
        return new Evaluation(ratio, fairMid, fallback, rule);
    }

    public BigDecimal alertBar(JsonNode assessment, Set<Integer> owned) {
        return ownsEveryDesign(assessment, owned) ? config.ownedAlertRatio() : config.alertRatio();
    }

    public BigDecimal adjustedFairMid(JsonNode assessment) {
        JsonNode valuation = assessment.path("valuation");
        BigDecimal mid = valuation.path("fair_hammer_low_cad").decimalValue()
                .add(valuation.path("fair_hammer_high_cad").decimalValue())
                .divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
        return mid.multiply(qualityFactor(assessment)).setScale(2, RoundingMode.HALF_UP);
    }

    public BigDecimal qualityFactor(JsonNode assessment) {
        String overall = assessment.path("condition").path("overall").asText("unknown");
        BigDecimal factor = config.conditionFactors().getOrDefault(overall, BigDecimal.ONE);
        String margin = assessment.path("edition").path("publisher_margin").asText("present");
        BigDecimal marginFactor = config.publisherMarginFactors().getOrDefault(margin, BigDecimal.ONE);
        BigDecimal impressionFactor = config.impressionFactors().getOrDefault(impression(assessment), BigDecimal.ONE);
        return factor.multiply(marginFactor).multiply(impressionFactor).multiply(trimmedFactor(assessment));
    }

    public static String impression(JsonNode assessment) {
        String impression = assessment.path("impression").path("quality").asText("strong");
        if (impression.equals("exceptional") && !assessment.path("impression").path("confidence").asText().equals("high")) {
            return "strong";
        }
        return impression;
    }

    public static boolean marksConfirmable(JsonNode assessment) {
        return MARKS_CONFIRMABLE.contains(assessment.path("edition").path("publisher_margin").asText("present"));
    }

    public static boolean framed(JsonNode assessment) {
        return assessment.path("edition").path("publisher_margin").asText().equals("framed");
    }

    public static boolean qualifyingEdition(JsonNode assessment) {
        return QUALIFYING_EDITIONS.contains(assessment.path("edition").path("assessment").asText());
    }

    public BigDecimal trimmedFactor(JsonNode assessment) {
        BigDecimal lowest = BigDecimal.ONE;
        for (JsonNode flag : assessment.path("condition").path("flags")) {
            if (flag.path("type").asText().equals("trimmed")) {
                BigDecimal factor = config.trimmedFactors().getOrDefault(flag.path("confidence").asText(), BigDecimal.ONE);
                lowest = lowest.min(factor);
            }
        }
        return lowest;
    }

    private static boolean ownsEveryDesign(JsonNode assessment, Set<Integer> owned) {
        JsonNode designs = assessment.path("designs");
        if (owned.isEmpty() || designs.isEmpty()) {
            return false;
        }
        for (JsonNode design : designs) {
            JsonNode number = design.path("stevenson_number");
            if (!number.isInt() || !owned.contains(number.asInt()) || design.path("match_confidence").asText().equals("low")) {
                return false;
            }
        }
        return true;
    }

    public record Evaluation(BigDecimal dealRatio, BigDecimal fairMidAdjustedCad, ListingStatus decision, String rule) {
    }
}
