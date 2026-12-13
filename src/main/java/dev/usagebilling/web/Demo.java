package dev.usagebilling.web;

import dev.usagebilling.engine.Invoicing;
import dev.usagebilling.engine.Invoicing.Billed;
import dev.usagebilling.engine.Invoicing.Line;
import dev.usagebilling.engine.Invoicing.Slot;
import dev.usagebilling.engine.Price;
import dev.usagebilling.engine.Price.Tier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.teavm.jso.JSExport;

/** Three months of one customer's events, billed three ways. Runs in the browser through TeaVM. */
public final class Demo {

    private static final int PER_MONTH = 3_000;
    private static final int DAYS = 30;
    private static final int MONTHS = 3;
    // $2 per thousand calls for the first 200,000 each month, then $1.
    private static final List<Price> PRICES =
            List.of(new Price("api calls", "2026-01", List.of(new Tier(200_000L, 2_000), new Tier(null, 1_000))));

    private record Event(int id, int sent, int arrives, long quantity) {}

    private Demo() {}

    public static void main(String[] args) {}

    /**
     * @param late percent of events held up for 1 to 20 days
     * @param repeated percent of events delivered twice
     */
    @JSExport
    public static String run(int late, int repeated, int seed) {
        Random random = new Random(seed);
        List<Event> arrivals = new ArrayList<>();
        Map<Slot, Long> truth = new HashMap<>();
        for (int id = 0; id < PER_MONTH * MONTHS; id++) {
            int sent = random.nextInt(DAYS * MONTHS);
            int arrives = sent + (random.nextInt(100) < late ? 1 + random.nextInt(20) : 0);
            Event event = new Event(id, sent, arrives, 1 + random.nextInt(200));
            arrivals.add(event);
            if (random.nextInt(100) < repeated) arrivals.add(event);
            truth.merge(slot(sent), event.quantity(), Long::sum);
        }

        Set<Integer> seen = new HashSet<>();
        Map<Slot, Long> usage = new HashMap<>();
        Map<Slot, Billed> billed = new HashMap<>();
        Map<Slot, Long> onArrival = new HashMap<>(); // counts everything, in the month it turned up
        Map<Slot, Long> inTime = new HashMap<>(); // drops repeats, and anything after the invoice
        StringBuilder invoices = new StringBuilder();
        long total = 0;
        for (int month = 0; month <= MONTHS; month++) {
            for (Event e : arrivals) {
                if (e.arrives() / DAYS != month) continue;
                onArrival.merge(slot(e.arrives()), e.quantity(), Long::sum);
                if (!seen.add(e.id())) continue;
                usage.merge(slot(e.sent()), e.quantity(), Long::sum);
                if (e.sent() / DAYS == month) inTime.merge(slot(e.sent()), e.quantity(), Long::sum);
            }
            String name = slot(month * DAYS).month();
            StringBuilder lines = new StringBuilder();
            for (Line line : Invoicing.close(name, usage, billed, PRICES)) {
                total += line.cents();
                billed.merge(line.slot(), new Billed(line.quantity(), line.cents()),
                        (a, b) -> new Billed(a.quantity() + b.quantity(), a.cents() + b.cents()));
                lines.append(lines.isEmpty() ? "" : ",").append("{\"month\":\"").append(line.slot().month())
                        .append("\",\"quantity\":").append(line.quantity()).append(",\"cents\":").append(line.cents()).append('}');
            }
            invoices.append(month == 0 ? "" : ",").append("{\"month\":\"").append(name).append("\",\"lines\":[").append(lines).append("]}");
        }
        return "{\"owed\":" + cost(truth) + ",\"onArrival\":" + cost(onArrival) + ",\"inTime\":" + cost(inTime)
                + ",\"exact\":" + total + ",\"events\":" + PER_MONTH * MONTHS + ",\"deliveries\":" + arrivals.size()
                + ",\"invoices\":[" + invoices + "]}";
    }

    private static Slot slot(int day) {
        return new Slot("2026-0" + (1 + day / DAYS), "api calls");
    }

    private static long cost(Map<Slot, Long> usage) {
        long cents = 0;
        for (var e : usage.entrySet()) cents += Invoicing.priceFor(e.getKey(), PRICES).cents(e.getValue());
        return cents;
    }
}
