package ca.evan.moonwatch.notify;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.time.Instant;

@JsonPropertyOrder(alphabetic = true)
public record Feedback(String listingId, String rating, String note, Instant receivedAt, String gmailMessageId) {
}
