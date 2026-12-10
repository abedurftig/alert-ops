# <img src="src/main/resources/static/favicon.svg" width="32" height="32" align="absmiddle" alt=""> alert-ops

Collects every webhook call (input event) from a Prometheus **Alertmanager** webhook receiver and adds what Alertmanager does not do:

1. **Flapping statistics**: you choose which labels to group alerts by (for example `alertname, namespace, container`). For each group, the app shows how many times the alert *started firing* in the last 24h, 7d or 30d, with a trend chart.
2. **Sticky alerts**: a rule can mark alerts as sticky. When Alertmanager sends `resolved` for a sticky alert, it moves to *Awaiting manual resolve* and stays there until an operator resolves it in the UI. The operator's name, the time and an optional comment are recorded.

Stack: Spring Boot 4.2, Java 25, PostgreSQL (Flyway, Spring JDBC), Thymeleaf + HTMX 4, Keycloak (OIDC + JWT).

## How it works

```
Alertmanager ──webhook (OAuth2 client credentials)──▶ /api/v1/alertmanager/webhook
                                                         │
                                         input_event (raw JSON, audit log)
                                                         │  per alert: evaluate rules
                                                         ▼
                                alert_occurrence  (one row per fingerprint + startsAt)
                                         │                       │
                              Aggregations page           Active page / manual resolve
```

* **Occurrence**: one firing episode of one alert, identified by Alertmanager's `fingerprint` and `startsAt`. Each fire → resolve cycle creates a new occurrence, and the app counts occurrences.
* **Repeats are ignored for counting**: repeated notifications (`repeat_interval`) and webhook retries only increase the occurrence's event counter.
* **States**:
  * `FIRING` → `RESOLVED`
  * for sticky alerts: `FIRING` → `AWAITING_MANUAL_RESOLVE` → `MANUALLY_RESOLVED`. A sticky alert can also be resolved manually while it is still firing.
* **Handling rules**:
  * Rules use Alertmanager-style matchers (`=`, `!=`, `=~`, `!~`). Regexes are anchored, and a missing label counts as an empty string.
  * Rules are checked in priority order (lowest number first), and the first enabled rule that matches wins.
  * A rule sets the *group-by labels* and whether alerts are *sticky*.
  * Alerts that match no rule are grouped by `alertname` and are not sticky.
  * When a rule is saved, occurrences from the last 30 days (`alertops.rules.reapply-window`) are re-assigned to the current rules.

## Running locally

Prerequisites: Java 25 and Docker.

```bash
docker compose up -d                              # PostgreSQL :5433, Keycloak :8180
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

The `dev` profile loads a few example rules. With `spring-boot-docker-compose`, `spring-boot:run` also starts the compose services if they are not running yet.

Open http://localhost:8080 and log in with one of the demo users from the imported realm:

| User | Password | Role | Can |
|---|---|---|---|
| `viewer` | `viewer` | viewer | see everything |
| `operator` | `operator` | operator | + resolve sticky alerts |
| `admin` | `admin` | admin | + manage rules |
| `scoped-operator` | `scoped-operator` | operator | like `operator`, but only cluster `prod-eu`, namespace `checkout` (group `team-checkout-eu`) |

Send some sample alerts:

```bash
scripts/send-test-alert.sh prod-eu flap 6   # crash-looping container fires and resolves 6 times
scripts/send-test-alert.sh prod-eu sticky   # DiskFailure fires and resolves; stays open (sticky example rule)
scripts/send-test-alert.sh prod-us firing   # one alert that stays firing
```

The Keycloak admin console is at http://localhost:8180 (`admin` / `admin`).

## Cluster and namespace access

Users can be restricted to certain clusters and namespaces with two ID token claims, `clusters` and `namespaces` (lists of strings). In Keycloak, set them as attributes on a group (or a user) and add a *User Attribute* mapper per claim to the `alert-ops-ui` client with *Multivalued*, *Aggregate attribute values* and *Add to ID token* switched on (see `docker/keycloak/alert-ops-realm.json`). Aggregation merges the values of all of the user's groups.

* A user sees an alert only if its `cluster` label is in `clusters` **and** its `namespace` label is in `namespaces`.
* A missing or empty claim leaves that dimension unrestricted; users without either claim see everything.
* When a dimension is restricted, alerts without that label are hidden.
* It applies everywhere: active alerts, aggregations (and bulk resolve), alert pages and resolving (other alerts answer 404), filter dropdowns, rule previews and the Events page, which only lists webhook calls whose alerts are all in scope. Rules themselves are global.
* Claims are read at login, so changes in Keycloak take effect at the user's next login.

## Connecting Alertmanager

Add a route with grouping disabled (`group_by: ['...']`) and a webhook receiver with `send_resolved: true`. The receiver authenticates with Keycloak's client-credentials grant. See [`docker/alertmanager/alertmanager.yml`](docker/alertmanager/alertmanager.yml):

```yaml
route:
  routes:
    - receiver: alert-ops
      group_by: ['...']
      continue: true
