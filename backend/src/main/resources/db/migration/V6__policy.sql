create table policies (
    version integer primary key,
    auto_limit numeric(14,2) not null check(auto_limit >= 0),
    supervisor_limit numeric(14,2) not null check(supervisor_limit >= auto_limit),
    human_only boolean not null,
    created_at timestamp with time zone not null default current_timestamp
);
insert into policies(version,auto_limit,supervisor_limit,human_only) values (1,2000,10000,false);
