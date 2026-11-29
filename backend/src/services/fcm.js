// Firebase Cloud Messaging (free, no credit card on the Spark plan).
// We send DATA-ONLY, high-priority messages so the Android app decides how loud to be.
import fs from 'node:fs';
import { config } from '../config.js';
import { q } from '../db.js';

let messaging = null;
export const mockOutbox = [];   // used by tests when FCM_MOCK=true

export async function initFcm() {
  if (config.firebase.mock) { console.log('[fcm] MOCK mode – pushes are logged, not sent'); return; }
  const file = config.firebase.serviceAccountFile;
  if (!file || !fs.existsSync(file)) { console.warn('[fcm] not configured (no service account file) – push disabled'); return; }
  const admin = (await import('firebase-admin')).default;
  const sa = JSON.parse(fs.readFileSync(file, 'utf8'));
  admin.initializeApp({ credential: admin.credential.cert(sa) });
  messaging = admin.messaging();
  console.log('[fcm] ready for project', sa.project_id);
}

export const fcmAvailable = () => config.firebase.mock || !!messaging;

export function clientConfig() {
  const f = config.firebase;
  if (!fcmAvailable() || !f.apiKey || !f.appId || !f.projectId || !f.senderId) return null;
  return { apiKey: f.apiKey, appId: f.appId, projectId: f.projectId, senderId: f.senderId };
}

/** Send a data message to all devices of a user with the given role. Returns a result summary. */
export async function pushToUser(userId, role, data, { ttlSeconds = 300 } = {}) {
  if (!fcmAvailable()) return { ok: false, reason: 'fcm_not_configured', sent: 0 };
  const { rows } = await q('SELECT id, fcm_token FROM devices WHERE user_id=$1 AND role=$2', [userId, role]);
  if (!rows.length) return { ok: false, reason: 'no_devices', sent: 0 };
  const payload = Object.fromEntries(Object.entries(data).map(([k, v]) => [k, v == null ? '' : String(v)]));
  if (config.firebase.mock) {
    for (const d of rows) {
      const entry = { token: d.fcm_token, role, data: payload, at: Date.now() };
      mockOutbox.push(entry);
      if (process.env.FCM_MOCK_FILE) fs.appendFileSync(process.env.FCM_MOCK_FILE, JSON.stringify(entry) + '\n');
    }
    return { ok: true, sent: rows.length, mock: true };
  }
  const resp = await messaging.sendEachForMulticast({
    tokens: rows.map((r) => r.fcm_token),
    data: payload,
    android: { priority: 'high', ttl: ttlSeconds * 1000 },
  });
  const dead = [];
  resp.responses.forEach((r, i) => {
    const code = r.error?.code || '';
    if (code.includes('registration-token-not-registered') || code.includes('invalid-registration-token') || code.includes('invalid-argument')) dead.push(rows[i].id);
  });
  if (dead.length) await q('DELETE FROM devices WHERE id = ANY($1::uuid[])', [dead]);
  return { ok: resp.successCount > 0, sent: resp.successCount, failed: resp.failureCount };
}
