package ca.evan.moonwatch.notify;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.util.List;

@JsonPropertyOrder(alphabetic = true)
public record OutboxEmail(String kind, String to, String subject, String bodyText, String bodyHtml,
                          List<String> listingIds, List<Attachment> attachments) {

    public OutboxEmail {
        attachments = attachments == null ? List.of() : List.copyOf(attachments);
    }

    @JsonPropertyOrder(alphabetic = true)
    public record Attachment(String path, String filename, String mimeType, String sha256, boolean inline) {
    }
}
