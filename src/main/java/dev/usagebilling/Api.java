package dev.usagebilling;

import dev.usagebilling.Invoices.Invoice;
import dev.usagebilling.Usage.Event;
import dev.usagebilling.Usage.Receipt;
import dev.usagebilling.engine.Price;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class Api {

    /** Checked by hand so that the caller hears what is wrong with it. */
    record NewPrice(String meter, String from, List<Price.Tier> tiers) {}

    private final Prices prices;
    private final Usage usage;
    private final Invoices invoices;

    Api(Prices prices, Usage usage, Invoices invoices) {
        this.prices = prices;
        this.usage = usage;
        this.invoices = invoices;
    }

    @PostMapping("/prices")
    @ResponseStatus(HttpStatus.CREATED)
    void price(@RequestBody NewPrice body) {
        if (body.meter() == null || body.meter().isBlank() || body.tiers() == null) {
            throw new BadRequest("a price needs a meter, a month and tiers");
        }
        Price price;
        try {
            price = new Price(body.meter(), month(body.from()), body.tiers());
        } catch (IllegalArgumentException e) {
            throw new BadRequest(e.getMessage());
        }
        prices.add(price);
    }

    @PostMapping("/events")
    Receipt events(@RequestBody List<Event> events) {
        return usage.add(events);
    }

    /** Safe to repeat, so it is a PUT. */
    @PutMapping("/customers/{customer}/invoices/{month}")
    Invoice close(@PathVariable String customer, @PathVariable String month) {
        return invoices.close(customer, month(month));
    }

    @GetMapping("/customers/{customer}/invoices/{month}")
    Invoice invoice(@PathVariable String customer, @PathVariable String month) {
        return invoices.find(customer, month(month))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "no such invoice"));
    }

    private static String month(String text) {
        if (text == null || !text.matches("\\d{4}-(0[1-9]|1[0-2])")) throw new BadRequest("write months like 2026-03");
        return text;
    }
}
