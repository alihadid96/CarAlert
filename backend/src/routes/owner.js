// Owner-side endpoints: alerts history, stats, devices, notification settings, test alerts.
import { Router } from 'express';
import { q } from '../db.js';
import { config } from '../config.js';
import { asyncH, HttpError, randomId, alertText } from '../util.js';
import { requireAuth } from './auth.js';
import { acknowledge } from '../services/alerts.js';
import { pushToUser, fcmAvailable, clientConfig } from '../services/fcm.js';
import { sendTelegram, telegramAvailable } from '../services/telegram.js';

export const alertJson = (a) => ({
  id: a.id, ref: a.ref, carId: a.car_id, carName: a.car_name, customerId: a.customer_id, customerName: a.customer_name, customerPhone: a.customer_phone, type: a.type, message: a.message,
  createdAt: a.created_at, acknowledgedAt: a.acknowledged_at, ackVia: a.ack_via,
  escalationState: a.escalation_state, escalateAt: a.escalate_at, escalatedAt: a.escalated_at, escalationCount: a.escalation_count,
  notifyResult: a.notify_result, escalationResult: a.escalation_result,
});

const r = Router();
r.use(requireAuth);

// ---- alerts ----
r.get('/alerts', asyncH(async (req, res) => {
  const vals = [req.userId];
  let where = 'a.user_id=$1';
  if (req.query.carId) { vals.push(req.query.carId); where += ` AND a.car_id=$${vals.length}::uuid`; }
  if (req.query.customerId) { vals.push(req.query.customerId); where += ` AND a.customer_id=$${vals.length}::uuid`; }
  if (req.query.before) { vals.push(new Date(req.query.before)); where += ` AND a.created_at < $${vals.length}`; }
  if (req.query.unacked === 'true') where += ' AND a.acknowledged_at IS NULL';
  const limit = Math.min(Number(req.query.limit) || 50, 200);
  const { rows } = await q(
    `SELECT a.*, c.name car_name, cu.name customer_name, cu.phone customer_phone
     FROM alerts a JOIN cars c ON c.id=a.car_id JOIN customers cu ON cu.id=a.customer_id WHERE ${where}
     ORDER BY a.created_at DESC LIMIT ${limit}`, vals).catch((e) => { if (e.code === '22P02') throw new HttpError(400, 'validation'); throw e; });
  res.json(rows.map(alertJson));
}));

async function ownAlert(req) {
  const a = (await q(`SELECT a.*, c.name car_name, cu.name customer_name, cu.phone customer_phone
     FROM alerts a JOIN cars c ON c.id=a.car_id JOIN customers cu ON cu.id=a.customer_id WHERE a.id=$1 AND a.user_id=$2`, [req.params.id, req.userId]).catch(() => ({ rows: [] }))).rows[0];
  if (!a) throw new HttpError(404, 'not_found', 'Alert not found');
  return a;
}
r.get('/alerts/:id', asyncH(async (req, res) => res.json(alertJson(await ownAlert(req)))));

r.post('/alerts/:id/ack', asyncH(async (req, res) => {
  await ownAlert(req);
  const changed = await acknowledge(req.params.id, req.body?.via === 'notification' ? 'notification' : 'app');
  res.json({ ok: true, changed, alert: alertJson(await ownAlert(req)) });
}));

// ---- stats ----
r.get('/stats', asyncH(async (req, res) => {
  const [tot, byType, byCar, daily, cust] = await Promise.all([
    q(`SELECT count(*)::int total,
              count(acknowledged_at)::int acknowledged,
              count(*) FILTER (WHERE escalated_at IS NOT NULL)::int escalated,
              round(avg(EXTRACT(EPOCH FROM acknowledged_at - created_at)))::int avg_ack_seconds,
              count(*) FILTER (WHERE created_at > now() - interval '30 days')::int last30
       FROM alerts WHERE user_id=$1`, [req.userId]),
    q('SELECT type, count(*)::int n FROM alerts WHERE user_id=$1 GROUP BY type ORDER BY n DESC', [req.userId]),
    q(`SELECT c.id, c.name, c.scan_count, count(a.id)::int alerts FROM cars c LEFT JOIN alerts a ON a.car_id=c.id
       WHERE c.user_id=$1 GROUP BY c.id ORDER BY c.created_at`, [req.userId]),
    q(`SELECT to_char(d, 'YYYY-MM-DD') AS "day", count(a.id)::int AS n
       FROM generate_series(current_date - 13, current_date, interval '1 day') d
       LEFT JOIN alerts a ON a.user_id=$1 AND a.created_at::date = d::date GROUP BY d ORDER BY d`, [req.userId]),
    q(`SELECT count(*)::int total, count(telegram_chat_id)::int linked FROM customers WHERE user_id=$1`, [req.userId]),
  ]);
  const t = tot.rows[0];
  res.json({
    total: t.total, acknowledged: t.acknowledged, escalated: t.escalated, avgAckSeconds: t.avg_ack_seconds, last30Days: t.last30,
    totalScans: byCar.rows.reduce((s, c) => s + c.scan_count, 0),
    byType: byType.rows, byCar: byCar.rows.map((c) => ({ carId: c.id, name: c.name, scans: c.scan_count, alerts: c.alerts })),
    daily: daily.rows, customers: cust.rows[0].total, customersLinked: cust.rows[0].linked,
  });
}));

