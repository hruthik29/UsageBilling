create table price (
    meter  text not null,
    month  text not null check (month ~ '^\d{4}-(0[1-9]|1[0-2])$'),
    tier   int not null,
    up_to  bigint,
    micros bigint not null check (micros >= 0),
    primary key (meter, month, tier)
);

-- The sender picks the id, so sending an event again does nothing.
create table event (
    customer text not null,
    id       text not null,
    meter    text not null,
    at       timestamptz not null,
    quantity bigint not null,
    received timestamptz not null default now(),
    primary key (customer, id)
);

-- Running totals, changed in the same transaction as the events they count.
create table usage (
    customer text not null,
    month    text not null,
    meter    text not null,
    quantity bigint not null,
    primary key (customer, month, meter)
);

create table invoice (
    customer text not null,
    month    text not null,
    closed   timestamptz not null default now(),
    primary key (customer, month)
);

create table invoice_line (
    customer    text not null,
    invoice     text not null,
    usage_month text not null,
    meter       text not null,
    quantity    bigint not null,
    cents       bigint not null,
    primary key (customer, invoice, usage_month, meter),
    foreign key (customer, invoice) references invoice (customer, month)
);
