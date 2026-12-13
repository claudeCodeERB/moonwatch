package ca.evan.moonwatch.notify;

import ca.evan.moonwatch.cli.Toolkit;
import ca.evan.moonwatch.listing.JsonlStore;
import ca.evan.moonwatch.util.Json;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

public class FeedbackService {

    private final Toolkit toolkit;

    public FeedbackService(Toolkit toolkit) {
        this.toolkit = toolkit;
    }

    public List<Feedback> ingest() {
        JsonlStore<Feedback> store = new JsonlStore<>(toolkit.workspace().data("feedback.jsonl"), Feedback.class);
        Set<String> known = new HashSet<>();
        store.readAll().forEach(f -> known.add(f.gmailMessageId()));
        List<Notification> notifications = new JsonlStore<>(toolkit.workspace().data("notifications.jsonl"), Notification.class).readAll();
        List<Feedback> added = new ArrayList<>();
        for (Path file : files(toolkit.workspace().work("inbox", "feedback"))) {
            JsonNode email = read(file);
            String id = email.path("id").asText();
            if (known.contains(id)) {
                continue;
            }
            Optional<Rating> rating = parse(email.path("body").asText(""));
            if (rating.isEmpty()) {
                continue;
            }
            String thread = email.path("thread_id").asText();
            Instant received = parseInstant(email.path("date").asText(null));
            for (Notification notification : notifications) {
                if (thread.equals(notification.gmailThreadId())) {
                    for (String listingId : notification.listingIds()) {
                        added.add(new Feedback(listingId, rating.get().rating(), rating.get().note(), received, id));
                    }
                }
            }
        }
        store.append(added);
        return added;
    }

    public static Optional<Rating> parse(String body) {
        List<String> lines = body.lines().map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith(">")).toList();
        if (lines.isEmpty()) {
            return Optional.empty();
        }
        String first = lines.getFirst();
        String word = first.split("[\\s,.:;!-]+", 2)[0].toLowerCase(Locale.ROOT);
        String rating = switch (word) {
            case "good" -> "GOOD_CALL";
            case "bad" -> "BAD_CALL";
            default -> null;
        };
        if (rating == null) {
            return Optional.empty();
        }
        String rest = first.substring(word.length()).replaceFirst("^[\\s,.:;!-]+", "");
        List<String> note = new ArrayList<>();
        if (!rest.isEmpty()) {
            note.add(rest);
        }
        for (String line : lines.subList(1, lines.size())) {
            if (line.matches("(?i)^on .* wrote:$")) {
                break;
            }
            note.add(line);
        }
        return Optional.of(new Rating(rating, String.join(" ", note)));
    }

    private static Instant parseInstant(String text) {
        try {
            return text == null ? null : Instant.parse(text);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static List<Path> files(Path dir) {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.list(dir)) {
            return stream.filter(p -> p.toString().endsWith(".json")).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot list " + dir, e);
        }
    }

    private static JsonNode read(Path file) {
        try {
            return Json.MAPPER.readTree(file.toFile());
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + file, e);
        }
    }

    public record Rating(String rating, String note) {
    }
}
