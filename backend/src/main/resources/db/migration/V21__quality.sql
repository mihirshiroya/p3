alter table feedback add column thumbs_up boolean;
alter table tickets add column tags varchar(280) not null default '';
create table canned_replies(
    id varchar(36) primary key,
    staff varchar(254) not null references users(email),
    content varchar(2000) not null
);
create table corrections(
    id varchar(36) primary key,
    ticket varchar(36) not null references tickets(id),
    staff varchar(254) not null references users(email),
    decision varchar(20) not null,
    reason varchar(1000) not null,
    recorded timestamp not null default current_timestamp
);
