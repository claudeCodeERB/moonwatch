package ca.evan.moonwatch.listing;

import ca.evan.moonwatch.util.Json;
import com.fasterxml.jackson.databind.JavaType;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class JsonlStore<T> {

    private final Path file;
    private final JavaType type;

    public JsonlStore(Path file, Class<T> type) {
        this.file = file;
        this.type = Json.MAPPER.constructType(type);
    }

    public List<T> readAll() {
        if (!Files.exists(file)) {
            return new ArrayList<>();
        }
        try {
            List<T> items = new ArrayList<>();
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (!line.isBlank()) {
                    items.add(Json.MAPPER.readValue(line, type));
                }
            }
            return items;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + file, e);
        }
    }

    public void rewrite(List<T> items, Comparator<T> order) {
        List<T> sorted = new ArrayList<>(items);
        sorted.sort(order);
        write(sorted, false);
    }

    public void append(List<T> items) {
        write(items, true);
    }

    private void write(List<T> items, boolean append) {
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            StringBuilder out = new StringBuilder();
            for (T item : items) {
                out.append(Json.MAPPER.writeValueAsString(item)).append('\n');
            }
            if (append) {
                Files.writeString(file, out, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } else {
                Files.writeString(file, out, StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write " + file, e);
        }
    }
}
