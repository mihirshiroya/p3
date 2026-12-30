-- Legacy refresh tokens get a new family on first rotation.
alter table sessions add column sid varchar(36);
create unique index session_family on sessions(sid);
create index session_cleanup on sessions(expires_at);
