package ca.evan.moonwatch.notify;

import ca.evan.moonwatch.cli.Toolkit;
import ca.evan.moonwatch.config.AppConfig;
import ca.evan.moonwatch.listing.JsonlStore;
import ca.evan.moonwatch.listing.Listing;
import ca.evan.moonwatch.listing.ListingStatus;
import ca.evan.moonwatch.listing.RunLogEntry;
import ca.evan.moonwatch.listing.SourceHealth;
import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public class DigestService {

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
        Instant weekAgo = toolkit.now().minusSeconds(7 * 24 * 3600);
        Map<String, JsonNode> latest = new LinkedHashMap<>();
        new JsonlStore<>(toolkit.workspace().data("assessments.jsonl"), JsonNode.class).readAll()
                .forEach(r -> latest.put(r.path("listing_id").asText(), r));
        List<Listing> listings = toolkit.listings();
        Comparator<Listing> byRatio = Comparator.comparing((Listing l) -> ratio(latest.get(l.id()))).reversed();
        List<String> lines = new ArrayList<>();
        lines.add("Watched listings by deal ratio:");
        listings.stream().filter(l -> l.status() == ListingStatus.WATCHED).sorted(byRatio)
                .forEach(l -> lines.add("  " + ratio(latest.get(l.id())) + "  " + l.title() + "  " + l.url()));
        lines.add("");
        lines.add("Highest-ratio passes this week:");
        listings.stream().filter(l -> l.status() == ListingStatus.PASSED && l.lastSeenAt().isAfter(weekAgo)).sorted(byRatio).limit(15)
                .forEach(l -> lines.add("  " + ratio(latest.get(l.id())) + "  " + l.title() + "  " + l.url()));
        lines.add("");
        lines.add("New listings this week per source:");
        Map<String, Integer> perSource = new TreeMap<>();
        listings.stream().filter(l -> l.firstSeenAt().isAfter(weekAgo)).forEach(l -> perSource.merge(l.source(), 1, Integer::sum));
        perSource.forEach((k, v) -> lines.add("  " + k + ": " + v));
        lines.add("");
        lines.add("Source health:");
        SourceHealth.read(toolkit.workspace().data("source-health.json")).forEach((k, v) -> lines.add("  " + k + ": last ok "
                + v.lastOkAt() + (v.lastError() == null ? "" : ", last error " + v.lastError())));
        int analyses = new JsonlStore<>(toolkit.workspace().data("run-log.jsonl"), RunLogEntry.class).readAll().stream()
                .filter(e -> e.startedAt() != null && e.startedAt().isAfter(weekAgo)).mapToInt(RunLogEntry::analysesUsed).sum();
        lines.add("");
        lines.add("Analyses used this week: " + analyses);
        String text = String.join("\n", lines);
        String html = "<pre style=\"font-family:sans-serif\">" + AlertRenderer.escape(text) + "</pre>";
        String prefix = toolkit.config().notification().subjectPrefix() == null ? "[Moon]" : toolkit.config().notification().subjectPrefix();
        return new OutboxEmail("DIGEST", toolkit.config().notification().to(), prefix + " Weekly digest", text, html, List.of(), List.of());
    }

    private static BigDecimal ratio(JsonNode record) {
        return record == null || !record.path("deal_ratio").isNumber() ? BigDecimal.ZERO : record.path("deal_ratio").decimalValue();
    }
}
