package ca.evan.moonwatch.listing;

import java.math.BigDecimal;

public record Shipping(String fromCountry, BigDecimal cost, String currency) {

    public boolean quoted() {
        return cost != null && currency != null;
    }
}
