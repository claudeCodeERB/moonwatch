package ca.evan.moonwatch;

import ca.evan.moonwatch.cli.Toolkit;
import ca.evan.moonwatch.config.SourceConfig;
import ca.evan.moonwatch.config.Workspace;
import ca.evan.moonwatch.cost.FxRates;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;
import javax.imageio.ImageIO;

public final class TestSupport {

    public static final Instant NOW = Instant.parse("2026-12-13T12:17:00Z");

    private TestSupport() {
    }

    public static String fixture(String path) {
        return fixture(path, StandardCharsets.UTF_8);
    }

    public static String fixture(String path, Charset charset) {
        try {
            return Files.readString(Path.of("src/test/resources/fixtures").resolve(path), charset);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static Workspace workspace(Path dir) {
        try {
            for (String folder : new String[]{"config", "reference", "schema"}) {
                Path source = Path.of(folder);
                try (Stream<Path> files = Files.walk(source)) {
                    for (Path file : files.filter(Files::isRegularFile).filter(f -> !f.startsWith(Path.of("reference", "images"))).toList()) {
                        Path target = dir.resolve(folder).resolve(source.relativize(file).toString());
                        Files.createDirectories(target.getParent());
                        Files.copy(file, target);
                    }
                }
            }
            return Workspace.at(dir);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static Toolkit toolkit(Workspace workspace, Instant now, Images images) {
        return new Toolkit(workspace, Clock.fixed(now, ZoneOffset.UTC), null, images::bytes,
                () -> FxRates.parseValet(fixture("boc/observations.json")));
    }

    public static SourceConfig source(Workspace workspace, String code) {
        return workspace.source(code);
    }

    public static final class Images {

        private final Map<String, Integer> seeds = new HashMap<>();

        public Images same(String url, String asUrl) {
            seeds.put(url, seed(asUrl));
            return this;
        }

        private int seed(String url) {
            return seeds.getOrDefault(url, Math.abs(url.hashCode()));
        }

        public byte[] bytes(String url) {
            int seed = seed(url);
            BufferedImage image = new BufferedImage(90, 120, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = image.createGraphics();
            java.util.Random random = new java.util.Random(seed);
            for (int i = 0; i < 12; i++) {
                g.setColor(new Color(random.nextInt(256), random.nextInt(256), random.nextInt(256)));
                g.fillRect(random.nextInt(90), random.nextInt(120), 10 + random.nextInt(60), 10 + random.nextInt(60));
            }
            g.dispose();
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                ImageIO.write(image, "png", out);
                return out.toByteArray();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
