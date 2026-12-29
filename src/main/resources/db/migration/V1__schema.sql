create sequence submission_ref start 1001;

create table submission (
    id             uuid primary key,
    reference      text not null unique,
    message_id     text not null unique,
    broker_email   text not null,
    broker_name    text not null,
    subject        text not null,
    status         text not null,
    insured_name   text,
    effective_date date,
    possible_duplicate_of text,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now()
);

-- Every email that arrived, in its raw form. Round 1 opens the submission; later rounds are broker replies.
create table inbound_email (
    message_id    text primary key,
    submission_id uuid not null references submission(id),
    round         int  not null,
    raw           bytea not null,
    received_at   timestamptz not null default now(),
    unique (submission_id, round)
);

create table document (
    id            uuid primary key,
    submission_id uuid not null references submission(id),
    round         int  not null,
    name          text not null,
    kind          text not null,
    pages         jsonb not null,
    flags         jsonb not null,
    extraction    jsonb,
    loss_run      jsonb
);
create index document_submission on document(submission_id, round);

create table analysis (
    submission_id uuid not null references submission(id),
    version       int  not null,
    body          jsonb not null,
    created_at    timestamptz not null default now(),
    primary key (submission_id, version)
);

create table draft (
    id            uuid primary key,
    submission_id uuid not null references submission(id),
    kind          text not null check (kind in ('BROKER_EMAIL', 'UNDERWRITER_FILE')),
    version       int  not null,
    recipient     text not null,
    subject       text not null,
    body          text not null,
    sha256        text not null,
    author        text not null,
    status        text not null default 'PENDING' check (status in ('PENDING', 'APPROVED', 'REJECTED', 'SUPERSEDED')),
    decided_by    text,
    reason        text,
    decided_at    timestamptz,
    created_at    timestamptz not null default now(),
    unique (submission_id, version),
    check (status not in ('APPROVED', 'REJECTED') or decided_by is not null)
);
create unique index one_pending_draft on draft(submission_id) where status = 'PENDING';

-- What left the system. One row per approved draft, so a retry cannot send twice.
create table outbox (
    draft_id      uuid primary key references draft(id),
    submission_id uuid not null references submission(id),
    recipient     text not null,
    subject       text not null,
    body          text not null,
    sent_at       timestamptz not null default now()
);

create table referral (
    submission_id uuid primary key references submission(id),
    draft_id      uuid not null unique references draft(id),
    released_by   text not null,
    body          text not null,
    released_at   timestamptz not null default now()
);

create table agent_step (
    id            bigserial primary key,
    submission_id uuid not null references submission(id),
    agent         text not null,
    model         text not null,
    input_tokens  int  not null default 0,
    output_tokens int  not null default 0,
    duration_ms   bigint not null,
    outcome       text not null,
    created_at    timestamptz not null default now()
);

create table audit_event (
    seq           bigserial primary key,
    submission_id uuid references submission(id),
    at            timestamptz not null,
    actor         text not null,
    action        text not null,
    detail        text not null,
    prev_hash     text not null,
    hash          text not null unique
);

-- The database itself refuses an unapproved email or file, and refuses to change the past.
create function require_approved_draft() returns trigger language plpgsql as $$
begin
    if not exists (select 1 from draft d where d.id = new.draft_id and d.submission_id = new.submission_id
                   and d.status = 'APPROVED' and d.decided_by is not null and d.kind = tg_argv[0]) then
        raise exception 'draft % is not approved', new.draft_id;
    end if;
    return new;
end $$;
create trigger outbox_needs_approval before insert or update on outbox for each row execute function require_approved_draft('BROKER_EMAIL');
create trigger referral_needs_approval before insert or update on referral for each row execute function require_approved_draft('UNDERWRITER_FILE');

create function refuse_change() returns trigger language plpgsql as $$
begin
    raise exception '% is append-only', tg_table_name;
end $$;
create trigger audit_append_only before update or delete on audit_event for each row execute function refuse_change();
create trigger outbox_append_only before delete on outbox for each row execute function refuse_change();

-- The text of a draft is fixed. A change makes a new draft that needs its own approval.
create function freeze_draft() returns trigger language plpgsql as $$
begin
    if (new.recipient, new.subject, new.body, new.sha256, new.kind, new.submission_id) is distinct from
       (old.recipient, old.subject, old.body, old.sha256, old.kind, old.submission_id) or old.status <> 'PENDING' then
        raise exception 'draft % is fixed', old.id;
    end if;
    return new;
end $$;
create trigger draft_is_fixed before update on draft for each row execute function freeze_draft();
