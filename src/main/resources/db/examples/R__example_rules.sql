-- Example rules, only loaded with the "dev" profile.
insert into handling_rule (name, description, priority, matchers, group_by, sticky, updated_by)
values ('Flapping workloads',
        'Restart / crash-loop style alerts that fire and resolve repeatedly. Count them per container.',
        10,
        '[{"label": "alertname", "op": "=~", "value": "KubePodCrashLooping|KubeContainerWaiting|KubePodNotReady|ContainerRestarting"}]',
        '["alertname", "namespace", "container"]',
        false, 'example'),
       ('Needs human confirmation',
        'Alerts that must be confirmed by an operator even after Alertmanager resolves them.',
        20,
        '[{"label": "sticky", "op": "=", "value": "true"}]',
        '["alertname", "namespace"]',
        true, 'example'),
       ('Backup and disk failures',
        'Data safety alerts are sticky.',
        30,
        '[{"label": "alertname", "op": "=~", "value": "BackupFailed|NodeFilesystemAlmostOutOfSpace|DiskFailure"}]',
        '["alertname", "instance"]',
        true, 'example')
on conflict (name) do nothing;