// ---- devices (FCM tokens) ----
r.post('/devices', asyncH(async (req, res) => {
  const token = String(req.body?.fcmToken || '');
  if (token.length < 20 || token.length > 4096) throw new HttpError(400, 'validation', 'Invalid FCM token');
  const role = 'owner';
  const label = String(req.body?.label || '').slice(0, 60) || null;
  await q(`INSERT INTO devices(user_id, fcm_token, role, label) VALUES ($1,$2,$3,$4)
           ON CONFLICT (fcm_token) DO UPDATE SET user_id=$1, role=$3, label=$4, last_seen=now()`, [req.userId, token, role, label]);
  res.json({ ok: true, role });
}));
r.delete('/devices', asyncH(async (req, res) => {
  await q('DELETE FROM devices WHERE user_id=$1 AND fcm_token=$2', [req.userId, String(req.body?.fcmToken || '')]);
  res.json({ ok: true });
}));
r.get('/devices', asyncH(async (req, res) => {
  const { rows } = await q('SELECT id, role, label, created_at, last_seen FROM devices WHERE user_id=$1 ORDER BY created_at', [req.userId]);
  res.json(rows.map((d) => ({ id: d.id, role: d.role, label: d.label, createdAt: d.created_at, lastSeen: d.last_seen })));
}));

// ---- notification settings ----
async function settingsJson(userId) {
  const s = (await q('SELECT * FROM notification_settings WHERE user_id=$1', [userId])).rows[0];
  const devices = (await q('SELECT count(*)::int n FROM devices WHERE user_id=$1', [userId])).rows[0].n;
  return {
    pushEnabled: s.push_enabled, adminCopyAll: s.admin_copy_all, adminOnEscalation: s.admin_on_escalation,
    telegramEnabled: s.telegram_enabled, telegramLinked: !!s.telegram_chat_id, escalationSeconds: s.escalation_seconds,
    adminDevices: devices, telegramBot: telegramAvailable() ? config.telegram.botUsername || null : null,
    available: { push: fcmAvailable(), telegram: telegramAvailable() },
  };
}
r.get('/settings', asyncH(async (req, res) => res.json(await settingsJson(req.userId))));
r.patch('/settings', asyncH(async (req, res) => {
  const map = { pushEnabled: 'push_enabled', adminCopyAll: 'admin_copy_all', adminOnEscalation: 'admin_on_escalation', telegramEnabled: 'telegram_enabled' };
  const sets = [], vals = [req.userId];
  for (const [k, col] of Object.entries(map)) if (k in req.body) { vals.push(!!req.body[k]); sets.push(`${col}=$${vals.length}`); }
  if ('escalationSeconds' in req.body) {
    const s = Math.round(Number(req.body.escalationSeconds));
    if (!(s >= 15 && s <= 600)) throw new HttpError(400, 'validation', 'escalationSeconds must be 15–600');
    vals.push(s); sets.push(`escalation_seconds=$${vals.length}`);
  }
  if (sets.length) await q(`UPDATE notification_settings SET ${sets.join(',')} WHERE user_id=$1`, vals);
  res.json(await settingsJson(req.userId));
}));

r.post('/settings/telegram/link', asyncH(async (req, res) => {
  if (!telegramAvailable() || !config.telegram.botUsername) throw new HttpError(400, 'telegram_unavailable', 'Telegram bot is not configured on this server');
  const code = randomId(24);
  await q("DELETE FROM telegram_links WHERE user_id=$1 OR expires_at < now()", [req.userId]);
  await q("INSERT INTO telegram_links(code,user_id,expires_at) VALUES ($1,$2, now() + interval '15 minutes')", [code, req.userId]);
  res.json({ url: `https://t.me/${config.telegram.botUsername}?start=${code}`, expiresInSeconds: 900 });
}));
r.delete('/settings/telegram', asyncH(async (req, res) => {
  await q('UPDATE notification_settings SET telegram_chat_id=NULL, telegram_enabled=false WHERE user_id=$1', [req.userId]);
  res.json(await settingsJson(req.userId));
}));

// Send a test notification (does not create an alert)
r.post('/settings/test', asyncH(async (req, res) => {
  const kind = req.body?.kind === 'escalation' ? 'escalation' : 'alert';
  const s = (await q('SELECT * FROM notification_settings WHERE user_id=$1', [req.userId])).rows[0];
  const out = {};
  out.push = await pushToUser(req.userId, 'owner', { kind, test: '1', alertId: '00000000-0000-0000-0000-000000000000', type: 'double_parked', carName: 'TEST', customerName: 'TEST', customerPhone: '', ref: 'CA-TEST', createdAt: new Date().toISOString() });
  if (s.telegram_chat_id) out.telegram = await sendTelegram(s.telegram_chat_id, `🧪 رسالة اختبار من CarAlert\n${alertText('double_parked')}`);
  res.json(out);
}));

// ---- public client config for the app ----
export const configRouter = Router().get('/', (_req, res) => {
  res.json({
    name: 'CarAlert', publicBaseUrl: config.publicBaseUrl,
    fcm: clientConfig(), telegramBot: telegramAvailable() ? config.telegram.botUsername || null : null,
    escalationDefaultSeconds: config.escalationDefaultSeconds,
  });
});

export const ownerRouter = r;
