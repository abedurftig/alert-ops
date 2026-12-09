-- Notifications: who is told about alerts matching a set of label matchers, and how.
create table notification (
    id                      bigserial primary key,
    name                    varchar(200) not null unique,
    enabled                 boolean      not null default true,
    -- [{"label": "namespace", "op": "=", "value": "payments"}]
    matchers                jsonb        not null,
    -- [{"type": "EMAIL", "target": "a@example.com, b@example.com"}, {"type": "TEAMS", "target": "…"}]
    outputs                 jsonb        not null,
    -- Re-send while the alert is still open; null = never.
    repeat_interval_seconds bigint,
    notify_resolved         boolean      not null default false,
    -- Flap mode: only notify when an aggregation group fired at least flap_count times
    -- within flap_window_seconds. Both null = notify every firing.
    flap_count              integer,
    flap_window_seconds     bigint,
    created_by              varchar(200) not null,
    created_at              timestamptz  not null default now(),
    updated_by              varchar(200),
    updated_at              timestamptz,
    constraint notification_flap_ck check ((flap_count is null) = (flap_window_seconds is null)),
    constraint notification_matchers_ck check (jsonb_typeof(matchers) = 'array'),
    constraint notification_outputs_ck check (jsonb_typeof(outputs) = 'array' and jsonb_array_length(outputs) > 0)
);

-- One message to one output of a notification: the outbox the dispatcher sends from and
-- the history shown in the UI. The output is copied, so later edits do not change what a
-- pending delivery is sent to.
create table notification_delivery (
    id              bigserial primary key,
    notification_id bigint       not null references notification (id) on delete cascade,
    occurrence_id   bigint       not null references alert_occurrence (id) on delete cascade,
    kind            varchar(16)  not null,
    output_index    integer      not null,
    output          jsonb        not null,
    -- Aggregation group of the occurrence (rule + group-by values), for flap detection.
    group_key       text,
    detail          text,
    status          varchar(24)  not null default 'PENDING',
    attempts        integer      not null default 0,
    next_attempt_at timestamptz  not null,
    created_at      timestamptz  not null,
    sent_at         timestamptz,
    error           text,
    constraint notification_delivery_kind_ck check (kind in ('FIRING', 'REPEAT', 'RESOLVED', 'FLAPPING')),
    constraint notification_delivery_status_ck
        check (status in ('PENDING', 'SENT', 'SKIPPED_SILENCED', 'SKIPPED_DISABLED', 'FAILED'))
);
-- Firing and resolved are sent once per occurrence and output, even if concurrent webhook
-- calls both think they saw the change first.
create unique index notification_delivery_once_uk on notification_delivery (notification_id, occurrence_id, kind, output_index)
    where kind in ('FIRING', 'RESOLVED');
create index notification_delivery_pending_idx on notification_delivery (next_attempt_at) where status = 'PENDING';
create index notification_delivery_occurrence_idx on notification_delivery (notification_id, occurrence_id);
create index notification_delivery_group_idx on notification_delivery (notification_id, group_key, created_at)
    where kind = 'FLAPPING';
create index notification_delivery_created_idx on notification_delivery (created_at);
