alter table tickets add column response_due bigint;
alter table tickets add column first_response_at bigint;
alter table tickets add column closed_at bigint;
update tickets set response_due = due - case priority when 'HIGH' then 600000 else 2700000 end;
alter table tickets alter column response_due set not null;
create index ticket_queue on tickets(status,priority,due);
create index tickets_chat on tickets(chat,status);
