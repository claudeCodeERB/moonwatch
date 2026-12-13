package ca.evan.moonwatch.config;

import ca.evan.moonwatch.util.Json;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public record Workspace(Path root) {

    public static Workspace at(Path root) {
        return new Workspace(root.toAbsolutePath().normalize());
    }

    public Path config(String name) {
        return root.resolve("config").resolve(name);
    }

    public Path data(String name) {
        return root.resolve("data").resolve(name);
    }

    public Path reference(String name) {
        return root.resolve("reference").resolve(name);
    }

    public Path work(String... parts) {
        Path path = root.resolve("work");
        for (String part : parts) {
            path = path.resolve(part);
        }
        return path;
    }

    public Path schema(String name) {
        return root.resolve("schema").resolve(name);
    }

    public AppConfig appConfig() {
        try {
            return Json.YAML.readValue(config("moonwatch.yaml").toFile(), AppConfig.class);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read config/moonwatch.yaml", e);
        }
    }

    public List<SourceConfig> sources() {
        try {
            JsonNode node = Json.YAML.readTree(config("sources.yaml").toFile()).get("sources");
            List<SourceConfig> sources = new ArrayList<>();
            for (JsonNode source : node) {
                sources.add(Json.YAML.treeToValue(source, SourceConfig.class));
            }
            return sources;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read config/sources.yaml", e);
        }
    }

    public SourceConfig source(String code) {
        return sources().stream().filter(s -> s.code().equals(code)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown source " + code));
    }
}
