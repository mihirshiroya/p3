alter table evidence add column kind varchar(12) not null default 'DAMAGE'
    check (kind in ('DAMAGE', 'PACKAGE', 'LABEL'));
alter table evidence add column digest varchar(64);
create unique index evidence_uploads on evidence(customer,order_id,kind,digest);
