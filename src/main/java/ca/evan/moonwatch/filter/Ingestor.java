package ca.evan.moonwatch.filter;

import ca.evan.moonwatch.cli.Toolkit;
import ca.evan.moonwatch.config.AppConfig;
import ca.evan.moonwatch.listing.JsonlStore;
import ca.evan.moonwatch.listing.Listing;
import ca.evan.moonwatch.listing.ListingStatus;
import ca.evan.moonwatch.listing.ListingType;
import ca.evan.moonwatch.listing.PricePoint;
import ca.evan.moonwatch.listing.RawListing;
import ca.evan.moonwatch.listing.RunState;
import ca.evan.moonwatch.source.AlertEmail;
import ca.evan.moonwatch.source.AlertParser;
import ca.evan.moonwatch.source.EmailAlertParser;
import ca.evan.moonwatch.util.Json;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

public class Ingestor {

    private final Toolkit toolkit;
    private final AppConfig config;
    private final ListingFilter filter;
    private final Set<String> descriptionRelevant = new HashSet<>();

    public Ingestor(Toolkit toolkit) {
        this.toolkit = toolkit;
        this.config = toolkit.config();
        List<String> series = new ArrayList<>(config.relevanceTerms());
        this.filter = new ListingFilter(series, config.noiseTerms(), config.filter().maxPriceCad(),
                new DesignMatcher(toolkit.reference().designs()));
        toolkit.workspace().sources().stream()
                .filter(s -> s.adapter().equals("email") || "true".equals(s.setting("description-relevance", "false")))
                .forEach(s -> descriptionRelevant.add(s.code()));
        descriptionRelevant.add("email-unknown");
    }

    public Report ingest(boolean extractedOnly) {
        Report report = new Report();
        List<RawListing> incoming = new ArrayList<>();
        Set<String> fullSnapshots = new HashSet<>();
        if (extractedOnly) {
            incoming.addAll(readExtracted());
        } else {
            for (Path file : files(toolkit.workspace().work("raw"), "listings.json", 2)) {
                List<RawListing> batch = readList(file);
                incoming.addAll(batch);
                fullSnapshots.add(file.getParent().getFileName().toString());
            }
            incoming.addAll(readAlerts(report));
        }
        report.received = incoming.size();
        apply(incoming, fullSnapshots, report);
        RunState state = toolkit.runState();
        state.add("received", report.received).add("new_candidates", report.newCandidates)
                .add("filtered", report.filtered).add("irrelevant", report.irrelevant)
                .add("updated", report.updated).add("expired", report.expired)
                .add("unparsed_emails", report.unparsed.size());
        toolkit.save(state);
        return report;
    }

    void apply(List<RawListing> incoming, Set<String> fullSnapshots, Report report) {
        Instant now = toolkit.now();
        Map<String, Listing> byId = new LinkedHashMap<>();
        toolkit.listings().forEach(l -> byId.put(l.id(), l));
        List<PricePoint> prices = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (RawListing raw : dedupeIncoming(incoming)) {
            seen.add(raw.id());
            Listing existing = byId.get(raw.id());
            if (existing != null) {
                byId.put(raw.id(), update(existing, raw, now, prices, report));
                continue;
            }
            BigDecimal priceCad = cad(raw.price(), raw.currency());
            ListingFilter.Result result = filter.evaluate(raw, priceCad, descriptionRelevant.contains(raw.source()));
            if (!result.passed() && (result.reason().startsWith("relevance") || result.reason().startsWith("not available"))) {
                report.irrelevant++;
                continue;
            }
            Listing listing = Listing.fromRaw(raw, now).withPriceCad(priceCad).withMatches(result.designs());
            if (raw.price() != null) {
                prices.add(new PricePoint(listing.id(), raw.price(), raw.currency(), now));
            }
            if (!result.passed()) {
                byId.put(listing.id(), listing.withStatus(ListingStatus.FILTERED_OUT, result.reason()));
                report.filtered++;
                report.lines.add("filtered " + listing.id() + " (" + result.reason() + "): " + listing.title());
                continue;
            }
            listing = groupDuplicates(listing, byId.values());
            byId.put(listing.id(), listing);
            if (listing.needsAssessment()) {
                report.newCandidates++;
                report.lines.add("candidate " + listing.id() + " designs " + listing.matchedDesigns() + ": " + listing.title());
            } else {
                report.lines.add("duplicate " + listing.id() + " of group " + listing.duplicateGroup());
            }
        }
        expire(byId, seen, fullSnapshots, now, report);
        toolkit.saveListings(new ArrayList<>(byId.values()));
        new JsonlStore<>(toolkit.workspace().data("price-history.jsonl"), PricePoint.class).append(prices);
    }

