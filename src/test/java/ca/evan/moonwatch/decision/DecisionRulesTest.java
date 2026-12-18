package ca.evan.moonwatch.decision;

import ca.evan.moonwatch.config.Workspace;
import ca.evan.moonwatch.cost.LandedCost;
import ca.evan.moonwatch.listing.ListingStatus;
import ca.evan.moonwatch.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class DecisionRulesTest {

    private static DecisionRules rules;

    @BeforeAll
    static void setUp() {
        rules = new DecisionRules(Workspace.at(Path.of(".")).appConfig().decision());
    }

    public static ObjectNode assessment(String verdict, String edition, int low, int high) {
        try {
            return (ObjectNode) Json.MAPPER.readTree("""
                    {"designs":[{"stevenson_number":61,"title_en":"Gojo Bridge Moon","match_confidence":"high"}],
                     "edition":{"assessment":"%s","publisher_margin":"present","evidence":["publisher seal"],"confidence":"high"},
                     "impression":{"quality":"strong","evidence":["fresh colours"],"confidence":"high"},
                     "condition":{"overall":"very_good","photo_quality":"sufficient","flags":[]},
                     "valuation":{"fair_hammer_low_cad":%d,"fair_hammer_high_cad":%d,"comps_used":[2],"reasoning":"comps"},
                     "verdict":"%s","confidence":"high","summary":"s","questions_for_seller":[],"translated_text":null}
                    """.formatted(edition, low, high, verdict));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static LandedCost landed(String total) {
        BigDecimal t = new BigDecimal(total);
        return new LandedCost(t, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, t, "test");
    }

    @Test
    void TC01_alertVerdictAtRatioAbove1_3_evaluate_firesStrongDeal() {
        DecisionRules.Evaluation evaluation = rules.evaluate(assessment("alert", "original_meiji", 1000, 1400), landed("800"), Set.of());

        assertEquals(ListingStatus.ALERTED, evaluation.decision());
        assertEquals("strong deal", evaluation.rule());
        assertEquals(new BigDecimal("1.500"), evaluation.dealRatio());
    }

    @Test
    void TC02_unownedDesignAtFairPrice_evaluate_staysWatched() {
        DecisionRules.Evaluation evaluation = rules.evaluate(assessment("alert", "original_meiji", 1000, 1200), landed("900"), Set.of(5));

        assertEquals(ListingStatus.WATCHED, evaluation.decision());
        assertEquals("below threshold", evaluation.rule());
    }

    @Test
    void TC03_ownedDesignAtStrongDealRatio_evaluate_staysWatched() {
        DecisionRules.Evaluation evaluation = rules.evaluate(assessment("alert", "original_meiji", 1000, 1400), landed("800"), Set.of(61));

        assertEquals(ListingStatus.WATCHED, evaluation.decision());
        assertEquals("owned design, below the owned bar", evaluation.rule());
    }

    @Test
    void TC04_strongRatioButReprint_evaluate_nearMissBecomesWatched() {
        DecisionRules.Evaluation evaluation = rules.evaluate(assessment("alert", "taisho_showa_reprint", 1000, 1400), landed("600"), Set.of());

        assertEquals(ListingStatus.WATCHED, evaluation.decision());
        assertEquals("near miss", evaluation.rule());
    }

    @Test
    void TC05_passVerdictWithoutPrice_evaluate_returnsPassed() {
        JsonNode pass = assessment("pass", "modern_reproduction", 50, 100);

        assertEquals(ListingStatus.PASSED, rules.evaluate(pass, null, Set.of()).decision());
    }

    @Test
    void TC06_ownedDesignAtTwiceFairValue_evaluate_firesExceptionalDeal() {
        DecisionRules.Evaluation evaluation = rules.evaluate(assessment("alert", "original_meiji", 1000, 1400), landed("600"), Set.of(61));

        assertEquals(ListingStatus.ALERTED, evaluation.decision());
        assertEquals("exceptional deal on an owned design", evaluation.rule());
    }

    @Test
    void TC07_publisherMarginAbsentOrHidden_adjustedFairMid_docksValueByConfiguredFactor() {
        ObjectNode absent = assessment("watch", "original_meiji", 1000, 1000);
        ((ObjectNode) absent.path("edition")).put("publisher_margin", "absent");
        ObjectNode hidden = assessment("watch", "original_meiji", 1000, 1000);
        ((ObjectNode) hidden.path("edition")).put("publisher_margin", "hidden");
        ObjectNode recordedBeforeTheField = assessment("watch", "original_meiji", 1000, 1000);
        ((ObjectNode) recordedBeforeTheField.path("edition")).remove("publisher_margin");

        assertEquals(new BigDecimal("500.00"), rules.adjustedFairMid(absent));
        assertEquals(new BigDecimal("700.00"), rules.adjustedFairMid(hidden));
        assertEquals(new BigDecimal("1000.00"), rules.adjustedFairMid(recordedBeforeTheField));
    }

    @Test
    void TC08_averageWeakOrMissingImpression_adjustedFairMid_scalesByImpressionFactor() {
        ObjectNode average = assessment("watch", "original_meiji", 1000, 1000);
        ((ObjectNode) average.path("impression")).put("quality", "average");
        ObjectNode weak = assessment("watch", "original_meiji", 1000, 1000);
        ((ObjectNode) weak.path("impression")).put("quality", "weak");
        ObjectNode recordedBeforeTheField = assessment("watch", "original_meiji", 1000, 1000);
        recordedBeforeTheField.remove("impression");

        assertEquals(new BigDecimal("800.00"), rules.adjustedFairMid(average));
        assertEquals(new BigDecimal("550.00"), rules.adjustedFairMid(weak));
        assertEquals(new BigDecimal("1000.00"), rules.adjustedFairMid(recordedBeforeTheField));
    }

    @Test
    void TC09_exceptionalImpressionAtHighOrMediumConfidence_adjustedFairMid_liftsOnlyWhenHighConfidence() {
        ObjectNode high = assessment("watch", "original_meiji", 1000, 1000);
        ((ObjectNode) high.path("impression")).put("quality", "exceptional");
        ObjectNode medium = high.deepCopy();
        ((ObjectNode) medium.path("impression")).put("confidence", "medium");

        assertEquals(new BigDecimal("1200.00"), rules.adjustedFairMid(high));
        assertEquals(new BigDecimal("1000.00"), rules.adjustedFairMid(medium));
    }

    @Test
    void TC10_trimmedFlagAtMediumOrLowConfidence_adjustedFairMid_docksByTrimmedFactor() throws Exception {
        ObjectNode medium = assessment("watch", "original_meiji", 1000, 1000);
        ((ObjectNode) medium.path("condition")).set("flags", Json.MAPPER.readTree("""
                [{"type":"trimmed","severity":"minor","evidence":"left margin cut","confidence":"low"},
                 {"type":"trimmed","severity":"moderate","evidence":"cartouche cut","confidence":"medium"}]"""));
        ObjectNode low = assessment("watch", "original_meiji", 1000, 1000);
        ((ObjectNode) low.path("condition")).set("flags", Json.MAPPER.readTree("""
                [{"type":"trimmed","severity":"minor","evidence":"margins look narrow","confidence":"low"}]"""));

        assertEquals(new BigDecimal("600.00"), rules.adjustedFairMid(medium));
        assertEquals(new BigDecimal("800.00"), rules.adjustedFairMid(low));
    }

    @Test
    void TC11_strongDealWithMarksAbsentHiddenOrFramed_evaluate_alertsOnlyTheFramedOne() {
        DecisionRules.Evaluation[] evaluations = new DecisionRules.Evaluation[3];
        String[] margins = {"absent", "hidden", "framed"};
        for (int i = 0; i < margins.length; i++) {
            ObjectNode assessment = assessment("alert", "original_meiji", 2000, 2000);
            ((ObjectNode) assessment.path("edition")).put("publisher_margin", margins[i]);
            evaluations[i] = rules.evaluate(assessment, landed("500"), Set.of());
        }

        assertEquals(ListingStatus.WATCHED, evaluations[0].decision());
        assertEquals("publisher's marks not visible", evaluations[0].rule());
        assertEquals(ListingStatus.WATCHED, evaluations[1].decision());
        assertEquals("publisher's marks not visible", evaluations[1].rule());
        assertEquals(ListingStatus.ALERTED, evaluations[2].decision());
        assertEquals(new BigDecimal("2.800"), evaluations[2].dealRatio());
    }
}
