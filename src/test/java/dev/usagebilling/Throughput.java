package dev.usagebilling;

import dev.usagebilling.Usage.Event;
import dev.usagebilling.engine.Price;
import dev.usagebilling.engine.Price.Tier;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** How many events a second? Run with: ./mvnw test -Dtest=Throughput -Dbench=true */
@SpringBootTest
@Import(Database.class)
@EnabledIfSystemProperty(named = "bench", matches = "true")
class Throughput {

    private static final int SENDERS = 4;
    private static final int BATCHES = 250;
    private static final int SIZE = 1_000;

    @Autowired Usage usage;
    @Autowired Prices prices;
    @Autowired Invoices invoices;

    @Test
    void measure() throws Exception {
        prices.add(new Price("calls", "2026-01", List.of(new Tier(null, 1_000))));
        send(20, "warm-up"); // the JVM is slow at first
        long start = System.nanoTime();
        int added = send(BATCHES, "run");
        double seconds = (System.nanoTime() - start) / 1e9;
        start = System.nanoTime();
        invoices.close("run-0", "2026-01");
        System.out.printf("BENCH %,d deliveries, %,d new, %.1f s, %,.0f a second; closing took %.0f ms%n",
                SENDERS * BATCHES * SIZE, added, seconds, SENDERS * BATCHES * SIZE / seconds, (System.nanoTime() - start) / 1e6);
    }

    /** One event in ten was sent before. 100 customers, over four months. */
    private int send(int batches, String name) throws Exception {
        List<Callable<Integer>> work = new ArrayList<>();
        for (int s = 0; s < SENDERS; s++) {
            int sender = s;
            work.add(() -> {
                int added = 0;
                for (int b = 0; b < batches; b++) {
                    List<Event> batch = new ArrayList<>(SIZE);
                    for (int i = 0; i < SIZE; i++) {
                        int n = b * SIZE + i - (i % 10 == 9 ? 5 : 0);
                        var at = Instant.parse("2026-0%d-11T00:00:00Z".formatted(1 + n % 4)).plusSeconds(n);
                        batch.add(new Event(name + "-" + n % 100, sender + "-" + n, "calls", at, 1));
                    }
                    added += usage.add(batch).added();
                }
                return added;
            });
        }
        int added = 0;
        try (var pool = Executors.newFixedThreadPool(SENDERS)) {
            for (var done : pool.invokeAll(work)) added += done.get();
        }
        return added;
    }
}
