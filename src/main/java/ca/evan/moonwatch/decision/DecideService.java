package ca.evan.moonwatch.decision;

import ca.evan.moonwatch.assessment.AssessmentValidator;
import ca.evan.moonwatch.assessment.CandidateFolders;
import ca.evan.moonwatch.assessment.Preparer;
import ca.evan.moonwatch.cli.Toolkit;
import ca.evan.moonwatch.config.SourceConfig;
import ca.evan.moonwatch.cost.LandedCost;
import ca.evan.moonwatch.listing.JsonlStore;
import ca.evan.moonwatch.listing.Listing;
import ca.evan.moonwatch.listing.ListingStatus;
import ca.evan.moonwatch.listing.RunState;
import ca.evan.moonwatch.notify.AlertRenderer;
import ca.evan.moonwatch.notify.Outbox;
import ca.evan.moonwatch.notify.OutboxEmail;
import ca.evan.moonwatch.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.net.URLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class DecideService {

    private final Toolkit toolkit;
    private final DecisionRules rules;
    private final AlertRenderer renderer;
    private final JsonlStore<JsonNode> assessments;

    public DecideService(Toolkit toolkit) {
        this.toolkit = toolkit;
        this.rules = new DecisionRules(toolkit.config().decision());
        this.renderer = new AlertRenderer(toolkit.config().notification().to(), toolkit.config().notification().subjectPrefix(),
                toolkit.config().zoneId());
        this.assessments = new JsonlStore<>(toolkit.workspace().data("assessments.jsonl"), JsonNode.class);
    }

    public Result decide() {
        Result result = new Result();
        Instant now = toolkit.now();
        AssessmentValidator validator = new AssessmentValidator(toolkit.workspace().schema("assessment.schema.json"));
        Map<String, Listing> byId = new LinkedHashMap<>();
        toolkit.listings().forEach(l -> byId.put(l.id(), l));
        List<JsonNode> newRecords = new ArrayList<>();
        for (Path folder : CandidateFolders.list(toolkit.workspace().work("candidates"))) {
            Path assessmentFile = folder.resolve("assessment.json");
            if (Files.exists(folder.resolve("decision.json"))) {
                continue;
            }
            Listing listing = byId.get(listingId(folder));
            if (listing == null) {
                continue;
            }
            if (!Files.exists(assessmentFile)) {
                result.lines.add("not assessed yet: " + listing.id());
                continue;
            }
            JsonNode assessment = read(assessmentFile);
            List<String> errors = assessment == null ? List.of("assessment.json is not valid JSON") : validator.validate(assessment);
            if (!errors.isEmpty()) {
                Path attempts = folder.resolve("validation-attempts");
                if (!Files.exists(attempts)) {
                    write(attempts, "1");
                    result.schemaErrors.put(assessmentFile.toString(), errors);
                } else {
                    byId.put(listing.id(), listing.withStatus(ListingStatus.ANALYSIS_FAILED, String.join("; ", errors)).withNeedsAssessment(false));
                    write(folder.resolve("decision.json"), "{\"decision\":\"ANALYSIS_FAILED\"}");
                    result.lines.add("ANALYSIS_FAILED " + listing.id() + ": " + errors);
                }
                continue;
            }
            SourceConfig source = source(listing.source());
            LandedCost cost = Preparer.landedCost(toolkit, listing, source);
            DecisionRules.Evaluation evaluation = rules.evaluate(assessment, cost, toolkit.reference().owned());
            Optional<Listing> alreadyAlerted = byId.values().stream()
                    .filter(o -> !o.id().equals(listing.id()) && o.groupKey().equals(listing.groupKey())
                            && o.status() == ListingStatus.ALERTED).findFirst();
            if (evaluation.decision() == ListingStatus.ALERTED && alreadyAlerted.isPresent()) {
                evaluation = new DecisionRules.Evaluation(evaluation.dealRatio(), evaluation.fairMidAdjustedCad(),
                        ListingStatus.WATCHED, "already alerted as " + alreadyAlerted.get().id());
            }
            newRecords.add(record(listing, assessment, cost, evaluation, now));
            byId.put(listing.id(), listing.withStatus(evaluation.decision(), evaluation.rule()).withNeedsAssessment(false));
            write(folder.resolve("decision.json"), "{\"decision\":\"" + evaluation.decision() + "\"}");
            result.lines.add(evaluation.decision() + " " + listing.id() + " ratio " + evaluation.dealRatio() + " (" + evaluation.rule() + ")");
            if (evaluation.decision() == ListingStatus.ALERTED) {
                result.alerts.add(alert(listing, source, assessment, cost, evaluation, now, null));
            }
        }
        assessments.append(newRecords);
        priceDrops(byId, now, result);
        toolkit.saveListings(new ArrayList<>(byId.values()));
        RunState state = toolkit.runState();
        state.add("assessed", newRecords.size()).add("alerts", result.alerts.size());
        toolkit.save(state);
        return result;
    }

    private void priceDrops(Map<String, Listing> byId, Instant now, Result result) {
        Map<String, JsonNode> latest = new LinkedHashMap<>();
        for (JsonNode record : assessments.readAll()) {
            latest.put(record.path("listing_id").asText(), record);
        }
        for (Listing listing : new ArrayList<>(byId.values())) {
            JsonNode record = latest.get(listing.id());
            if (listing.status() != ListingStatus.WATCHED || listing.needsAssessment() || record == null || listing.price() == null) {
                continue;
            }
            SourceConfig source = source(listing.source());
            LandedCost cost = Preparer.landedCost(toolkit, listing, source);
            BigDecimal assessedCost = record.path("landed_cost_cad").decimalValue();
            if (cost == null || record.path("landed_cost_cad").isNull() || cost.totalCad().compareTo(assessedCost) >= 0) {
                continue;
            }
            boolean groupAlerted = byId.values().stream().anyMatch(o -> !o.id().equals(listing.id())
                    && o.groupKey().equals(listing.groupKey()) && o.status() == ListingStatus.ALERTED);
            DecisionRules.Evaluation evaluation = rules.evaluate(record, cost, toolkit.reference().owned());
            if (evaluation.decision() == ListingStatus.ALERTED && !groupAlerted) {
                DecisionRules.Evaluation drop = new DecisionRules.Evaluation(evaluation.dealRatio(),
                        evaluation.fairMidAdjustedCad(), ListingStatus.ALERTED, "price drop");
                byId.put(listing.id(), listing.withStatus(ListingStatus.ALERTED, "price drop"));
                result.alerts.add(alert(listing, source, record, cost, drop, now, "assessed earlier at CA$" + assessedCost.toPlainString() + " landed"));
                result.lines.add("ALERTED " + listing.id() + " after price drop, ratio " + evaluation.dealRatio());
            }
        }
    }

    private String alert(Listing listing, SourceConfig source, JsonNode assessment, LandedCost cost,
                         DecisionRules.Evaluation evaluation, Instant now, String earlier) {
        String earlierText = earlier;
        if (earlierText == null && listing.duplicateGroup() != null) {
            earlierText = "same print as earlier listing " + listing.duplicateGroup();
        }
        OutboxEmail email = renderer.render(listing, source == null ? listing.source() : source.name(),
                source == null ? 3 : source.tier(), assessment, cost, evaluation, now, earlierText, photo(listing));
        return Outbox.write(toolkit.workspace().work("outbox"), email).toString();
    }

    private OutboxEmail.Attachment photo(Listing listing) {
        String name = CandidateFolders.folderName(listing.id());
        byte[] bytes = null;
        if (!listing.imageUrls().isEmpty()) {
            try {
                bytes = toolkit.downloader().download(listing.imageUrls().getFirst());
            } catch (RuntimeException e) {
                bytes = null;
            }
        }
        try {
            if (bytes == null || bytes.length == 0) {
                Path prepared = toolkit.workspace().work("candidates", name, "images", "01.jpg");
                if (!Files.exists(prepared)) {
                    return null;
                }
                bytes = Files.readAllBytes(prepared);
            }
            String mime = URLConnection.guessContentTypeFromStream(new ByteArrayInputStream(bytes));
            if (mime == null || !mime.startsWith("image/")) {
                mime = "image/jpeg";
            }
            String filename = name + "." + mime.substring("image/".length()).replace("jpeg", "jpg");
            Path file = toolkit.workspace().work("outbox", "photos", filename).toAbsolutePath();
            Files.createDirectories(file.getParent());
            Files.write(file, bytes);
            String sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            return new OutboxEmail.Attachment(file.toString(), filename, mime, sha256, true);
        } catch (IOException | NoSuchAlgorithmException e) {
            return null;
        }
    }

    private JsonNode record(Listing listing, JsonNode assessment, LandedCost cost, DecisionRules.Evaluation evaluation, Instant now) {
        ObjectNode record = ((ObjectNode) assessment.deepCopy());
        record.put("listing_id", listing.id());
        record.put("prompt_version", toolkit.config().analysis().promptVersion());
        if (cost == null) {
            record.putNull("landed_cost_cad");
        } else {
            record.put("landed_cost_cad", cost.totalCad());
        }
        if (evaluation.dealRatio() == null) {
            record.putNull("deal_ratio");
        } else {
            record.put("deal_ratio", evaluation.dealRatio());
        }
        record.put("decision", evaluation.decision().name());
        record.put("rule", evaluation.rule());
        record.put("created_at", now.toString());
        return record;
    }

    private SourceConfig source(String code) {
        return toolkit.workspace().sources().stream().filter(s -> s.code().equals(code)).findFirst().orElse(null);
    }

    private static String listingId(Path folder) {
        JsonNode node = read(folder.resolve("listing.json"));
        return node == null ? null : node.path("listing").path("id").asText(null);
    }

    private static JsonNode read(Path file) {
        try {
            return Json.MAPPER.readTree(file.toFile());
        } catch (IOException e) {
            return null;
        }
    }

    private static void write(Path file, String content) {
        try {
            Files.writeString(file, content);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write " + file, e);
        }
    }

    public static final class Result {
        public final List<String> lines = new ArrayList<>();
        public final List<String> alerts = new ArrayList<>();
        public final Map<String, List<String>> schemaErrors = new LinkedHashMap<>();
    }
}
