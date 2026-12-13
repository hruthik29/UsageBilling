package dev.usagebilling;

import dev.usagebilling.engine.Invoicing;
import dev.usagebilling.engine.Invoicing.Billed;
import dev.usagebilling.engine.Invoicing.Line;
import dev.usagebilling.engine.Invoicing.Slot;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Invoices {

    public record Invoice(String customer, String month, long cents, List<Line> lines) {}

    private final JdbcTemplate db;
    private final Prices prices;
    private final Clock clock;

    Invoices(JdbcTemplate db, Prices prices, Clock clock) {
        this.db = db;
        this.prices = prices;
        this.clock = clock;
    }

    /**
     * Close a month. Doing it twice returns the same invoice. Events can keep arriving meanwhile:
     * any that miss this invoice are picked up by the next one.
     */
    @Transactional
    public Invoice close(String customer, String month) {
        // One invoice at a time for each customer, or two could charge for the same late usage.
        db.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> {}, customer);
        db.execute("lock table price in row share mode"); // prices can't change underneath
        Optional<Invoice> existing = find(customer, month);
        if (existing.isPresent()) return existing.get();

        if (month.compareTo(Usage.month(clock.instant())) >= 0) throw new BadRequest(month + " isn't over yet");
        String last = db.queryForObject("select max(month) from invoice where customer = ?", String.class, customer);
        if (last != null && last.compareTo(month) > 0) throw new BadRequest(last + " is already invoiced");

        Map<Slot, Long> usage = new HashMap<>();
        db.query("select month, meter, quantity from usage where customer = ? and month <= ?",
                rs -> { usage.put(new Slot(rs.getString(1), rs.getString(2)), rs.getLong(3)); }, customer, month);
        Map<Slot, Billed> billed = new HashMap<>();
        db.query("""
                select usage_month, meter, sum(quantity), sum(cents) from invoice_line
                where customer = ? group by 1, 2""",
                rs -> {
                    billed.put(new Slot(rs.getString(1), rs.getString(2)), new Billed(rs.getLong(3), rs.getLong(4)));
                }, customer);

        List<Line> lines = Invoicing.close(month, usage, billed, prices.all());
        db.update("insert into invoice (customer, month) values (?, ?)", customer, month);
        for (Line line : lines) {
            db.update("insert into invoice_line values (?, ?, ?, ?, ?, ?)",
                    customer, month, line.slot().month(), line.slot().meter(), line.quantity(), line.cents());
        }
        return invoice(customer, month, lines);
    }

    public Optional<Invoice> find(String customer, String month) {
        Boolean exists = db.queryForObject(
                "select exists (select from invoice where customer = ? and month = ?)", Boolean.class, customer, month);
        if (!Boolean.TRUE.equals(exists)) return Optional.empty();
        List<Line> lines = db.query("""
                select usage_month, meter, quantity, cents from invoice_line
                where customer = ? and invoice = ? order by usage_month desc, meter""",
                (rs, i) -> new Line(new Slot(rs.getString(1), rs.getString(2)), rs.getLong(3), rs.getLong(4)), customer, month);
        return Optional.of(invoice(customer, month, lines));
    }

    private static Invoice invoice(String customer, String month, List<Line> lines) {
        return new Invoice(customer, month, lines.stream().mapToLong(Line::cents).sum(), lines);
    }
}
