# meterline

[![ci](https://github.com/hruthik29/meterline/actions/workflows/ci.yml/badge.svg)](https://github.com/hruthik29/meterline/actions/workflows/ci.yml)

Usage-based billing that stays right when events arrive late, twice or out of order.

If you charge for each API call, some calls will be reported after the invoice went out, and some
will be reported twice. Counting what arrives overcharges. Dropping what is late loses money.
meterline charges the exact amount and never edits an invoice it has sent.

**[Break the data and watch the bill](https://hruthik29.github.io/meterline/)**

![Three ways to bill the same messy data](docs/screenshot.png)

Java 21, Spring Boot and Postgres. The demo runs the same Java engine, compiled to 29 KB of
JavaScript with [TeaVM](https://teavm.org).

## The idea

When a month closes, work out what **every** month should have cost, given all usage known now.
Charge the difference from what was already billed.

That one rule, in [`Invoicing.java`](src/main/java/dev/meterline/engine/Invoicing.java), covers it:

- **Late usage** goes on the next invoice, at the price and tier of the month it happened in.
- **Corrections** (negative usage) become credits.
- **Rounding** can't drift, because the differences always add up to the rounded total.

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

## Development

```sh
./mvnw verify                  # needs JDK 21+, starts its own Postgres
./mvnw -Pweb process-classes   # builds the demo engine into site/engine
```
