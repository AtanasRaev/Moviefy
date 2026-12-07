# Локално стартиране на Moviefy

Изисквания: Docker, JDK 21, Node 18+, `psql`/`pg_dump` (PostgreSQL 17+).

| Файл | Предназначение |
|---|---|
| `.env` | **локална** конфигурация (localhost Postgres, Mailpit, `COOKIE_SECURE=false`) |
| `.env.prod` | продъкшън стойности (Neon, Brevo) – не се ползват локално |
| `.env.example` | шаблон с всички променливи |

## 1. Инфраструктура
```bash
docker compose up -d          # PostgreSQL 17 (:5432) + Mailpit (SMTP :1025, UI http://localhost:8025)
./scripts/copy-prod-db.sh     # копира каталога от продъкшън (без потребителски данни)
```

## 2. Бекенд
```bash
./gradlew bootRun             # http://localhost:8080/ping -> pong
```

## 3. Фронтенд (`moviefy/client`)
```bash
npm install
npm run dev                   # http://localhost:5173 (API адрес от .env.development)
```

## Имейли
Всички писма (потвърждение, смяна на парола) се хващат от Mailpit: http://localhost:8025.
Имейлите от `MOVIEFY_ADMIN_EMAILS` получават роля ADMIN при регистрация.
Локалният тестов админ акаунт е описан като коментар в `.env`.

## Тестове
```bash
./gradlew test                # unit + интеграционни тестове (изисква работещ Docker)
xdg-open build/reports/tests/test/index.html      # резултати
xdg-open build/reports/jacoco/test/html/index.html # покритие (JaCoCo)
```
- `src/test/java/.../utils`, `service`, `config` – unit тестове (JUnit 5 + Mockito), без Spring контекст.
- `src/test/java/.../it` – интеграционни тестове: пълен Spring контекст, PostgreSQL 17 в Testcontainers
  (истинските Flyway миграции + малък тестов каталог от `src/test/resources/db/testdata`),
  TMDB е заменен с WireMock, имейлите се прихващат.
