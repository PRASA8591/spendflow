# PrasaTek SpendFlow — Unified Android + Responsive Web Platform

**Take Control of Your Money.**

One Firebase project (`spendwise-63ade`), one user account, one shared Cloud Firestore database (`ai-studio-android-spendwis-faf74635-fc58-4c98-ab7b-446c75b101a1`), and two synchronized applications inside the same repository:

1. **Native Android App** (`app/`) — Kotlin, Jetpack Compose, Material 3, Room offline-first SQLite, Firebase Auth, Cloud Firestore, Firebase AI Logic, WorkManager notifications, and opt-in `NotificationListenerService`.
2. **Responsive Web App** (`index.html`, `css/`, `js/`, `assets/`) — Zero-build-step HTML5, CSS3, ES Modules, Firebase v11 Web SDK, and lazy-loaded Chart.js ready for Vercel static hosting.

---

## Project Structure

```text
├── app/                     # Native Android project (preserved untouched)
├── gradle/                  # Android Gradle wrapper
├── build.gradle.kts         # Android project build file
├── settings.gradle.kts      # Android settings
├── firestore.rules          # Shared zero-trust UID-scoped Firestore rules
├── firestore.test.js        # Firestore rules emulator tests
│
├── index.html               # Web app entry point (root for Vercel)
├── vercel.json              # Vercel static hosting & security headers
├── assets/
│   └── logo.jpg             # Original PrasaTek SpendFlow logo (unchanged)
├── css/
│   ├── theme.css            # Emerald Obsidian & Gold tokens + light/dark themes
│   └── app.css              # Mobile-first responsive layout & print report styles
├── js/
│   ├── config.js            # Shared Firebase config, 31 currencies, default categories
│   ├── utils.js             # XSS-safe DOM builder, FX engine, formatters, CSV export
│   ├── state.js             # Reactive state store
│   ├── ledger.js            # 1:1 port of Android LedgerCalculator.kt
│   ├── charts.js            # Lazy-loaded Chart.js wrapper
│   ├── firebase-service.js  # Auth + real-time listeners across 15 synced collections
│   ├── views-core.js        # Dashboard, Accounts, Transactions, Transfers
│   ├── views-planning.js    # Budgets, Goals, Subscriptions, Recurring, Debts, Net Worth, Categories, Calendar
│   ├── views-insights.js    # Analytics, Reports (CSV/PDF), Currency & FX, AI Assistant
│   ├── views-system.js      # Profile, Settings, Security & Privacy, Android-only notices
│   └── app.js               # Controller, hash router, modals, theme switcher
├── README.md
└── LICENSE
```

---

## Shared Firebase Collections (UID-Scoped)

All cloud records live under `users/{firebaseAuthUid}/...`:

- `profile/main`
- `financeProfiles/{id}`
- `accounts/{id}`
- `transactions/{id}`
- `transfers/{id}`
- `budgets/{id}`
- `goals/{id}`
- `categories/{id}`
- `recurringTransactions/{id}`
- `subscriptions/{id}`
- `debts/{id}`
- `debtPayments/{id}`
- `netWorthItems/{id}`
- `exchangeRates/{id}`
- `notificationSettings/main`

## Android-Only Local Features

For OS security and privacy, the following remain native-only on Android and are transparently labeled on the Web App:
- `NotificationListenerService` & Notification Source Mapping
- Pending bank-alert Review Queue (raw alerts stay 100% local in Room SQLite; only approved ledger entries sync)
- Home-screen balance widget, `BiometricPrompt` lock, CameraX receipt scanner, and WorkManager background alerts
- Live cloud Gemini chat (runs natively via Firebase AI Logic + App Check; no private Gemini API keys are ever placed in browser JavaScript)

---

## Default Currency

**LKR — Sri Lankan Rupee (`Rs.`)** is the default base currency for new users and unselected profiles. Users can switch between 31 ISO 4217 currencies while preserving every historical transaction's original currency, amount, and FX snapshot.

---

## Security Highlights

- Strict UID ownership enforced by `firestore.rules` (cross-user access denied)
- Exact field-allowlist matching on every Web Firestore write
- XSS-safe DOM creation (`textContent` / `createElement`, zero raw HTML injection)
- Formula-safe CSV exports and validated `http:`/`https:` URLs
- Zero admin credentials or Gemini API secrets in frontend JavaScript

---

## Firebase Console Setup for Web Auth

Before signing in from a custom Vercel domain:
1. Open **Firebase Console → spendwise-63ade → Authentication → Settings → Authorized domains**.
2. Add your Vercel domain (e.g., `your-project.vercel.app`) and `localhost` for local testing.
3. Ensure **Email/Password**, **Google**, and (optionally) **Anonymous** providers are enabled under **Sign-in method**.

---

## GitHub Upload Instructions

```bash
git init
git add .
git commit -m "Add unified PrasaTek SpendFlow responsive web app"
git branch -M main
git remote add origin https://github.com/<your-username>/<your-repo>.git
git push -u origin main
```

> `.gitignore` already excludes `local.properties`, `.env`, `debug.keystore`, build artifacts, and `*-debug.log`.

---

## Vercel Deployment Instructions

1. Go to [https://vercel.com/new](https://vercel.com/new) and import your GitHub repository.
2. Keep **Root Directory** as `./` (so `index.html` at the repository root is served).
3. Select **Framework Preset:** `Other`.
4. Leave **Build Command** and **Output Directory** empty (static ES Modules require no build step).
5. Click **Deploy**.
6. Copy your deployed `*.vercel.app` URL and add it to **Firebase Console → Authentication → Authorized domains**.

Vercel automatically ignores Android Gradle files because it serves only the static root web assets defined in `vercel.json`.

---

## Local Verification

```bash
# Run web module syntax & ledger math checks
node --check js/config.js js/utils.js js/state.js js/ledger.js js/charts.js js/firebase-service.js js/views-core.js js/views-planning.js js/views-insights.js js/views-system.js js/app.js

# Run Firestore security rules emulator tests
firebase emulators:exec --only firestore --project demo-spendflow "node --test firestore.test.js"

# Verify Android unit tests & compilation remain unaffected
./gradlew :app:testDebugUnitTest
```

Developed by **Prasatek System Solutions** — [https://www.prasatek.lk](https://www.prasatek.lk)
