package ca.evan.moonwatch.listing;

import ca.evan.moonwatch.util.Json;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.core.type.TypeReference;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;

@JsonPropertyOrder(alphabetic = true)
public record SourceHealth(Instant lastFetchAt, Instant lastOkAt, String lastError, int consecutiveFailures,
                           Integer lastCount) {

    public SourceHealth ok(Instant now, int count) {
        return new SourceHealth(now, now, null, 0, count);
    }

    public SourceHealth failed(Instant now, String error) {
        return new SourceHealth(now, lastOkAt, error, consecutiveFailures + 1, lastCount);
    }

    public SourceHealth skipped(Instant now, String reason) {
        return new SourceHealth(now, lastOkAt, "skipped: " + reason, consecutiveFailures, lastCount);
    }

    public static SourceHealth empty() {
        return new SourceHealth(null, null, null, 0, null);
    }

    public static Map<String, SourceHealth> read(Path file) {
        if (!Files.exists(file)) {
            return new TreeMap<>();
        }
        try {
            return new TreeMap<>(Json.MAPPER.readValue(file.toFile(), new TypeReference<Map<String, SourceHealth>>() {
            }));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + file, e);
        }
    }

    public static void write(Path file, Map<String, SourceHealth> health) {
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Files.writeString(file, Json.MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(new TreeMap<>(health)) + "\n");
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write " + file, e);
        }
    }
}
