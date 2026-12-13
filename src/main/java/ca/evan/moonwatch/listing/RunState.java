package ca.evan.moonwatch.listing;

import ca.evan.moonwatch.util.Json;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public final class RunState {

    public Instant startedAt;
    public Map<String, Integer> counts = new TreeMap<>();
    public List<String> errors = new ArrayList<>();

    public static RunState load(Path file, Instant now) {
        try {
            if (Files.exists(file)) {
                return Json.MAPPER.readValue(file.toFile(), RunState.class);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + file, e);
        }
        RunState state = new RunState();
        state.startedAt = now;
        return state;
    }

    public RunState add(String counter, int amount) {
        counts.merge(counter, amount, Integer::sum);
        return this;
    }

    public void save(Path file) {
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Json.MAPPER.writerWithDefaultPrettyPrinter().writeValue(file.toFile(), this);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write " + file, e);
        }
    }
}
