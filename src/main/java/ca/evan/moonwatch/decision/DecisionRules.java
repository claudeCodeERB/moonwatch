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
        if (verdict.equals("alert") && trustworthy && qualifying && ratio.compareTo(config.alertRatio()) >= 0) {
            return new Evaluation(ratio, fairMid, ListingStatus.ALERTED, "strong deal");
        }
        boolean missingDesign = !owned.isEmpty() && hasUnownedDesign(assessment, owned);
        if (missingDesign && trustworthy && qualifying && !verdict.equals("pass")
                && ratio.compareTo(config.missingDesignRatio()) >= 0) {
            return new Evaluation(ratio, fairMid, ListingStatus.ALERTED, "missing design");
        }
        return new Evaluation(ratio, fairMid, fallback, ratio.compareTo(config.alertRatio()) >= 0 ? "near miss" : "below threshold");
    }

    BigDecimal adjustedFairMid(JsonNode assessment) {
        JsonNode valuation = assessment.path("valuation");
        BigDecimal mid = valuation.path("fair_hammer_low_cad").decimalValue()
                .add(valuation.path("fair_hammer_high_cad").decimalValue())
                .divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
        String overall = assessment.path("condition").path("overall").asText("unknown");
        BigDecimal factor = config.conditionFactors().getOrDefault(overall, BigDecimal.ONE);
        return mid.multiply(factor).setScale(2, RoundingMode.HALF_UP);
    }

    private static boolean hasUnownedDesign(JsonNode assessment, Set<Integer> owned) {
        for (JsonNode design : assessment.path("designs")) {
            JsonNode number = design.path("stevenson_number");
            if (number.isInt() && !owned.contains(number.asInt()) && !design.path("match_confidence").asText().equals("low")) {
                return true;
            }
        }
        return false;
    }

    public record Evaluation(BigDecimal dealRatio, BigDecimal fairMidAdjustedCad, ListingStatus decision, String rule) {
    }
}
