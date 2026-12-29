create table intents (
  code varchar(32) primary key,
  enabled boolean not null,
  required_fields varchar(100) not null
);
insert into intents values
 ('TRACK',true,'orderId'),
 ('CANCEL',true,'orderId'),
 ('RETURN',true,'orderId'),
 ('REFUND',true,'orderId,amount'),
 ('ADDRESS',true,'orderId,address'),
 ('DAMAGE',true,'orderId'),
 ('KNOWLEDGE',true,'');
