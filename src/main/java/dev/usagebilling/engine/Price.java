package dev.usagebilling.engine;

import java.util.List;

/**
 * What a meter costs from a given month on, in graduated tiers: each unit is charged at the rate of
 * the tier it falls in.
 *
 * @param from first month it applies to, such as "2026-03"
 */
public record Price(String meter, String from, List<Tier> tiers) {

    /**
     * @param upTo last unit in this tier, or null for the rest
     * @param micros millionths of a dollar per unit
     */
    public record Tier(Long upTo, long micros) {}

    public Price {
        tiers = List.copyOf(tiers);
        if (tiers.isEmpty()) throw new IllegalArgumentException("a price needs at least one tier");
        long previous = 0;
        for (int i = 0; i < tiers.size(); i++) {
            Tier tier = tiers.get(i);
            if (tier.micros() < 0) throw new IllegalArgumentException("a price can't be negative");
            if ((tier.upTo() == null) != (i == tiers.size() - 1)) {
                throw new IllegalArgumentException("only the last tier has no upper limit");
            }
            if (tier.upTo() != null) {
                if (tier.upTo() <= previous) throw new IllegalArgumentException("tiers must go up");
                previous = tier.upTo();
            }
        }
    }

    /** Exact cost, rounded to a cent only at the very end. Corrections can't take it below zero. */
    public long cents(long quantity) {
        long micros = 0;
        long start = 0;
        for (Tier tier : tiers) {
            long end = tier.upTo() == null ? quantity : Math.min(quantity, tier.upTo());
            if (end <= start) break;
            micros = Math.addExact(micros, Math.multiplyExact(end - start, tier.micros()));
            start = end;
        }
        return Math.addExact(micros, 5_000) / 10_000;
    }
}
