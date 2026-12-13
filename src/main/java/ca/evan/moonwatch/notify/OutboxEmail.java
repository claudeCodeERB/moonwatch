package ca.evan.moonwatch.notify;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.util.List;

@JsonPropertyOrder(alphabetic = true)
public record OutboxEmail(String kind, String to, String subject, String bodyText, String bodyHtml,
                          List<String> listingIds) {
}
