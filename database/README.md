# Shared database schema

`database/` is the single source of truth for the PostgreSQL schema shared by
Java BE, Agent, and MCP. The canonical migration location is
`database/migrations/`; application resource directories are not schema
sources.

## DB Schema Management Rules

- Make every schema change through a migration SQL file.
- Do not run direct `CREATE`, `ALTER`, or `DROP` statements against shared,
  development, or production databases.
- Never edit a migration that has been applied. Add a new migration instead.
- Java, Agent, and MCP use the same Flyway migration history.
- Applications must not create or alter schema on startup.
- Run database migration before application deployment.
- Plan destructive changes with backward compatibility in mind.
- Once V1 is merged, `V1__initial_schema.sql` is immutable.

Use `VYYYYMMDDHHMM__description.sql` for later migrations, for example:

```text
V202609091430__create_orders.sql
V202609101020__add_account_status.sql
```

Only the baseline uses `V1__initial_schema.sql`.

V1 intentionally defines `ibs` without seed rows. Add broker reference data
only in a later migration once the team has agreed on stable `ib_id` values;
that identifier participates in KIS credential AAD.

## Local use

The scripts use a pinned Flyway Docker image, so a local Flyway CLI is not
required. Docker is the only prerequisite.

```bash
cd database
cp .env.example .env
# Set DB_URL, DB_USER, and DB_PASSWORD in .env (or export them from your shell).
./scripts/migrate.sh
./scripts/validate.sh
```

`migrate.sh` and `validate.sh` reject non-local JDBC URLs unless
`ALLOW_NON_LOCAL_DB=1` is explicitly set. This override is not a production
deployment mechanism.

Flyway itself runs inside Docker. Therefore, `localhost` or `127.0.0.1` from
inside the Flyway container would refer to that container, not to PostgreSQL
running on the developer machine. The scripts automatically rewrite either
host in `DB_URL` to `host.docker.internal` and register Docker's host gateway.
The canonical value remains:

```text
jdbc:postgresql://host.docker.internal:5432/four_dollars_test
```

A hostname such as `db` is not treated as local because the standalone Flyway
container does not join the Compose network where that service name is
resolvable.

For a PostgreSQL container started from `BE/database-local`, use the same
database name and credentials, then run the commands above. That compose file
starts PostgreSQL only; Flyway owns schema creation.

## Resetting an existing local database

Existing local development data may be discarded, but this repository never
does it automatically. Stop local applications, connect only to your local
database, and deliberately run:

```sql
DROP SCHEMA public CASCADE;
CREATE SCHEMA public;
```

Then run `./scripts/migrate.sh` followed by `./scripts/validate.sh`.

## PostgreSQL/JPA schema smoke test

The normal Java test profile uses disposable H2 with `create-drop`. To verify
the shared PostgreSQL schema after Flyway has applied it, run the opt-in smoke
test against a local PostgreSQL database only:

```bash
cd BE
TEST_POSTGRES_URL=jdbc:postgresql://127.0.0.1:55432/flyway_verify \
TEST_POSTGRES_USER=flyway \
TEST_POSTGRES_PASSWORD=flyway \
./gradlew test --tests 'com.ssafy._dollars.PostgresSchemaValidationSmokeTest'
```

The test is skipped when `TEST_POSTGRES_URL` is unset. It starts Spring with
`ddl-auto: validate`, so it does not create or alter the PostgreSQL schema.

## Application and delivery order

Java development/runtime profiles use Hibernate `ddl-auto: validate`; Hibernate
checks mappings but does not own schema changes. The test profile intentionally
uses `create-drop` with its in-memory H2 database and is isolated from shared
PostgreSQL.

Future CI/CD order:

```text
Test
 ↓
Build
 ↓
Flyway migrate
 ↓
Flyway validate
 ↓
Application Deploy
```

If migration fails, application deployment must not continue. This repository
does not apply migrations to CloudNativePG or any production database.
