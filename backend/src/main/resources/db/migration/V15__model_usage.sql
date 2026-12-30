create table model_usage (
    chat varchar(36) primary key,
    reserved_tokens integer not null check(reserved_tokens >= 0),
    calls integer not null check(calls > 0)
);
