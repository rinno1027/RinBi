# RinBI Frontend

**v2.2** · Web client for data Q&A, parameterized intelligent reports, report bookmarks, and Quartz scheduled report exports

[Chinese](./README.md) | **English**

RinBI Frontend is the web client for the RinBI natural-language data assistant. After signing in, users can switch between two features in the header: **Data Q&A** asks questions in natural language and receives a streamed explanation plus a structured result table, optional SQL tracing, and optional ECharts visualizations; **Intelligent report** uploads an Excel template (persisted on the server and downloadable again), generates an Excel report from a natural-language requirement, and keeps refining that same report conversation — every turn produces a new `.xlsx` file. Generated reports can be bookmarked and re-exported from the dedicated **Report bookmarks** page with new parameter values, without calling the model. The two features have independent conversation IDs, history lists, and messages. The backend owns authentication, SQL safety checks, query execution, conversation persistence, data-source authorization, and statistical rules.

This document describes the frontend only. Backend setup and API details are in [RinBIBackend/README.en.md](../RinBIBackend/README.en.md).

## v2.2 highlights

- **Query-parameter switch**: the report template panel exposes **Enable query parameters**. When enabled, the model may extract filters (year, month, etc.) into `?` parameters; when disabled, the model generates SQL without parameters so the report can be scheduled. The switch value is persisted in `localStorage`.
- **Scheduled report entry**: report cards show a **Schedule** button next to **Bookmark**. Users pick a frequency preset (daily / weekly / monthly / yearly) or enter a Quartz Cron expression, confirm, and the app creates the task and navigates to the new **Scheduled tasks** page. Reports with input parameters do not expose this entry.
- **Dedicated scheduled-task page**: a new header entry lists tasks with pagination and shows title, template, data source, Cron, status, next run, and last run on a single row; administrators also see the owner.
- **Task operations**: run now (generate and auto-download), view paginated history and download historical files, edit execution time, pause/resume, and delete.
- **Visual Cron builder**: `QuartzCron` supports interval, daily, weekly, monthly, yearly, and custom modes; users pick frequency/time and the Quartz expression is generated automatically, with no Cron knowledge required.
- **Editable unique names**: bookmark names can be edited before saving, and schedule names can be edited at creation. The backend enforces per-user uniqueness and returns `该收藏已存在` / `该任务已存在` on duplicates.
- **Profile and password management**: clicking the header user chip opens the profile dialog. Users can review their account and change their password; the current session stays valid while the backend revokes other sessions. Administrators can reset any other user's password from User Management.
- **Node.js 24 and Vite 8 upgrade**: the frontend baseline is now Node.js `24.24.0` / npm 11. Vite moves from `2.9.18` to `8.4.2`, and `@vitejs/plugin-vue` from `2.3.4` to `6.1.1`. markdown-it 15 and DOMPurify 3.5 are aligned with the new toolchain, the npm 11 lockfile is regenerated, and `.nvmrc` / `.node-version` are provided so `nvm use` selects the required version.

## v2.1.1 highlights

- **Parameterized SQL display**: the report SQL block shows the `?` parameters by alias (for example `Year=2026`) so users can verify the values extracted from the question.
- **One-click bookmark**: a **Bookmark** button on every report card saves a template snapshot, the actual data source, and the parameterized plan; deleting the original conversation does not break it.
- **Header bookmark manager**: the new **Report bookmarks** entry opens a dedicated page (not a dialog) with paginated title, summary, template, data source, parameters, bookmark time, and last generation time; it supports template download and deletion. The title is generated as `template name_model name报表导出`, and the original report summary is shown in a separate summary column.
- **Re-run with new values**: edit parameters in the dialog and click **Generate and download**. The frontend sends only parameter values, and the backend re-executes the saved SQL plan and template without calling the model.

## v2.1 highlights

- **Model configuration and switching**: pick a model in the sidebar; switching calls `/api/models/context` and immediately refreshes the character limit in the data Q&A context card and report hints.
- **Context management**: a progress card above the composer shows the current conversation usage; each answer's meta line shows cumulative input characters; a confirmation appears near 75%.
- **Rollover experience**: a full-screen loading overlay is shown while the summary is generated; after the new conversation is ready, the pending question is automatically resubmitted.
- **Long-conversation continuity**: the new conversation displays the summary and keeps the full history; report rollover reuses the same Excel template.

