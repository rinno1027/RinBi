# RinBI Backend

**v2.2** · PostgreSQL metadata, Quartz scheduled report exports, parameterized reports, and a read-only natural-language analytics service

**English** | [Project README (Chinese)](../README.md)

RinBI Backend is the Spring Boot service behind the RinBI natural-language data assistant. It accepts a user question, inspects authorized database schemas, asks an OpenAI-compatible model to produce a query plan, validates the generated SQL as read-only, executes it with strict resource limits, and returns a Markdown answer plus a structured table and optional chart specifications.

v2.2 focuses on **operational reliability, scheduled automation, and security**, adding PostgreSQL metadata and Quartz report scheduling:

- **Efficiency**: per-model configuration and context windows; a 75% warning with one-click rollover, compressed summary, and automatic resubmission so long conversations continue without retyping.
- **Reliability**: conversation/template/report persistence, model and summary fallbacks, connection-pool versioning, retries, resource limits, and report validation.
- **Security**: read-only SQL validation in two layers, PBKDF2 + AES-GCM, per-user data-source authorization, admin-only endpoints, and no execution of model-generated HTML/JS.

RinBI is a **read-only analytics assistant**, not a general SQL execution service. Every generated statement must pass `SqlGuard`; DML, DDL, multiple statements, dangerous functions, and file-export constructs are rejected.The app manages table and data query permissions through linked database accounts. **It's recommended to first set up and assign read-only accounts in the database.**

The frontend is documented in [RinBIFrontend/README.en.md](../RinBIFrontend/README.en.md).

## v2.2 highlights

| Capability | Details |
| --- | --- |
| **PostgreSQL metadata** | The metadata database moves from MySQL to PostgreSQL (default `localhost:5432/rinbidb`, `postgres/root123`). The DDL is idempotent PostgreSQL. Historical data is not migrated automatically; administrators re-enter data sources and models in the console. |
| **Quartz scheduling** | Spring Boot Quartz uses a JDBC JobStore; jobs and triggers live in PostgreSQL `QRTZ_*` tables. `ScheduleBootstrap` re-registers database tasks on startup after a database restore or Quartz-table cleanup. Quartz `SimpleThreadPool` only triggers jobs; report exports run asynchronously on the dedicated `reportScheduleExecutor`. |
| **Query-parameter switch** | `POST /api/report/chat` accepts `paramsEnabled`. When `false`, the prompt overrides the parameterization rules: no `?` placeholders and `params: []`. Such reports can be scheduled; when parameters exist, the create-schedule entry is not offered. |
| **Scheduled report export** | A report result can create a Quartz task (`report_schedule`). The task copies the template snapshot and saved plan, validates the Cron expression and minimum interval (5 minutes by default), enforces a per-user quota (20 by default), and executes without calling the model. |
| **Task management** | Paginated list, execution history (`report_schedule_record`), run-now, Cron update, pause/resume, and delete. Administrators can list and operate every user's tasks. |
| **Sequence-based conversation IDs** | Data Q&A and reports share the PostgreSQL sequence `conversation_id_seq`; IDs use `conv-<yyyyMMdd>-<n>` / `rep-<yyyyMMdd>-<n>`. `POST /api/conversations/next-id` allocates an ID before the first request, and the application no longer uses UUID or frontend-generated conversation IDs. |
| **Editable unique names** | Bookmark and schedule names can be edited at creation. Names are unique per user; duplicates return `该收藏已存在` / `该任务已存在`. |
| **Profile and password management** | Clicking the header user chip opens the profile dialog. Users can change their own password; the current token stays valid while other sessions are revoked. Administrators can reset any other user's password in User Management; the target user must sign in again. |
| **Frontend toolchain** | The frontend baseline moves to Node.js `24.24.0` / npm 11, Vite `8.4.2`, and `@vitejs/plugin-vue` `6.1.1`, with markdown-it 15 and DOMPurify 3.5. `.nvmrc` and `.node-version` are provided for version switching. |

## v2.1.1 highlights

| Capability | Details |
| --- | --- |
| **Parameterized report SQL** | The model extracts user-supplied filters (year, month, department, customer, etc.) into `?` placeholders and returns ordered `sqls[].params` (`name` / `label` / `type` / `value`). The backend verifies the placeholder count and binds values with `PreparedStatement`; `sqlSpecs` exposes the placeholder SQL and parameters in responses. |
| **Report bookmarks** | A generated report can be bookmarked. The backend copies the template into `bookmarks/` and stores the export model (`model_name`), the actual data source, the parameterized plan, and the default parameter values in `report_bookmark`, so deleting the original conversation cannot break the bookmark. The bookmark title is generated as `template name_model name报表导出`, while the original summary is kept as a separate summary field. |
| **Parameterized re-generation** | `POST /api/report/bookmarks/{id}/generate` accepts only new parameter values and re-executes the saved SQL plan with the saved template and fill mappings. **No model call** is made, which makes recurring exports (for example a monthly report) deterministic and fast. |
| **Bookmark management** | Per-user paginated bookmark page/list with generated title, summary column, template download, re-generation, and deletion. Bookmarks remain isolated by `user_id`, and data-source authorization is checked again on every re-generation. |

## v2.1 highlights

| Capability | Details |
| --- | --- |
| **Per-model configuration** | Base URL, model names, encrypted API key, sampling parameters, and `context_window_chars` live in `llm_model` and are managed from the admin console. |
| **Per-model context budget** | The conversation budget resolves from the selected model's `context_window_chars`, then the report-specific / global fallbacks. Switching models refreshes the limit immediately. |
| **Context rollover** | At `agent.context.warn-ratio` (75% by default) a same-type conversation is created with a compressed summary, the same data source/rules, and a copy of the report template. The frontend shows a loading overlay and automatically resubmits the pending question. |
| **Long-conversation continuity** | Model summaries fall back to a deterministic local summary; a rollover resets the input budget while keeping the full history. |

## Table of contents

