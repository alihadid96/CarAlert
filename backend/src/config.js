// Central configuration, read from environment variables (see .env.example).
const env = process.env;
const bool = (v, d = false) => (v === undefined || v === '' ? d : ['1', 'true', 'yes', 'on'].includes(String(v).toLowerCase()));

export const config = {
  port: Number(env.PORT || 3000),
  publicBaseUrl: (env.PUBLIC_BASE_URL || 'http://localhost:3000').replace(/\/$/, ''),
  databaseUrl: env.DATABASE_URL || 'postgres://caralert:caralert@localhost:5432/caralert',
  jwtSecret: env.JWT_SECRET || '',
  appSecret: env.APP_SECRET || '',               // HMAC key for captcha challenges & IP hashing
  trustProxy: bool(env.TRUST_PROXY, true),
  escalationDefaultSeconds: Number(env.ESCALATION_SECONDS || 60),
  // After the first escalation, keep reminding the customer on Telegram until acknowledged
  reminderCount: Math.max(1, Number(env.REMINDER_COUNT || 3)),            // total urgent messages
  reminderIntervalSeconds: Math.max(5, Number(env.REMINDER_INTERVAL_SECONDS || 30)),
  powDifficulty: Number(env.POW_DIFFICULTY || 14), // leading zero bits; 14 ≈ 16k hashes ≈ 1–2 s on a phone
  firebase: {
    serviceAccountFile: env.FIREBASE_SERVICE_ACCOUNT_FILE || '',
    // Public client config handed to the Android app, so the APK needs no google-services.json
    apiKey: env.FIREBASE_API_KEY || '',
    appId: env.FIREBASE_APP_ID || '',
    projectId: env.FIREBASE_PROJECT_ID || '',
    senderId: env.FIREBASE_SENDER_ID || '',
    mock: bool(env.FCM_MOCK, false),              // log pushes instead of sending (tests / dev)
  },
  telegram: {
    botToken: env.TELEGRAM_BOT_TOKEN || '',
    botUsername: env.TELEGRAM_BOT_USERNAME || '',
    apiBase: env.TELEGRAM_API_BASE || 'https://api.telegram.org',
  },
};

export function assertConfig() {
  const problems = [];
  if (config.jwtSecret.length < 32) problems.push('JWT_SECRET must be at least 32 characters');
  if (config.appSecret.length < 32) problems.push('APP_SECRET must be at least 32 characters');
  if (problems.length) {
    console.error('Configuration error:\n - ' + problems.join('\n - '));
    process.exit(1);
  }
}