receivers:
  - name: alert-ops
    webhook_configs:
      - url: http://alert-ops:8080/api/v1/alertmanager/webhook
        send_resolved: true
        http_config:
          oauth2:
            client_id: alertmanager
            client_secret_file: /etc/alertmanager/secrets/alert-ops-client-secret
            token_url: https://keycloak.example.com/realms/alert-ops/protocol/openid-connect/token
```

The webhook requires a JWT that is issued by the configured realm and carries the realm role `alert-ingest`.

## Configuration

| Property / env var | Default | Purpose |
|---|---|---|
| `ALERTOPS_DB_URL`, `ALERTOPS_DB_USER`, `ALERTOPS_DB_PASSWORD` | local compose DB | PostgreSQL connection |
| `ALERTOPS_OIDC_REALM_URL` | `http://localhost:8180/realms/alert-ops` | Browser-facing realm URL; also the expected token issuer |
| `ALERTOPS_OIDC_BACKCHANNEL_REALM_URL` | same as above | Realm URL the app uses for token, JWKS and userinfo calls (for example an in-cluster service URL) |
| `ALERTOPS_OIDC_CLIENT_ID`, `ALERTOPS_OIDC_CLIENT_SECRET` | `alert-ops-ui` / dev secret | UI login client |
| `alertops.retention.input-events` | `30d` | How long raw input events are kept |
| `alertops.retention.resolved-occurrences` | `180d` | How long closed occurrences are kept. Open ones are never deleted. |
| `alertops.retention.cron` | `0 15 3 * * *` | When the retention job runs |
| `alertops.rules.reapply-window` | `30d` | Occurrences re-assigned when a rule changes |
| `ALERTOPS_AGGREGATIONS_ALL_GROUP_BY` | `alertname,cluster,namespace,container` | Labels the *All alerts* aggregation groups by when no group-by is entered. Set them to the labels that identify a workload in your setup. |
| `ALERTOPS_UI_ZONE` | system zone | Time zone used in the UI |

Keycloak endpoints are configured explicitly instead of through issuer discovery, so the app starts even when Keycloak is not reachable yet.

## Development

```bash
./mvnw verify
```

The integration tests use Testcontainers (PostgreSQL) and mock the OIDC/JWT authentication. With **Colima**, Testcontainers needs:

```bash
export DOCKER_HOST=unix://$HOME/.colima/default/docker.sock
export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock
export TESTCONTAINERS_HOST_OVERRIDE=$(colima ls -j | jq -r .address)
```

Code layout (`dev.alertops`). Each package is a [Spring Modulith](https://spring.io/projects/spring-modulith) application module:

| Package | Contents |
|---|---|
| `ingest` | webhook controller, payload records, `IngestionService`, raw input event log |
| `alert` | occurrences, state machine (SQL upserts), manual resolve (publishes `OccurrenceResolvedManually`), label filter |
| `rule` | rule matching and cache, rule CRUD and preview |
| `matcher` | Alertmanager-style label matchers and their form rows/validation (shared by rules, silences, notifications) |
| `silence` | silences for alerts and aggregation groups |
| `notify` | notifications: planning, delivery queue, dispatch, repeats |
| `aggregate` | grouping and counting queries, sparkline data |
| `web` | page controllers, view helpers |
| `config` | security (two filter chains), properties |
| `support` | small shared helpers (JSON, SQL, labels, durations, HTMX, local paths) |
| `retention` | scheduled cleanup |

### Architecture

`ModularityTests` checks the module structure with `ApplicationModules.verify()`: there must be no dependency cycles between modules and no access to another module's internal (sub-package) types. Dependencies point downwards only:

```
web, retention
  └─ ingest, aggregate
       └─ notify, silence
            └─ rule
                 └─ alert
                      └─ matcher, config, support
```

Where a lower module has to trigger something higher up, it publishes an application event, which is handled synchronously in the same transaction. For example, `alert` publishes `OccurrenceResolvedManually` and `notify` listens to it.

The same test writes the module diagrams (C4 PlantUML) and module canvases to [`docs/architecture`](docs/architecture). It starts with [`components.puml`](docs/architecture/components.puml) for the whole application, and there is one `module-*.puml` and one `module-*.adoc` per module. Regenerate them with:

```bash
./mvnw test -Dtest=ModularityTests
```
