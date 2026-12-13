package ca.evan.moonwatch.listing;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@JsonPropertyOrder(alphabetic = true)
public record RunLogEntry(Instant startedAt, Instant endedAt, Map<String, Integer> counts, int analysesUsed,
                          List<String> errors) {
}
