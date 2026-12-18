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
import ca.evan.moonwatch.listing.ListingType;
import ca.evan.moonwatch.listing.RunState;
import ca.evan.moonwatch.notify.AlertRenderer;
import ca.evan.moonwatch.notify.ListingPhoto;
import ca.evan.moonwatch.notify.Notification;
import ca.evan.moonwatch.notify.Outbox;
import ca.evan.moonwatch.notify.OutboxEmail;
import ca.evan.moonwatch.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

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
        auctionDay(byId, now, result);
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

    private void auctionDay(Map<String, Listing> byId, Instant now, Result result) {
        LocalDate today = now.atZone(toolkit.config().zoneId()).toLocalDate();
        Set<String> reminded = new HashSet<>();
        new JsonlStore<>(toolkit.workspace().data("notifications.jsonl"), Notification.class).readAll().stream()
                .filter(n -> n.kind().equals(AlertRenderer.AUCTION_DAY)).forEach(n -> reminded.addAll(n.listingIds()));
        Map<String, JsonNode> latest = new LinkedHashMap<>();
        for (JsonNode record : assessments.readAll()) {
            latest.put(record.path("listing_id").asText(), record);
        }
        for (Listing listing : byId.values()) {
            JsonNode record = latest.get(listing.id());
            if (record == null || listing.price() != null || listing.listingType() != ListingType.AUCTION
                    || listing.auctionEndsAt() == null || !listing.auctionEndsAt().isAfter(now)
                    || listing.auctionEndsAt().atZone(toolkit.config().zoneId()).toLocalDate().isAfter(today)
                    || listing.status() != ListingStatus.WATCHED || listing.needsAssessment() || reminded.contains(listing.id())
                    || !worthBidding(record)) {
                continue;
            }
            boolean groupAlerted = byId.values().stream().anyMatch(o -> !o.id().equals(listing.id())
                    && o.groupKey().equals(listing.groupKey()) && o.status() == ListingStatus.ALERTED);
            if (groupAlerted) {
                continue;
            }
            SourceConfig source = source(listing.source());
            BigDecimal fairMid = rules.adjustedFairMid(record);
            BigDecimal bar = rules.alertBar(record, toolkit.reference().owned());
            BigDecimal fairBid = maxHammer(listing, source, fairMid);
            if (fairBid == null) {
                continue;
            }
            BigDecimal dealBid = maxHammer(listing, source, fairMid.divide(bar, 2, RoundingMode.HALF_UP));
            OutboxEmail email = renderer.renderAuctionDay(listing, source == null ? listing.source() : source.name(), record,
                    fairMid, bar, dealBid, fairBid, Preparer.landedCostAt(toolkit, listing, source, fairBid),
                    ListingPhoto.attach(toolkit, listing));
            result.alerts.add(Outbox.write(toolkit.workspace().work("outbox"), email).toString());
            result.lines.add("AUCTION_DAY " + listing.id() + " fair bid " + fairBid + " " + listing.currency()
                    + ", deal bid " + (dealBid == null ? "none" : dealBid));
        }
    }

    private static boolean worthBidding(JsonNode record) {
        return !record.path("verdict").asText().equals("pass") && DecisionRules.qualifyingEdition(record)
                && !record.path("confidence").asText().equals("low")
                && !record.path("condition").path("photo_quality").asText().equals("insufficient")
                && record.path("edition").path("publisher_margin").asText().equals("present")
                && !likelyTrimmed(record);
    }

    private static boolean likelyTrimmed(JsonNode record) {
        for (JsonNode flag : record.path("condition").path("flags")) {
            String confidence = flag.path("confidence").asText();
            if (flag.path("type").asText().equals("trimmed") && (confidence.equals("high") || confidence.equals("medium"))) {
                return true;
            }
        }
        return false;
    }

    private BigDecimal maxHammer(Listing listing, SourceConfig source, BigDecimal landedCad) {
        long low = 0;
        if (Preparer.landedCostAt(toolkit, listing, source, BigDecimal.ZERO).totalCad().compareTo(landedCad) > 0) {
            return null;
        }
        long high = landedCad.divide(toolkit.fx().toCad(BigDecimal.ONE, listing.currency()), 0, RoundingMode.UP).longValue() + 1;
        while (high - low > 1) {
            long mid = (low + high) / 2;
            if (Preparer.landedCostAt(toolkit, listing, source, BigDecimal.valueOf(mid)).totalCad().compareTo(landedCad) <= 0) {
                low = mid;
            } else {
                high = mid;
            }
        }
        return BigDecimal.valueOf(low);
    }

    private String alert(Listing listing, SourceConfig source, JsonNode assessment, LandedCost cost,
                         DecisionRules.Evaluation evaluation, Instant now, String earlier) {
        String earlierText = earlier;
        if (earlierText == null && listing.duplicateGroup() != null) {
            earlierText = "same print as earlier listing " + listing.duplicateGroup();
        }
        OutboxEmail email = renderer.render(listing, source == null ? listing.source() : source.name(),
                source == null ? 3 : source.tier(), assessment, cost, evaluation, now, earlierText, ListingPhoto.attach(toolkit, listing));
        return Outbox.write(toolkit.workspace().work("outbox"), email).toString();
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