- [v2.2 highlights](#v22-highlights)
- [v2.1.1 highlights](#v211-highlights)
- [v2.1 highlights](#v21-highlights)
- [Features](#features)
- [Architecture](#architecture)
- [Tech stack](#tech-stack)
- [Requirements](#requirements)
- [Quick start](#quick-start)
- [Environment variables](#environment-variables)
- [Configuration](#configuration)
- [Metadata database](#metadata-database)
- [Authentication and authorization](#authentication-and-authorization)
- [Data sources and user access](#data-sources-and-user-access)
- [Statistical rules](#statistical-rules)
- [HTTP API](#http-api)
- [SSE protocol](#sse-protocol)
- [Charts and display names](#charts-and-display-names)
- [Build and test](#build-and-test)
- [Project structure](#project-structure)
- [Production checklist](#production-checklist)
- [Related documentation](#related-documentation)

## Features

### Efficiency

- Natural-language questions over multiple databases using LangChain4j and the OpenAI-compatible protocol; DeepSeek, OpenAI, Qwen, compatible endpoints, and optional local Ollama streaming models.
- Model configuration in the metadata database (`llm_model`) and admin console: base URL, model names, AES-GCM-encrypted API key, temperature/topP/maxTokens, a per-model context input limit (`context_window_chars`), a global default model, and a per-user model selection.
- Context management: the budget resolves from the selected model's `context_window_chars`, then the report-specific / global fallbacks. At `agent.context.warn-ratio` (75% by default) `POST /api/conversations/rollover` creates a new same-type conversation with a compressed summary, the same data source and rules, and (for reports) a copy of the same Excel template. The frontend shows a loading overlay and automatically resubmits the pending question.
- Structured `{ columns, rows }` results alongside the Markdown answer.
- Business display names derived from table/column comments, with stream-safe sanitization.
- Up to four validated chart specifications per answer; chart data is reused from the result table.
- Reusable statistical rules that constrain query planning for a specific data source.
- Intelligent Excel reports: upload a template once per report conversation, then keep refining the report in natural language; every turn produces a new `.xlsx` file.
- Parameterized report execution and bookmarks: user filter values are isolated into `?` placeholders and bound with `PreparedStatement`; bookmarks save a template snapshot, the actual data source, the export model, the summary, and the full plan so recurring exports can be re-run with only new parameter values, without calling the model. Bookmark titles are generated as `template name_model name报表导出`.
- Data Q&A and intelligent reports are fully separated by `chat_conversation.feature_type` (`DATA_QA` / `REPORT`), with independent conversation IDs, history lists, and messages.
- Server-Sent Events for reasoning and answer streaming.

### Reliability

- Globally managed data sources with per-user authorization.
- Dynamic read-only Hikari connection pools rebuilt when a data-source configuration changes.
- Per-user and per-conversation memory with TTL, plus persistent conversation history.
- Prompt-budget guards per turn (`agent.report.max-prompt-chars`) and per conversation; exceeding them returns `400 / INPUT_LIMIT`.
- Model resolution order (user preference, then global default, then first enabled) with automatic fallback for disabled/deleted models; summaries fall back to a deterministic local summary when the model fails.
- Limits on rows, result characters, SQL length, schema size, query timeout, and model input size; transient database errors are retried.
- Uploaded templates are persisted on the server and can be re-downloaded by their owner; templates, generated files, and bookmarks are always scoped to `user_id`.
- Report plans are re-validated (sheet, coordinates, column names, merged regions) before POI fills the template.
- Report bookmarks keep an independent template snapshot, the actual data source, the export model (`model_name`), and the parameterized plan. Deleting the source conversation or template does not break a bookmark; re-generation checks data-source authorization again.
- Report parameters are checked against the `?` placeholder count and bound with `PreparedStatement`; mismatched counts or invalid parameter types are rejected before execution.
- Idempotent bootstrap of a default administrator and an H2 demo database.

### Security

- Self-service registration requests with administrator approval and enable/disable controls.
- Opaque bearer tokens with configurable TTL and immediate session revocation when an account is disabled.
- `PBKDF2-SHA256` password hashing and AES-256-GCM encryption for stored data-source passwords and model API keys.
- `JSqlParser` read-only validation followed by a second execution-layer safety check; parameterized report SQL is bound with `PreparedStatement` and never built by string concatenation.
- Admin-only admin APIs, per-user data-source/history isolation, and owner checks for templates, report files, and bookmarks; bookmark re-generation re-checks data-source authorization.
- Charts use an allow-listed `ChartSpec`; model-generated HTML/JS is never executed, and request/response logging is off by default.

## Architecture

```text
Browser
  |  Authorization: Bearer <token>
  |  POST /api/agent/chat
  v
AuthInterceptor -> AuthService (token -> AuthUser)
  |
  v
AgentController (user ID comes from the authenticated session)
  |
  v
AgentService
  +- SchemaService -> DatabaseRegistry -> per-user read-only HikariDataSource/JdbcTemplate
  +- StatRuleService -> validates access and injects selected rules into the planning prompt
  +- LlmService -> OpenAI-compatible model -> query plan JSON -> SQL
  +- SqlGuard -> JSqlParser read-only validation
  +- QueryExecutor -> second validation + row/character/timeout limits
  +- SchemaMetadata -> table/column comments -> business column names
  +- DisplayNameSanitizer -> final and streaming replacement of physical identifiers
  +- ConversationMemory -> user + conversation isolation with TTL
  +- HistoryService -> chat_conversation / chat_message
```

Intelligent reports use a separate header entry but share authentication, data-source grants, SQL safety checks, and history storage. Each report conversation has its own conversation ID, history list, and messages:

```text
Browser
  | 1) multipart/form-data: file + conversationId
  |    POST /api/report/templates
  | 2) application/json: conversationId + templateId + question + database + ruleIds
  |    POST /api/report/chat
  v
ReportController -> ReportService
  +- ReportTemplateStore -> template files under <storage-dir>/templates + report_template metadata
  +- ExcelTemplateParser -> POI parsing of sheets, used ranges, headers, merged regions and {{placeholders}}
  +- SchemaService -> tables/columns visible to the current user
  +- HistoryService -> recent requirement/result summaries for the report conversation
  +- LlmService.planReport -> report-system.txt + previous plan_json -> adjusted ReportPlan JSON
  +- ReportService validation -> prompt/conversation limits, sheets, 1-based coordinates, columns, SQL aliases and merged-cell writability
  +- QueryExecutor -> SqlGuard + PreparedStatement parameter binding + row/character/timeout limits
  +- ExcelReportFiller -> POI filling, data-row expansion, style and horizontal-merge copying
  +- report_file + local storage -> file metadata (template_id, database_key, export model_name, turn plan_json)
  +- ReportBookmarkService -> template snapshot + data source + parameterized plan; re-generation without a model call
  +- HistoryService -> feature_type=REPORT; response JSON contains report / template / sqlSpecs; restorable and adjustable
```

Scheduled tasks reuse the same snapshot/plan approach and are driven by Quartz:

```text
POST /api/report/schedules -> ReportScheduleService
    +- validate Cron + minimum interval + per-user quota
    +- copy template to <storage-dir>/schedules and insert report_schedule
    +- register Quartz Job/Trigger in PostgreSQL QRTZ_* tables
Quartz fires -> ReportScheduleJob -> reportScheduleExecutor (dedicated pool)
    +- ReportScheduleRunner
       +- ReportService.renderSavedPlan (saved template + plan, no model call)
       +- insert report_file + report_schedule_record
       +- update run_count / last_run_at / last_status / last_error
```

User accounts, data sources, grants, rules, model configurations, reports, bookmarks, scheduled tasks, chat history, and Quartz triggers are stored in the local PostgreSQL `rinbidb` database and accessed through MyBatis-Plus / Quartz. Query targets are separate business databases with dynamically created pools and still support H2, MySQL, and PostgreSQL.

## Tech stack

| Layer | Technology |
| --- | --- |
| Runtime | Java 21 (`maven.compiler.release=21`) |
| Framework | Spring Boot 3.5.16, Spring MVC, Spring AOP |
| Persistence | MyBatis-Plus 3.5.17, HikariCP |
| Scheduling | Spring Boot Starter Quartz (JDBC JobStore in PostgreSQL) |
| Model integration | LangChain4j 1.22.0 (`langchain4j-open-ai`, `langchain4j-ollama`) |
| SQL parsing | JSqlParser 4.4 |
| Metadata database | PostgreSQL JDBC 42.7.11 |
| Query drivers | H2 2.3.232, MySQL Connector/J 9.7.0, PostgreSQL JDBC 42.7.11 |
| Logging | Log4j2 2.24.3 |
| Retry | Spring Retry 2.0.13 |
| Testing | JUnit Jupiter 5.12.2, Spring Boot Test, Mockito, MockMvc |
| Development | Spring Boot DevTools |

## Requirements

- JDK 21. Spring Boot 3.5.16 requires at least JDK 17, but this project targets Java 21.
- Maven 3.6.3 or newer; Maven 3.9.x is recommended.
- PostgreSQL 12+ for the metadata database (create the `rinbidb` database first).
- Network access to an OpenAI-compatible LLM endpoint, or a local Ollama instance. Model endpoints are configured in the admin console after the first start, not in YAML.
- Node.js 24.24.0+ and npm 11+ only if you also run the frontend from this repository. The frontend uses Vite 8; see `RinBIFrontend/.nvmrc`.

## Quick start

### 1. Prepare PostgreSQL

Create a database named `rinbidb`:

```sql
CREATE DATABASE rinbidb;
```

The schema scripts at `src/main/resources/db/rinbidb-schema.sql` and `src/main/resources/db/quartz-schema.sql` are idempotent and run on every startup through `spring.sql.init.mode=always`. Quartz JDBC tables (`QRTZ_*`) are created in the same database. Historical data is not migrated automatically; after upgrading, sign in and re-enter data sources, models, and rules in the admin console.

### 2. Configure environment variables

Only the metadata database credentials are required. Model endpoints and API keys live in the `llm_model` table (encrypted at rest) and are maintained by an administrator in the admin console, not in `application*.yml`.

Windows PowerShell:

```powershell
$env:RINBI_DB_USERNAME = "postgres"
$env:RINBI_DB_PASSWORD = "replace-with-your-password"
```

Linux or macOS:

```bash
export RINBI_DB_USERNAME="postgres"
export RINBI_DB_PASSWORD="replace-with-your-password"
```

Production deployments must also set a strong `RINBI_SECRET`, change the bootstrap administrator password, and disable or tightly control bootstrap initialization. Never commit real credentials.

> With no model configured, chat and report endpoints fail with an explicit configuration error. Sign in as an administrator, open **Admin console → Models**, and create the first entry (for DeepSeek: base URL `https://api.deepseek.com`, model name `deepseek-chat`, plus the API key). The first model automatically becomes the global default and becomes selectable for every user.

### 3. Start the application

```bash
mvn spring-boot:run
```

The default profile is `dev`, the HTTP port is `8080`, and the context path is `/`. The bootstrap process creates a default administrator and, when enabled, an H2 in-memory demo data source with sample customer, product, and order data.

The default development administrator is `admin / admin123`. Change it through `RINBI_ADMIN_USERNAME` and `RINBI_ADMIN_PASSWORD` before exposing the service, and rotate it immediately after first login in any shared environment.

### 4. Check health

```bash
curl http://localhost:8080/api/agent/health
```

Health is public. When called with a valid token, it also includes the current user's data-source keys and the number of in-memory conversations.

### 5. Start the frontend

```bash
cd ../RinBIFrontend
npm ci
npm run dev
```

Open <http://localhost:5173>. Vite proxies `/api` to `http://localhost:8080` by default.

### 6. Try the API

```bash
# Sign in and copy the token from the response
curl -X POST http://localhost:8080/api/auth/login \
  -H "Content-Type: application/json" \
  -d '{"username":"admin","password":"admin123"}'

# Ask a question with SSE enabled
curl -N -X POST http://localhost:8080/api/agent/chat \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer <token>" \
  -d '{"question":"Show monthly revenue by product category for 2026"}'
```

The first chat request has no `conversationId`; the backend creates one and returns it. Reuse it in later requests to continue the conversation. Each completed exchange is also written to the history tables.

### Development hot reload

The project includes `spring-boot-devtools`, and the `dev` profile enables automatic restart and LiveReload. DevTools watches the compiled output in `target/classes`, so Java changes must be compiled before the application restarts:

```bash
# Terminal 1
mvn spring-boot:run

# Terminal 2, after editing Java sources
mvn compile
```

In an IDE, enable automatic compilation on save. Changes to `application*.yml`, `db/*.sql`, and `prompts/*` are copied to `target/classes` by the IDE or by `mvn compile` and trigger a restart. Static-resource changes under `static/`, `public/`, or `templates/` trigger LiveReload only.

DevTools is excluded from the executable package and does not affect production.

## Environment variables

| Variable | Default | Purpose |
| --- | --- | --- |
| `RINBI_DB_URL` | `jdbc:postgresql://localhost:5432/rinbidb` | Metadata PostgreSQL JDBC URL (v2.2+). |
| `RINBI_DB_USERNAME` | `postgres` | Metadata database username. |
| `RINBI_DB_PASSWORD` | `root123` | Metadata database password. |
| `RINBI_SCHEDULE_MAX_PER_USER` | `20` | Maximum scheduled report tasks per user. |
| `RINBI_SCHEDULE_MIN_INTERVAL_MINUTES` | `5` | Minimum scheduled-task interval in minutes; rejects per-second/per-minute cron expressions. |
| `RINBI_SCHEDULE_ZONE` | `Asia/Shanghai` | Default time zone for scheduled tasks. |
| `RINBI_SECRET` | `rinbi-local-dev-secret` | AES-256-GCM secret for stored data-source passwords and model API keys. Must be overridden in production; changing it makes existing ciphertexts unreadable. |
| `RINBI_TOKEN_TTL_MINUTES` | `720` | Login-token lifetime in minutes. |
| `RINBI_BOOTSTRAP_ENABLED` | `true` | Enables idempotent creation of the default administrator and demo data source. |
| `RINBI_ADMIN_USERNAME` | `admin` | Bootstrap administrator username. |
| `RINBI_ADMIN_PASSWORD` | `admin123` | Bootstrap administrator password. Change before deployment. |

> **No LLM variables:** `LLM_API_KEY`, `LLM_BASE_URL`, `LLM_MODEL_NAME`, `LLM_THINKING_TYPE`, `LLM_REASONING_EFFORT`, and the `OLLAMA_*` variables no longer affect the running application. Models are configured in the `llm_model` table through the admin console. The only exception is an optional fallback: when `agent.llm.base-url` is set explicitly, `LlmConfig` also registers a YAML-based model for offline debugging and unit tests.

The active profile is set in `application.yml` to `dev`. To use another profile, provide an `application-<profile>.yml` file and set `spring.profiles.active` accordingly. The HTTP port can be changed with `--server.port=<port>` or a profile-specific `server.port`.

## Configuration

Configuration is bound under `agent.*` by `AgentProperties`.

### Model configuration (`llm_model` table)

Models are not configured in YAML. Base URL, model names, API key, and sampling parameters live in the `llm_model` table and are maintained by an administrator in **Admin console → Models**. The API key is encrypted with AES-GCM before it is stored. Resolution order per request: the user's selection, then the global default model, then the first enabled model. A preference that points to a disabled or deleted model falls back to the default, and deleting a model clears the preferences that referenced it.

| Column | Meaning |
| --- | --- |
| `model_key`, `name` | Globally unique identifier (letters, digits, underscore, hyphen) and the display name shown in the UI. |
| `provider` | `openai-compatible` (DeepSeek / Qwen / OpenAI) or `ollama`. |
| `base_url`, `model_name` | Service root URL and the chat model name. |
| `reasoning_model_name` | Model used for the answer-formatting phase; empty falls back to `model_name`. |
| `api_key` | AES-GCM ciphertext with the `enc:v1:` prefix. An empty value on update keeps the stored key. |
| `temperature` | Sampling temperature (0-2); empty keeps the provider default. |
| `top_p` | Nucleus-sampling topP (0.01-1). **Empty means the field is not sent**, which keeps reasoning endpoints that only accept default sampling parameters happy. |
| `max_tokens`, `timeout_seconds` | Maximum answer tokens and request timeout; empty falls back to the provider default / 300 seconds. |
| `context_window_chars` | Model context input limit in characters. Every model has a different window; set it per model in the admin console. Empty falls back to `agent.context.max-conversation-chars`. |
| `reasoning_effort`, `thinking_type` | `reasoning_effort` and `thinking.type` request fields; empty means the field is not sent. |
| `return_thinking` | Whether `reasoning_content` is parsed and streamed back as thinking. |
| `log_requests`, `log_responses` | Request/response logging. Keep disabled in production. |
| `default_model`, `enabled` | Global default flag (only one at a time) and availability flag. |

Notes:

- Sampling parameters are opt-in: when `temperature` or `top_p` is empty, the field is omitted from the request body and the server default applies. Set a value such as `topP = 0.8` to send it.
- `return_thinking` only controls whether LangChain4j parses `reasoning_content`; it never adds a field to the request. To enable DeepSeek thinking mode you must set `thinking_type`, which sends `"thinking": {"type": "enabled"}`. Leave it empty for providers that reject the field.
- Create, update, and delete invalidate the cached `ModelRuntime` (keyed by id plus `updated_at`), so the next request uses the new values.
- Optional fallback: when `agent.llm.base-url` is set explicitly, `LlmConfig` also registers a YAML-based model. It exists only for offline debugging and unit tests; it ignores `llm_model` and never sends `top_p`:

```yaml
agent:
  llm:
    base-url: ${LLM_BASE_URL:https://api.deepseek.com}
    api-key: ${LLM_API_KEY:replace-me}
    model-name: ${LLM_MODEL_NAME:deepseek-chat}
    reasoning-model-name: ${LLM_REASONING_MODEL_NAME:deepseek-chat}
    temperature: 0.2
    max-tokens: 8000
    timeout-seconds: 300
```

- Streaming models from LangChain4j expose no built-in retry setting; retries are handled by the service layer through Spring Retry.
- Never enable request logging in production if prompts or metadata are sensitive.

### SQL safety and resource limits

`SqlGuard` permits one `SELECT` or `WITH ... SELECT` statement and rejects DML, DDL, multiple statements, `SELECT INTO`, `FOR UPDATE`, file exports, dangerous functions, and access to protected system tables. `QueryExecutor` validates again before execution.

`SqlGuard` is the security boundary. The `read_only` connection flag is best-effort and does not replace a dedicated read-only database account.

| Property | Default | Meaning |
| --- | --- | --- |
| `agent.sql.max-result-chars` | `30000` | Maximum result characters; larger results are not returned as data. |
| `agent.sql.max-rows` | `500` | Maximum rows read; additional rows mark the result as truncated. |
| `agent.sql.query-timeout-seconds` | `30` | JDBC query timeout. |
| `agent.sql.max-schema-chars` | `30000` | Maximum schema text sent to the model. |
| `agent.sql.max-sql-length` | `20000` | Maximum accepted SQL length. |
| `agent.sql.schema-cache-seconds` | `300` | Schema metadata cache lifetime. |
| `agent.sql.retry-max-attempts` | `3` | Retries for transient database failures. |
| `agent.sql.retry-backoff-millis` | `500` | Backoff between retries. |
| `agent.sql.format-row-limit` | `100` | Sample rows sent to the formatting model. |
| `agent.sql.format-max-chars` | `18000` | Sample characters sent to the formatting model. |
| `agent.sql.expose-sql` | `false` (property default) | Returns the executed SQL in the response. The development profile sets it to `true` for debugging; set it to `false` in production to avoid exposing physical table and column names. |

### Intelligent reports

| Property | Default | Meaning |
| --- | --- | --- |
| `agent.report.storage-dir` | `data/reports` | Root directory for reports, templates, bookmark snapshots, and scheduled-task snapshots. Templates live in `templates/`, bookmark snapshots in `bookmarks/`, scheduled-task snapshots in `schedules/`; relative paths are resolved from the application working directory. Override with `RINBI_REPORT_DIR`. |
| `agent.report.max-upload-bytes` | `10485760` | Maximum template upload size (10MB). Keep it consistent with `spring.servlet.multipart.max-file-size`. |
| `agent.report.max-template-rows` | `200` | Maximum template rows parsed into the prompt. |
| `agent.report.max-template-columns` | `60` | Maximum template columns parsed into the prompt; also limits mapping coordinates. |
| `agent.report.max-fill-rows` | `5000` | Maximum rows written into one table region. |
| `agent.report.max-sql-count` | `5` | Maximum SQL statements executed for one report turn. |
| `agent.report.max-prompt-chars` | `30000` | Maximum characters for one report prompt (template structure + schema + history + requirement). |
| `agent.report.max-conversation-chars` | `120000` | Fallback report-conversation input budget. `llm_model.context_window_chars` takes precedence when configured. |
| `agent.report.history-exchanges` | `4` | Maximum recent exchanges included when generating or adjusting a report. |
| `agent.report.retention-days` | `7` | File-retention setting (reserved; the current version does not delete historical files automatically). |

### Scheduled report tasks

| Property | Default | Meaning |
| --- | --- | --- |
| `agent.schedule.max-per-user` | `20` | Maximum scheduled tasks per user. Override with `RINBI_SCHEDULE_MAX_PER_USER`. |
| `agent.schedule.min-interval-minutes` | `5` | Minimum interval in minutes. The backend compares the first two Cron fire times and rejects high-frequency schedules. |
| `agent.schedule.zone` | `Asia/Shanghai` | Default schedule time zone used to interpret Cron expressions. |
| `agent.schedule.executor.core-pool-size` | `8` | Core size of the dedicated report-export executor (steady-state concurrency). |
| `agent.schedule.executor.max-pool-size` | `16` | Maximum size of the dedicated report-export executor (grows when the queue backs up). |
| `agent.schedule.executor.queue-capacity` | `100` | Executor queue capacity; a trigger is rejected and an error is logged when the queue is full. |
| `agent.schedule.executor.keep-alive-seconds` | `60` | Idle thread keep-alive time in seconds. |
| `agent.schedule.executor.thread-name-prefix` | `report-schedule-` | Executor thread name prefix. |
| `agent.schedule.executor.await-termination-seconds` | `60` | Maximum shutdown wait for running tasks, in seconds. |

> Quartz `SimpleThreadPool` only triggers jobs. Report queries and POI filling are submitted to the dedicated `reportScheduleExecutor`, so long-running exports cannot occupy Quartz scheduling threads.

- Keep Spring Multipart limits aligned: `spring.servlet.multipart.max-file-size: 10MB` and `max-request-size: 12MB`. Exceeding them returns a readable `400` from `GlobalExceptionHandler`.
- `ReportService` never trusts model output: every SQL statement is checked again by `SqlGuard` and `QueryExecutor`; sheets must exist, coordinates must be valid 1-based positions, column names must exist in the result set, and `headerRow` must be before `startRow`. Writing to a non-top-left merged cell is rejected with a readable address.
- Missing `file` / required fields, oversized files, unsupported extensions, and duplicate templates for the same `conversationId` return `400`.
- Templates, report files, and bookmarks are owner-scoped by `user_id`; resolved download paths must stay under the storage root. Template metadata is written to `report_template` (one per conversation). Generated files are written to `report_file` with the source `template_id`, actual `database_key`, export `model_name`, and the turn's `plan_json`.
- User filter values must be extracted by the model into `sqls[].params` and replaced by `?` placeholders. The backend verifies the placeholder count and parameter count before binding with `PreparedStatement`; mismatches are rejected to prevent binding the wrong values.
- A bookmark copies the template into `bookmarks/` and stores the data source, export model, parameterized plan, and parameter defaults in `report_bookmark`. Deleting the source conversation/template does not break the bookmark, but bookmarks remain isolated by `user_id` and re-generation re-checks data-source authorization.
- A single prompt over `max-prompt-chars` or a conversation over its resolved context budget returns `400 / INPUT_LIMIT`; the frontend then offers a rollover conversation that reuses the template and summary.

### Conversation memory and CORS

```yaml
agent:
  memory:
    max-exchanges: 6
    ttl-minutes: 60
    max-stored-answer-chars: 4000
  web:
    allowed-origins:
      - http://localhost:5173
      - http://127.0.0.1:5173
```

Memory is keyed by user ID and conversation ID. It preserves the most recent exchanges for follow-up questions and expires after the configured TTL. Full conversations are also persisted in MySQL and can be restored after a restart.

When `allowed-origins` is empty, the backend allows all origins for `/api/**`. That is convenient for local debugging but should not be used in production. The CORS configuration allows `GET`, `POST`, `PUT`, `DELETE`, and `OPTIONS`, with all headers, including `Authorization`.

### Context budget and rollover

Every model has a different context window, so the per-conversation input budget is resolved in this order:

1. `llm_model.context_window_chars` for the model selected by the current user.
2. For report conversations, `agent.report.max-conversation-chars`.
3. `agent.context.max-conversation-chars` (global fallback, default `120000`).
4. The built-in hard fallback of `120000` characters.

```yaml
agent:
  context:
    warn-ratio: 0.75
    max-conversation-chars: 120000
    summary-max-chars: 2000
    summary-source-chars: 12000
```

- Every chat turn adds `question.length() + answer.length()` to `chat_conversation.input_chars`; report turns add the prompt character count.
- `ChatResponse` and `ConversationDetail` expose `inputChars`, `inputLimit`, and `warnRatio`. The frontend prompts the user when `inputChars >= inputLimit * warnRatio`.
- On approval the frontend calls `POST /api/conversations/rollover`. The backend summarizes the old conversation (model-generated with a deterministic local fallback), stores it in `chat_conversation.context_summary`, creates a brand-new conversation ID, and keeps the datasource and statistical rules.
- Report rollover also copies the Excel template into the new conversation (a `report_template` row plus an independent file), so deleting either conversation cannot break the other.
- Subsequent prompts prepend the `context_summary` ("上一会话摘要") to the planner input.

### Authentication, encryption, and bootstrap

```yaml
agent:
  auth:
    token-ttl-minutes: 720
  security:
    secret: ${RINBI_SECRET:rinbi-local-dev-secret}
  bootstrap:
    enabled: true
    admin-username: admin
    admin-password: admin123
    admin-display-name: Administrator
    demo-datasource-enabled: true
```

- Passwords use `PBKDF2-SHA256` with a per-user salt. The stored format is `pbkdf2-sha256$iterations$salt$hash`.
- Data-source passwords use AES-256-GCM and are stored as `enc:v1:<base64>`. Changing `agent.security.secret` makes existing encrypted passwords unreadable; re-enter them after rotation.
- Opaque login tokens are held in process memory and cleaned up by TTL. A restart requires users to sign in again, but persisted chat history remains available. Multi-instance deployments should externalize sessions to a shared store such as Redis.
- Bootstrap is idempotent. If the administrator already exists it is reused. If the demo data source exists it is reused, and a missing administrator grant is added.
- Bootstrap is convenient for a demo, but production should set a strong administrator password and consider `RINBI_BOOTSTRAP_ENABLED=false` after initial provisioning.

### Streaming thread pool

SSE requests use a dedicated executor so long model and database work does not occupy Tomcat request threads.

```yaml
agent:
  stream:
    core-pool-size: 8
    max-pool-size: 32
    queue-capacity: 100
    keep-alive-seconds: 60
    thread-name-prefix: agent-stream-
    daemon: true
```

A queue capacity of zero or less uses a `SynchronousQueue` and expands directly toward the maximum thread count. The executor uses `AbortPolicy`; when both threads and queue are full, the request is rejected and the API returns `503 SERVER_BUSY`.

The backend also configures a 180-second Tomcat connection timeout, a 300-second request timeout, and an SSE emitter timeout of 600 seconds. A complete chat request therefore has room for planning, SQL execution, and streamed formatting.

## Metadata database

The metadata schema is defined in `src/main/resources/db/rinbidb-schema.sql` and is safe to run repeatedly.

| Table | Purpose |
| --- | --- |
| `sys_user` | Account, PBKDF2 hash, role, and status (`0` disabled/rejected, `1` active, `2` pending approval). |
| `data_source` | Global query data-source configuration; the password is encrypted at rest. |
| `user_data_source` | Grant relationship between users and data sources. |
| `llm_model` | Model configuration: base URL, model names, AES-GCM-encrypted API key, temperature/topP and other sampling parameters, per-model context input limit (`context_window_chars`), default and enabled flags. |
| `sys_user.llm_model_id` | The model a user selected; empty means "follow the global default". |
| `chat_conversation` | Conversation title, `feature_type` (`DATA_QA` / `REPORT`), most recent data source, accumulated model input characters, compressed `context_summary` for rollover conversations, and timestamps. |
| `chat_message` | User question or assistant response JSON. |
| `stat_rule` | Reusable statistical rule for one data source. |
| `stat_rule_input_field` | Tables and fields used by a rule, deleted with the rule. |
| `report_template` | Imported Excel template for an intelligent report conversation: display name, stored file name, sheet summary, latest execution plan, and owner. One template per conversation. |
| `report_file` | Metadata and ownership of generated report files, including the originating `template_id`, the actual `database_key`, the export model `model_name`, and the turn's `plan_json`; the binary lives under `agent.report.storage-dir`. |
| `report_bookmark` | Report bookmark: generated title (`template name_model name报表导出`), export model `model_name`, summary, independent template snapshot, actual data source, parameterized `plan_json`, source file/conversation, run count, and last generation time. |
| `report_schedule` | Scheduled export task: title, Quartz Cron/time zone, status, independent template snapshot, data source, export model, no-parameter `plan_json`, source file, run count, and last status/error. |
| `report_schedule_record` | Execution history for a scheduled task: trigger type, status, generated file, row count, elapsed time, message, and timestamps. |
| `QRTZ_*` | Quartz JDBC JobStore tables, created by `db/quartz-schema.sql`. |

> Conversation IDs are generated from the PostgreSQL sequence `conversation_id_seq` with a date segment: `conv-<yyyyMMdd>-<n>` for data Q&A and `rep-<yyyyMMdd>-<n>` for reports. The application no longer uses UUIDs or frontend-generated IDs.
>
> Upgrade note: v2.2 switches the metadata database to PostgreSQL. The schema is created idempotently at startup (`CREATE TABLE IF NOT EXISTS`). Historical data is not migrated automatically; re-enter data sources, models, and rules in the admin console. Quartz tasks are re-registered from `report_schedule` on startup.

Important `data_source` fields:

| Field | Meaning |
| --- | --- |
| `db_key` | Globally unique key used by the chat `database` parameter. |
| `db_type` | Database type such as `mysql`, `postgresql`, `h2`, or `custom`. |
| `host`, `port`, `database_name` | Connection parts used when `jdbc_url` is absent. |
| `jdbc_url`, `jdbc_params` | Full JDBC URL and optional parameters. A non-empty URL takes precedence over assembled parts. |
| `driver_class_name` | Optional driver override; otherwise inferred from the type. |
| `username`, `password` | Credentials; the password is encrypted before storage. |
| `dialect` | Dialect hint such as `mysql`, `postgresql`, or `h2`. Informational only; it is not used for prompt construction. |
| `read_only`, `max_pool_size`, `connection_timeout_millis` | Pool and read-only settings. |
| `init_script` | Optional classpath-relative initialization script, such as `db/demo.sql`. |
| `enabled` | Whether the source is available for authorization and querying. |

No manual dialect upkeep is required. Each schema text starts with the real database product read from JDBC metadata (for example `H2 2.3.232`), and the planning prompts require the model to use only syntax and functions supported by that product. A stale or incorrect `dialect` value therefore cannot make the model emit MySQL-only calls such as `DATE_FORMAT` against the H2 demo database.

## Authentication and authorization

- `POST /api/auth/register` creates a pending account (`status=2`) and does not issue a token. Usernames must be 3-32 characters using letters, digits, or underscores. Passwords must be 8-64 characters. Display names are optional and limited to 64 characters.
- `POST /api/auth/login` accepts a username and password and returns an opaque token, `expiresAt`, and user information. Pending, disabled, or invalid accounts are rejected.
- Tokens can be sent as `Authorization: Bearer <token>` or `X-Auth-Token: <token>`.
- `AuthInterceptor` protects `/api/**` except `/api/auth/login`, `/api/auth/register`, and `/api/agent/health`. It returns a JSON `401 UNAUTHORIZED` response when authentication fails.
- `GET /api/auth/me` returns the current user. `PUT /api/auth/password` changes the current user's password after checking the old one; other sessions are revoked while the current token stays valid. `POST /api/auth/logout` destroys the current token.
- Registration approval, account disabling, and password resets are administrator-only. Password resets revoke all sessions of the target user. Disabling an account calls `AuthService.revokeUserSessions` and invalidates all of that user's current tokens.
- `/api/admin/**` is checked in `AdminService`, not only in the UI. A non-administrator receives `403`, even if the request is sent directly.
- Rule reads are filtered by data-source access. Rule writes require the `ADMIN` role and access to the target data source.

Authorization failures use `401` for a missing or invalid session and `403` for insufficient role or resource access.

## Data sources and user access

Administrators configure data sources globally and grant each user access individually.

- `GET /api/agent/databases` returns only enabled data sources granted to the current user. Credentials are never included.
- Requesting an existing but unauthorized data-source key returns `403`; an unknown key returns `400`.
- Connection pools are cached by data-source primary key and `updated_at` version. Updating or deleting a configuration closes the old pool, and the next query rebuilds it.
- Password fields are write-only. Admin list responses expose only a password-configured flag.
- The `read_only` connection option is best-effort. Use a dedicated read-only database account for the actual database-level protection.
- Administrators create the connection first, then use `GET /api/admin/datasources/{id}/users` and `PUT /api/admin/datasources/{id}/users` to manage grants.

Typical setup flow:

1. Sign in as an administrator.
2. Create a data source under `/api/admin/datasources` with a unique `dbKey`, JDBC details, dialect, and pool settings.
3. Grant the data source to the required users.
4. Confirm that each user sees the source in `/api/agent/databases`.

## Statistical rules

Statistical rules capture reusable business definitions for a data source, such as formulas, time windows, filters, joins, deduplication, and aggregation constraints. Users with access to the source can view and select rules when asking a question. Only administrators can create, update, or delete them.

Key `stat_rule` fields:

| Field | Meaning |
| --- | --- |
| `data_source_key` | Data source the rule belongs to. |
| `rule_code` | Globally unique rule identifier. |
| `rule_name`, `rule_description` | Display name and usage description. |
| `formula` | Calculation formula. |
| `business_rule` | Filter, time-window, join, deduplication, or grouping constraints. |
| `remark` | Optional notes. |
| `version_no` | Backend-maintained version, incremented on save. |
| `created_by`, `updated_by` | Audit fields populated from the authenticated user. |

Constraints:

- `rule_code` is required and limited to 50 characters.
- `rule_name` is limited to 128 characters; `rule_description` and `remark` to 512; `formula` to 1024; `business_rule` to 4000.
- A rule can have at most 50 input fields. Fields are unique by `source_table + field_name`, ignoring case, and each field description is limited to 512 characters.
- A chat request may contain at most 50 distinct rule IDs.
- Rules are accepted only when the request explicitly specifies a `database`. Sending rules with automatic database selection, using a rule from another data source, or using a rule without access is rejected.
- The backend validates and serializes the selected rules into the planning prompt. `rulePromptJson` is marked `@JsonIgnore`, so clients cannot inject prompt content.
- Rules constrain SQL planning only. Generated SQL still passes `SqlGuard`; rules do not bypass safety checks or affect result formatting and chart generation.

## HTTP API

Except for registration, login, and health, every endpoint requires an authenticated token. Accessing another user's resource, using an admin endpoint as a regular user, or writing a rule without administrator role returns `403`.

### Authentication (`/api/auth`)

| Method | Path | Description |
| --- | --- | --- |
| `POST` | `/register` | Submit a registration request. The account is pending and no token is returned. |
| `POST` | `/login` | Sign in and return `token`, `expiresAt`, and user information. |
| `GET` | `/me` | Return the current user. |
| `PUT` | `/password` | Change the current user's password with `{"oldPassword":"...","newPassword":"..."}`. Keeps the current token and revokes other sessions. Returns `204`. |
| `POST` | `/logout` | Destroy the current token and return `204`. |

### Agent (`/api/agent`)

| Method | Path | Description |
| --- | --- | --- |
| `GET` | `/health` | Public health status. Authenticated responses also include authorized data-source keys and conversation count. |
| `GET` | `/databases` | List the current user's enabled and authorized data sources without credentials. |
| `POST` | `/chat` | Ask a question. Returns `text/event-stream`; accepts optional `database`, `conversationId`, and `ruleIds`. |
| `DELETE` | `/conversations/{conversationId}` | Clear the in-memory conversation state and return `204`. |
| `POST` | `/conversations/{conversationId}/stop` | Cancel the turn currently running for that conversation (streaming answer or report generation). Idempotent: returns `204` when nothing is running. |

Chat request:

```json
{
  "question": "Show monthly revenue by product category for 2026",
  "database": "demo",
  "conversationId": "optional-existing-id",
  "ruleIds": [12, 18]
}
```

`question` is required and limited to 2000 characters. `conversationId` must match `[A-Za-z0-9_-]{1,64}` when supplied. `database` must be one of the user's authorized keys. `ruleIds` is accepted only with an explicit `database`.

### History (`/api/history`)

| Method | Path | Description |
| --- | --- | --- |
| `GET` | `/conversations?limit=50&feature=REPORT` | List the current user's conversations, newest first. `feature` is `DATA_QA` or `REPORT`; omit it to return both. |
| `GET` | `/conversations/{conversationId}` | Return a conversation with messages, structured assistant responses, `featureType`, `contextSummary`, `inputChars`, `inputLimit`, and `warnRatio`. Report conversations also include `template`. |
| `DELETE` | `/conversations/{conversationId}` | Delete the conversation and its messages, then clear its memory state. Report conversations also delete the template row and template file. Returns `204`. |

### Conversation rollover (`/api/conversations`)

| Method | Path | Description |
| --- | --- | --- |
| `POST` | `/next-id?feature=DATA_QA` | Allocate the next conversation ID from PostgreSQL sequence `conversation_id_seq`. `feature=DATA_QA` returns `conv-<yyyyMMdd>-<n>`; `feature=REPORT` returns `rep-<yyyyMMdd>-<n>`. |
| `POST` | `/rollover` | Create a new same-type conversation when the context is close to the model limit. Body: `conversationId`, `featureType` (`DATA_QA` / `REPORT`), optional `database`, optional `ruleIds`. Returns the new `conversationId`, compressed `summary`, `template` (for report conversations), `inputChars`, `inputLimit`, and `warnRatio`. |

### Intelligent reports (`/api/report`)

| Method | Path | Description |
| --- | --- | --- |
| `POST` | `/templates` | `multipart/form-data` with `file` (`.xlsx` / `.xls`, max 10MB) and optional `conversationId`. Persists the template, creates the report conversation, and returns `templateId`, `templateName`, `downloadUrl`, and `sheetSummary`. Re-uploading for the same conversation returns `400`. |
| `GET` | `/templates` | List templates imported by the current user so they can be downloaded again. |
| `GET` | `/templates/{templateId}` | Download a template. Only the owner can access it; missing records or files return `404`. |
| `POST` | `/chat` | JSON body with `conversationId` (required), optional `templateId`, `question`, `database`, `ruleIds`, and `paramsEnabled`. When `paramsEnabled=false`, the model must emit SQL without `?` placeholders and `params: []`, so the report can be scheduled. Returns a `ChatResponse` containing `report`, `template`, `sqlSpecs`, `promptChars`, `inputChars`, and `inputLimit`. Exceeding the input budget returns `400 / INPUT_LIMIT`. |
| `POST` | `/generate` | Legacy one-shot endpoint: equivalent to `POST /templates` followed by `POST /chat`. The template is still persisted and a report conversation is created. |
| `GET` | `/files/{fileId}` | Download a generated report file. Only the owner can access it; missing records or files return `404`. |
| `POST` | `/bookmarks` | Bookmark a report. Body: `{"fileId":128,"title":"optional custom name"}`. When `title` is omitted, it is generated as `template name_model name报表导出`; names must be unique per user (`400` `该收藏已存在` on duplicate). The export model, summary, template snapshot, actual data source, and the turn's plan are stored; returns the bookmark view with `modelName`, `summary`, and `params`. |
| `GET` | `/bookmarks?page=1&size=10&title=&template=&database=&startDate=&endDate=` | Paginated bookmarks for the current user; returns `{ items, total, page, size }` and caps `size` at 100. Optional filters: bookmark title keyword, template-name keyword, data-source key, and a bookmark-date range (`startDate` / `endDate` in `yyyy-MM-dd`, end date inclusive). |
| `GET` | `/bookmarks/{bookmarkId}` | Bookmark detail. |
| `DELETE` | `/bookmarks/{bookmarkId}` | Delete a bookmark and its template snapshot; returns `204`. |
| `POST` | `/bookmarks/{bookmarkId}/generate` | Re-generate with new values only: `{"params":[{"name":"year","value":"2027"}]}`. Reuses the saved SQL/template/data source and returns a `ChatResponse` with a new `report`; no model call. |
| `GET` | `/bookmarks/{bookmarkId}/template` | Download the bookmark's template snapshot. |

### Scheduled report tasks (`/api/report/schedules`)

| Method | Path | Description |
| --- | --- | --- |
| `POST` | `/` | Create a task: `{"fileId":128,"cronExpression":"0 0 2 * * ?","zoneId":"Asia/Shanghai","title":"optional custom name"}`. The report must have no parameters. Task names must be unique per user (`400` `该任务已存在` on duplicate). Validates the Cron expression, minimum interval (5 minutes by default), and per-user quota (20 by default), then registers a Quartz job. |
| `GET` | `/?page=1&size=10&keyword=&status=` | Paginated list. Regular users see only their own tasks; administrators see every user's tasks. `status` is `ACTIVE` or `PAUSED`. |
| `GET` | `/{scheduleId}` | Task detail, including `nextRunAt`. |
| `GET` | `/{scheduleId}/records?page=1&size=10` | Paginated execution history with generated file, status, row count, elapsed time, and failure message. |
| `PUT` | `/{scheduleId}/cron` | Update execution time: `{"cronExpression":"0 0 3 * * ?","zoneId":"Asia/Shanghai"}`; re-validates and reschedules the Quartz trigger. |
| `POST` | `/{scheduleId}/pause` | Pause the Quartz trigger while keeping the task and history. |
| `POST` | `/{scheduleId}/resume` | Resume the task. |
| `POST` | `/{scheduleId}/run` | Generate once immediately and return the execution record so the frontend can download the file. |
| `DELETE` | `/{scheduleId}` | Delete the task, Quartz job, history, and template snapshot; returns `204`. |
| `GET` | `/{scheduleId}/template` | Download the task's template snapshot. |
| `GET` | `/{scheduleId}/records/{recordId}/file` | Download the file generated by one execution; the owner or an administrator can access it. |

Creating a task copies the template snapshot and saved plan; execution performs only read-only SQL and POI filling, **without a model call**. Cron expressions use Quartz's 6/7-field format (`seconds minutes hours day-of-month month day-of-week [year]`); the backend compares the first two fire times and rejects high-frequency schedules below the configured minimum interval.

**Report flow**

1. Upload a template (`POST /templates`) — it is parsed with Apache POI and written to `<storage-dir>/templates`, and the metadata row is inserted into `report_template`.
2. Send a requirement (`POST /chat`) — the prompt contains the database schema, the template structure, the last `agent.report.history-exchanges` exchanges, and the previous plan stored in `report_template.plan_json`.
3. The model returns a complete `ReportPlan` (`sqls`, `cells`, `tables`, `summary`, `feasible`). When `paramsEnabled=true` (default), user filter values must be written as `?` placeholders with ordered `sqls[].params`; the backend verifies that the placeholder count equals the parameter count. When `paramsEnabled=false`, the prompt requires fixed filters and empty `params`, and the backend rejects any returned parameter so the report remains schedulable.
4. Every SQL statement is validated again and executed through `QueryExecutor`. Statements with parameters use `PreparedStatement` binding (NUMBER / DATE / BOOLEAN are converted; STRING is bound as-is); coordinates, sheet names, column names, and merged regions are re-checked before POI fills the template.
5. Each successful turn writes a new `report_file` row (`template_id`, `database_key`, export `model_name`, and the turn's `plan_json`), updates the template `plan_json`, and adds `promptChars` to `chat_conversation.input_chars`.
6. A bookmark copies the template into `<storage-dir>/bookmarks` and stores the export model, data source, plan, and parameters in `report_bookmark`. Its title is `template name_model name报表导出`, and the plan summary is stored separately for the summary column. Re-generation executes the saved plan with new values and the saved fill mappings without calling the model. `sqlSpecs[].sql` is only returned when `agent.sql.expose-sql=true`; `params` is always returned.
7. Templates, reports, and bookmarks are per-user resources; download URLs always require the bearer token, so the frontend fetches a Blob first.

**Input limits and multi-turn adjustments**

- A single prompt over `agent.report.max-prompt-chars`, or a conversation over its resolved context budget (`llm_model.context_window_chars`, falling back to `agent.report.max-conversation-chars`), returns `400 / INPUT_LIMIT` with the current usage and limit.
- At `agent.context.warn-ratio` (75% by default) the frontend asks whether to create a rollover conversation. The new conversation copies the same template, reuses the data source and rules, and stores the previous summary in `context_summary`.
- The frontend shows `context usage x / y characters (percentage)` in the template panel and below the composer, highlighting it near the threshold; an `INPUT_LIMIT` response also offers the rollover flow.
- Users can adjust a report by describing the difference (for example “reorder by month and add a year-over-year column” or “only count completed orders”). The model should keep unchanged SQL aliases, coordinates, and column order to reduce structural drift.
- The data source and statistical rules can change from turn to turn. Rules only constrain the SQL calculation logic and never participate in POI filling.

**Session restore**

- Report conversations share `chat_conversation` / `chat_message` with data Q&A but are separated by `feature_type`; `GET /api/history/conversations?feature=REPORT` returns only report conversations.
- Conversation detail also returns `featureType`, `template` (`templateId` / `templateName` / `downloadUrl` / `sheetSummary`), `contextSummary`, `inputChars`, `inputLimit`, and `warnRatio`, so the frontend can restore messages, the template card, the input budget, and the rollover summary.
- Deleting a report conversation deletes its `report_template` row and template file. Existing `report_file` rows are kept and remain downloadable by their owner; bookmark template snapshots are independent.

**Template conventions**

- Coordinates are always Excel 1-based row/column numbers; `startRow` / `startCol` point to the first data row and first column of a table region.
- `{{field name}}` marks an author-defined fill point and must get a `cell` mapping whose `column` matches the placeholder name. Only the `{{...}}` text itself is replaced; fixed text in the same cell is preserved (for example `{{year}} sales report` becomes `2026 sales report`). If placeholders and fixed text are mixed, the result is written as text and numeric cell formats no longer apply; put a numeric placeholder in its own cell when the number format matters.
- A placeholder inside a merged region uses the top-left address of that region. A `cell` mapping must not target a non-top-left merged cell.
- Table `columns` must follow the template headers. Columns that do not exist in the template are ignored with a warning, and template formulas in data rows are copied and recalculated row by row.

**Sample templates**

The repository provides two templates for manual verification:

- [`../samples/智能报表上传模板样例.xlsx`](../samples/智能报表上传模板样例.xlsx): one sheet and one table with a merged title, `{{placeholders}}`, headers, an expandable data row, and a template formula (`average order value = sales amount / order count`). It verifies upload → rule injection → report generation → download, and that formula columns are copied and recalculated rather than overwritten.
- [`../samples/股票数据报表模板样例.xlsx`](../samples/股票数据报表模板样例.xlsx): three sheets and five tables based on stock test data, covering multiple tables per sheet and content below a table shifting down as rows expand.

See [`../samples/README.md`](../samples/README.md) for the detailed structure, test data preparation, and recommended requirements.

**Prompt budget**

| Setting | Default | Meaning |
| --- | --- | --- |
| `agent.report.max-prompt-chars` | `30000` | Maximum characters for a single report prompt (template + schema + history + requirement). |
| `agent.report.max-conversation-chars` | `120000` | Report-specific fallback budget. `llm_model.context_window_chars` takes precedence when set. |
| `agent.report.history-exchanges` | `4` | Number of recent exchanges included in the report prompt. |

### Models (`/api/models`)

| Method | Path | Description |
| --- | --- | --- |
| `GET` | `/` | Enabled models the current user can select, with `id`, `modelKey`, `name`, `provider`, `modelName`, `defaultModel`, and `selected`. Never includes base URLs or keys. |
| `PUT` | `/preference` | Store the current user's choice with `{"modelId":1}`; `null` follows the global default. Returns the refreshed option list. |
| `GET` | `/context?feature=DATA_QA` | Resolved input limit for the selected model and feature (`DATA_QA` / `REPORT`). Returns `modelId`, `name`, `contextWindowChars`, `inputLimit`, and `warnRatio`. The frontend calls it after switching models to refresh the character limit. |

Resolution order is user preference, then the global default, then the first enabled model. A preference pointing to a disabled or deleted model falls back automatically.

### Administrator (`/api/admin`, `ADMIN` only)

| Method | Path | Description |
| --- | --- | --- |
| `GET` | `/users?page=1&size=10&keyword=&status=all` | Paginate users. Pending accounts are ordered first. Supports keyword and status filters. |
| `POST` | `/users/{userId}/approve` | Approve a pending account or re-enable a disabled account. |
| `POST` | `/users/{userId}/disable` | Disable an account. For a pending account this rejects the registration. An administrator cannot disable their own account. |
| `POST` | `/users/{userId}/reset-password` | Reset a user's password with `{"newPassword":"..."}`. All sessions for that user are revoked. Administrators must change their own password through the profile dialog. |
| `GET` | `/datasources?page=1&size=10&keyword=&enabled=all` | Paginate global data sources and include assigned-user counts. |
| `POST` | `/datasources` | Create a data source. |
| `PUT` | `/datasources/{dataSourceId}` | Update a data source. An empty password keeps the stored password. |
| `DELETE` | `/datasources/{dataSourceId}` | Delete a data source and all grants. Returns `204`. |
| `GET` | `/datasources/{dataSourceId}/users` | Return all users and the current grant IDs for the authorization dialog. |
| `PUT` | `/datasources/{dataSourceId}/users` | Replace grants with `{"userIds":[...]}`. Returns `204`. |
| `GET` | `/models` | All model configurations, including disabled ones. Keys are reported only as `apiKeyConfigured`. |
| `POST` | `/models` | Create a model configuration. The first model becomes the global default. |
| `PUT` | `/models/{modelId}` | Update a model configuration. An empty `apiKey` keeps the stored key; an empty `topP` stops sending the parameter. |
| `DELETE` | `/models/{modelId}` | Delete a model and clear the preferences that referenced it. Returns `204`. |

User and data-source lists return `{ items, total, page, size }`. The maximum page size is 100. `AdminService` and `ModelConfigService` check the administrator role again for every admin operation. Disabling an account revokes all of that user's tokens immediately.

Data-source create/update body:

```json
{
  "dbKey": "sales",
  "name": "Sales database",
  "description": "Read-only sales reporting database",
  "dbType": "mysql",
  "host": "db.example.com",
  "port": 3306,
  "databaseName": "sales",
  "username": "readonly",
  "password": "replace-me",
  "driverClassName": "com.mysql.cj.jdbc.Driver",
  "jdbcUrl": "jdbc:mysql://db.example.com:3306/sales",
  "jdbcParams": "useSSL=true",
  "dialect": "mysql",
  "readOnly": true,
  "maxPoolSize": 3,
  "connectionTimeoutMillis": 10000,
  "initScript": null,
  "enabled": true
}
```

`jdbcUrl` takes precedence when supplied. A blank password on update preserves the existing encrypted password.

### Statistical rules (`/api/rules`)

| Method | Path | Description |
| --- | --- | --- |
| `GET` | `/?page=1&size=10&dataSourceKey=&keyword=` | Paginate rules visible to the current user. The list omits input-field details. |
| `GET` | `/options?dataSourceKey=demo` | Return compact chat options: `id`, `ruleCode`, `ruleName`, and `ruleDescription`. |
| `GET` | `/{ruleId}` | Return a rule, input fields, `canEdit`, and audit information. |
| `POST` | `/` | Create a rule. Administrator only. The creator is taken from the session. |
| `PUT` | `/{ruleId}` | Replace a rule and its input fields. Administrator only. |
| `DELETE` | `/{ruleId}` | Delete a rule and its input fields. Administrator only. Returns `204`. |

The exact base path is `/api/rules`; `/` in the table denotes the collection root. Rule reads are filtered by data-source access. Rule writes require the `ADMIN` role and access to the target data source. `canEdit` is a UI hint and never replaces backend authorization.

### Errors

Errors use a JSON body with `code`, `message`, and `timestamp`:

```json
{
  "code": "BAD_REQUEST",
  "message": "question must not be empty",
  "timestamp": "2026-01-01T12:00:00+08:00"
}
```

Common status codes:

| Status | Typical code | Meaning |
| --- | --- | --- |
| `400` | `BAD_REQUEST`, `UNSAFE_SQL`, `INVALID_JSON` | Invalid input or rejected SQL. |
| `401` | `UNAUTHORIZED` | Missing, expired, or revoked token. |
| `403` | `FORBIDDEN` | Insufficient role or data-source access. |
| `404` | `NOT_FOUND` | Requested user, data source, rule, or conversation was not found. |
| `409` | `STOPPED` | The turn was cancelled through `POST /api/agent/conversations/{conversationId}/stop`. Synchronous endpoints (for example `POST /api/report/chat`) answer `409`; the SSE endpoint emits a `stopped` event instead. |
| `500` | `SQL_EXECUTION_ERROR`, `INTERNAL_ERROR` | Query execution or unexpected server failure. |
| `503` | `SERVER_BUSY` | The streaming executor rejected the request. |

## SSE protocol

`POST /api/agent/chat` validates the request synchronously first, so malformed questions or conversation IDs still receive a normal `400` JSON response. Once streaming starts, the response is `text/event-stream;charset=UTF-8`.

| Event | Data | Meaning |
| --- | --- | --- |
| `meta` | Message metadata, data source, status, SQL, and result table | Sent after planning and execution metadata are available; `answer` is still empty. |
| `reasoning` | JSON string containing a reasoning chunk | Zero or more events. |
| `token` | JSON string containing an answer chunk | Zero or more events. The final answer is assembled from these chunks. |
| `done` | Complete `ChatResponse` | Always the final successful event, including failures represented as a response status. |
| `stopped` | `ChatStreamError` with `code: "STOPPED"` | The turn was cancelled by the user (or the connection was judged dead). The emitter is closed right after this event; the partial answer is not persisted and the turn is not written to memory or history. |
| `error` | `ChatStreamError` with `code`, `message`, and `status` | Used for an unexpected failure inside the stream. |

SSE `data` fields are serialized as JSON strings so newlines inside chunks cannot corrupt the event framing. Empty reasoning or token chunks are not sent.

**Cancellation**

Each running turn is registered as a `ChatTask` in `ChatTaskRegistry` (keyed by `user + conversationId`), exposed to the agent pipeline through a `ThreadLocal` so `QueryExecutor` and `LlmService` can check it without extra parameters. Cancelling performs three things: it flags the task, cancels the in-flight JDBC `Statement`, and, before and after every model call, throws `ChatCancelledException` so repair/format/fill phases do not start new model requests. A broken SSE connection (`onError`/`onCompletion` with an unfinished task) triggers the same cancellation, so closing the browser tab also stops the backend work.

Because LangChain4j's streaming client exposes no cancellation hook, the provider may finish the reply already in flight; after cancellation the backend ignores further chunks, never accumulates them, and never issues new model calls. Cancelled turns skip `HistoryService` and `ConversationMemory` writes and do not consume the report input budget.

`ChatResponse` fields:

| Field | Meaning |
| --- | --- |
| `conversationId` | Conversation identifier. When omitted, the backend generates it from the PostgreSQL sequence `conversation_id_seq` (`conv-<yyyyMMdd>-<n>` for data Q&A, `rep-<yyyyMMdd>-<n>` for reports). |
| `status` | `SUCCESS`, `NOT_FEASIBLE`, `UNSAFE_SQL`, `OUTPUT_TOO_LARGE`, or `ERROR`. |
| `answer` | User-facing Markdown answer, including readable explanations for failures. |
| `reasoning` | Complete reasoning text when the model supports it. |
| `reason` | Failure or infeasibility explanation. |
| `database`, `databaseName` | Selected source key and display name. |
| `sql` | Executed SQL when `agent.sql.expose-sql` is enabled; otherwise null. |
| `table` | `{ columns, rows }` structured result when a query ran successfully. |
| `charts` | Up to four chart specifications; no duplicated data. |
| `rowCount`, `truncated` | Row count and whether the row limit was reached. |
| `elapsedMs` | End-to-end duration. |
| `warnings` | Non-fatal warnings. |
| `timestamp` | Response generation time. |

The backend sends `Cache-Control: no-cache` and `X-Accel-Buffering: no`, and uses a 600-second SSE emitter timeout. Reverse proxies must disable buffering for the chat endpoint.

## Charts and display names

A chart specification describes how to draw a result, not the data itself:

```json
{
  "type": "bar",
  "title": "Customers by region",
  "xField": "REGION",
  "yFields": ["CUSTOMER_COUNT"],
  "unit": "customers"
}
```

- Supported types are `bar`, `line`, `pie`, and `scatter`; a pie chart uses one numeric field.
- `xField` and `yFields` must exist in the response table. Invalid specifications are discarded individually.
- The backend accepts multiple `chart` code blocks, a JSON array inside one block, or `{"charts":[...]}`. Each item is validated independently.
- At most four charts are returned. Duplicate chart types are discouraged by the prompt but are not a security issue.
- Charts do not include data, so the frontend reads values from `table`.
- Model-generated ECharts options, HTML, JavaScript, and SVG are never trusted or executed.

Display-name sanitization:

- `SchemaMetadata` reads table and column comments from JDBC metadata. Result columns prefer `table.column` comments, then a unique column name, then the raw column name. Duplicate display names receive suffixes such as `_2`.
- The formatting prompt receives business column names and does not include the SQL, reducing leakage of physical identifiers into the answer.
- `DisplayNameSanitizer` performs case-insensitive, word-boundary replacement in the answer, reasoning, and chart titles. It prefers qualified `table.column` matches, then unambiguous column names and table comments.
- Streaming output uses `DisplayNameSanitizer.Streaming`: a trailing identifier fragment that may be split across chunks is retained until a delimiter or stream end, preventing names such as `user_` plus `id` from leaking.
- If comments are missing or ambiguous, the original identifier is retained rather than guessing.

## Build and test

Run the unit and flow tests:

```bash
mvn test
```

Tests tagged `integration` are excluded by default because they may call a real model or database. To run them after configuring a real environment:

```bash
mvn test -DexcludedGroups= -Dgroups=integration
```

Build the executable jar:

```bash
mvn clean package
java -jar target/RinBIBackend-2.1.1.jar
```

The build excludes DevTools from the executable archive. Production configuration should be supplied through environment variables or an external profile, not by editing the packaged jar.

## Project structure

```text
src/main/java/org/rin/
├─ AppStart.java             # Spring Boot entry point and retry enablement
├─ agent/                    # Agent pipeline, LLM calls, streaming, memory, sanitization, DTOs
├─ admin/                    # User approval, global data-source administration and grants
├─ auth/                     # Registration, login, tokens, password hashing, user mapper
├─ config/                   # Configuration properties, optional YAML LLM fallback, CORS, bootstrap, stream executor
├─ db/                       # Data-source registry, schema metadata, SQL guard and query execution
├─ history/                  # Conversation/message persistence, rollover and summaries
├─ model/                    # llm_model entity/mapper, runtime snapshot, per-user resolution, admin API
├─ report/                   # Excel reports: template store, plan validation, POI filling, file records, bookmarks, bookmark snapshots
├─ schedule/                 # Quartz scheduled exports: cron validation, quota, history, runner, startup restore
├─ rule/                     # Statistical-rule service, entities, mappers and DTOs
├─ security/                 # AES-GCM encryption for data-source passwords
├─ exception/                # Business exceptions
└─ web/                      # Global exception handler

src/main/resources/
├─ application.yml           # Main configuration and active profile
├─ application-dev.yml       # Port, metadata database, limits and logging
├─ logback-dev.xml           # Log4j2 development configuration
├─ db/
│  ├─ rinbidb-schema.sql     # Idempotent PostgreSQL metadata schema
│  ├─ quartz-schema.sql      # Quartz JDBC JobStore tables (PostgreSQL)
│  ├─ demo.sql               # H2 demo data
│  └─ postgres-stock-testdata.sql
└─ prompts/
   ├─ plan-system.txt        # Query-planning system prompt
   ├─ format-system.txt      # Answer-formatting system prompt
   ├─ summary-system.txt     # Cross-conversation summary prompt (rollover)
   └─ report-system.txt      # Excel report planning (create and adjust) system prompt

src/test/
├─ java/org/rin/             # Flow tests and unit tests
└─ resources/db/             # Test H2 schema
```

## Production checklist

- Replace the default administrator password and set a strong `RINBI_SECRET`.
- Disable bootstrap after initial provisioning, or at minimum disable the demo data source.
- Set `agent.sql.expose-sql=false` unless SQL exposure is explicitly required.
- Create dedicated read-only database accounts for every query data source. Treat `SqlGuard` as an additional layer, not the only one.
- Restrict `agent.web.allowed-origins` to the production frontend origin.
- Terminate TLS at the reverse proxy and disable response buffering for the SSE endpoint.
- Use HTTPS and avoid logging prompts, answers, credentials, or full connection strings.
- Back up the metadata PostgreSQL database and protect its credentials.
- Replace in-memory token storage with a shared store if you run multiple backend instances.
- Size the streaming executor, Hikari pools, PostgreSQL connections, Quartz thread pool, and reverse-proxy timeouts for the expected concurrency.
- Rotate the LLM key and data-source credentials regularly; changing the AES secret requires re-entering data-source passwords.
- Historical data is not migrated automatically; re-enter production data sources and model credentials after upgrading to v2.2.

## License

Licensed under the [Apache License 2.0](../LICENSE). See [NOTICE](../NOTICE) for copyright and third-party component information.

## Related documentation

- [Chinese project README](../README.md)
- [English frontend README](../RinBIFrontend/README.en.md)
- [Chinese frontend README](../RinBIFrontend/README.md)
- [License](../LICENSE)
