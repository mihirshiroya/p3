create table conversations(id varchar(36) primary key, email varchar(254) references users, created bigint,
 owner varchar(254), attempts int default 0, context_text text);
create table messages(chat varchar(36) references conversations, seq int, sender varchar(10), content text,
 client_id varchar(128), confirmation varchar(36), primary key(chat,seq),unique(chat,client_id));
