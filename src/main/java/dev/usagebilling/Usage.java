package dev.usagebilling;

import dev.usagebilling.engine.Invoicing;
import dev.usagebilling.engine.Invoicing.Slot;
import dev.usagebilling.engine.Price;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Takes in usage events and keeps a running total for every customer, month and meter. */
@Service
public class Usage {

    public record Event(String customer, String id, String meter, Instant at, long quantity) {}

    /**
     * @param added events seen for the first time
     * @param repeated events already counted, so ignored
     * @param conflicts ids that were sent before with different contents; the first version stands
     */
    public record Receipt(int added, int repeated, List<String> conflicts) {}

    private static final Duration CLOCK_DRIFT = Duration.ofMinutes(10);
    private static final String SENT = "unnest(?::text[], ?::text[], ?::text[], ?::timestamptz[], ?::bigint[])";

    private final JdbcTemplate db;
    private final Prices prices;
    private final Clock clock;

    Usage(JdbcTemplate db, Prices prices, Clock clock) {
        this.db = db;
        this.prices = prices;
        this.clock = clock;
    }

    /** All or nothing: after a crash or an error, send the whole batch again. */
    @Transactional
    public Receipt add(List<Event> batch) {
        check(batch);
        // Batches that share events lock them in the same order, so they can't deadlock.
        List<Event> events = batch.stream()
                .sorted(Comparator.comparing(Event::customer).thenComparing(Event::id))
                .toList();
        // One statement stores the new events and counts exactly those.
        int added = db.query(con -> bind(con.prepareStatement("""
                with fresh as (
                    insert into event (customer, id, meter, at, quantity)
                    select * from %s
                    on conflict do nothing
                    returning customer, to_char(at at time zone 'UTC', 'YYYY-MM') as month, meter, quantity
                ), totals as (
                    insert into usage
                    select customer, month, meter, sum(quantity) from fresh
                    group by 1, 2, 3 order by 1, 2, 3
                    on conflict (customer, month, meter)
                        do update set quantity = usage.quantity + excluded.quantity
                )
                select count(*) from fresh""".formatted(SENT)), events), (rs, i) -> rs.getInt(1)).getFirst();
        int repeated = events.size() - added;
        return new Receipt(added, repeated, repeated == 0 ? List.of() : conflicts(events));
    }

    private List<String> conflicts(List<Event> events) {
        return db.query(con -> bind(con.prepareStatement("""
                select distinct sent.id
                from %s as sent (customer, id, meter, at, quantity)
                join event e using (customer, id)
                where (e.meter, e.at, e.quantity) <> (sent.meter, sent.at, sent.quantity)
                order by 1""".formatted(SENT)), events), (rs, i) -> rs.getString(1));
    }

    private static PreparedStatement bind(PreparedStatement sql, List<Event> events) throws SQLException {
        array(sql, 1, "text", events, Event::customer);
        array(sql, 2, "text", events, Event::id);
        array(sql, 3, "text", events, Event::meter);
        array(sql, 4, "timestamptz", events, e -> e.at().toString());
        array(sql, 5, "bigint", events, Event::quantity);
        return sql;
    }

    private static void array(PreparedStatement sql, int at, String type, List<Event> events, Function<Event, Object> field)
            throws SQLException {
        sql.setArray(at, sql.getConnection().createArrayOf(type, events.stream().map(field).toArray()));
    }

    private void check(List<Event> batch) {
        if (batch.isEmpty() || batch.size() > 10_000) throw new BadRequest("send 1 to 10,000 events at a time");
        Instant latest = clock.instant().plus(CLOCK_DRIFT);
        Set<Slot> slots = new HashSet<>();
        for (Event e : batch) {
            if (blank(e.customer()) || blank(e.id()) || blank(e.meter()) || e.at() == null) {
                throw new BadRequest("every event needs a customer, id, meter and time");
            }
            if (e.at().isAfter(latest)) throw new BadRequest("event " + e.id() + " is in the future");
            slots.add(new Slot(month(e.at()), e.meter()));
        }
        List<Price> known = prices.all();
        try {
            slots.forEach(slot -> Invoicing.priceFor(slot, known));
        } catch (IllegalArgumentException e) {
            throw new BadRequest(e.getMessage());
        }
    }

    private static boolean blank(String text) {
        return text == null || text.isBlank();
    }

    static String month(Instant at) {
        return YearMonth.from(at.atOffset(ZoneOffset.UTC)).toString();
    }
}
