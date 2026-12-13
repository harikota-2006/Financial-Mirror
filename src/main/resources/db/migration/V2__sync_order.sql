alter table integration add column source_zone varchar(80) not null default 'Asia/Kolkata';
alter table integration add column test_expires timestamptz;
alter table integration add column greatest_run_at timestamptz;
