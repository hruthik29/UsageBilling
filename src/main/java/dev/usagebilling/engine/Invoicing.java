package dev.usagebilling.engine;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * The whole idea: an invoice never edits an earlier one. It works out what every month should have
 * cost, given all usage known now, and charges the difference from what was already billed.
 */
public final class Invoicing {

    /** One meter in one month, such as "2026-03". */
    public record Slot(String month, String meter) {}

    /** Everything already charged for a slot, over all earlier invoices. */
    public record Billed(long quantity, long cents) {}

    /**
     * @param quantity units this line adds; negative when usage was corrected down
     * @param cents what it adds to the bill; negative is a credit
     */
    public record Line(Slot slot, long quantity, long cents) {}

    private Invoicing() {}

    /**
     * The lines of the invoice for {@code month}. Usage that turned up late for an earlier month is
     * charged at that month's price and that month's tier.
     */
    public static List<Line> close(
            String month, Map<Slot, Long> usage, Map<Slot, Billed> billed, List<Price> prices) {
        List<Line> lines = new ArrayList<>();
        usage.forEach((slot, quantity) -> {
            if (slot.month().compareTo(month) > 0) return;
            Billed before = billed.getOrDefault(slot, new Billed(0, 0));
            if (quantity == before.quantity()) return;
            long cents = priceFor(slot, prices).cents(quantity);
            lines.add(new Line(slot, quantity - before.quantity(), cents - before.cents()));
        });
        lines.sort(Comparator.comparing((Line l) -> l.slot().month())
                .reversed()
                .thenComparing(l -> l.slot().meter()));
        return lines;
    }

    public static Price priceFor(Slot slot, List<Price> prices) {
        return prices.stream()
                .filter(p -> p.meter().equals(slot.meter()) && p.from().compareTo(slot.month()) <= 0)
                .max(Comparator.comparing(Price::from))
                .orElseThrow(() -> new IllegalArgumentException(
                        "no price for " + slot.meter() + " in " + slot.month()));
    }
}
