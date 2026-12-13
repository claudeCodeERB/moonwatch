package ca.evan.moonwatch.cost;

import ca.evan.moonwatch.TestSupport;
import ca.evan.moonwatch.config.AppConfig;
import ca.evan.moonwatch.config.Workspace;
import ca.evan.moonwatch.listing.Shipping;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LandedCostCalculatorTest {

    private static FxRates fx;
    private static LandedCostCalculator calculator;

    @BeforeAll
    static void setUp() {
        AppConfig config = Workspace.at(Path.of(".")).appConfig();
        fx = FxRates.parseValet(TestSupport.fixture("boc/observations.json"));
        calculator = new LandedCostCalculator(config.cost(), fx);
    }

    @Test
    void TC01_canadianDealer_calculate_addsDomesticShippingAndHst() {
        LandedCost cost = calculator.calculate(new BigDecimal("1000"), "CAD", BigDecimal.ZERO, "CA");

        assertEquals(new BigDecimal("1030.00"), cost.priceCad().add(cost.shippingCad()));
        assertEquals(new BigDecimal("133.90"), cost.hstCad());
        assertEquals(new BigDecimal("1163.90"), cost.totalCad());
    }

    @Test
    void TC02_usAuctionWithPremium_calculate_convertsThenAddsPremiumShippingAndHst() {
        LandedCost cost = calculator.calculate(new BigDecimal("500"), "USD", new BigDecimal("25"), "US");

        BigDecimal priceCad = fx.toCad(new BigDecimal("500"), "USD");
        BigDecimal premium = priceCad.multiply(new BigDecimal("0.25")).setScale(2, RoundingMode.HALF_UP);
        BigDecimal subtotal = priceCad.add(premium).add(new BigDecimal("60.00"));
        assertEquals(premium, cost.buyersPremiumCad());
        assertEquals(subtotal.add(subtotal.multiply(new BigDecimal("0.13")).setScale(2, RoundingMode.HALF_UP)), cost.totalCad());
    }

    @Test
    void TC03_japaneseDealerInYen_calculate_usesJapanShipping() {
        LandedCost cost = calculator.calculate(new BigDecimal("80000"), "JPY", BigDecimal.ZERO, "JP");

        assertEquals(fx.toCad(new BigDecimal("80000"), "JPY"), cost.priceCad());
        assertEquals(new BigDecimal("90.00"), cost.shippingCad());
        assertEquals(cost.priceCad().add(cost.shippingCad()).add(cost.hstCad()), cost.totalCad());
    }

    @Test
    void TC04_sellerShippingQuote_calculate_usesQuoteAndItemCountry() {
        LandedCost quoted = calculator.calculate(new BigDecimal("100"), "USD", BigDecimal.ZERO, "JP",
                new Shipping("JP", new BigDecimal("10"), "USD"));
        LandedCost estimated = calculator.calculate(new BigDecimal("100"), "USD", BigDecimal.ZERO, "JP");

        assertEquals(fx.toCad(new BigDecimal("10"), "USD"), quoted.shippingCad());
        assertEquals(new BigDecimal("90.00"), estimated.shippingCad());
        assertTrue(quoted.note().contains("import from JP") && quoted.note().contains("seller's shipping quote"));
    }
}