## Table of contents

- [v2.2 highlights](#v22-highlights)
- [v2.1.1 highlights](#v211-highlights)
- [v2.1 highlights](#v21-highlights)
- [Features](#features)
- [Tech stack](#tech-stack)
- [Requirements](#requirements)
- [Quick start](#quick-start)
- [Environment variables](#environment-variables)
- [Project structure](#project-structure)
- [Authentication and session handling](#authentication-and-session-handling)
- [Admin entries](#admin-entries)
- [Chat and streaming](#chat-and-streaming)
- [History, data sources, and rules](#history-data-sources-and-rules)
- [Intelligent reports](#intelligent-reports)
- [Structured results and charts](#structured-results-and-charts)
- [PDF export](#pdf-export)
- [Build and deployment](#build-and-deployment)
- [Validation](#validation)
- [Security notes](#security-notes)
- [Related documentation](#related-documentation)

## Features

### Efficiency

- Header switch between **Data Q&A** and **Intelligent report**, each with its own conversation and history list.
- SSE chat powered by `fetch` and `ReadableStream`, with live reasoning and answer chunks.
- Data-source selector with an automatic mode in which the model chooses the database.
- Per-data-source statistical-rule picker, selected by default and limited to 50 rules.
- Excel template upload persisted on the server, with a template panel, re-download, and “my templates” list.
- Report conversations that can be adjusted in natural language after generation; one template per conversation.
- Parameterized report display and bookmarks: inspect the current `?` parameters, bookmark a generated result, and re-export later with new values from the paginated bookmark manager without calling the model.
- Context-usage indicator for both features, a confirmation at `warnRatio` (75% by default), and one-click rollover that creates a new conversation with the previous summary; report rollover reuses the same template.
- Structured result tables with pagination and optional SQL tracing.
- Multiple responsive ECharts charts generated only from allow-listed `ChartSpec` fields.
- PDF export of the answer body and charts, loaded on demand.
- A single admin console with tabs for user management, data-source management, model configuration, and statistical rules.
- Responsive layout for desktop and narrow screens.

### Reliability

- Login, self-service registration request, pending-approval messaging, and logout with consistent `401` handling.
- Server-side conversation history with restore and delete actions, filtered by feature type.
- Stream interruption, timeout, non-2xx responses, and missing `done` events surface as explicit errors; only `401` resets authentication.
- Rollover shows a full-screen loading overlay, keeps the pending input on failure, and automatically resubmits the question after the new conversation is ready.
- A per-turn `INPUT_LIMIT` is not treated as a rollover case; the question stays in the composer so the user can shorten it.
- Chart data is reused from the result table; asynchronous chart panels are awaited before PDF export.

### Security

- Bearer token attached to every request; `401` clears the session; the admin console is only available to administrators.
- Markdown answers sanitized with DOMPurify; chart JSON is stripped during streaming and only allow-listed fields are used.
- Template/report downloads fetch an authenticated Blob before saving; one template per conversation and ownership checks are enforced by the backend. Bookmarks and their template snapshots are per user, re-generation re-checks data-source authorization, and SQL is validated as read-only with `PreparedStatement` parameter binding.
- Conversations, reports, history, and model preferences are scoped to the current user; no database credentials are stored in the frontend.

## Tech stack

| Area | Technology |
| --- | --- |
| Framework | Vue 3.2 with `<script setup>` |
| Build | Vite 8.4.2 (Node.js 24.24.0+) |
| UI | Element Plus 2.2.36 |
| Markdown | markdown-it 15.0.3 and DOMPurify 3.5.1 |
| Charts | ECharts 5.4.3, loaded lazily through `ChartPanel` |
| PDF | html2pdf.js, imported dynamically only when exporting |
| HTTP | Native `fetch` with JSON helpers and a streaming SSE parser |

## Requirements

- Node.js 24.24.0 or newer and npm 11+ (`nvm use` reads `.nvmrc`).
- npm with lockfile support (`npm ci` is the recommended install command).
- A running RinBI backend. The default development address is `http://localhost:8080`.
- A browser with `fetch`, `ReadableStream`, `ResizeObserver`, and ES module support.

## Quick start

1. Start the backend from the repository root:

```bash
cd RinBIBackend
mvn spring-boot:run
```

2. In another terminal, install and start the frontend:

```powershell
cd RinBIFrontend
npm ci
Copy-Item .env.example .env.local
npm run dev
```

On Linux or macOS, use `cp .env.example .env.local` instead of `Copy-Item`.

3. Open <http://localhost:5173>.

The Vite development server listens on `0.0.0.0:5173` with `strictPort` enabled and proxies `/api` to `VITE_PROXY_TARGET`, which defaults to `http://localhost:8080`.

The first page is the sign-in screen. The backend bootstrap account is `admin / admin123` by default; change it through the backend environment variables before any real deployment. The registration tab submits a pending account, and an administrator must approve it in the user-management page before the account can sign in.

## Environment variables

The frontend reads Vite variables from `.env.local` during development and from build-time environment variables for production builds.

| Variable | Default | Purpose |
| --- | --- | --- |
| `VITE_API_BASE_URL` | empty | When empty, requests use the same-origin `/api` path and the Vite proxy. For a split-domain deployment, set the full backend URL, for example `https://rinbi.example.com`. |
| `VITE_PROXY_TARGET` | `http://localhost:8080` | Development-server only. Target of the `/api` proxy. |

`VITE_API_BASE_URL` has trailing slashes removed at runtime. Only variables prefixed with `VITE_` are exposed to browser code, so never put secrets in a frontend environment file.

## Project structure

```text
src/
├─ App.vue                    # Authentication, feature switch, chat/report state, SSE flow, bookmark entry, model picker and layout
├─ main.js                    # Vue application entry point
├─ api/
│  ├─ http.js                 # API base URL, JSON request helper, ApiError and 401 handling
│  ├─ auth.js                 # Registration request, login, current user and logout
│  ├─ admin.js                # User pagination/approval and data-source CRUD/access APIs
│  ├─ models.js               # Selectable models, current-user preference and admin model CRUD
│  ├─ history.js              # Conversation ID allocation, list (filtered by DATA_QA / REPORT), detail and deletion
│  ├─ rules.js                # Rule pagination, detail, options and CRUD
│  ├─ report.js               # Template upload/download, report turns, report download, bookmarks and parameterized re-generation
│  └─ agent.js                # Health, data sources, SSE chat and conversation clearing
├─ components/
│  ├─ LoginView.vue           # Login/registration form and validation
│  ├─ ProfilePanel.vue        # Profile dialog: account info and password change
│  ├─ AdminConsole.vue        # Admin console shell with users / data sources / models / rules tabs
│  ├─ AdminPanel.vue          # Admin user pagination, approval, enable/disable and password reset
│  ├─ DataSourcePanel.vue     # Admin data-source CRUD and per-user authorization dialog
│  ├─ ModelPanel.vue          # Admin model list, CRUD and protocol/sampling-parameter editor
│  ├─ RulePanel.vue           # Rule list, filters, editor and input-field maintenance
│  ├─ ChatMessage.vue         # One answer, Markdown, charts, table, template/report cards, bookmark action and SQL parameters
│  ├─ ReportBookmarkPanel.vue # Bookmark page: paginated list, summary column, template download, deletion and parameterized re-generation
│  ├─ ChartPanel.vue          # Converts ChartSpec entries into ECharts options
│  ├─ ChartCanvas.vue         # ECharts instance lifecycle and resize handling
│  └─ QueryResultTable.vue    # Result table pagination and SQL tracing
├─ styles/                    # Base, chat, authentication, admin, rule, template-panel and responsive styles
└─ utils/
   ├─ session.js              # localStorage token, authorization headers and 401 event
   ├─ format.js               # Date, elapsed-time, feature type and cell formatting
   ├─ markdown.js             # Markdown rendering, HTML sanitizing and chart-block removal
   └─ pdf.js                  # On-demand PDF export of the answer and charts
```

The app is a single-page application without a client-side router. `App.vue` switches between the chat workspace, the report-bookmark page, the admin console (users / data sources / models / rules tabs), and the rules page.

## Authentication and session handling

1. On startup, the app reads the token from `localStorage` under the key `rinbi.token`.
2. If a token exists, the app calls `GET /api/auth/me` to validate it and load the workspace. If the token is missing or invalid, `LoginView` is displayed.
3. Login calls `POST /api/auth/login`. The returned token is stored in `localStorage`; the app then loads data sources, history, and workspace data.
4. Registration calls `POST /api/auth/register`. The backend creates a pending account and does not issue a token. The UI explains that an administrator must approve the account.
5. JSON requests use `src/api/http.js#request`, which attaches `Authorization: Bearer <token>` automatically. SSE requests in `src/api/agent.js` attach the same header.
6. Any `401` response clears the token, emits the `rinbi:unauthorized` event, resets application state, and returns the user to the sign-in page. A `403` is reported on the current page without clearing the session.
7. Logout calls `POST /api/auth/logout`; the local token is cleared even if the backend request fails.
8. Clicking the header user chip opens `ProfilePanel`. The profile dialog calls `PUT /api/auth/password`; the current token stays valid while the backend revokes the user's other sessions. After an administrator resets a password, the target user must sign in again.

Tokens are opaque strings. The frontend never parses or extends them. Backend restarts invalidate in-memory tokens, and administrator account disabling revokes active sessions. In both cases the next request receives `401` and the UI returns to the sign-in page.

The request helper also handles timeouts and network failures with user-facing `ApiError` values. The default JSON timeout is 120 seconds; individual API functions use shorter timeouts where appropriate.

## Admin entries

When `GET /api/auth/me` returns `user.role === "ADMIN"`, the header exposes a single **Admin console** entry. Regular users do not render it (they can only open the read-only rules tab), but the backend `AdminService`, `ModelConfigService`, and `StatRuleService` always enforce the `ADMIN` role; hiding a button is not the security boundary.

`AdminConsole.vue` renders the console as tabs: users, data sources, models, and statistical rules. Clicking the header button again returns to the chat workspace. The "clear conversation" action is hidden while the console is open.

### User management

- `GET /api/admin/users?page=1&size=10` loads a page of users. The backend prioritizes pending accounts, then active accounts, then disabled accounts.
- Filters support username or display-name keywords and user status.
- `POST /api/admin/users/{id}/approve` approves a pending account or re-enables a disabled account.
- `POST /api/admin/users/{id}/disable` disables an account. For a pending registration this is equivalent to rejection. The current administrator cannot disable their own account.
- Approval and disabling immediately revoke the target user's active backend tokens.

### Data-source management

`DataSourcePanel.vue` renders the data-sources tab and uses the same admin API module:

- `GET /api/admin/datasources?page=1&size=10` lists global data sources with pagination, keyword filtering, enabled-state filtering, and assigned-user counts.
- `POST /api/admin/datasources` creates a data source.
- `PUT /api/admin/datasources/{id}` updates a data source. An empty password keeps the existing password.
- `DELETE /api/admin/datasources/{id}` deletes the data source and its authorization rows.
- `GET /api/admin/datasources/{id}/users` returns all users plus the currently authorized user IDs.
- `PUT /api/admin/datasources/{id}/users` replaces the authorization list with the submitted `userIds`.

The list never returns stored passwords; it exposes only whether a password is configured. New passwords are encrypted by the backend with AES-GCM before they are stored.

### Model management

`ModelPanel.vue` maintains the models stored in the `llm_model` table:

- `GET /api/admin/models` lists every model, including disabled ones, with the global default first. The payload reports only `apiKeyConfigured`, never the key itself.
- `POST /api/admin/models` creates a model; the first model automatically becomes the global default.
- `PUT /api/admin/models/{id}` updates a model. An empty `apiKey` keeps the stored key; an empty `topP` (0.01-1 when provided) stops the parameter from being sent to the provider.
- `DELETE /api/admin/models/{id}` deletes the model and clears the preferences that referenced it.
- The dialog covers model key, display name, provider (OpenAI-compatible or Ollama), base URL, chat and reasoning model names, API key, temperature, topP, max tokens, timeout, reasoning effort, thinking type, logging flags, enabled state, and the global-default flag.

### Model selection

After sign-in, `App.vue` loads `GET /api/models` and marks the effective model in the sidebar picker. Selecting another entry calls `PUT /api/models/preference`; on success the returned list refreshes the selection and `GET /api/models/context?feature=...` refreshes the current feature's character limit (the data Q&A context card and the report usage hint update immediately). A failure rolls back to the previous value. The choice is per user: without a preference the global default applies, and a preference pointing to a disabled or deleted model falls back automatically. When the list is empty the UI asks the user to contact an administrator and add a model under **Admin console → Models**.

## Chat and streaming

Before the first send/upload the frontend calls `POST /api/conversations/next-id?feature=DATA_QA|REPORT` to allocate `conv-<yyyyMMdd>-<n>` / `rep-<yyyyMMdd>-<n>` from the PostgreSQL sequence `conversation_id_seq`. The chat request is `POST /api/agent/chat` with an optional `conversationId` (the backend also allocates from the sequence when omitted), an optional `database`, and optional `ruleIds`:

```json
{
  "question": "Show monthly revenue by product category for 2026",
  "database": "demo",
  "ruleIds": [12, 18]
}
```

The frontend sends `database` only when the user selected a specific source. If the selector is in automatic mode, the field is omitted and the model chooses among the authorized data sources. Rules are not loaded or sent in automatic mode.

The request is implemented with `fetch` rather than `EventSource`, because `EventSource` cannot attach an `Authorization` header. The client accepts `text/event-stream, application/json`; this also allows synchronous validation failures to return a normal JSON error. The frontend waits up to 660 seconds, slightly longer than the backend SSE timeout, so the server can deliver its own timeout or error event first.

SSE events:

| Event | Payload | Frontend behavior |
| --- | --- | --- |
| `meta` | Conversation, database, status, SQL, and structured table metadata | Updates message metadata and the result table |
| `reasoning` | A reasoning text chunk | Appends the chunk to the collapsible reasoning panel |
| `token` | An answer text chunk | Appends the chunk and renders Markdown incrementally |
| `done` | Complete `ChatResponse` with `answer`, `reasoning`, `charts`, and table data | Replaces the streaming message with the final result |
| `error` | `{ code, message, status }` emitted inside the stream | Converts the stream into an error message bubble |

The frontend allows only one chat request at a time. While a request is running, the input and send button are disabled. A new conversation has no `conversationId`; the backend creates one and returns it in `meta` and `done`. The ID is persisted locally so the conversation can be continued after a reload.

The client handles stream interruption, timeout, non-2xx responses, and missing `done` events as explicit errors. Only `401` resets authentication; all other failures remain local to the chat page.

## History, data sources, and rules

### History

- `GET /api/history/conversations?limit=50&feature=DATA_QA` loads the current user's recent conversations for the active feature (`DATA_QA` or `REPORT`). Data Q&A and report conversations never appear in the same list.
- `GET /api/history/conversations/{id}` loads the complete conversation, including user messages, structured assistant responses, `featureType`, `contextSummary`, `inputChars`, `inputLimit`, and `warnRatio`. Report conversations also return `template`. When a rollover conversation has no messages yet, `contextSummary` is shown as a local notice.
- `DELETE /api/history/conversations/{id}` deletes the conversation and its messages. Deleting a report conversation also removes its template record and template file on the backend.
- Selecting a history item restores Markdown, table, charts, SQL, and report/template cards, and sets the active conversation ID for the corresponding feature.
- The history list is refreshed after each completed answer or report. If the previously active conversation no longer exists, it is removed from the list and the chat area is reset.

### Data sources

`GET /api/agent/databases` returns only data sources that are enabled and authorized for the signed-in user. The response contains the key, display name, description, and dialect, but no credentials.

The selector offers an automatic mode and the authorized sources. When a specific source is selected, the app loads its rules and defaults to selecting all of them. If no data source is available, the selector is disabled and the UI shows an empty-state hint.

### Statistical rules

The rules page is available to every signed-in user and is always scoped to data sources the user can access.

- `GET /api/rules?page=1&size=10&dataSourceKey=...&keyword=...` loads paginated rules.
- `GET /api/rules/options?dataSourceKey=...` loads the compact options used by the chat rule picker.
- `GET /api/rules/{id}` loads a rule and its input fields.
- `POST /api/rules`, `PUT /api/rules/{id}`, and `DELETE /api/rules/{id}` are administrator-only operations.
- Every user may view rules; only administrators see create, edit, and delete actions. The backend `canEdit` flag is for UI state only and does not replace server-side authorization.
- The chat picker is limited to 50 selected rules. It supports search, select-all, clear-all, and an inline retry state. Selecting rules affects only subsequent questions for the current data source and is not written into conversation history.
- Rules are not available when the data source is in automatic mode, because a rule belongs to one data source and the model may choose a different one.

## Intelligent reports

Switching the header to **Intelligent report** uses a separate conversation ID (`rep-...`), a separate history list, and the same data-source and statistical-rule pickers.

### Upload and adjust

1. Click **Upload template** (in the empty state or next to the composer) and choose an `.xlsx` / `.xls` file. If the current report conversation already has a template, the app asks for confirmation and starts a new conversation before uploading.
2. The file is validated (extension, 10MB limit) and sent to `POST /api/report/templates` as `multipart/form-data` with `file` and `conversationId`. The backend persists the template and creates the report conversation.
3. On success the app silently restores the conversation from the server, so the message area shows the “template imported” message plus a template download card, and the sidebar shows the template name, sheet summary, and context usage.
4. Describe the requirement and click **Send**. The app calls `POST /api/report/chat` with `conversationId`, `templateId`, `question`, `database`, and `ruleIds`. `ruleIds` is sent only when a data source is explicitly selected.
5. Report generation reuses the `sending` state: the input, send button, rule picker, and template upload are disabled, and the placeholder message says the model is parsing the template and filling Excel.
6. The response has the same shape as the chat `done` event plus `template`, `promptChars`, `inputChars`, `inputLimit`, and `warnRatio`. The `sqlSpecs` array exposes each SQL alias, the placeholder SQL (when SQL exposure is enabled), and its ordered parameters. Report and template downloads fetch a Blob with the bearer token before saving.
7. Continue sending adjustments after a report is generated (change dimensions, add or remove columns, adjust the calculation rules). Each turn produces a new Excel file, and unchanged parts usually keep their SQL aliases and cell coordinates.
8. When cumulative input reaches `warnRatio` (75% by default), the app asks whether to create a rollover conversation. On approval it calls `POST /api/conversations/rollover`; the new conversation reuses the same template, data source, and rules and shows the previous summary.
9. When the backend returns `400 / INPUT_LIMIT`, the app offers the same rollover flow; cancelling leaves a hint that a new conversation is required.
10. A generated report card has a **Bookmark** action that calls `POST /api/report/bookmarks`. The header **Report bookmarks** entry opens a dedicated page that loads `GET /api/report/bookmarks` page by page and lists generated title, summary, template, data source, parameters, bookmark time, and last generation time.
11. Click **Generate report** on a bookmark to open a parameter form prefilled with the saved values. **Generate and download** sends only `{ name, value }` entries to `POST /api/report/bookmarks/{id}/generate`; on success the new Excel file downloads automatically and a manual download button remains if automatic download fails.
12. Bookmarks can be deleted (including the template snapshot). Editing parameters does not mutate the bookmark, so the next open still shows the original defaults.

### Report bookmarks

- Every successfully generated report card exposes **Bookmark** and **Download Excel**. Bookmarking does not require the model and works for any report whose plan contains a `params` definition.
- The header **Report bookmarks** button switches to the full-page `ReportBookmarkPanel.vue`; the list is paginated (`page` / `size`, backend caps `size` at 100) and shows the generated title (template name_model name报表导出), summary, template, actual data source, parameters, bookmark time, and last generation time.
- **Generate report** opens a parameter form. NUMBER, DATE, and BOOLEAN types show a matching placeholder hint; all values are sent as strings and converted by the backend before `PreparedStatement` binding.
- Re-generation reuses the saved SQL plan, template snapshot, and fill mappings. The frontend does not call `/api/report/chat`, so no model tokens are consumed.
- The page filters by bookmark-title keyword, template-name keyword, data-source key, and bookmark-date range. The data-source picker uses the current user's authorized sources; dates are sent as `startDate` / `endDate` (`yyyy-MM-dd`, end date inclusive), and pagination keeps the active filters.
- Template download goes through `GET /api/report/bookmarks/{id}/template` with the bearer token and a Blob save; deletion calls `DELETE /api/report/bookmarks/{id}` and removes the snapshot.

### Context rollover

- `inputChars`, `inputLimit`, and `warnRatio` are stored per feature after every completed turn. Data Q&A shows a **current conversation context** progress card above the composer and the cumulative input characters in each answer's meta line; reports show the usage in the template panel and alert. The UI highlights it near the threshold.
- The limit is the selected model's `context_window_chars` (maintained by an administrator under **Models**). Without a model value, report conversations prefer `agent.report.max-conversation-chars`, while data Q&A falls back to `agent.context.max-conversation-chars`.
- The confirmation is shown once per conversation. Choosing **Continue this conversation** suppresses further prompts for that conversation. On approval the app immediately shows a full-screen loading overlay (summary generation can take a while) and disables the composer, model picker, and template upload.
- On approval the app calls `POST /api/conversations/rollover` with `conversationId`, `featureType`, `database`, and `ruleIds`, then adopts the returned ID, resets `inputChars` to 0, keeps the returned data source/rules, updates the report template, and displays the summary.
- **Automatic resubmit**: after the new conversation is ready, the app automatically sends the text the user had entered before the prompt. For a report rejected by the cumulative `INPUT_LIMIT`, the rejected question is kept and submitted again in the new conversation, so the user does not retype it. A per-turn prompt that is too large is not rolled over; the text stays in the composer for the user to shorten.
- Report rollover copies the same Excel template into the new conversation (an independent template row and file), so the user does not upload it again.

### Template panel

- Shows the template bound to the current conversation, its sheet summary, and `context usage x / y (percentage)`. The limit comes from the selected model's `context_window_chars`.
- Supports downloading the current template and lists the user's previously imported templates (`GET /api/report/templates`).
- One template per conversation: the “change template” action always starts a new conversation and keeps the old one in history.

## Stopping a generation

- While a data Q&A answer or a report is being generated, the send button turns into a **Stop** button (it shows “Stopping…” and is disabled after the click) that calls `POST /api/agent/conversations/{conversationId}/stop` to cancel the server-side task.
- Data Q&A uses SSE: once the cancellation wins, the backend sends a `stopped` event and `sendQuestion` rejects with an `ApiError` whose `code` is `STOPPED`. Reports use a synchronous endpoint that answers `409` with `code: "STOPPED"`. Both paths mark the assistant message as `stopped` (`markStreamingStopped` for the stream, the `catch` branch for reports).
- Partially generated content stays on screen: `ChatMessage` renders a **Generation stopped** alert explaining that the turn is not saved to history. The history list is not refreshed, and a cancelled report does not consume the conversation input budget because `inputChars` is only added after a successful generation.
- Closing the tab, reloading, or unmounting the app triggers `stopOnUnload` through the `beforeunload` listener; it fires the same stop request with `fetch(..., { keepalive: true })` so the backend stops burning model tokens and database connections after the browser is gone.
- The stop endpoint is idempotent: it answers `204` when the task already finished, and the UI still shows the stopped state. If the turn actually completed at the exact moment of the click, the `done` payload wins and the message is restored to its normal finished state.

## Structured results and charts

The final `ChatResponse` contains an `answer` in Markdown and a `table` with parallel `columns` and `rows` arrays:

```json
{
  "table": {
    "columns": ["REGION", "CUSTOMER_COUNT"],
    "rows": [["East", "4"], ["North", "1"]]
  },
  "charts": [
    {
      "type": "bar",
      "title": "Customers by region",
      "xField": "REGION",
      "yFields": ["CUSTOMER_COUNT"],
      "unit": "customers"
    },
    {
      "type": "pie",
      "title": "Customer share by region",
      "xField": "REGION",
      "yFields": ["CUSTOMER_COUNT"],
      "unit": "customers"
    }
  ]
}
```

Chart rules:

- Supported types are `bar`, `line`, `pie`, and `scatter`.
- `xField` and `yFields` must match columns in the same `table`, compared case-insensitively with trimmed whitespace.
- The backend returns at most four `ChartSpec` entries.
- Charts contain no data. The frontend reads values from `table`, so payload size is not duplicated.
- Invalid chart types, missing fields, or charts with no valid numeric series are skipped individually; the answer, table, and other charts remain available.
- Chart cards use a responsive grid with a maximum of two columns on wide screens and one column at `640px` or narrower. Only the first 200 rows are used for rendering.
- `ChartPanel` is loaded with `defineAsyncComponent`; ECharts is not downloaded when an answer has no charts.
- The frontend never inserts model-generated ECharts options, HTML, JavaScript, or SVG into the DOM. Options are built only from allow-listed `ChartSpec` fields.

Markdown is rendered with `markdown-it` and sanitized with DOMPurify. During streaming, incomplete or complete `chart` code blocks are stripped first so raw chart JSON never flashes in the answer.

## PDF export

An answer with text or charts exposes a PDF export action. The export uses `html2pdf.js`, imported dynamically only when the action is used. The generated document includes the answer body and rendered chart images; reasoning text, SQL, and table details are intentionally excluded. Charts are exported from the current ECharts bitmap so the PDF matches the visible result.

## Build and deployment

```powershell
npm run build
npm run preview
```

The production build is written to `dist/`. Deploy `dist/` with any static file server and route `/api` to the backend.

For a same-origin deployment, configure a reverse proxy:

```nginx
location /api/ {
    proxy_pass http://rinbi-backend:8080;
    proxy_set_header Host $host;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;
    proxy_buffering off;
    proxy_read_timeout 660s;
}
```

For a split-domain deployment, set `VITE_API_BASE_URL` at build time and make sure the backend CORS configuration allows the frontend origin, the `Authorization` header, and the required methods. Do not cache SSE responses; the backend already sends `Cache-Control: no-cache` and `X-Accel-Buffering: no`, but the proxy must also disable response buffering for `/api/agent/chat`.

## Validation

The project currently has no frontend unit-test script. Validate changes with:

```powershell
npm run build
```

Then perform a browser smoke test with a running backend:

1. Sign in as an administrator.
2. Open the admin console and confirm the users, data sources, models, and rules tabs render correctly.
3. Create a data source, open the authorization dialog, and save a user list; in the models tab create a model and mark it as the global default.
4. Select a specific data source, confirm its rules load and are selected by default, then ask a question.
5. Confirm streamed reasoning and answer text, table rendering, SQL visibility, chart rendering, history restore, and PDF export.
6. Sign in as a regular user and confirm admin entries are absent while authorized data sources and rules remain available.

## Security notes

- Markdown is sanitized with DOMPurify. Chart configuration is generated from allow-listed fields, not from model-provided HTML or JavaScript.
- The token lives in `localStorage`, which is readable by JavaScript. Enable a strict Content Security Policy in production and keep all rendering paths sanitized.
- Use HTTPS in production so tokens and question data are not sent in clear text.
- Do not place backend credentials or LLM API keys in frontend environment variables or source files.
- A hidden admin control is not an authorization mechanism. The backend must remain the source of truth for role and data-source checks.
- Disable proxy buffering and caching for SSE chat responses.

## Related documentation

- [Chinese frontend README](./README.md)
- [English backend README](../RinBIBackend/README.en.md)
- [Project README (Chinese)](../README.md)

## License

Licensed under the [Apache License 2.0](../LICENSE). See [NOTICE](../NOTICE) for copyright and third-party component information.
