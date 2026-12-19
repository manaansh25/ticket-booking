# Berthline

A railway reservation **simulation** inspired by Indian Railways: train search, visual seat/berth selection, journey-segment-aware inventory, Tatkal, simulated payments, PNRs and PDF tickets.

> Berthline is not affiliated with Indian Railways or IRCTC. It does not make real reservations, and its tickets are not valid for travel. Timetable data, where used, is attributed to its public source; fares, inventory and payments are simulated.

## Status

Early development. See [docs/PROGRESS.md](docs/PROGRESS.md) for the current task and [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for the design.

## Stack

Java 21 · Spring Boot 4.1 · PostgreSQL 18 · Redis 8 · React 19 + TypeScript 7 + Tailwind 4 · Docker Compose

## Run locally (Windows / PowerShell)

Prerequisites: JDK 21 (`JAVA_HOME` set), Docker Desktop running.

```powershell
Copy-Item .env.example .env        # then set POSTGRES_PASSWORD and JWT_SECRET in .env
docker compose --env-file .env -f infra/docker-compose.dev.yml up -d --wait
cd backend
.\mvnw.cmd test
.\mvnw.cmd spring-boot:run
```

Then, in a second terminal, the web app:

```powershell
cd frontend
npm install          # first time only
npm run dev
```

- Web app: http://localhost:5173
- Health: http://localhost:8081/actuator/health
- API docs: http://localhost:8081/swagger-ui.html

Ports: PostgreSQL on 5433, Redis on 6379, backend on 8081, web app on 5173.

Tests: `.\mvnw.cmd test` in `backend`, `npm test` in `frontend`.
