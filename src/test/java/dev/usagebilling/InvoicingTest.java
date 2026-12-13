package dev.usagebilling;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.usagebilling.engine.Invoicing;
import dev.usagebilling.engine.Invoicing.Billed;
import dev.usagebilling.engine.Invoicing.Line;
import dev.usagebilling.engine.Invoicing.Slot;
import dev.usagebilling.engine.Price;
import dev.usagebilling.engine.Price.Tier;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

class InvoicingTest {

    // $0.01 each for the first 1,000, then half a cent.
    private static final Price JAN = price("2026-01", new Tier(1000L, 10_000), new Tier(null, 5_000));
    private static final Price MAR = price("2026-03", new Tier(null, 20_000));
    private static final List<Price> PRICES = List.of(JAN, MAR);

    private static Price price(String from, Tier... tiers) {
        return new Price("calls", from, List.of(tiers));
    }

    private static Slot calls(String month) {
        return new Slot(month, "calls");
    }

    @Test
    void chargesEachUnitAtItsOwnTier() {
        assertEquals(0, JAN.cents(0));
        assertEquals(1000, JAN.cents(1000));
        assertEquals(1001, JAN.cents(1001)); // half a cent rounds up
        assertEquals(1500, JAN.cents(2000));
        assertEquals(0, JAN.cents(-5));
        assertThrows(ArithmeticException.class, () -> JAN.cents(Long.MAX_VALUE)); // never a wrong number
    }

    @Test
    void refusesBrokenTiers() {
        Tier ten = new Tier(10L, 1);
        Tier rest = new Tier(null, 1);
        assertThrows(IllegalArgumentException.class, () -> price("2026-01"));
        assertThrows(IllegalArgumentException.class, () -> price("2026-01", ten));
        assertThrows(IllegalArgumentException.class, () -> price("2026-01", rest, rest));
        assertThrows(IllegalArgumentException.class, () -> price("2026-01", ten, ten, rest));
    }

    @Test
    void lateUsageIsChargedAtItsOwnMonthsPriceAndTier() {
        var usage = Map.of(calls("2026-02"), 1500L, calls("2026-03"), 10L);
        var billed = Map.of(calls("2026-02"), new Billed(900, 900));
        assertEquals(
                List.of(new Line(calls("2026-03"), 10, 20), new Line(calls("2026-02"), 600, 350)),
                Invoicing.close("2026-03", usage, billed, PRICES));
    }

    @Test
    void aCorrectionBecomesACredit() {
        var billed = Map.of(calls("2026-01"), new Billed(500, 500));
        var lines = Invoicing.close("2026-02", Map.of(calls("2026-01"), 400L), billed, PRICES);
        assertEquals(List.of(new Line(calls("2026-01"), -100, -100)), lines);
    }

    @Test
    void usageAfterTheMonthWaits() {
        assertEquals(List.of(), Invoicing.close("2026-01", Map.of(calls("2026-02"), 5L), Map.of(), PRICES));
    }

    /** Whatever order events arrive in, and whenever months close, the customer pays the same. */
    @Test
    void theTotalNeverDependsOnArrivalOrder() {
        Random random = new Random(7);
        for (int round = 0; round < 2_000; round++) {
            Map<Slot, Long> usage = new HashMap<>();
            Map<Slot, Billed> billed = new HashMap<>();
            long paid = 0;
            for (int close = 1; close <= 6; close++) {
                for (int i = random.nextInt(30); i > 0; i--) {
                    // Any month so far, or the next one. Sometimes a correction.
                    Slot slot = calls("2026-0" + (1 + random.nextInt(Math.min(6, close + 1))));
                    usage.merge(slot, (long) random.nextInt(-40, 400), Long::sum);
                }
                for (Line line : Invoicing.close("2026-0" + close, usage, billed, PRICES)) {
                    paid += line.cents();
                    billed.merge(line.slot(), new Billed(line.quantity(), line.cents()),
                            (a, b) -> new Billed(a.quantity() + b.quantity(), a.cents() + b.cents()));
                }
            }
            long owed = usage.entrySet().stream()
                    .mapToLong(e -> Invoicing.priceFor(e.getKey(), PRICES).cents(e.getValue())).sum();
            assertEquals(owed, paid);
        }
    }
}
