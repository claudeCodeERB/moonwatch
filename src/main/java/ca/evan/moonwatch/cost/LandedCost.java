package ca.evan.moonwatch.cost;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.math.BigDecimal;

@JsonPropertyOrder(alphabetic = true)
public record LandedCost(BigDecimal priceCad, BigDecimal buyersPremiumCad, BigDecimal shippingCad,
                         BigDecimal dutyCad, BigDecimal hstCad, BigDecimal totalCad, String note) {

    public String describe() {
        return "price CA$%s + premium and fees CA$%s + shipping CA$%s + duty CA$%s + HST CA$%s = CA$%s".formatted(
                priceCad.toPlainString(), buyersPremiumCad.toPlainString(), shippingCad.toPlainString(),
                dutyCad.toPlainString(), hstCad.toPlainString(), totalCad.toPlainString());
    }
}
