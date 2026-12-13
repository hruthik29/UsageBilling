# usage-billing

[![ci](https://github.com/hruthik29/usage-billing/actions/workflows/ci.yml/badge.svg)](https://github.com/hruthik29/usage-billing/actions/workflows/ci.yml)

Usage-based billing that stays right when events arrive late, twice or out of order.

If you charge for each API call, some calls will be reported after the invoice went out, and some
will be reported twice. Counting what arrives overcharges. Dropping what is late loses money.
This service charges the exact amount and never edits an invoice it has sent.

**[Break the data and watch the bill](https://hruthik29.github.io/usage-billing/)**

![Three ways to bill the same messy data](docs/screenshot.png)

Java 21, Spring Boot and Postgres. The demo runs the same Java engine, compiled to 29 KB of
JavaScript with [TeaVM](https://teavm.org).

## At a glance

| | |
|---|---|
| **Problem** | Usage is reported late and more than once, so invoices drift from what customers owe |
| **Approach** | When a month closes, recompute every month and bill only the difference |
| **Built with** | Java 21, Spring Boot, Postgres, Flyway, Docker; TeaVM for the browser demo |
| **Tested on** | 2,000 random billing histories, concurrent senders, and 1 million deliveries |

Make 40% of events late and send 20% twice. The two usual shortcuts get worse, and the engine stays exact:

<img src="docs/worse-data.png" width="680" alt="With 40% of events late and 20% repeated, the engine is still exact">

## The idea

When a month closes, work out what **every** month should have cost, given all usage known now.
Charge the difference from what was already billed.

That one rule, in [`Invoicing.java`](src/main/java/dev/usagebilling/engine/Invoicing.java), covers it:

- **Late usage** goes on the next invoice, at the price and tier of the month it happened in.
- **Corrections** (negative usage) become credits.
- **Rounding** can't drift, because the differences always add up to the rounded total.

Late usage shows up as its own line on the next invoice, so a customer can see why:

<img src="docs/invoices.png" width="680" alt="Four invoices, with late usage from earlier months as separate lines">

## Does it hold up?

| Check | Result |
|---|---|
| 2,000 random histories with late events, corrections and a price change | Every total exact to the cent |
| 8 senders deliver the same 6,000 events at once while months close | Every event billed once |
| 1 million deliveries, 1 in 10 a repeat, 4 senders, Postgres on a laptop | About 72,000 a second |

The first two run on every push. Run the last with `./mvnw test -Dtest=Throughput -Dbench=true`.

## Run it

```sh
docker compose up --build
```

```sh
# $2 per thousand calls for the first 200,000 each month, then $1. Prices are in millionths of a dollar.
curl -fsS localhost:8080/prices -H 'Content-Type: application/json' -d '{"meter": "calls", "from": "2026-01",
  "tiers": [{"upTo": 200000, "micros": 2000}, {"micros": 1000}]}'

curl -fsS localhost:8080/events -H 'Content-Type: application/json' -d '[{"customer": "acme", "id": "e1",
  "meter": "calls", "at": "2026-01-31T23:00:00Z", "quantity": 1500}]'

curl -fsS -X PUT localhost:8080/customers/acme/invoices/2026-01
```

Sending an event again, or closing a month again, changes nothing. After a crash, just retry.

## Design choices

- **The sender picks each event's id.** The primary key removes repeats. If an id comes back with
  different contents, the first version stands and the response names the conflict.
- **One SQL statement stores new events and adds them to the running total.** The two can't
  disagree, and an invoice reads a few totals rather than millions of events.
- **Events never wait for an invoice to close.** One that misses the cut is on the next invoice.
- **Invoiced prices are fixed.** Adding a price for an invoiced month is refused.
- **Money is whole numbers.** Too big a number is an error, never a wrong bill.

## Limits

- It works out charges only: no payments, taxes, currencies, discounts or subscriptions.
- Every customer pays the same prices, and months are in UTC.
- A late event waits for the next invoice. A customer who leaves needs one more to be closed.
- There is no login. Put it behind a service that has one.
- A single very busy customer is limited by one database row for each meter and month.
- The load tests use generated events. It has not billed anyone real.

## Where things are

| Path | What it does |
|---|---|
| [`src/main/java/dev/usagebilling/engine/`](src/main/java/dev/usagebilling/engine/) | The billing rule and tiered prices, with no framework code |
| [`src/main/java/dev/usagebilling/Api.java`](src/main/java/dev/usagebilling/Api.java) | The HTTP endpoints |
| [`src/main/java/dev/usagebilling/Usage.java`](src/main/java/dev/usagebilling/Usage.java) | Stores events and running totals in one statement |
| [`src/main/java/dev/usagebilling/Invoices.java`](src/main/java/dev/usagebilling/Invoices.java) | Closes a month |
| [`src/main/resources/db/migration/V1__billing.sql`](src/main/resources/db/migration/V1__billing.sql) | The tables |
| [`src/main/java/dev/usagebilling/web/Demo.java`](src/main/java/dev/usagebilling/web/Demo.java) | The same engine, compiled for the browser |
| [`src/test/java/dev/usagebilling/`](src/test/java/dev/usagebilling/) | Random-history, concurrency and throughput tests |

## Development

```sh
./mvnw verify                  # needs JDK 21+, starts its own Postgres
./mvnw -Pweb process-classes   # builds the demo engine into site/engine
```
