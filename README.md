# Temperature Monitoring

[![CI](https://github.com/fpiwosz1/temperature-monitoring/actions/workflows/ci.yml/badge.svg)](https://github.com/fpiwosz1/temperature-monitoring/actions/workflows/ci.yml)

A full-stack web app for tracking temperature measurements across Polish cities. I built it on my own in November 2025 for the *Advanced Internet Applications* course at Warsaw University of Technology.

![Dashboard with series and chart](docs/screenshots/dashboard.png)

## Features

- **Public dashboard:** one card per measurement series (city) with its description and allowed range, a time-series chart, and a paginated table.
- **Filtering** by time range and by series.
- **Print view:** `@media print` rules hide the interface and print only the chart and the table.
- **Admin panel** (after login): create, edit and delete series and measurements, and change your password.
- **Validation:** each series defines a minimum and maximum value, and measurements outside that range are rejected, by the service and again by a database trigger.
- **Responsive layout** for different screen sizes.

![Admin panel with measurements](docs/screenshots/admin-measurements.png)

## Architecture

```mermaid
flowchart LR
    B[Browser: React SPA] -->|HTTPS| C[Caddy]
    C -->|/api/v1/auth/*| A[auth-service :8081]
    C -->|/api/v1/*| T[temperature-service :8082]
    C -->|static files| S[React build]
    A --> P[(PostgreSQL)]
    T --> P
```

- **auth-service:** registration, login, logout and password change. Issues short-lived JWT access tokens (HS256), returned in the response body, and refresh tokens, sent only as an HttpOnly, SameSite cookie. Each token carries a `type` claim, so a refresh token can't be used as an access token. Passwords are stored as bcrypt hashes.
- **temperature-service:** CRUD for series and measurements, filtering by time and series, and range validation. It accepts only access tokens, verified with the secret it shares with auth-service.
- Both services use a ports-and-adapters (hexagonal) package layout, and database access goes through Micronaut Data repositories.
- API contracts: [`openapi-auth.yml`](auth-service/openapi-auth.yml) and [`openapi-temperature.yml`](temperature-service/openapi-temperature.yml).

## Tech stack

| Layer | Technologies |
|---|---|
| Backend | Java 21, Micronaut 4.10, Micronaut Data, JJWT, jBCrypt |
| Frontend | React 19, Vite 7, Recharts |
| Database | PostgreSQL 15 |
| Infrastructure | Docker Compose, Caddy 2.8 (reverse proxy with automatic HTTPS) |
| Deployment | AWS EC2, Route 53 |
| Testing and CI | JUnit 5, Testcontainers (PostgreSQL), GitHub Actions |

## Data model

![Database diagram](docs/erd.png)

- **users:** `id`, `username` (unique), `password_hash` (bcrypt)
- **series:** `id`, `name`, `description`, `min_value`, `max_value`, `color`, `unit` (default °C)
- **measurements:** `id`, `series_id` (foreign key, cascade delete), `value`, `timestamp` (UTC), `label`

## Running locally

Requirements: Docker and Node.js 20+.

```bash
cd infrastructure
cp .env.dev.example .env.dev
./start-dev.sh        # PostgreSQL, auth-service and temperature-service in Docker
cd ../frontend
cp .env.example .env
npm install
npm run dev           # http://localhost:5173
```

The app starts empty. To create an admin account and load sample data, run from the repository root:

```bash
curl -X POST http://localhost:8081/api/v1/auth/register \
  -H 'Content-Type: application/json' \
  -d '{"username": "admin", "password": "<choose-a-password>"}'

docker exec -i postgres psql -U postgres -d temperature_monitoring < infrastructure/database/seed.sql
```

Stop everything with `./end.sh` in `infrastructure/`.

The `.env.*.example` files hold development defaults and placeholders, including the database passwords: no credentials are stored in the repository. Before deploying, copy `infrastructure/.env.prod.example` to `.env.prod`, set your domain, generate a real `JWT_SECRET` (at least 32 characters) and choose strong database passwords.

PostgreSQL runs `init.sql` and `create-app-users.sh` only when it starts with an empty data volume. To apply a schema or password change locally, remove the volume with `docker compose -f docker-compose-dev.yml down -v` and start again.

## Testing

```bash
cd auth-service && mvn verify
cd ../temperature-service && mvn verify
```

- **Unit tests** cover the token rules: each service accepts only the right token type and rejects untyped tokens and tokens signed with another key.
- **Integration tests** start a real PostgreSQL 15 in Docker with Testcontainers, load `init.sql`, and drive the HTTP API. In auth-service they cover registration, login, the refresh cookie, token-type checks, password change and bcrypt storage. In temperature-service they cover authorization, validation, filtering by series and time, cascade delete, and the range trigger. They're skipped automatically when Docker isn't available.
- **CI:** GitHub Actions builds and tests both services and builds the frontend on every push and pull request.

## Deployment

The app ran on an AWS EC2 instance (t3.medium) through `infrastructure/start.sh`, which starts the production Docker Compose stack: PostgreSQL, both services, a one-off Node container that builds the frontend, and Caddy serving everything over HTTPS. The instance had a static IP address and a domain managed in Route 53, and its security group allowed only ports 22, 80 and 443. The deployment has since been taken down.

## Design decisions and trade-offs

- **Two services for a small app.** I split authentication from the measurement API to practise service boundaries and token-based communication. At this size a single modular application would be simpler to run and change; I'd split it only once the parts had to scale or be released independently.
- **One PostgreSQL database, separate users.** Both services use the same database, but each connects as its own user with grants limited to its own tables: `authuser` can access only `users`, and `tempuser` only `series` and `measurements`. That keeps operations simple; the trade-off is that the shared schema couples the services, so a real split would mean a database per service.
- **Validation in two layers.** The service rejects measurements outside the series range with a 400, and a database trigger enforces the same rule, so data written any other way can't break it either. The integration tests check both.
- **Hand-written JWT handling.** Each service creates or checks tokens with JJWT directly, which kept the course project small. The cost: the token check is repeated in every controller, and with HS256 and a shared secret, any service that can verify tokens can also create them. Next steps would be Micronaut Security for the checks and asymmetric keys (RS256 or ES256 with a JWKS endpoint), so that only auth-service can sign.
- **Sessions in the browser.** The access token (15 minutes) lives only in memory, and the refresh token (7 days) only in an HttpOnly cookie (SameSite=Strict in production), so JavaScript never sees it. Refresh tokens aren't rotated or revocable yet; rotation with reuse detection would come next.
- **Open registration, no roles.** Anyone who can reach auth-service can register and then edit data. That was acceptable for a graded course project with one admin account; a real deployment would disable self-registration or add roles.
- **Deployment.** One EC2 instance with Docker Compose and Caddy was cheap and quick to set up, with automatic HTTPS, but it has no redundancy and no zero-downtime deploys. For production I'd use a managed database (RDS), a container platform such as ECS, and a secrets manager instead of `.env` files.

## Project structure

```
.github/workflows/     CI: builds and tests both services, builds the frontend
auth-service/          authentication microservice (Micronaut)
temperature-service/   series and measurements microservice (Micronaut)
frontend/              React SPA (Vite)
infrastructure/        Docker Compose files, Caddyfile, .env templates, SQL schema and seed data, start/stop scripts
docs/                  screenshots and the database diagram used in this README
```
