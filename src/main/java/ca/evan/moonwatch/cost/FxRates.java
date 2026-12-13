package ca.evan.moonwatch.cost;

import ca.evan.moonwatch.source.Http;
import ca.evan.moonwatch.util.Json;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Iterator;
import java.util.Map;
import java.util.TreeMap;

public final class FxRates {

    public static final String VALET_URL =
            "https://www.bankofcanada.ca/valet/observations/FXUSDCAD,FXJPYCAD,FXGBPCAD,FXEURCAD,FXAUDCAD/json?recent=5";

    private final Map<String, BigDecimal> cadPerUnit;

    public FxRates(Map<String, BigDecimal> cadPerUnit) {
        Map<String, BigDecimal> rates = new TreeMap<>(cadPerUnit);
        rates.put("CAD", BigDecimal.ONE);
        this.cadPerUnit = rates;
    }

    public static FxRates load(Path workDir, Http http, LocalDate today) {
        Path cache = workDir.resolve("fx-" + today + ".json");
        try {
            if (Files.exists(cache)) {
                return new FxRates(Json.MAPPER.readValue(cache.toFile(), new TypeReference<Map<String, BigDecimal>>() {
                }));
            }
            FxRates rates = parseValet(http.get(VALET_URL));
            Files.createDirectories(workDir);
            Json.MAPPER.writeValue(cache.toFile(), rates.cadPerUnit);
            return rates;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot load FX rates", e);
        }
    }

    public static FxRates parseValet(String json) {
        try {
            Map<String, BigDecimal> rates = new TreeMap<>();
            for (JsonNode observation : Json.MAPPER.readTree(json).path("observations")) {
                Iterator<Map.Entry<String, JsonNode>> fields = observation.fields();
                while (fields.hasNext()) {
                    Map.Entry<String, JsonNode> field = fields.next();
                    if (field.getKey().startsWith("FX") && field.getValue().has("v")) {
                        rates.put(field.getKey().substring(2, 5), new BigDecimal(field.getValue().path("v").asText()));
                    }
                }
            }
            if (rates.isEmpty()) {
                throw new IllegalArgumentException("No FX observations in Bank of Canada response");
            }
            return new FxRates(rates);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Malformed Bank of Canada response", e);
        }
    }

    public BigDecimal toCad(BigDecimal amount, String currency) {
        if (amount == null) {
            return null;
        }
        BigDecimal rate = cadPerUnit.get(currency == null ? "CAD" : currency.toUpperCase());
        if (rate == null) {
            throw new IllegalArgumentException("No FX rate for " + currency);
        }
        return amount.multiply(rate).setScale(2, RoundingMode.HALF_UP);
    }

    public Map<String, BigDecimal> rates() {
        return Map.copyOf(cadPerUnit);
    }
}
