package ca.evan.moonwatch.notify;

import ca.evan.moonwatch.cost.LandedCost;
import ca.evan.moonwatch.decision.DecisionRules;
import ca.evan.moonwatch.listing.Listing;
import ca.evan.moonwatch.source.Text;
import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class AlertRenderer {

    public static final String AUCTION_DAY = "AUCTION_DAY";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH);

    private final String to;
    private final String prefix;
    private final ZoneId zone;

    public AlertRenderer(String to, String prefix, ZoneId zone) {
        this.to = to;
        this.prefix = prefix == null ? "[Moon]" : prefix;
        this.zone = zone;
    }

    public OutboxEmail render(Listing listing, String sourceName, int tier, JsonNode assessment, LandedCost cost,
                              DecisionRules.Evaluation evaluation, Instant now, String earlierAssessment,
                              OutboxEmail.Attachment photo) {
        JsonNode valuation = assessment.path("valuation");
        String design = designLabel(assessment);
        String fair = "CA$" + money(valuation.path("fair_hammer_low_cad").decimalValue()) + " to "
                + money(valuation.path("fair_hammer_high_cad").decimalValue()) + " fair";
        StringBuilder subject = new StringBuilder();
        boolean ending = listing.auctionEndsAt() != null && Duration.between(now, listing.auctionEndsAt()).toHours() < 24;
        if (ending) {
            subject.append("[ENDING] ");
        }
        if (evaluation.rule().equals("price drop")) {
            subject.append("[PRICE DROP] ");
        }
        if (DecisionRules.framed(assessment)) {
            subject.append("[FRAMED] ");
        }
        subject.append(prefix).append(' ').append(design).append(" · CA$").append(money(cost.totalCad()))
                .append(" landed vs ").append(fair);
        if (listing.auctionEndsAt() != null) {
            subject.append(" · ends ").append(DAY.format(listing.auctionEndsAt().atZone(zone)));
        }
        List<String> lines = new ArrayList<>();
        framedWarning(assessment, lines, "seller");
        lines.add("Why: " + evaluation.rule() + ", deal ratio " + evaluation.dealRatio() + " (condition-adjusted fair midpoint CA$"
                + money(evaluation.fairMidAdjustedCad()) + " / landed CA$" + money(cost.totalCad()) + ")");
        lines.add("Listing: " + listing.url());
        lines.add("Source: " + sourceName + " (trust tier " + tier + ")");
        lines.add("Asking: " + listing.price().toPlainString() + " " + listing.currency()
                + (listing.auctionEndsAt() == null ? "" : ", auction ends " + listing.auctionEndsAt().atZone(zone)));
        lines.add("");
        lines.add("Summary: " + assessment.path("summary").asText());
        lines.add("Edition: " + assessment.path("edition").path("assessment").asText() + " ("
                + assessment.path("edition").path("confidence").asText() + " confidence)"
                + marginNote(assessment));
        lines.add("Impression: " + impressionNote(assessment));
        lines.add("Condition: " + assessment.path("condition").path("overall").asText() + ", photos "
                + assessment.path("condition").path("photo_quality").asText());
        for (JsonNode flag : assessment.path("condition").path("flags")) {
            lines.add("  - " + flag.path("type").asText() + " (" + flag.path("severity").asText() + "): " + flag.path("evidence").asText());
        }
        lines.add("");
        lines.add("Landed cost: " + cost.describe() + " (" + cost.note() + ")");
        lines.add("Valuation: " + valuation.path("reasoning").asText());
        lines.add("Comps used (comps.csv rows): " + valuation.path("comps_used"));
        if (assessment.path("questions_for_seller").size() > 0) {
            lines.add("");
            lines.add("Ask the seller:");
            assessment.path("questions_for_seller").forEach(q -> lines.add("  - " + q.asText()));
        }
        if (earlierAssessment != null) {
            lines.add("");
            lines.add("Seen before: " + earlierAssessment);
        }
        lines.add("");
        lines.add("Photos:");
        listing.imageUrls().stream().limit(6).forEach(u -> lines.add("  " + u));
        lines.add("");
        lines.add("Photo analysis is triage, not authentication: ask for a condition report before buying.");
        lines.add("Reply with \"good\" or \"bad\" on the first line (plus an optional note) to tune future alerts.");
        String text = String.join("\n", lines);
        return new OutboxEmail("ALERT", to, subject.toString(), text, html(lines, listing, photo), List.of(listing.id()),
                photo == null ? List.of() : List.of(photo));
    }

    public OutboxEmail renderAuctionDay(Listing listing, String sourceName, JsonNode assessment, BigDecimal fairMid,
                                        BigDecimal bar, BigDecimal dealBid, BigDecimal fairBid, LandedCost fairCost,
                                        OutboxEmail.Attachment photo) {
        JsonNode valuation = assessment.path("valuation");
        String design = designLabel(assessment);
        String currency = listing.currency();
        String day = DAY.format(listing.auctionEndsAt().atZone(zone));
        String subject = "[AUCTION TODAY] " + (DecisionRules.framed(assessment) ? "[FRAMED] " : "") + prefix + " " + design + " · fair CA$" + money(fairMid) + " landed · "
                + (dealBid == null ? "no " + bar + "x deal possible" : "bid up to " + currency + " " + money(dealBid) + " for a " + bar + "x deal");
        List<String> lines = new ArrayList<>();
        framedWarning(assessment, lines, "auction house");
        lines.add("This lot sells today (" + day + ") and moonwatch has no price for it, so this is a bid guide, not a deal alert.");
        lines.add("Fair value for this copy: CA$" + money(fairMid) + " landed (CA$" + money(valuation.path("fair_hammer_low_cad").decimalValue())
                + " to " + money(valuation.path("fair_hammer_high_cad").decimalValue()) + " for a very good copy, adjusted for the condition below).");
        lines.add(dealBid == null
                ? "No hammer price reaches a " + bar + "x deal once premium, shipping, duty and HST are added."
                : "Bid up to " + currency + " " + money(dealBid) + " (hammer) for a " + bar + "x deal.");
        lines.add("A hammer of " + currency + " " + money(fairBid) + " lands at fair value: " + fairCost.describe() + ".");
        lines.add("Listing: " + listing.url());
        lines.add("Source: " + sourceName + ". From the email: " + Text.truncate(listing.description() == null ? "" : listing.description(), 200));
        lines.add("");
        lines.add("Summary: " + assessment.path("summary").asText());
        lines.add("Edition: " + assessment.path("edition").path("assessment").asText() + " ("
                + assessment.path("edition").path("confidence").asText() + " confidence)" + marginNote(assessment));
        lines.add("Impression: " + impressionNote(assessment));
        lines.add("Condition: " + assessment.path("condition").path("overall").asText() + ", photos "
                + assessment.path("condition").path("photo_quality").asText());
        for (JsonNode flag : assessment.path("condition").path("flags")) {
            lines.add("  - " + flag.path("type").asText() + " (" + flag.path("severity").asText() + "): " + flag.path("evidence").asText());
        }
        lines.add("Valuation: " + valuation.path("reasoning").asText());
        lines.add("");
        lines.add("Photos:");
        listing.imageUrls().stream().limit(6).forEach(u -> lines.add("  " + u));
        lines.add("");
        lines.add("Photo analysis is triage, not authentication: ask the auction house for a condition report before bidding.");
        String text = String.join("\n", lines);
        return new OutboxEmail(AUCTION_DAY, to, subject, text, html(lines, listing, photo), List.of(listing.id()),
                photo == null ? List.of() : List.of(photo));
    }

    private static String html(List<String> lines, Listing listing, OutboxEmail.Attachment photo) {
        StringBuilder html = new StringBuilder("<div style=\"font-family:sans-serif\">");
        if (photo != null) {
            html.append("<p><a href=\"").append(escape(listing.url())).append("\"><img src=\"cid:att0\" alt=\"")
                    .append(escape(listing.title())).append("\" style=\"max-width:600px\"></a></p>");
        } else if (!listing.imageUrls().isEmpty()) {
            html.append("<p><a href=\"").append(escape(listing.url())).append("\"><img src=\"")
                    .append(escape(listing.imageUrls().getFirst())).append("\" style=\"max-width:360px\"></a></p>");
        }
        for (String line : lines) {
            String escaped = escape(line).replaceAll("(https?://\\S+)", "<a href=\"$1\">$1</a>");
            html.append(line.isEmpty() ? "<br>" : "<div>" + escaped.replace("  ", "&nbsp;&nbsp;") + "</div>");
        }
        return html.append("</div>").toString();
    }

    private static void framedWarning(JsonNode assessment, List<String> lines, String who) {
        if (DecisionRules.framed(assessment)) {
            lines.add("Publisher's marks are under the frame: ask the " + who + " to check under the mat before buying. Valued at "
                    + "the framed factor until the marks are confirmed.");
            lines.add("");
        }
    }

    static String marginNote(JsonNode assessment) {
        return switch (assessment.path("edition").path("publisher_margin").asText("")) {
            case "present" -> ", publisher marks in the left margin";
            case "absent" -> ", NO publisher marks in the left margin (trimmed or a later edition)";
            case "framed" -> ", publisher marks covered by the frame or mat";
            case "hidden" -> ", left margin not shown in the photos";
            default -> "";
        };
    }

    static String impressionNote(JsonNode assessment) {
        JsonNode impression = assessment.path("impression");
        if (impression.isMissingNode()) {
            return "not assessed";
        }
        StringBuilder note = new StringBuilder(impression.path("quality").asText() + " (" + impression.path("confidence").asText() + " confidence)");
        if (!impression.path("evidence").isEmpty()) {
            note.append(": ").append(impression.path("evidence").get(0).asText());
        }
        return note.toString();
    }

    static String designLabel(JsonNode assessment) {
        List<String> parts = new ArrayList<>();
        for (JsonNode design : assessment.path("designs")) {
            String number = design.path("stevenson_number").isInt() ? "#" + design.path("stevenson_number").asInt() + " " : "";
            parts.add(number + design.path("title_en").asText());
        }
        return parts.isEmpty() ? "Unidentified design" : String.join(" + ", parts);
    }

    static String money(BigDecimal amount) {
        NumberFormat format = NumberFormat.getIntegerInstance(Locale.CANADA);
        return format.format(amount.setScale(0, RoundingMode.HALF_UP));
    }

    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
