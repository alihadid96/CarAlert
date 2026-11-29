// Public, unauthenticated endpoints used by the QR scanning page. Never return owner data.
import { Router } from 'express';
import rateLimit from 'express-rate-limit';
import { q } from '../db.js';
import { asyncH, HttpError, hashIp, ALERT_TYPES, str } from '../util.js';
import { issueChallenge, verifyChallenge } from '../services/pow.js';
import { createAlert, acknowledgeByToken, kickWorker } from '../services/alerts.js';

const r = Router();
const readLimiter = rateLimit({ windowMs: 60 * 1000, limit: 60, standardHeaders: true, legacyHeaders: false });
const submitLimiter = rateLimit({
  windowMs: 60 * 1000, limit: Number(process.env.SUBMIT_RATE_LIMIT || 6), standardHeaders: true, legacyHeaders: false,
  handler: (_req, res) => res.status(429).json({ error: 'rate_limited', message: 'محاولات كثيرة، حاول بعد دقيقة' }),
});

const CODE_RE = /^[0-9A-Za-z]{22}$/;
export async function findCar(code) {
  if (!CODE_RE.test(String(code || ''))) return null;
  return (await q('SELECT * FROM cars WHERE qr_code=$1', [code])).rows[0] || null;
}

// What the visitor may see: only generic vehicle description, never name/phone/plate/owner.
const publicCar = (c) => ({ active: c.active, brand: c.brand, model: c.model, color: c.color });

r.get('/challenge', readLimiter, (_req, res) => res.set('Cache-Control', 'no-store').json(issueChallenge()));

r.get('/cars/:code', readLimiter, asyncH(async (req, res) => {
  const c = await findCar(req.params.code);
  if (!c) throw new HttpError(404, 'not_found', 'QR code not found');
  res.set('Cache-Control', 'no-store').json(publicCar(c));
}));

r.post('/cars/:code/alerts', submitLimiter, asyncH(async (req, res) => {
  const b = req.body || {};
  if (b.website) throw new HttpError(400, 'rejected');               // honeypot field filled by bots
  const car = await findCar(req.params.code);
  if (!car) throw new HttpError(404, 'not_found', 'QR code not found');
  if (!car.active) throw new HttpError(410, 'inactive', 'هذا الكود غير مفعّل حالياً');
  const type = String(b.type || '');
  if (!ALERT_TYPES.includes(type)) throw new HttpError(400, 'validation', 'Invalid alert type');
  let message = str(b.message, { max: 300, name: 'message' });
  if (type === 'other' && !message) throw new HttpError(400, 'validation', 'يرجى كتابة وصف المشكلة');
  if (type !== 'other') message = null;
  const key = String(b.idempotencyKey || '');
  if (!/^[A-Za-z0-9-]{16,64}$/.test(key)) throw new HttpError(400, 'validation', 'Invalid request id');

  const ipHash = hashIp(req.ip);
  // Fast path: retried submission of the same key does not need a new captcha
  const prior = (await q('SELECT ref, created_at FROM alerts WHERE car_id=$1 AND idempotency_key=$2', [car.id, key])).rows[0];
  if (prior) return res.json({ ref: prior.ref, createdAt: prior.created_at, duplicate: true });

  await verifyChallenge(b.pow);
  const { alert, duplicate } = await createAlert({ car, type, message, idempotencyKey: key, ipHash });
  if (!duplicate) kickWorker();
  res.status(duplicate ? 200 : 201).json({ ref: alert.ref, createdAt: alert.created_at, duplicate });
}));

// Acknowledge via secure link (token = HMAC, only sent to the owner)
r.post('/ack', readLimiter, asyncH(async (req, res) => {
  const [id, token] = String(req.body?.token || '').split('.');
  if (!/^[0-9a-f-]{36}$/.test(id || '') || !token) throw new HttpError(400, 'validation', 'Invalid link');
  const changed = await acknowledgeByToken(id, token);
  res.json({ ok: true, changed });
}));

export const publicRouter = r;

// ---- scan counting (dedupe the same visitor for 10 minutes) ----
const seen = new Map();
export async function countScan(car, ip) {
  const k = car.id + '|' + hashIp(ip);
  const now = Date.now();
  if (seen.get(k) > now) return;
  seen.set(k, now + 10 * 60 * 1000);
  if (seen.size > 50000) for (const [kk, v] of seen) if (v < now) seen.delete(kk);
  await q('UPDATE cars SET scan_count = scan_count + 1 WHERE id=$1', [car.id]);
}
