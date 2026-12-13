package ca.evan.moonwatch.reference;

import java.util.List;

public record Design(int number, String titleEn, String titleRomaji, String titleJa, List<String> aliases,
                     int premiumTier, String numberSource) {
}
