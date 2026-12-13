package dev.usagebilling;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.usagebilling.Usage.Event;
import dev.usagebilling.engine.Price;
import dev.usagebilling.engine.Price.Tier;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@Import(Database.class)
class ServiceTest {

    @Autowired Usage usage;
    @Autowired Invoices invoices;
    @Autowired Prices prices;
    @Autowired JdbcTemplate db;
    @Autowired MockMvc web;

    @BeforeEach
    void clean() {
        db.execute("truncate price, event, usage, invoice, invoice_line");
        prices.add(new Price("calls", "2026-01", List.of(new Tier(1000L, 10_000), new Tier(null, 5_000))));
    }

    private static Event event(String id, String day, long quantity) {
        return new Event("acme", id, "calls", Instant.parse(day + "T12:00:00Z"), quantity);
    }

    @Test
    void aLateEventGoesOnTheNextInvoiceAtTheOldMonthsTier() {
        usage.add(List.of(event("a", "2026-01-10", 900)));
        assertEquals(900, invoices.close("acme", "2026-01").cents());
        usage.add(List.of(event("late", "2026-01-31", 600), event("b", "2026-02-01", 50)));
        var february = invoices.close("acme", "2026-02");
        assertEquals(50 + 350, february.cents());
        assertEquals("2026-01", february.lines().getLast().slot().month());
        assertEquals(900, invoices.close("acme", "2026-01").cents()); // the first invoice never changes
    }

    @Test
    void repeatsAreIgnoredAndChangedRepeatsAreReported() {
        usage.add(List.of(event("a", "2026-01-10", 5)));
        var b = event("b", "2026-01-10", 1);
        assertEquals(new Usage.Receipt(1, 2, List.of()), usage.add(List.of(event("a", "2026-01-10", 5), b, b)));
        assertEquals(List.of("a"), usage.add(List.of(event("a", "2026-01-10", 7))).conflicts());
        assertEquals(6, invoices.close("acme", "2026-01").lines().getFirst().quantity());
    }

    @Test
    void aBadEventRejectsTheWholeBatch() {
        var unpriced = new Event("acme", "x", "storage", Instant.parse("2026-01-05T00:00:00Z"), 1);
        assertThrows(BadRequest.class, () -> usage.add(List.of(event("a", "2026-01-10", 5), unpriced)));
        assertThrows(BadRequest.class, () -> usage.add(List.of(event("a", "2999-01-10", 5))));
        assertEquals(0, db.queryForObject("select count(*) from event", Integer.class));
    }

    @Test
    void pricesForInvoicedMonthsAreFixed() {
        invoices.close("acme", "2026-03");
        assertThrows(BadRequest.class, () -> prices.add(new Price("calls", "2026-02", List.of(new Tier(null, 99_000)))));
        prices.add(new Price("calls", "2026-04", List.of(new Tier(null, 99_000))));
    }

    /** Eight senders deliver the same events at once, in their own order, while months close. */
    @Test
    void nothingIsLostOrCountedTwiceUnderLoad() throws Exception {
        List<Event> events = IntStream.range(0, 6_000)
                .mapToObj(i -> event("e" + i, "2026-0%d-%02d".formatted(1 + i % 4, 1 + i % 28), 1 + i % 7)).toList();
        List<Callable<Integer>> work = new ArrayList<>();
        for (int sender = 0; sender < 8; sender++) {
            var shuffled = new ArrayList<>(events);
            Collections.shuffle(shuffled, new Random(sender));
            work.add(() -> {
                int added = 0;
                for (int i = 0; i < shuffled.size(); i += 200) added += usage.add(shuffled.subList(i, i + 200)).added();
                return added;
            });
        }
        for (int closer = 0; closer < 2; closer++) {
            work.add(() -> {
                for (int month = 1; month <= 3; month++) {
                    Thread.sleep(100);
                    invoices.close("acme", "2026-0" + month);
                }
                return 0;
            });
        }
        int added = 0;
        try (var pool = Executors.newFixedThreadPool(work.size())) {
            for (var done : pool.invokeAll(work)) added += done.get();
        }
        assertEquals(events.size(), added);

        invoices.close("acme", "2026-04");
        var price = prices.all().getFirst();
        long owed = IntStream.range(0, 4)
                .mapToLong(m -> price.cents(IntStream.range(0, 6_000).filter(i -> i % 4 == m).mapToLong(i -> 1 + i % 7).sum()))
                .sum();
        assertEquals(owed, db.queryForObject("select sum(cents) from invoice_line", Long.class));
    }

    @Test
    void worksOverHttp() throws Exception {
        send("/prices", """
                {"meter": "gb", "from": "2026-01", "tiers": [{"upTo": null, "micros": 250000}]}""").andExpect(status().isCreated());
        send("/events", """
                [{"customer": "acme", "id": "1", "meter": "gb", "at": "2026-01-03T10:00:00Z", "quantity": 8}]""")
                .andExpect(status().isOk()).andExpect(jsonPath("$.added").value(1));
        web.perform(put("/customers/acme/invoices/2026-01")).andExpect(jsonPath("$.cents").value(200));
        web.perform(get("/customers/acme/invoices/2026-01")).andExpect(jsonPath("$.lines[0].quantity").value(8));
        web.perform(get("/customers/acme/invoices/2026-02")).andExpect(status().isNotFound());
        web.perform(put("/customers/acme/invoices/january")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("write months like 2026-03"));
        web.perform(put("/customers/acme/invoices/2999-01")).andExpect(status().isBadRequest());
        send("/prices", "{\"meter\": \"x\", \"from\": \"2026-01\", \"tiers\": []}").andExpect(status().isBadRequest());
    }

    private ResultActions send(String path, String json) throws Exception {
        return web.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json));
    }
}
