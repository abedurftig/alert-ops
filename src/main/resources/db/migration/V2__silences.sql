-- Silences: label matchers that mute alerts while active (starts_at <= now < ends_at).
-- A silence is never linked to an alert; whether an alert or aggregation group is
-- silenced is always computed from the matchers. Expiring a silence sets ends_at to the
-- time it was expired, so the history is kept.
create table silence (
    id          bigserial primary key,
    -- [{"label": "namespace", "op": "=", "value": "payments"}]
    matchers    jsonb        not null,
    starts_at   timestamptz  not null,
    ends_at     timestamptz  not null,
    comment     text         not null,
    created_by  varchar(200) not null,
    created_at  timestamptz  not null default now(),
    expired_by  varchar(200),
    expired_at  timestamptz,
    constraint silence_time_ck check (ends_at >= starts_at),
    constraint silence_matchers_ck check (jsonb_typeof(matchers) = 'array' and jsonb_array_length(matchers) > 0)
);
create index silence_ends_at_idx on silence (ends_at);
