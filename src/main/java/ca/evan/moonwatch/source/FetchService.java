package ca.evan.moonwatch.source;

import ca.evan.moonwatch.cli.Toolkit;
import ca.evan.moonwatch.config.SourceConfig;
import ca.evan.moonwatch.listing.RawListing;
import ca.evan.moonwatch.listing.SourceHealth;
import ca.evan.moonwatch.util.Json;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

public class FetchService {

    private final Toolkit toolkit;
    private final Function<SourceConfig, ListingSource> factory;

    public FetchService(Toolkit toolkit, Function<SourceConfig, ListingSource> factory) {
        this.toolkit = toolkit;
        this.factory = factory;
    }

    public static List<SourceConfig> due(List<SourceConfig> sources, Map<String, SourceHealth> health, Instant now) {
        List<SourceConfig> due = new ArrayList<>();
        for (SourceConfig source : sources) {
            if (!source.enabled() || source.adapter().equals("email")) {
                continue;
            }
            SourceHealth h = health.getOrDefault(source.code(), SourceHealth.empty());
            if (h.lastOkAt() == null || Duration.between(h.lastOkAt(), now).toHours() >= source.cadence().hours()) {
                due.add(source);
            }
        }
        return due;
    }

    public List<String> run(List<String> only, boolean force) {
        Path healthFile = toolkit.workspace().data("source-health.json");
        Map<String, SourceHealth> health = SourceHealth.read(healthFile);
        Instant now = toolkit.now();
        List<String> report = new ArrayList<>();
        List<SourceConfig> sources = force ? due(toolkit.workspace().sources(), Map.of(), now)
                : due(toolkit.workspace().sources(), health, now);
        for (SourceConfig source : sources) {
            if (!only.isEmpty() && !only.contains(source.code())) {
                continue;
            }
            SourceHealth before = health.getOrDefault(source.code(), SourceHealth.empty());
            Instant since = before.lastOkAt() == null ? now.minus(Duration.ofDays(30)) : before.lastOkAt();
            try {
                List<RawListing> listings = factory.apply(source).fetch(since);
                write(source.code(), listings);
                health.put(source.code(), before.ok(now, listings.size()));
                report.add(source.code() + ": " + listings.size() + " listings");
            } catch (SourceSkippedException e) {
                health.put(source.code(), before.skipped(now, e.getMessage()));
                report.add(source.code() + ": skipped (" + e.getMessage() + ")");
            } catch (SourceBlockedException e) {
                health.put(source.code(), before.failed(now, "blocked: " + e.getMessage()));
                report.add(source.code() + ": BLOCKED " + e.getMessage() + ", stopped for this run");
            } catch (RuntimeException e) {
                health.put(source.code(), before.failed(now, e.getClass().getSimpleName() + ": " + e.getMessage()));
                report.add(source.code() + ": FAILED " + e.getMessage());
            }
        }
        SourceHealth.write(healthFile, health);
        return report;
    }

    private void write(String code, List<RawListing> listings) {
        try {
            Path dir = toolkit.workspace().work("raw", code);
            Files.createDirectories(dir);
            Json.MAPPER.writerWithDefaultPrettyPrinter().writeValue(dir.resolve("listings.json").toFile(), listings);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write raw listings for " + code, e);
        }
    }
}
