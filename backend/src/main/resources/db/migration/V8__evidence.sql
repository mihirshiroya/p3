create table evidence (
    id varchar(36) primary key,
    customer varchar(320) not null,
    order_id varchar(32) not null,
    mime varchar(32) not null,
    photo bytea not null,
    created_at timestamp default current_timestamp not null,
    foreign key(customer, order_id) references orders(customer, id)
);
create index evidence_by_order on evidence(customer, order_id);
