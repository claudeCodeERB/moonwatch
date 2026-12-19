package ca.evan.moonwatch.notify;

import ca.evan.moonwatch.cli.Toolkit;
import ca.evan.moonwatch.config.AppConfig;
import ca.evan.moonwatch.config.SourceConfig;
import ca.evan.moonwatch.decision.DecisionRules;
import ca.evan.moonwatch.listing.JsonlStore;
import ca.evan.moonwatch.listing.Listing;
import ca.evan.moonwatch.listing.SourceHealth;
import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class DigestService {

    private static final int TOP = 5;
    private static final int FAILING_RUNS = 3;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH);

    private final Toolkit toolkit;

    public DigestService(Toolkit toolkit) {
        this.toolkit = toolkit;
    }

    public boolean due() {
        AppConfig.Digest digest = toolkit.config().digest();
        if (!digest.enabled()) {
            return false;
        }
        ZonedDateTime now = toolkit.now().atZone(toolkit.config().zoneId());
        ZonedDateTime boundary = now.with(TemporalAdjusters.previousOrSame(digest.day())).with(digest.after());
        if (boundary.isAfter(now)) {
            boundary = boundary.minusWeeks(1);
        }
        Instant since = boundary.toInstant();
        return new JsonlStore<>(toolkit.workspace().data("notifications.jsonl"), Notification.class).readAll().stream()
                .noneMatch(n -> n.kind().equals("DIGEST") && n.sentAt() != null && !n.sentAt().isBefore(since));
    }

    public OutboxEmail render() {
        Map<String, JsonNode> latest = new LinkedHashMap<>();
        new JsonlStore<>(toolkit.workspace().data("assessments.jsonl"), JsonNode.class).readAll()
                .forEach(r -> latest.put(r.path("listing_id").asText(), r));
        Instant now = toolkit.now();
        List<Listing> open = toolkit.listings().stream()
                .filter(l -> l.status().isOpen() && ratio(latest.get(l.id())) != null)
                .filter(l -> l.auctionEndsAt() == null || l.auctionEndsAt().isAfter(now))
                .toList();
        long notMeiji = open.stream().filter(l -> !DecisionRules.qualifyingEdition(latest.get(l.id()))).count();
        open = open.stream().filter(l -> DecisionRules.qualifyingEdition(latest.get(l.id()))).toList();
        long trimmed = open.stream().filter(l -> flagged(latest.get(l.id()), "trimmed")).count();
        open = open.stream().filter(l -> !flagged(latest.get(l.id()), "trimmed")).toList();
        List<Listing> top = open.stream()
                .sorted(Comparator.comparing((Listing l) -> ratio(latest.get(l.id()))).reversed().thenComparing(Listing::id))
                .limit(TOP).toList();
        Set<Integer> owned = toolkit.reference().owned();
        ZoneId zone = toolkit.config().zoneId();
        BigDecimal bar = toolkit.config().decision().alertRatio();
        List<String> text = new ArrayList<>();
        StringBuilder html = new StringBuilder("<div style=\"font-family:sans-serif;max-width:640px\">");
        String intro = top.isEmpty()
                ? "No assessed prints are open for sale this week."
                : "The " + top.size() + " open listings with the highest value factor: the condition-adjusted fair midpoint divided by the landed cost. "
                + "A value factor of " + bar.setScale(2, RoundingMode.HALF_UP).toPlainString() + " or more on a design you don't own triggers an alert.";
        text.add(intro);
        html.append("<h2>Top ").append(top.size()).append(" moons this week</h2><p>").append(AlertRenderer.escape(intro)).append("</p>");
        List<OutboxEmail.Attachment> photos = new ArrayList<>();
        int rank = 0;
        for (Listing listing : top) {
            rank++;
            JsonNode record = latest.get(listing.id());
            boolean ownedDesign = ownsAny(record, owned);
            String heading = rank + ". " + AlertRenderer.designLabel(record) + (ownedDesign ? " (you own this design)" : "");
            List<String> lines = new ArrayList<>();
            lines.add("Value factor " + ratio(record).setScale(2, RoundingMode.HALF_UP).toPlainString()
                    + " · CA$" + AlertRenderer.money(record.path("landed_cost_cad").decimalValue()) + " landed vs CA$"
                    + AlertRenderer.money(record.path("valuation").path("fair_hammer_low_cad").decimalValue()) + " to "
                    + AlertRenderer.money(record.path("valuation").path("fair_hammer_high_cad").decimalValue()) + " fair");
            lines.add(sourceName(listing.source()) + " · asking " + listing.price().toPlainString() + " " + listing.currency()
                    + (listing.auctionEndsAt() == null ? "" : " · auction ends " + DAY.format(listing.auctionEndsAt().atZone(zone))));
            lines.add("Edition: " + record.path("edition").path("assessment").asText().replace('_', ' ')
                    + AlertRenderer.marginNote(record) + " · impression: " + record.path("impression").path("quality").asText("not assessed")
                    + " · condition: " + record.path("condition").path("overall").asText().replace('_', ' '));
            lines.add(record.path("summary").asText());
            text.add("");
            text.add(heading);
            lines.forEach(line -> text.add("  " + line));
            text.add("  " + listing.url());
            html.append("<hr><h3>").append(AlertRenderer.escape(heading)).append("</h3>");
            OutboxEmail.Attachment photo = ListingPhoto.attach(toolkit, listing);
            if (photo != null) {
                html.append("<p><a href=\"").append(AlertRenderer.escape(listing.url())).append("\"><img src=\"cid:att")
                        .append(photos.size()).append("\" alt=\"").append(AlertRenderer.escape(listing.title()))
                        .append("\" style=\"max-width:360px\"></a></p>");
                photos.add(photo);
            }
            lines.forEach(line -> html.append("<div>").append(AlertRenderer.escape(line)).append("</div>"));
            html.append("<p><a href=\"").append(AlertRenderer.escape(listing.url())).append("\">View the listing</a></p>");
        }
        List<String> leftOut = new ArrayList<>();
        if (notMeiji > 0) {
            leftOut.add(notMeiji + (notMeiji == 1 ? " reproduction, reprint or unidentified edition" : " reproductions, reprints or unidentified editions"));
        }
        if (trimmed > 0) {
            leftOut.add(trimmed + (trimmed == 1 ? " trimmed print" : " trimmed prints"));
        }
        String footer = open.size() + " assessed Meiji prints are open in total"
                + (leftOut.isEmpty() ? "" : ", not counting " + String.join(" and ", leftOut))
                + ". Rankings use each listing's latest assessment.";
        List<String> problems = sourceProblems(zone);
        if (!problems.isEmpty()) {
            text.add("");
            text.add("Sources needing attention:");
            problems.forEach(p -> text.add("  " + p));
            html.append("<hr><h3>Sources needing attention</h3><ul>");
            problems.forEach(p -> html.append("<li>").append(AlertRenderer.escape(p)).append("</li>"));
            html.append("</ul>");
        }
        text.add("");
        text.add(footer);
        html.append("<hr><p style=\"color:#666\">").append(AlertRenderer.escape(footer)).append("</p></div>");
        String prefix = toolkit.config().notification().subjectPrefix() == null ? "[Moon]" : toolkit.config().notification().subjectPrefix();
        String subject = prefix + " Weekly newsletter" + (top.isEmpty() ? ": nothing open this week"
                : ": top " + top.size() + ", led by " + AlertRenderer.designLabel(latest.get(top.getFirst().id())) + " at "
                + ratio(latest.get(top.getFirst().id())).setScale(2, RoundingMode.HALF_UP).toPlainString());
        return new OutboxEmail("DIGEST", toolkit.config().notification().to(), subject, String.join("\n", text), html.toString(),
                top.stream().map(Listing::id).toList(), photos);
    }

    private List<String> sourceProblems(ZoneId zone) {
        List<String> problems = new ArrayList<>();
        Map<String, SourceHealth> health = SourceHealth.read(toolkit.workspace().data("source-health.json"));
        for (SourceConfig source : toolkit.workspace().sources()) {
            SourceHealth h = health.get(source.code());
            if (!source.enabled() || h == null || h.consecutiveFailures() < FAILING_RUNS) {
                continue;
            }
            String error = h.lastError() == null ? "unknown error" : h.lastError().length() > 120 ? h.lastError().substring(0, 120) + "..." : h.lastError();
            problems.add(source.name() + " has failed " + h.consecutiveFailures() + " runs in a row"
                    + (h.lastOkAt() == null ? ", and has never worked" : ", last worked " + DAY.format(h.lastOkAt().atZone(zone)))
                    + ": " + error);
        }
        return problems;
    }

    private String sourceName(String code) {
        return toolkit.workspace().sources().stream().filter(s -> s.code().equals(code)).map(SourceConfig::name)
                .findFirst().orElse(code);
    }

    private static boolean flagged(JsonNode record, String type) {
        for (JsonNode flag : record.path("condition").path("flags")) {
            if (flag.path("type").asText().equals(type)) {
                return true;
            }
        }
        return false;
    }

    private static boolean ownsAny(JsonNode record, Set<Integer> owned) {
        for (JsonNode design : record.path("designs")) {
            if (design.path("stevenson_number").isInt() && owned.contains(design.path("stevenson_number").asInt())) {
                return true;
            }
        }
        return false;
    }

    private static BigDecimal ratio(JsonNode record) {
        return record == null || !record.path("deal_ratio").isNumber() ? null : record.path("deal_ratio").decimalValue();
    }
}
