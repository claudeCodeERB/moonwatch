package ca.evan.moonwatch.notify;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.time.Instant;
import java.util.List;

@JsonPropertyOrder(alphabetic = true)
public record Notification(String kind, List<String> listingIds, String gmailMessageId, String gmailThreadId,
                           Instant sentAt) {
}
