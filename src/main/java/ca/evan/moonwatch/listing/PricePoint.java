package ca.evan.moonwatch.listing;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.math.BigDecimal;
import java.time.Instant;

@JsonPropertyOrder(alphabetic = true)
public record PricePoint(String listingId, BigDecimal price, String currency, Instant seenAt) {
}
