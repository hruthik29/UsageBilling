package dev.usagebilling;

import dev.usagebilling.engine.Price;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Prices {

    private final JdbcTemplate db;

    Prices(JdbcTemplate db) {
        this.db = db;
    }

    /**
     * Prices are only ever added. A price for a month that has been invoiced would change what late
     * usage costs, so it is refused.
     */
    @Transactional
    public void add(Price price) {
        // Keeps an invoice from closing between the check and the insert.
        db.execute("lock table price in exclusive mode");
        String closed = db.queryForObject("select max(month) from invoice", String.class);
        if (closed != null && price.from().compareTo(closed) <= 0) {
            throw new BadRequest(closed + " is already invoiced, so prices can only change after it");
        }
        if (all().stream().anyMatch(p -> p.meter().equals(price.meter()) && p.from().equals(price.from()))) {
            throw new BadRequest(price.meter() + " already has a price from " + price.from());
        }
        for (int i = 0; i < price.tiers().size(); i++) {
            var tier = price.tiers().get(i);
            db.update("insert into price values (?, ?, ?, ?, ?)", price.meter(), price.from(), i, tier.upTo(), tier.micros());
        }
    }

    public List<Price> all() {
        return db.query("select meter, month, up_to, micros from price order by meter, month, tier", rs -> {
            List<Price> prices = new ArrayList<>();
            List<Price.Tier> tiers = new ArrayList<>();
            while (rs.next()) {
                tiers.add(new Price.Tier(rs.getObject(3, Long.class), rs.getLong(4)));
                if (tiers.getLast().upTo() == null) { // the last tier
                    prices.add(new Price(rs.getString(1), rs.getString(2), tiers));
                    tiers.clear();
                }
            }
            return prices;
        });
    }
}
