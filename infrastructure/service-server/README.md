# PaceOn service-server application deployment

The backend pipeline builds the API and report-worker images with the Jib Gradle
plugin, publishes immutable tags to the private Docker Hub repository, and
deploys those exact tags with separate Docker Compose projects. Jib does not
require Docker-in-Docker, BuildKit, or a Docker socket in CI.

## Runner prerequisite

The self-managed Docker Runner can keep every job and service unprivileged. In
`/etc/paceon/service-server/gitlab-runner/config.toml`, keep:

```toml
privileged = false
```

Remove the previously added `services_privileged` and
`allowed_privileged_services` entries, then restart the Runner. Do not mount the
service server's `/var/run/docker.sock` into CI jobs.

`backend/api-app/Dockerfile` remains available for optional local Docker builds,
but GitLab CI uses Jib as the authoritative image build path.

### Why the data-server images use Jib too

The data-server ships two Python images (`runtime` for the Kafka sinks, `spark`
for the weekly batch). A Dockerfile needs a builder, and every daemonless builder
— BuildKit, Buildah, Kaniko — has to create an unprivileged user namespace.

That is not available on this Runner, for two reasons:

- The Runner shares a host with the service server. Relaxing seccomp or AppArmor
  there weakens the isolation of the production PostgreSQL and API containers,
  not a throwaway build machine.
- The host applies AppArmor's unprivileged user namespace restriction, so a
  seccomp change alone would not be enough.

BuildKit was tried on this host and failed to start:

```text
[rootlesskit:parent] error: failed to start the child:
fork/exec /proc/self/exe: operation not permitted
```

So `.gitlab/ci/data.yml` assembles the Python images with Jib instead. Jib cannot
run `RUN` steps, so a plain job installs the dependencies first and Jib layers the
result onto `python:3.12-slim-bookworm`. Kaniko was also ruled out: it was
archived in June 2025.

**Do not add `privileged = true`, `security_opt`, or a mounted
`/var/run/docker.sock` to make a Dockerfile build work here.** If image builds
ever need a real builder, give them a separate build host instead.

`infrastructure/data-server/docker/Dockerfile.summary` stays as the local
development build. Because CI no longer builds it, the two paths can drift; the
`data-image-drift` job compares the pinned dependency versions on every change.

## Runtime layout

```text
/opt/paceon/service-server/
├── dev/app/compose.yaml
├── dev/worker/compose.yaml
├── prod/app/compose.yaml
└── scripts/
    ├── deploy-backend.sh
    └── deploy-worker.sh
```

The deployment script uses the existing external networks and loopback ports:

| Environment | Docker network | Host endpoint |
|---|---|---|
| dev | `paceon-dev-net` | `127.0.0.1:8081` |
| prod | `paceon-prod-net` | `127.0.0.1:8080` |

The deployment script also loads the existing infrastructure environment file
for each environment:

| Environment | Environment file |
|---|---|
| dev | `/etc/paceon/service-server/dev-infra.env` |
| prod | `/etc/paceon/service-server/prod-infra.env` |

Each file must define `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD`,
`KAFKA_BOOTSTRAP_SERVERS`, `RUN_RAW_TOPIC`, and `RUN_ENDED_TOPIC`. The API connects to the
`postgres` network alias on port `5432` by default. `POSTGRES_HOST` and
`POSTGRES_PORT` can override those defaults without changing the Compose file.
`RUN_RAW_TOPIC` must match the data server's environment-specific `RAW_TOPIC`
(for example, `paceon.dev.run.raw.v2`). `RUN_ENDED_TOPIC` must likewise match
the data server's environment-specific `ENDED_TOPIC` (for example,
`paceon.dev.run.ended.v2`).

Flyway and Hibernate schema validation are controlled explicitly through the
same environment file. Keep them disabled for the existing development database,
which was provisioned before the Flyway chain was introduced:

```dotenv
SPRING_FLYWAY_ENABLED=false
SPRING_JPA_HIBERNATE_DDL_AUTO=none
```

For the empty production database, enable Flyway and schema validation before
the first API deployment:

```dotenv
SPRING_FLYWAY_ENABLED=true
SPRING_JPA_HIBERNATE_DDL_AUTO=validate
```

The production API then applies V1, V2, V3, and the repeatable migrations before
Hibernate validates the resulting schema. Do not use the `local` Spring profile
to enable production migrations. After this initial rollout, never edit V1-V3;
add each schema change as the next versioned migration (V4, V5, and so on).
`deploy-backend.sh` rejects a production deployment before changing the running
container if either production value is missing or differs from the values above.
Unquoted, single-quoted, and double-quoted values are accepted, as are comments
separated from the value by whitespace.

The development report worker is a separate `paceon-dev-worker` Compose project
on the same `paceon-dev-net` network. It has no published port. It polls the
service database, calls the authenticated model service, persists the report and
outbox in one transaction, then publishes the existing `run.report.ready`
contract. The API also calls the same model service when it creates a prescription.
The API and worker must therefore share the same model URL and service token, and
must use the same exact report topic.

Add these values to `/etc/paceon/service-server/dev-infra.env` before the first
worker deployment:

