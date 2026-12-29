create table orders (
    customer varchar(320) not null references users(email),
    id varchar(32) not null,
    status varchar(24) not null,
    address varchar(256) not null,
    primary key(customer, id)
);

create table payments (
    customer varchar(320) not null,
    order_id varchar(32) not null,
    amount numeric(14,2) not null check (amount > 0),
    primary key(customer, order_id),
    foreign key(customer, order_id) references orders(customer, id)
);

create table tool_calls (
    customer varchar(320) not null,
    order_id varchar(32) not null,
    request_key varchar(128) not null,
    action varchar(32) not null,
    amount numeric(14,2),
    address varchar(256),
    result varchar(512) not null,
    created_at timestamp default current_timestamp not null,
    primary key(customer, request_key),
    foreign key(customer, order_id) references orders(customer, id)
);

-- Mock payment processor accepts one settlement per payment, including partial refunds.
create table refunds (
    customer varchar(320) not null,
    order_id varchar(32) not null,
    request_key varchar(128) not null,
    amount numeric(14,2) not null check (amount > 0),
    primary key(customer, order_id),
    foreign key(customer, order_id) references payments(customer, order_id),
    foreign key(customer, request_key) references tool_calls(customer, request_key)
);
