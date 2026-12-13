package ca.evan.moonwatch.assessment;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

public final class CandidateFolders {

    private CandidateFolders() {
    }

    public static String folderName(String listingId) {
        return listingId.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    public static List<Path> list(Path candidatesDir) {
        if (!Files.isDirectory(candidatesDir)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.list(candidatesDir)) {
            return stream.filter(Files::isDirectory).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot list " + candidatesDir, e);
        }
    }
}
