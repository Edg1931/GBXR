# GBXR — Grok bots that live in your room

GBXR puts a crew of voice bots, each with its own personality, voice and job,
into Android XR (Galaxy XR headset, Project Aura glasses). They also run on a
plain phone or tablet. Bots sit on your desk or at a spot in your home, wake
up when you come over, look at what's in front of you, talk with you in their
own voice, and take on work in the background.

The crew is Eddie's team of 24. Jack (id `chief`) is Chief of Staff and hands work to the others. The rest are Maggie, Clair Toclose, Lisa Listwell, Bobby Buysmart, Addie Minh, Mark Eter, Stan Datsun, Penny Pincher, Eve Partyplanner, Reggie Hirewell, Mandy, Wes, CLE3D Marketing, CLE3D Ops, Coder, Joe 3D, Database, Caller, Clapbot, Personal Life, GiftGiver, Invention, and Dr Eggbot. Tell Jack a goal and he assigns it. Each teammate reports back, and Jack sums up when the work is done.

Every bot has a look that matches its personality (outfit, colors, props,
signature moves). See [docs/CHARACTERS.md](docs/CHARACTERS.md) for the crew and
ready-to-paste prompts for making their 3D avatars, from a phone or a PC.

## How it works

```
 Android XR app / phone app                 Backend (this repo)               xAI
 ┌──────────────────────────┐   HTTPS   ┌───────────────────────────┐
 │ XrStage: anchors, avatars│──────────▶│ /v1/voice/session ────────┼──▶ client secret
 │ BotDirector (core)       │           │ /v1/perception  ──────────┼──▶ Grok vision
 │  PlaceBotEngine          │           │ /v1/tools/:name           │
 │  BotStateMachine         │           │ caregiver summary/alerts  │──▶ Instacart, Kroger,
 │  SpeakPolicy, meds       │           │ jobs: missed doses, sales │    Open-Meteo
 │ Mic/speaker ◀────────────┼── WSS ────┼───────────────────────────┼──▶ Grok Voice (realtime)
 └──────────────────────────┘           └───────────────────────────┘
```

1. **Placement**: you drop a bot on a surface. It stays there as a persistent
   spatial anchor.
2. **Wake**: the bot wakes when you look at its spot from close by (with a
   scene-change check, e.g. the fridge door opening) or at scheduled times
   (medicine at 8:00).
3. **Look**: bots with a camera job take 1–2 photos only at that moment. The
   backend asks Grok vision for structured results: fridge inventory, pills
   seen, a mail scam review, objects seen.
4. **Think**: the backend compares the results with what it already knows. It
   updates the shopping list, matches pills to your medicine list, and raises
   caregiver alerts.
5. **Talk**: each bot has its own realtime voice session with its own voice and
   instructions. The app gets a short-lived token, so the xAI key never leaves
   the server. A speak policy keeps low-priority chatter rate-limited and
   quiet at night. Urgent things always get through.
6. **Act**: the voice model calls tools. The backend enforces each bot's tool
   list. Delegated tasks run in the background, the bot shows a "working"
   pose, and it comes back to report when the task finishes.
7. **Not wearing the glasses?** Reminders go to the phone or tablet instead.

## Repository layout