    private Listing update(Listing existing, RawListing raw, Instant now, List<PricePoint> prices, Report report) {
        Listing updated = existing.seenAgain(raw, now);
        report.updated++;
        boolean priceChanged = raw.price() != null && (existing.price() == null || raw.price().compareTo(existing.price()) != 0);
        if (priceChanged) {
            prices.add(new PricePoint(existing.id(), raw.price(), raw.currency(), now));
            updated = updated.withPriceCad(cad(raw.price(), raw.currency()));
        }
        if (!raw.available() && existing.status().isOpen()) {
            report.expired++;
            return updated.withStatus(ListingStatus.EXPIRED, "no longer available at source").withNeedsAssessment(false);
        }
        boolean assessed = existing.status() == ListingStatus.WATCHED || existing.status() == ListingStatus.PASSED;
        boolean bigDrop = priceChanged && existing.priceCad() != null && updated.priceCad() != null
                && updated.priceCad().compareTo(existing.priceCad().multiply(BigDecimal.ONE.subtract(
                config.filter().reassessDropPct().divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP)))) <= 0;
        boolean morePhotos = raw.imageUrls().size() > existing.imageUrls().size();
        if (assessed && (bigDrop || morePhotos)) {
            report.lines.add("reassess " + existing.id() + (bigDrop ? " (price drop)" : " (more photos)"));
            return updated.withStatus(ListingStatus.CANDIDATE, bigDrop ? "price drop" : "more photos").withNeedsAssessment(true);
        }
        return updated;
    }

    private Listing groupDuplicates(Listing listing, Iterable<Listing> known) {
        String hash = hashPrimary(listing);
        Listing withHash = listing.withHash(hash, null);
        for (Listing other : known) {
            if (other.status() == ListingStatus.FILTERED_OUT || other.status() == ListingStatus.NEW) {
                continue;
            }
            boolean imageMatch = hash != null && other.dhash() != null
                    && DHash.distance(hash, other.dhash()) <= config.filter().dhashMaxDistance();
            boolean titleMatch = normalizedTitle(listing).equals(normalizedTitle(other)) && other.priceCad() != null
                    && listing.priceCad() != null && Duration.between(other.firstSeenAt(), listing.firstSeenAt()).abs().toDays() <= 3
                    && listing.priceCad().subtract(other.priceCad()).abs()
                    .compareTo(other.priceCad().multiply(BigDecimal.valueOf(0.05))) <= 0;
            if (imageMatch || titleMatch) {
                boolean cheaper = listing.priceCad() != null && other.priceCad() != null
                        && listing.priceCad().compareTo(other.priceCad().multiply(BigDecimal.valueOf(0.85))) <= 0;
                boolean groupAssessed = other.status() != ListingStatus.CANDIDATE || !other.needsAssessment();
                Listing grouped = withHash.withHash(hash, other.groupKey());
                if (groupAssessed && !cheaper) {
                    ListingStatus status = other.status() == ListingStatus.ALERTED ? ListingStatus.WATCHED : other.status();
                    return grouped.withStatus(status == ListingStatus.CANDIDATE ? ListingStatus.WATCHED : status,
                            "duplicate of " + other.id()).withNeedsAssessment(false);
                }
                return grouped.withStatus(ListingStatus.CANDIDATE, cheaper ? "cheaper duplicate of " + other.id() : null)
                        .withNeedsAssessment(cheaper);
            }
        }
        return withHash.withStatus(ListingStatus.CANDIDATE, null).withNeedsAssessment(true);
    }

    private String hashPrimary(Listing listing) {
        if (listing.imageUrls().isEmpty()) {
            return null;
        }
        try {
            return DHash.of(toolkit.downloader().download(listing.imageUrls().getFirst())).orElse(null);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void expire(Map<String, Listing> byId, Set<String> seen, Set<String> fullSnapshots, Instant now, Report report) {
        for (Listing listing : new ArrayList<>(byId.values())) {
            if (!listing.status().isOpen()) {
                continue;
            }
            boolean ended = listing.listingType() == ListingType.AUCTION && listing.auctionEndsAt() != null
                    && listing.auctionEndsAt().isBefore(now);
            boolean missing = fullSnapshots.contains(listing.source()) && !seen.contains(listing.id())
                    && Duration.between(listing.lastSeenAt(), now).toDays() >= config.filter().expireAfterDays();
            if (ended || missing) {
                byId.put(listing.id(), listing.withStatus(ListingStatus.EXPIRED, ended ? "auction ended" : "missing from source")
                        .withNeedsAssessment(false));
                report.expired++;
            }
        }
    }

    private BigDecimal cad(BigDecimal price, String currency) {
        try {
            return toolkit.fx().toCad(price, currency);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String normalizedTitle(Listing listing) {
        return listing.title().toLowerCase().replaceAll("\\(.*?\\)|[^a-z0-9\\u3040-\\u9fff]+", " ").strip();
    }

    private static List<RawListing> dedupeIncoming(List<RawListing> incoming) {
        Map<String, RawListing> byId = new LinkedHashMap<>();
        incoming.forEach(l -> byId.putIfAbsent(l.id(), l));
        return new ArrayList<>(byId.values());
    }

    private List<RawListing> readAlerts(Report report) {
        List<RawListing> listings = new ArrayList<>();
        List<AlertParser> parsers = EmailAlertParser.defaults();
        for (Path file : files(toolkit.workspace().work("inbox", "alerts"), ".json", 1)) {
            try {
                AlertEmail email = Json.MAPPER.readValue(file.toFile(), AlertEmail.class);
                List<RawListing> parsed = parsers.stream().filter(p -> p.handles(email)).findFirst()
                        .map(p -> p.parse(email)).orElse(List.of());
                if (parsed.isEmpty()) {
                    Path unparsed = toolkit.workspace().work("inbox", "unparsed").resolve(file.getFileName());
                    Files.createDirectories(unparsed.getParent());
                    Files.copy(file, unparsed, StandardCopyOption.REPLACE_EXISTING);
                    report.unparsed.add(unparsed.toString());
                }
                listings.addAll(parsed);
            } catch (IOException e) {
                report.unparsed.add(file + " (unreadable: " + e.getMessage() + ")");
            }
        }
        return listings;
    }

    private List<RawListing> readExtracted() {
        List<RawListing> listings = new ArrayList<>();
        for (Path file : files(toolkit.workspace().work("inbox", "extracted"), ".json", 1)) {
            try {
                JsonNode node = Json.MAPPER.readTree(file.toFile());
                for (JsonNode item : node.isArray() ? node : Json.MAPPER.createArrayNode().add(node)) {
                    RawListing raw = Json.MAPPER.treeToValue(item, RawListing.class);
                    listings.add(new RawListing(raw.source() == null ? "email-unknown" : raw.source(),
                            Objects.requireNonNullElse(raw.externalId(), raw.url()), raw.url(), raw.title(),
                            raw.description(), raw.price(), raw.currency(), raw.listingType(), raw.auctionEndsAt(),
                            raw.lotSize(), raw.seller(), true, raw.imageUrls()));
                }
            } catch (IOException e) {
                throw new UncheckedIOException("Cannot read extracted listing " + file, e);
            }
        }
        return listings;
    }

    private static List<RawListing> readList(Path file) {
        try {
            return List.of(Json.MAPPER.readValue(file.toFile(), RawListing[].class));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + file, e);
        }
    }

    static List<Path> files(Path dir, String suffix, int depth) {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.walk(dir, depth)) {
            return stream.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(suffix)).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot list " + dir, e);
        }
    }

    public static final class Report {
        public int received;
        public int newCandidates;
        public int filtered;
        public int irrelevant;
        public int updated;
        public int expired;
        public final List<String> unparsed = new ArrayList<>();
        public final List<String> lines = new ArrayList<>();
    }
}
