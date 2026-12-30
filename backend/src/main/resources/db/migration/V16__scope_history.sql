alter table policies add column risk_keywords varchar(500) not null default '';
create table scope_history (
    code varchar(32) not null,
    version integer not null,
    enabled boolean not null,
    required_fields varchar(100) not null,
    created_at timestamp with time zone default current_timestamp not null,
    primary key(code,version)
);
insert into scope_history(code,version,enabled,required_fields)
select code,1,enabled,required_fields from intents;
