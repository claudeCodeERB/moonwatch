package ca.evan.moonwatch.cost;

import ca.evan.moonwatch.config.AppConfig;

import java.math.BigDecimal;
import java.math.RoundingMode;

public class LandedCostCalculator {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final AppConfig.Cost cost;
    private final FxRates fx;

    public LandedCostCalculator(AppConfig.Cost cost, FxRates fx) {
        this.cost = cost;
        this.fx = fx;
    }

    public LandedCost calculate(BigDecimal price, String currency, BigDecimal buyersPremiumPct, String country) {
        BigDecimal priceCad = fx.toCad(price, currency);
        BigDecimal premium = pct(priceCad, buyersPremiumPct);
        BigDecimal shipping = cost.shippingFor(country).setScale(2, RoundingMode.HALF_UP);
        boolean imported = country != null && !country.equalsIgnoreCase("CA");
        BigDecimal dutiable = priceCad.add(premium).add(shipping);
        BigDecimal duty = imported ? pct(dutiable, cost.dutyPct()) : zero();
        BigDecimal hst = pct(dutiable.add(duty), cost.hstPct());
        BigDecimal total = dutiable.add(duty).add(hst);
        String note = imported ? "import from " + country + ", HST charged at the border" : "domestic purchase";
        return new LandedCost(priceCad, premium, shipping, duty, hst, total, note);
    }

    private static BigDecimal pct(BigDecimal amount, BigDecimal pct) {
        return amount.multiply(pct).divide(HUNDRED, 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }
}
