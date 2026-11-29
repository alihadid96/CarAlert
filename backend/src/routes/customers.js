// Customers managed by the admin. Customers never use the app: they get a sticker and a one-time Telegram link.
import { Router } from 'express';
import QRCode from 'qrcode';
import { q } from '../db.js';
import { config } from '../config.js';
import { asyncH, HttpError, randomId, str } from '../util.js';
import { requireAuth } from './auth.js';
import { telegramAvailable, sendTelegram } from '../services/telegram.js';

const linkUrl = (code) => (code && config.telegram.botUsername ? `https://t.me/${config.telegram.botUsername}?start=${code}` : null);

export const customerJson = (c) => ({
  id: c.id, name: c.name, phone: c.phone, notes: c.notes,
  telegramLinked: !!c.telegram_chat_id, telegramName: c.telegram_name, linkedAt: c.linked_at,
  linkUrl: c.telegram_chat_id ? null : linkUrl(c.link_code),
  carCount: c.car_count ?? undefined, alertCount: c.alert_count ?? undefined, createdAt: c.created_at,
});

function phone(v) {
  const p = str(v, { max: 20, name: 'phone' });
  if (p && !/^\+?[0-9 ]{7,18}$/.test(p)) throw new HttpError(400, 'validation', 'رقم الهاتف غير صالح');
  return p ? p.replace(/ /g, '') : null;
}

const SELECT = `SELECT cu.*,
  (SELECT count(*)::int FROM cars c WHERE c.customer_id=cu.id) car_count,
  (SELECT count(*)::int FROM alerts a WHERE a.customer_id=cu.id) alert_count
  FROM customers cu`;

const r = Router();
r.use(requireAuth);

async function own(req) {
  const c = (await q(`${SELECT} WHERE cu.id=$1 AND cu.user_id=$2`, [req.params.id, req.userId]).catch(() => ({ rows: [] }))).rows[0];
  if (!c) throw new HttpError(404, 'not_found', 'Customer not found');
  return c;
}

r.get('/', asyncH(async (req, res) => {
  const { rows } = await q(`${SELECT} WHERE cu.user_id=$1 ORDER BY cu.created_at DESC`, [req.userId]);
  res.json(rows.map(customerJson));
}));

r.post('/', asyncH(async (req, res) => {
  const name = str(req.body.name, { max: 80, required: true, name: 'name' });
  const c = (await q('INSERT INTO customers(user_id,name,phone,notes,link_code) VALUES ($1,$2,$3,$4,$5) RETURNING id',
    [req.userId, name, phone(req.body.phone), str(req.body.notes, { max: 500, name: 'notes' }), randomId(24)])).rows[0];
  req.params.id = c.id;
  res.status(201).json(customerJson(await own(req)));
}));

r.get('/:id', asyncH(async (req, res) => res.json(customerJson(await own(req)))));

r.patch('/:id', asyncH(async (req, res) => {
  await own(req);
  const sets = [], vals = [req.params.id];
  if ('name' in req.body) { vals.push(str(req.body.name, { max: 80, required: true, name: 'name' })); sets.push(`name=$${vals.length}`); }
  if ('phone' in req.body) { vals.push(phone(req.body.phone)); sets.push(`phone=$${vals.length}`); }
  if ('notes' in req.body) { vals.push(str(req.body.notes, { max: 500, name: 'notes' })); sets.push(`notes=$${vals.length}`); }
  if (sets.length) await q(`UPDATE customers SET ${sets.join(',')} WHERE id=$1`, vals);
  res.json(customerJson(await own(req)));
}));

r.delete('/:id', asyncH(async (req, res) => {
  await own(req);
  await q('DELETE FROM customers WHERE id=$1', [req.params.id]);
  res.json({ ok: true });
}));

// New one-time Telegram link (also used to move the customer to a new Telegram account). Unlinks the old chat.
r.post('/:id/telegram-link', asyncH(async (req, res) => {
  await own(req);
  if (!telegramAvailable() || !config.telegram.botUsername) throw new HttpError(400, 'telegram_unavailable', 'بوت تيليجرام غير مهيأ على الخادم');
  await q('UPDATE customers SET link_code=$2, telegram_chat_id=NULL, telegram_name=NULL, linked_at=NULL WHERE id=$1', [req.params.id, randomId(24)]);
  res.json(customerJson(await own(req)));
}));

// QR image of the activation link, to scan in person from the admin's screen or print on a private card
r.get('/:id/telegram-link.png', asyncH(async (req, res) => {
  const c = await own(req);
  const url = linkUrl(c.link_code);
  if (!url || c.telegram_chat_id) throw new HttpError(404, 'not_found', 'No pending link');
  res.type('png').set('Cache-Control', 'no-store').send(await QRCode.toBuffer(url, { width: 768, margin: 2 }));
}));

// Send a test message to the customer's Telegram (to confirm the link works)
r.post('/:id/test', asyncH(async (req, res) => {
  const c = await own(req);
  if (!c.telegram_chat_id) throw new HttpError(400, 'not_linked', 'الزبون لم يربط تيليجرام بعد');
  const out = await sendTelegram(c.telegram_chat_id, `🧪 رسالة تجريبية من CarAlert – مرحباً ${c.name.replace(/[<>&]/g, '')}، التنبيهات تعمل ✅`);
  if (!out.ok) throw new HttpError(502, 'telegram_failed', 'تعذر الإرسال: ' + out.reason);
  res.json({ ok: true });
}));

export const customersRouter = r;
