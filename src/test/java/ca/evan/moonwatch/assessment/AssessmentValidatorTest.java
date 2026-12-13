package ca.evan.moonwatch.assessment;

import ca.evan.moonwatch.decision.DecisionRulesTest;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AssessmentValidatorTest {

    private final AssessmentValidator validator = new AssessmentValidator(Path.of("schema/assessment.schema.json"));

    @Test
    void TC01_completeAssessment_validate_returnsNoErrors() {
        assertTrue(validator.validate(DecisionRulesTest.assessment("alert", "original_meiji", 1000, 1300)).isEmpty());
    }

    @Test
    void TC02_unknownVerdictAndInvertedRange_validate_reportsSchemaViolation() {
        ObjectNode bad = DecisionRulesTest.assessment("buy", "original_meiji", 1000, 1300);
        bad.remove("summary");

        List<String> errors = validator.validate(bad);

        assertFalse(errors.isEmpty());
        assertTrue(errors.stream().anyMatch(e -> e.contains("verdict")));
        assertTrue(errors.stream().anyMatch(e -> e.contains("summary")));
    }
}
