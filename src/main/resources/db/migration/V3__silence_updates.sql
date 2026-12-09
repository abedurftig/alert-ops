-- Who last edited a silence (matchers, end or comment) and when.
alter table silence add column updated_by varchar(200);
alter table silence add column updated_at timestamptz;
