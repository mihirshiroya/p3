create table tickets(id varchar(36) primary key, chat varchar(36) references conversations, priority varchar(12),
 summary text, reason varchar(80), assignee varchar(254), due bigint, status varchar(20), order_id text, amount numeric(14,2));
create table approvals(ticket varchar(36) references tickets, reviewer varchar(254) references users, decision varchar(16),
 explanation text, primary key(ticket,reviewer));
