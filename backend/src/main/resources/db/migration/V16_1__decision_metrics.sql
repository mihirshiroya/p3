alter table audit_log add column model varchar(200);
alter table audit_log add column prompt varchar(64);
alter table audit_log add column elapsed_ms bigint;
