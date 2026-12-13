package ca.evan.moonwatch.reference;

import java.math.BigDecimal;

public record Comp(int row, int design, String saleDate, String venue, BigDecimal price, String currency,
                   String premiumIncluded, String edition, String conditionSummary, String backed, String trimmed,
                   String url) {
}
