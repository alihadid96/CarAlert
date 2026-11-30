# CarAlert – QR Car Notifications

A free, self-hosted service. **You (one admin)** register customers and their cars, then print a QR sticker for each car. **Customers install nothing**: they get the sticker and activate a Telegram link once. Anyone who scans the sticker can alert the car owner, without ever seeing the owner's phone number or identity.

- **Android app (admin only)**: Kotlin + Jetpack Compose, Arabic by default with full RTL, plus English, light and dark modes. Manages customers, cars, QR stickers (PNG and print-size PDF), customer Telegram activation links (shared over WhatsApp, shown as a QR, or copied), alert history and statistics.
- **Public scan page**: lightweight Arabic RTL HTML/JS. Visitors need no app and no account.
- **Customer alerts**: the official **Telegram Bot API**, free with no limits, with a «✅ تم الاطلاع» button.
- **Admin alerts**: Firebase Cloud Messaging (free) on your phone, plus an optional copy on Telegram.
- **Escalation after 60 s without acknowledgement**: an urgent second Telegram message to the customer, plus a loud full-screen alarm on your phone with a **Call customer** button.
- **Backend**: Node.js + PostgreSQL. Jobs are stored in the database, so nothing is lost when the server restarts.

See [`docs/COST_REPORT.md`](docs/COST_REPORT.md) for costs and honest limitations.

```
CarAlert/
├── backend/            Node.js API, worker, Telegram bot, public pages, migrations, tests
├── android/            Admin Android app (Gradle, Kotlin, Compose)
├── docker-compose.yml  PostgreSQL + backend + Caddy (free HTTPS)
├── Caddyfile
├── .env.example
└── .github/workflows/build.yml   CI: backend tests + APK build + GitHub release
```

---

## 1. How it works

```
ADMIN (app): add customer → add car → print sticker → send the customer a one-time Telegram link (e.g. via WhatsApp)
CUSTOMER: opens the link → presses Start in Telegram → linked (the link is then cancelled, so it can't be reused)

Visitor scans the sticker ──► https://your.domain/c/<random-22-char-id>   (shows only brand/model/color)
        │ chooses alert type → invisible proof-of-work anti-spam → submit
        ▼
Backend stores the alert (+60 s deadline) in PostgreSQL; the worker immediately:
        ├─► Telegram message to the CUSTOMER with a «✅ تم الاطلاع على التنبيه» button
        └─► push to the ADMIN only if the customer isn't linked or delivery failed (or "copy of every alert" is on)
        │
        ├─ customer presses the button (or the admin acks in the app) → escalation cancelled
        └─ no acknowledgement within 60 s → ESCALATION
              ├─► urgent Telegram message to the customer, repeated every 30 s (3 total) until acknowledged
              └─► full-screen alarm on the ADMIN's phone with the customer's name + Call button
```

Privacy and security: the QR holds only a random 131-bit ID. Customer activation codes are single-use and are never printed on the car. The Telegram «seen» button is accepted only from that customer's chat or the admin's chat. Registration closes after the first (admin) account is created.

## 2. Server installation (VPS, Docker)

Requirements: any small Linux VPS (1 vCPU / 1 GB RAM is enough), Docker + Docker Compose, and a domain or free subdomain whose A record points to the VPS. Ports 80 and 443 must be open.

```bash
git clone https://github.com/<you>/CarAlert.git && cd CarAlert
cp .env.example .env
# generate secrets
for k in POSTGRES_PASSWORD JWT_SECRET APP_SECRET; do sed -i "s|^$k=.*|$k=$(openssl rand -hex 32)|" .env; done
nano .env          # set DOMAIN and PUBLIC_BASE_URL (https://your.domain)
docker compose up -d --build
docker compose logs -f backend     # expect: [migrate] applied 001_init.sql / listening on :3000
curl https://your.domain/health    # {"ok":true}
```

Caddy obtains and renews the HTTPS certificate automatically for free. Migrations run automatically on start.

### 2.1 Firebase push (free, no credit card)
1. Go to https://console.firebase.google.com and create a project. The **Spark** plan is the default; don't upgrade.
2. Choose **Add app → Android** with package `com.caralert.app`. You do **not** need to put `google-services.json` in the APK.
3. Under *Project settings → General → Your apps*, copy **API key, App ID, Project ID, Sender ID** into `.env` (`FIREBASE_*`).
4. Under *Project settings → Service accounts → Generate new private key*, save the file as `secrets/firebase-service-account.json`.
5. Run `docker compose up -d` and check the log for `[fcm] ready for project …`.

The app downloads these public values from `/api/config` and initialises Firebase itself, so one APK works with any server.

