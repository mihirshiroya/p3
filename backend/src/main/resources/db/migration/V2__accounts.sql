create table users(email varchar(254) primary key, password_hash varchar(100) not null, role varchar(20) not null);
create table sessions(token varchar(64) primary key, email varchar(254) references users, expires_at bigint not null);
