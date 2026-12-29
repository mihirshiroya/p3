create table outbox (
    id varchar(36) primary key,
    chat varchar(36) not null references conversations(id),
    seq integer not null,
    created bigint not null,
    content varchar(300) not null,
    attempts integer not null default 0,
    due bigint not null default 0,
    published_at bigint,
    dead_letter boolean not null default false,
    mail_due bigint,
    mailed_at bigint
);
create index outbox_pending on outbox(published_at, due, created);
create index outbox_chat on outbox(chat, created);
create index outbox_mail on outbox(mail_due);

create table memory (
    chat varchar(36) primary key references conversations(id),
    summary varchar(300) not null,
    updated bigint not null
);
