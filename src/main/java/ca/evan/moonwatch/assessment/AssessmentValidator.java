package ca.evan.moonwatch.assessment;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class AssessmentValidator {

    private final JsonSchema schema;

    public AssessmentValidator(Path schemaFile) {
        try (InputStream in = Files.newInputStream(schemaFile)) {
            this.schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(in);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read schema " + schemaFile, e);
        }
    }

    public List<String> validate(JsonNode assessment) {
        List<String> errors = new ArrayList<>();
        for (ValidationMessage message : schema.validate(assessment)) {
            errors.add(message.getMessage());
        }
        if (errors.isEmpty()) {
            double low = assessment.path("valuation").path("fair_hammer_low_cad").asDouble();
            double high = assessment.path("valuation").path("fair_hammer_high_cad").asDouble();
            if (low > high) {
                errors.add("$.valuation: fair_hammer_low_cad is above fair_hammer_high_cad");
            }
        }
        return errors.stream().sorted().toList();
    }
}
