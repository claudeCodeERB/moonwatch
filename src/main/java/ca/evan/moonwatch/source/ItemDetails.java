package ca.evan.moonwatch.source;

import ca.evan.moonwatch.listing.Shipping;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;

public record ItemDetails(String condition, Map<String, String> specifics, String returns, String description,
                          Shipping shipping) {

    public ItemDetails {
        specifics = specifics == null ? Map.of() : Map.copyOf(specifics);
    }

    public Optional<String> declaredReproduction() {
        return specifics.entrySet().stream()
                .filter(e -> e.getKey().toLowerCase(Locale.ROOT).contains("reproduction")
                        && e.getValue().toLowerCase(Locale.ROOT).contains("reproduction"))
                .map(e -> e.getKey() + ": " + e.getValue())
                .findFirst();
    }
}
