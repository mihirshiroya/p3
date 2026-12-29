create table feedback(chat varchar(36) primary key references conversations, rating int check(rating between 1 and 5));