| Path | What | Status |
|---|---|---|
| `bots/` | Bot profiles (personality, voice, instructions, tools, placement) | Shared by app and backend |
| `core/` | Pure-Kotlin engine: placement triggers, state machine, speak policy, medication schedule, realtime voice client, backend client, `BotDirector`, permission and camera fallbacks | **Built and tested here** (28 tests) |
| `backend/` | TypeScript/Fastify: voice sessions, camera checks, tools (incl. Chief's team delegation), caregiver sharing, jobs, JWT verification | **Built and tested here** (19 API tests, store contract, JWT checks) |
| `docs/CHARACTERS.md` | Each bot's look and its 3D-avatar prompt | Generated from the bot profiles |
| `supabase/migrations/` | Postgres schema with row-level security for multi-user and caregiver scopes | **Checked on Postgres 16** |
| `android/` | Android XR + phone app: audio, CameraX, XR stage (Jetpack XR 1.0), 2D companion UI, Supabase email sign-in | **Builds in CI** into a debug APK. Install steps for Project Aura are in [docs/AURA-INSTALL.md](docs/AURA-INSTALL.md). Not yet tried on glasses. |
| `docs/AURA-INSTALL.md` | How to sideload the debug APK onto the Aura compute puck | Written; the device steps are not yet checked on hardware |

## Running it

### Backend
```bash
cd backend
npm install
cp .env.example .env      # add XAI_API_KEY; DEV_AUTH=1 for local testing
npm test
npm run dev               # http://localhost:8787
```

### Core engine tests
```bash
gradle :core:test
```

### Android app
Every push builds a debug APK on GitHub Actions (workflow **Build**, artifact
`gbxr-debug-apk`). The workflow reads the repository variable `GBXR_BACKEND_URL`
and passes it as `-Pgbxr.backendUrl`. A manual run can override that with the
`backend_url` input. To build it yourself, open the repo in Android Studio (the
`:android` module is included once an Android SDK is configured).

```bash
./gradlew :android:assembleDebug -Pgbxr.backendUrl=https://your-server
```

`gradle.properties` bakes in the backend URL, the Supabase project URL, and both
public client keys (`gbxr.supabaseAnonKey` and `gbxr.supabasePublishableKey`).
`-Pgbxr.backendUrl`, `-Pgbxr.supabaseUrl`, `-Pgbxr.supabaseAnonKey`, and
`-Pgbxr.supabasePublishableKey` override those defaults. A debug build can also
set the backend URL, the Supabase project, and the anon key on the settings
screen. The debug APK allows cleartext only to `localhost` and `127.0.0.1`,
for `adb reverse`. When no URL is passed, the backend is
`https://gbxr-edg1931-4478s-projects.vercel.app`.

`android/src/main/kotlin/com/gbxr/app/xr/XrStage.kt` is the file that uses the
Jetpack XR session APIs. `XrPanel.kt` draws the floating panel. Avatars
(`.glb`) go in `android/src/main/assets/avatars/`; bots without one still work
by voice and from the panel. Dark outfits look faint on Aura's see-through
optics, because the display only adds light.

### Local backend on the glasses
On the computer, in `backend/.env`, set `DEV_AUTH=1` and leave `NODE_ENV` unset.
Do not set `DEV_AUTH` on Vercel: the server ignores it when `VERCEL=1` or
`NODE_ENV=production`.

```bash
cd backend && npm run dev          # http://127.0.0.1:8787
adb reverse tcp:8787 tcp:8787
```

In the app's debug settings, set the backend URL to `http://127.0.0.1:8787`
and a dev user id (the app sends `dev:<id>`). Leave the dev user blank to sign
in with email and password instead. See [docs/AURA-INSTALL.md](docs/AURA-INSTALL.md).

## Accounts: you and everyone else

- **Sign-in**: Supabase Auth, email and password, in the app (GoTrue REST).
  The backend verifies the session JWT with `SUPABASE_JWKS_URL` (or
  `SUPABASE_JWT_SECRET` on older projects) and keys all data by user id.
  Row-level security enforces the same rules in the database. `DEV_AUTH=1`
  is local only and is ignored on Vercel and when `NODE_ENV=production`.
- **Paying for Grok**: the server holds one xAI key and mints short-lived
  voice tokens. Options for other users, in order of simplicity: meter usage
  and charge a subscription; let users bring their own xAI key (stored
  encrypted server-side); or "sign in with xAI" once xAI officially supports
  it for third-party apps.
- **Family access**: a senior grants a caregiver specific scopes (`meds`,
  `meals`, `activity`, `stories`, `safety`, `mood`, `messages`). Summaries and
  alerts only include those scopes. The summary text is built from logged facts,
  not written by the AI.

## Safety and privacy (senior care)

- Reminders and logging only. **Not a medical device and not an emergency
  service.** Bots tell people to call 911 or press their alert button. Connect
  a real medical-alert/fall-detection service rather than relying on the bot.
- A dose is never logged from a photo. The person confirms out loud, and the
  bot refuses to log the same dose twice.
- Photos are taken only when a bot wakes. The scene-change check uses a tiny
  on-device thumbnail that is never stored or uploaded.
- Visitor recognition only uses names the family registered. Bots never guess
  who a stranger is.
- Before handling health data with care providers, check HIPAA obligations and
  whether xAI will sign a BAA.

## Office extras (0.6.0)

- **Project board.** The whiteboard shows Relens, Digital Streets, Real-Estate-CRM, GBXR and Family Locker. Tap it (or the Projects chip) for a small readable panel. The backend serves `GET /v1/projects` (signed in). With `GBXR_GITHUB_TOKEN` set on the server it reads GitHub live (open PRs, latest CI run, last commit); otherwise it serves the checked-in `backend/src/projects.json` snapshot (counts and states only). The token stays on the server: it is never sent to the app and never logged. Jack's `get_project_status` tool uses the same data, so spoken answers are live.
- **Spatial memory.** The app remembers the last bot you faced and a short note (last two lines) on the device, and in `left_off` on the backend when the `20261210000000_left_off.sql` migration is applied. On the next launch it opens that bot with "Picking up where you left off: ...". The Forget spot chip clears it.
- **Handoff ritual (VISUAL DEMO ONLY).** When Jack calls `delegate_task(bot, task)`, or you tap the Demo handoff chip, Jack says "Handing this to <Bot>", a task card flies over, the teammate goes to their desk and shows a "working..." bubble with progress. The progress is simulated on the device. `delegate_task` does not message any real bot or create any task.

## Next steps

- [x] Email and password sign-in in the app. The backend verifies the JWT with `SUPABASE_JWKS_URL`.
- [ ] Point a production deploy at `DATABASE_URL` (the Postgres store is already in the repo; without it the server uses memory)
- [ ] First run on Project Aura hardware. Panel size (700×800dp) and the light, high-contrast theme are in the app; they are not checked on glasses yet
- [ ] Vercel Deployment Protection (SSO) is on and blocks the app until that setting is changed. The debug APK already defaults to the Vercel host; `GBXR_BACKEND_URL` or the workflow `backend_url` input replaces it when set
- [ ] Move phone reminders to AlarmManager/WorkManager so they survive the app being closed
- [ ] Caregiver web dashboard (summary + alerts endpoints are ready)
- [ ] Push notifications for urgent caregiver alerts (FCM)
- [ ] Avatars with the standard animation set; lip-sync morph target
- [ ] Verify Instacart field names and xAI client-secret options against live docs
- [ ] Glasses-specific UI (Jetpack Compose Glimmer) for Project Aura

## Deploying the backend (Supabase + Vercel)

1. **Supabase project**: apply `supabase/migrations/20261124000000_init.sql`. Under Authentication → Providers, turn on Email. The app signs in with email and password. Decide whether new accounts must confirm the email before they get a session.
2. **Vercel project** from this repo with **Root Directory = `backend`** (it uses `backend/vercel.json`
   and `backend/api/index.ts`). Environment variables:
   - `XAI_API_KEY`: your xAI key (Vercel dashboard only, never in chat or git)
   - `DATABASE_URL`: Supabase transaction-pooler connection string (port 6543)
   - `SUPABASE_JWKS_URL`: `https://<project-ref>.supabase.co/auth/v1/.well-known/jwks.json`
   - `CRON_SECRET`: any long random string
3. **Schedules**: Vercel's free plan runs crons once a day, which is fine for price checks. For
   missed-dose alerts every 10 minutes, schedule `GET /v1/jobs/missed-doses` with header
   `Authorization: Bearer <CRON_SECRET>` from Supabase (pg_cron + pg_net) or any scheduler.
4. The debug APK defaults to `https://gbxr-edg1931-4478s-projects.vercel.app`. Set the GitHub repository variable `GBXR_BACKEND_URL`, or the workflow `backend_url` input, to bake a different URL. A debug build can override it on the settings screen.
5. **Vercel Deployment Protection (SSO) is on.** The glasses call the API directly and cannot sign in to Vercel, so a protected deployment will reject them. That setting is left as it is here; turn it off, or add a bypass, in the Vercel project if the app should reach this host.