```dotenv
PACEON_MODEL_SERVICE_URL=http://172.26.13.249:8091
PACEON_WORKER_MODEL_ALLOWED_HOSTS=172.26.13.249
PACEON_WORKER_MODEL_REQUIRE_HTTPS=false
PACEON_WORKER_MODEL_ANALYSIS_TIMEOUT_SECONDS=90
PACEON_WORKER_ANALYSIS_RETRY_BACKOFF_MS=30000
PACEON_MODEL_SERVICE_TOKEN=<same secret configured on the model server>
PRESCRIPTION_MODEL_CONNECT_TIMEOUT=1s
PRESCRIPTION_MODEL_READ_TIMEOUT=5s

RUN_REPORT_READY_TOPIC=paceon.dev.run.report.ready.v2
RUN_REPORT_READY_DLT_TOPIC=paceon.dev.run.report.ready.dlt.v2
PACEON_WORKER_POLL_MS=5000
PACEON_WORKER_TZ_OFFSET_MIN=540
```

The analysis timeout accepts 5-300 seconds and the retry backoff accepts
1,000-600,000 milliseconds. A timed-out analysis records
`RETRY_ANALYSIS_ERROR`; the backoff keeps that user out of the next polling
rounds long enough for an already-running model calculation to finish. These
limits do not change the fail-closed API rule that hides stale analysis output.

`PACEON_MODEL_SERVICE_TOKEN` must remain outside Git and must contain at least 32
non-whitespace ASCII characters. New database schema is defined by the API-owned
Flyway chain under `backend/api-app/src/main/resources/db/migration/`: V1 creates
the canonical public schema, V2 creates AI comment tables, V3 creates
`paceon_worker` tables and the registration function, and repeatable migrations
seed the badge catalog and create worker views. Flyway is disabled by default and
enabled for local development by the `local` profile. Deployed containers receive
the explicit `SPRING_FLYWAY_ENABLED` value from their environment file; do not
enable it against a populated pre-Flyway database without a separately reviewed
baseline or migration plan.

`backend/api-app/src/main/resources/db/legacy/prescription-idempotency-schema.sql`
is only a historical recovery patch for a reviewed pre-Flyway database; new
databases get those columns and indexes from V1. The worker registration function
is in V3; worker views are in `R__worker_views.sql`. Its runtime role still needs reviewed `USAGE` / `EXECUTE` and
`analysis_inputs` table permissions. Never run the disposable integration test
against a shared development database because it resets its fixture schema.

AI-generated run comments are disabled by default and run in the API container.
Their tables are part of Flyway V2 regardless of the feature flag. Add the
following values to
`/etc/paceon/service-server/dev-infra.env`:

```dotenv
AI_COMMENT_ENABLED=true
AI_COMMENT_TOPIC=paceon.dev.run.report.ready.v2
AI_COMMENT_GROUP=paceon-ai-comment
GMS_BASE_URL=https://gms.ssafy.io/gmsapi
GMS_API_KEY=<issued GMS API key>
GMS_MODEL=gpt-5.4-mini
AI_PROMPT_VERSION=v0.1
```

`AI_COMMENT_TOPIC` must be identical to `RUN_REPORT_READY_TOPIC`. Keep
`GMS_API_KEY` only in the server environment file; never commit it or add it to
the Compose file. Setting `AI_COMMENT_ENABLED=false` disables the listener
without changing the deployed image or deleting previously generated comments.

On its first start, the worker reconciles every eligible user that has an ended
session, including existing development data without a checkpoint. This is an
intentional recovery/backfill behavior. Inspect or snapshot important development
data before the first deployment; do not use the first production rollout without
a separately reviewed backfill policy.

The API container health check calls `/actuator/health`. Spring Boot Actuator
already provides this endpoint; a separate controller is not required.

## Required GitLab CI/CD variables

Keep the existing protected `DOCKERHUB_USERNAME` and `DOCKERHUB_TOKEN`
variables. Add these protected variables before enabling deployment:

| Key | Type | Value |
|---|---|---|
| `DEV_DEPLOY_HOST` | Variable | Service server private or public address |
| `DEV_DEPLOY_SSH_PRIVATE_KEY` | File | SSH private key for the `ubuntu` user |
| `DEV_DEPLOY_KNOWN_HOSTS` | File | Verified service-server SSH host key line |
| `PROD_DEPLOY_HOST` | Variable | Service server private or public address |
| `PROD_DEPLOY_SSH_PRIVATE_KEY` | File | SSH private key for the `ubuntu` user |
| `PROD_DEPLOY_KNOWN_HOSTS` | File | Verified service-server SSH host key line |

API and report-worker DEV deployments run independently after their corresponding
successful `develop` image builds. The worker reuses the existing DEV SSH
variables, so no additional GitLab secret is required.
API production deployment is a manual job on `master`. Report-worker production
deployment is intentionally not enabled by this change.

Each deployment verifies `/actuator/health` for up to 60 seconds. If a previous
API container exists and the new image stays unhealthy, the script restores the
previous image before failing the CI job.

The worker has no HTTP endpoint. During startup it verifies its database schema,
the authenticated model-info endpoint, and the Kafka report topic before writing
`/tmp/paceon-worker-ready`. Docker health and the deployment script require that
marker and a live JVM process. A failed worker deployment rolls back only the
worker image and never restarts the API.

If the deployment variables are absent, the corresponding deployment job is
not added to the pipeline. Tests and image publishing still run normally.

`service-compose-verify` renders the Compose configuration and checks variable
interpolation; it does not start PostgreSQL or the API container. On the first
production deployment, confirm the actual Flyway migration and Hibernate
validation in the API logs and in the `flyway_schema_history` table.

## Nginx upstreams

After the first healthy deployment, route the existing HTTPS virtual hosts to
the loopback endpoints:

```nginx
# dev-api.paceon.world
location / {
    proxy_pass http://127.0.0.1:8081;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;
}

# api.paceon.world
location / {
    proxy_pass http://127.0.0.1:8080;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;
}
```

Validate Nginx before reloading it. Do this only after the corresponding API
container passes its local health check.
