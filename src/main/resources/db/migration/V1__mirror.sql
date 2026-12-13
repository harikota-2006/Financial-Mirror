create table owner (
    id uuid primary key,
    email varchar(254) unique not null,
    password_hash text not null,
    verified boolean not null default false,
    mfa_secret bytea,
    last_mfa_step bigint not null default -1,
    session_version bigint not null default 0,
    display_name varchar(80),
    employment varchar(20),
    income_pattern varchar(12),
    profiled boolean not null default false,
    created_at timestamptz not null
);
create table auth_token (
    digest bytea primary key,
    owner_id uuid not null references owner on delete cascade,
    purpose varchar(10) not null check (purpose in ('VERIFY', 'RESET')),
    expires_at timestamptz not null,
    created_at timestamptz not null,
    unique(owner_id, purpose)
);
create table recovery_code (
    owner_id uuid not null references owner on delete cascade,
    digest bytea not null,
    primary key(owner_id, digest)
);
create table integration (
    owner_id uuid primary key references owner on delete cascade,
    test_digest bytea unique,
    live_digest bytea unique,
    source_profile varchar(100),
    tested_at timestamptz,
    last_success timestamptz,
    last_attempt timestamptz,
    snapshot_at timestamptz,
    first_success timestamptz,
    last_error varchar(32),
    consent_at timestamptz not null
);
create table source_batch (
    owner_id uuid not null references owner on delete cascade,
    run_id varchar(100) not null,
    batch_index int not null,
    batch_count int not null,
    generated_at timestamptz not null,
    flags varchar(32) not null,
    digest bytea not null,
    snapshot jsonb,
    received_at timestamptz not null,
    primary key(owner_id,run_id,batch_index)
);
create table ledger_entry (
    owner_id uuid not null references owner on delete cascade,
    source_id varchar(100) not null,
    revision timestamptz not null,
    deleted boolean not null,
    occurred_at timestamptz,
    source_offset varchar(10),
    amount numeric(16,2) check (amount > 0),
    kind varchar(16),
    merchant varchar(120),
    account_ref varchar(80),
    category varchar(40),
    category_override varchar(40),
    currency char(3) check(currency = 'INR'),
    primary key(owner_id,source_id)
);
create index ledger_owner_date on ledger_entry(owner_id,occurred_at desc) where not deleted;
create index ledger_owner_category on ledger_entry(owner_id,(coalesce(category_override,category)),occurred_at) where not deleted;
create table account_snapshot (
    owner_id uuid not null references owner on delete cascade,
    source_id varchar(100) not null,
    label varchar(80) not null,
    last_four char(4),
    account_type varchar(16) not null,
    balance numeric(16,2),
    reported_at timestamptz,
    currency char(3) not null check(currency = 'INR'),
    primary key(owner_id,source_id)
);
create table weekly_report (
    owner_id uuid not null references owner on delete cascade,
    week_start date not null,
    version int not null,
    fingerprint bytea not null,
    created_at timestamptz not null,
    income numeric(24,2) not null,
    expenses numeric(24,2) not null,
    transaction_count int not null,
    primary key(owner_id,week_start,version)
);
create table report_mail (
    owner_id uuid not null references owner on delete cascade,
    week_start date not null,
    due_at timestamptz not null,
    attempts int not null default 0,
    delivered_at timestamptz,
    primary key(owner_id,week_start)
);
create index report_mail_due on report_mail(due_at) where delivered_at is null;