### 2.2 Telegram bot (free, REQUIRED – this is how customers get alerts)
1. In Telegram, open **@BotFather**, send `/newbot`, choose a name such as *CarAlert تنبيهات* and copy the token.
2. Set `TELEGRAM_BOT_TOKEN` and `TELEGRAM_BOT_USERNAME` in `.env`, then run `docker compose up -d`. The log should show `[telegram] polling as @…`.
3. The bot uses long polling, so it needs no webhook and no extra ports. Customers can send `/status` to check their link or `/stop` to stop alerts.

### 2.3 Backups / updates
```bash
docker compose exec db pg_dump -U caralert caralert > backup-$(date +%F).sql   # backup
git pull && docker compose up -d --build                                         # update
```

---

## 3. Android app

### Build with GitHub Actions (no computer needed)
Push the repo to GitHub. The workflow `.github/workflows/build.yml` runs the backend acceptance tests, builds `CarAlert-v1.0.N.apk` and publishes it as a **GitHub Release**. Download it from the Releases page on your phone.

Optional settings:
- Repository variable `CARALERT_DEFAULT_SERVER` (e.g. `https://caralert.example.com`) pre-fills the server address.
- Stable signing key, so that new versions install over old ones. Create the key once:
  `keytool -genkey -v -keystore release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias caralert`
  Then add the secrets `KEYSTORE_BASE64` (`base64 -w0 release.jks`), `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`.
  Without these secrets, each build is signed with a temporary debug key, and you must uninstall the old version before installing a new one.

### Build locally
JDK 17 + Android SDK 35 + Gradle 8.11: `cd android && gradle assembleRelease`

### First run (admin phone)
1. Open the app, enter the server address (`https://your.domain`) and create the **admin account**. Only the first account can register.
2. Go to **Settings → Notification settings → This phone's readiness** and fix every ⚠️ (notifications, full-screen alarm, battery optimisation; on Xiaomi, Huawei and similar phones also allow Autostart).
3. **Customers → Add customer** (name and phone) → **Add car** → choose a sticker size → **Save PDF** → print at **100% / actual size**.
4. On the customer's page, tap **Send via WhatsApp**. This sends the one-time Telegram link from your own WhatsApp, which is free. Alternatively, the customer can scan the link QR on your screen. Once they press Start, the status changes to **Telegram linked**. Tap **Send test** to confirm.

---

## 4. Tests

```bash
cd backend && npm install
DATABASE_URL=postgres://user:pass@localhost:5432/caralert_test npm test
```

The acceptance tests start the real server against a real PostgreSQL database. Only FCM and Telegram are replaced by local fakes. They cover:

| # | Scenario | Test |
|---|----------|------|
| 1 | Generate a QR code (PNG), no phone number in it, other users get 404 | ✅ automated |
| 2 | Scan opens the page, and scans are counted once per visitor | ✅ automated |
| 3 | Each of the 4 predefined types (plus "other" with text) is accepted | ✅ automated |
| 4 | Customer receives the Telegram alert immediately (< 3 s); admin is pushed if the customer isn't linked | ✅ automated |
| 5 | Ack in the window (customer Telegram button, admin app, secure link) cancels escalation; strangers' chats are rejected | ✅ automated |
| 6 | No ack → escalation at the deadline: urgent Telegram to customer + admin alarm with customer phone | ✅ automated |
| 7 | `SIGKILL` the backend right after a submission → alert, notification and escalation all survive | ✅ automated |
| 8 | Multiple cars under one account, separate histories and stats, isolation between users | ✅ automated |
| 9 | Android app in background | ⚠️ manual, on a real phone (see "First run") |
| 10 | Visitor can't discover phone, email, name, plate or car nickname | ✅ automated |
| + | Single-admin registration, one-time link can't be reused or hijacked, /stop & re-link, duplicates, captcha reuse, deactivate/regenerate QR, delete customer | ✅ automated |

Scenario 9, and the end-to-end check from a real scan to a real phone ringing, need physical Android phones and a real Firebase project. Run them with the in-app **Test alert / Test alarm** buttons and one real QR scan.

---

## 5. API overview

Public: `GET /c/:code` (page) · `GET /api/public/cars/:code` · `GET /api/public/challenge` · `POST /api/public/cars/:code/alerts` · `GET /ack/:token` · `POST /api/public/ack`

Admin (Bearer JWT): `/api/auth/register|login` · `/api/me` · `/api/customers` (CRUD, `telegram-link`, `test`) · `/api/cars` (CRUD, `regenerate-qr`, `qr.png`) · `/api/alerts` (`/:id/ack`) · `/api/stats` · `/api/devices` · `/api/settings` (`/telegram/link`, `/test`) · `/api/config`

Security: random unguessable QR IDs, bcrypt passwords, JWT, HTTPS through Caddy, Helmet with a strict CSP, rate limits (submissions per IP, login), self-hosted proof-of-work CAPTCHA (single-use and HMAC-signed), honeypot field, idempotency keys and duplicate windows, a per-car hourly cap, HMAC ack tokens (compared in constant time), Telegram acks accepted only from the linked chat, hashed visitor IPs, and instant QR deactivation or regeneration.
