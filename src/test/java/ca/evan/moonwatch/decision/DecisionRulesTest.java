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
                     "edition":{"assessment":"%s","evidence":["publisher seal"],"confidence":"high"},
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
    void TC02_unownedDesignAtFairPrice_evaluate_firesMissingDesign() {
        DecisionRules.Evaluation evaluation = rules.evaluate(assessment("watch", "later_meiji_printing", 1000, 1200), landed("1050"), Set.of(5));

        assertEquals(ListingStatus.ALERTED, evaluation.decision());
        assertEquals("missing design", evaluation.rule());
    }

    @Test
    void TC03_emptyCollection_evaluate_doesNotTreatEveryDesignAsMissing() {
        DecisionRules.Evaluation evaluation = rules.evaluate(assessment("watch", "original_meiji", 1000, 1200), landed("1050"), Set.of());

        assertEquals(ListingStatus.WATCHED, evaluation.decision());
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
}
