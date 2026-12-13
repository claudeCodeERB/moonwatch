package ca.evan.moonwatch.notify;

import ca.evan.moonwatch.util.Json;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

public final class Outbox {

    private Outbox() {
    }

    public static Path write(Path dir, OutboxEmail email) {
        try {
            Files.createDirectories(dir);
            int next;
            try (Stream<Path> files = Files.list(dir)) {
                next = (int) files.filter(p -> p.toString().endsWith(".json")).count() + 1;
            }
            Path file = dir.resolve(next + ".json");
            while (Files.exists(file)) {
                file = dir.resolve(++next + ".json");
            }
            Json.MAPPER.writerWithDefaultPrettyPrinter().writeValue(file.toFile(), email);
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write outbox", e);
        }
    }
}
