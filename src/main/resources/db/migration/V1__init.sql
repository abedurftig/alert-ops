-- Handling rules: how alerts are grouped and whether they need manual resolution.
create table handling_rule (
    id          bigserial primary key,
    name        varchar(200) not null unique,
    description text,
    priority    integer      not null default 100,
    enabled     boolean      not null default true,
    -- [{"label": "namespace", "op": "=~", "value": "prod-.*"}]
    matchers    jsonb        not null default '[]'::jsonb,
    -- ["alertname", "namespace", "container"]
    group_by    jsonb        not null default '["alertname"]'::jsonb,
    sticky      boolean      not null default false,
    created_at  timestamptz  not null default now(),
    updated_at  timestamptz  not null default now(),
    updated_by  varchar(200)
);

-- Raw audit log of every webhook call received from Alertmanager.
create table notification (
    id          bigserial primary key,
    received_at timestamptz  not null default now(),
    receiver    varchar(300),
    status      varchar(20),
    group_key   text,
    alert_count integer      not null,
    payload     jsonb        not null
);
create index notification_received_at_idx on notification (received_at);

-- One row per firing episode of an alert (fingerprint + startsAt).
create table alert_occurrence (
    id                   bigserial primary key,
    fingerprint          varchar(128) not null,
    alertname            varchar(300) not null,
    labels               jsonb        not null,
    annotations          jsonb        not null default '{}'::jsonb,
    generator_url        text,
    starts_at            timestamptz  not null,
    ends_at              timestamptz,
    first_notified_at    timestamptz  not null,
    last_notified_at     timestamptz  not null,
    notify_count         integer      not null default 1,
    state                varchar(32)  not null,
    rule_id              bigint references handling_rule (id) on delete set null,
    sticky               boolean      not null default false,
    resolved_upstream_at timestamptz,
    resolved_by          varchar(200),
    resolved_at          timestamptz,
    resolve_comment      text,
    constraint alert_occurrence_fp_start_uk unique (fingerprint, starts_at),
    constraint alert_occurrence_state_ck check (state in ('FIRING', 'RESOLVED', 'AWAITING_MANUAL_RESOLVE', 'MANUALLY_RESOLVED'))
);
create index alert_occurrence_starts_at_idx on alert_occurrence (starts_at);
create index alert_occurrence_open_idx on alert_occurrence (state) where state in ('FIRING', 'AWAITING_MANUAL_RESOLVE');
create index alert_occurrence_rule_idx on alert_occurrence (rule_id, starts_at);
create index alert_occurrence_labels_idx on alert_occurrence using gin (labels jsonb_path_ops);

-- Timeline of an occurrence: each notification that touched it plus manual actions.
create table alert_event (
    id              bigserial primary key,
    occurrence_id   bigint      not null references alert_occurrence (id) on delete cascade,
    notification_id bigint references notification (id) on delete set null,
    occurred_at     timestamptz not null,
    event_type      varchar(32) not null,
    actor           varchar(200),
    detail          text
);
create index alert_event_occurrence_idx on alert_event (occurrence_id, occurred_at);
