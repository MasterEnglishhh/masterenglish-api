<div align="center">

# MasterEnglish API

**Modular Spring Boot 4 backend powering MasterEnglish — vocabulary, grammar, TOEIC practice, AI Tutor, and voice pronunciation review.**

[![Java](https://img.shields.io/badge/Java-21-ED8B00?logo=openjdk&logoColor=white)](https://openjdk.org/projects/jdk/21/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.2-6DB33F?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![Spring Modulith](https://img.shields.io/badge/Spring%20Modulith-2.1.1-6DB33F?logo=spring&logoColor=white)](https://spring.io/projects/spring-modulith)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-17-4169E1?logo=postgresql&logoColor=white)](https://www.postgresql.org/)
[![Redis](https://img.shields.io/badge/Redis-Rate%20Limit-DC382D?logo=redis&logoColor=white)](https://redis.io/)
[![Cloudflare R2](https://img.shields.io/badge/Cloudflare%20R2-Storage-F38020?logo=cloudflare&logoColor=white)](https://developers.cloudflare.com/r2/)

**English** | [Tiếng Việt](README.vi.md)

**[✨ Features](#features) • [🚀 Quick Start](#quick-start) • [📦 Usage & CI/CD](#usage) • [❓ FAQ](#faq) • [🛠️ Tech Stack](#tech-stack)**

</div>

---

<a id="features"></a>
## ✨ Features

| Module | Capabilities |
| --- | --- |
| **Identity & Security** | HttpOnly JWT cookie auth, CSRF protection, registration & password reset via 6-digit OTP, Redis-backed rate limiting |
| **Vocabulary & Voice Review** | Word decks, flashcards, learner audio recording submissions (`POST/GET /api/v1/vocabulary/voice-submissions`), and `CONTENT_ADMIN` manual grading |
| **Grammar & TOEIC Practice** | Practice sets, XLSX test import (`fastexcel-reader`), `serverNow`-synced attempts, idempotent answer saving, post-submit explanations |
| **Results, Dashboard & Learning** | Attempt history, error notebook, mistake retry, overview analytics, and study progress tracking |
| **AI Tutor & Notifications** | AI-assisted tutoring module, email/in-app notifications with quota management |
| **Admin & Content** | Content management, media verification, user/role administration, and overview analytics APIs |

---

<a id="quick-start"></a>
## 🚀 Quick Start

> [!IMPORTANT]
> Run all commands from the `masterenglish-api` directory with **Java 21** selected. Never commit real `.env` files, credentials, or local test data.

1. **Configure environment variables**

   ```powershell
   Copy-Item .env.example .env
   ```

   Fill in your local database, `JWT_SECRET`, `OTP_HMAC_SECRET`, `RATE_LIMIT_SECRET`, and storage/SMTP values.

2. **Start local infrastructure** (PostgreSQL 17, Redis, Mailpit, MinIO)

   ```powershell
   docker compose -f compose.local.yaml up -d
   ```

3. **Run the API with the `local` profile**

   ```powershell
   .\gradlew.bat bootRun --args='--spring.profiles.active=local'
   ```

4. **Verify the server**

   - Health check: `http://127.0.0.1:8080/api/actuator/health`
   - CSRF bootstrap: `http://127.0.0.1:8080/api/v1/auth/csrf`
   - Local Mailpit inbox (for OTP emails): `http://127.0.0.1:8025`

> [!TIP]
> Keeping an existing local database? Keep your current PostgreSQL username/password in `.env` — changing `.env.example` values does not automatically update credentials inside an existing `postgres_local_data` volume.

---

<a id="usage"></a>
## 📦 Usage, Testing & Deployment

### Gradle & Formatting

```powershell
# Run Spotless format check, full test suite (with Testcontainers), and build app.jar
.\gradlew.bat check bootJar

# Auto-format Java code with Spotless
.\gradlew.bat spotlessApply

# Check formatting only
.\gradlew.bat spotlessCheck
```

### Architecture & Key Endpoints

- **Spring Modulith boundaries**: `admin`, `aitutor`, `content`, `dashboard`, `grammar`, `identity`, `learning`, `notifications`, `practice`, `results`, `vocabulary`.
- **Auth & Frontend proxy**: Frontend connects via `BACKEND_URL=http://127.0.0.1:8080`. CSRF token is distinct from the JWT access token.
- **Voice submissions**:
  - Learner: `POST/GET /api/v1/vocabulary/voice-submissions`, `GET /api/v1/vocabulary/voice-submissions/{id}/audio`
  - Teacher (`CONTENT_ADMIN`): `GET /api/v1/admin/voice-reviews`, `PUT /api/v1/admin/voice-reviews/{id}`, `GET /api/v1/admin/voice-reviews/{id}/audio`

### Docker & GHCR Publishing

```powershell
.\gradlew.bat spotlessCheck check bootJar
docker build --tag masterenglish-api:local .
```

- **Production image**: Built on Java 21 JRE running as non-root user `app` (UID `10001`). `.dockerignore` excludes `.env`, Git history, source, and docs.
- **CI/CD (`Backend CI`)**: Pushing to `main` runs Spotless, full tests, `bootJar`, Docker build, and publishes `ghcr.io/masterenglishhh/masterenglish-api:sha-<commit>` (deployable by digest in the Infra repo). Never enable the `local` profile in production.

### Cloudflare R2 Storage

Set `R2_ENABLED=true` to enable the S3-compatible R2 client/presigner (disabled by default for local/CI):

| Variable | Description |
| --- | --- |
| `R2_ENDPOINT` | Cloudflare HTTPS S3 endpoint (no bucket name in path) |
| `R2_REGION` | `auto` |
| `R2_BUCKET` | Target private bucket (e.g., `masterenglish-media-production`) |
| `R2_ACCESS_KEY_ID` | Scoped R2 token Access Key ID |
| `R2_SECRET_ACCESS_KEY` | Scoped R2 token Secret Access Key (env-only) |

Verify live R2 connectivity from `/srv/masterenglish` on EC2:

```bash
docker compose --env-file .env.prod -f compose.production.yaml -f compose.https.yaml \
  run --rm --no-deps --entrypoint java api \
  -Dloader.main=com.masterenglish.api.infrastructure.runner.R2SmokeCheck \
  -cp /app/app.jar org.springframework.boot.loader.launch.PropertiesLauncher
```

---

<a id="faq"></a>
## ❓ FAQ

<details>
<summary><b>1. Do I need the Infra repo to run the backend locally?</b></summary>
<br/>

No. `compose.local.yaml` and `.env.example` live directly inside `masterenglish-api` and reuse the `masterenglish-local` project and `postgres_local_data` volume.
</details>

<details>
<summary><b>2. Why do integration tests require Docker running?</b></summary>
<br/>

Integration tests spin up ephemeral PostgreSQL instances via Testcontainers instead of touching your local development database.
</details>

<details>
<summary><b>3. What happens if R2 is enabled with missing or non-HTTPS config?</b></summary>
<br/>

The application fails closed on startup if `R2_ENABLED=true` and required variables are missing or `R2_ENDPOINT` is not an HTTPS origin.
</details>

<details>
<summary><b>4. How are JWT, OTP, and rate-limit secrets handled?</b></summary>
<br/>

There are no default secrets for runtime/production. You must supply `JWT_SECRET`, `OTP_HMAC_SECRET`, and `RATE_LIMIT_SECRET` via environment variables (`.env` locally).
</details>

---

<a id="tech-stack"></a>
## 🛠️ Tech Stack

| Technology | Role |
| --- | --- |
| **Java 21 & Spring Boot 4.1.2** | Core runtime, WebMVC, Security, OAuth2 Resource Server |
| **Spring Modulith 2.1.1** | Modular monolith boundaries, events, and architecture tests |
| **PostgreSQL 17 & Flyway** | Primary relational database and immutable schema migrations |
| **Redis (Lettuce)** | Distributed rate limiting and caching |
| **Cloudflare R2 / MinIO (AWS SDK S3)** | Private media & voice audio object storage |
| **Spotless & Testcontainers** | Code formatting enforcement and real-DB integration testing |

---

<a id="security"></a>
## ⚠️ Security & Limitations

> [!WARNING]
> Never enable `--spring.profiles.active=local` in staging/production, never make the R2 bucket public, and never commit `.env` or test credentials.

- `R2SmokeCheck` writes and deletes a small `_checks/<UUID>.txt` object without starting Spring/Flyway; if cleanup fails, remove leftover objects under `_checks/`.

---

<a id="docs"></a>
## 📚 Documentation

- **Local & Security**: [LOCAL_SETUP.md](LOCAL_SETUP.md) • [LOCAL_SECURITY_SETUP.md](docs/LOCAL_SECURITY_SETUP.md) • [REGISTRATION_SETUP.md](docs/REGISTRATION_SETUP.md) • [PASSWORD_RESET_SETUP.md](docs/PASSWORD_RESET_SETUP.md)
- **Architecture & Conventions**: [ARCHITECTURE.md](docs/ARCHITECTURE.md) • [FORMATTING.md](docs/FORMATTING.md)
- **Database**: [APPROVED_BASELINE.md](docs/database/APPROVED_BASELINE.md) • [Database Checks](docs/database/checks/README.md)
- **Module Specs (M06)**: [Spec](docs/m06/00-spec.md) • [API Contract](docs/m06/01-api-contract.md) • [Acceptance Evidence](docs/m06/02-acceptance-evidence.md)
