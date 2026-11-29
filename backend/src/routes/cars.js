import { Router } from 'express';
import QRCode from 'qrcode';
import { q } from '../db.js';
import { config } from '../config.js';
import { asyncH, HttpError, newQrCode, str } from '../util.js';
import { requireAuth } from './auth.js';

export const carUrl = (code) => `${config.publicBaseUrl}/c/${code}`;
export const carJson = (c, extra = {}) => ({
  id: c.id, customerId: c.customer_id, customerName: c.customer_name ?? undefined, name: c.name, brand: c.brand, model: c.model, color: c.color, plate: c.plate,
  active: c.active, scanCount: c.scan_count, qrUrl: carUrl(c.qr_code), createdAt: c.created_at,
  alertCount: c.alert_count ?? undefined, lastAlertAt: c.last_alert_at ?? undefined, ...extra,
});

const r = Router();
r.use(requireAuth);

async function own(req) {
  const c = (await q('SELECT c.*, cu.name customer_name FROM cars c JOIN customers cu ON cu.id=c.customer_id WHERE c.id=$1 AND c.user_id=$2', [req.params.id, req.userId]).catch(() => ({ rows: [] }))).rows[0];
  if (!c) throw new HttpError(404, 'not_found', 'Car not found');
  return c;
}

function fields(body, partial) {
  const f = {};
  const def = { name: 60, brand: 40, model: 40, color: 30, plate: 20 };
  for (const [k, max] of Object.entries(def)) {
    if (partial && !(k in body)) continue;
    f[k] = str(body[k], { max, required: k === 'name', name: k }) ?? (k === 'plate' ? null : '');
  }
  return f;
}

r.get('/', asyncH(async (req, res) => {
  const { rows } = await q(
    `SELECT c.*, (SELECT count(*)::int FROM alerts a WHERE a.car_id=c.id) alert_count,
            (SELECT max(created_at) FROM alerts a WHERE a.car_id=c.id) last_alert_at
            , cu.name customer_name
     FROM cars c JOIN customers cu ON cu.id=c.customer_id
     WHERE c.user_id=$1 AND ($2::uuid IS NULL OR c.customer_id=$2::uuid) ORDER BY c.created_at`, [req.userId, req.query.customerId || null])
    .catch((e) => { if (e.code === '22P02') throw new HttpError(400, 'validation'); throw e; });
  res.json(rows.map((c) => carJson(c)));
}));

r.post('/', asyncH(async (req, res) => {
  const f = fields(req.body, false);
  const cust = (await q('SELECT id FROM customers WHERE id=$1 AND user_id=$2', [req.body.customerId, req.userId]).catch(() => ({ rows: [] }))).rows[0];
  if (!cust) throw new HttpError(400, 'validation', 'Choose a customer for this car');
  const c = (await q(
    'INSERT INTO cars(user_id,customer_id,name,brand,model,color,plate,qr_code) VALUES ($1,$2,$3,$4,$5,$6,$7,$8) RETURNING *',
    [req.userId, cust.id, f.name, f.brand, f.model, f.color, f.plate, newQrCode()])).rows[0];
  req.params.id = c.id;
  res.status(201).json(carJson(await own(req)));
}));

r.get('/:id', asyncH(async (req, res) => res.json(carJson(await own(req)))));

r.patch('/:id', asyncH(async (req, res) => {
  await own(req);
  const f = fields(req.body, true);
  if ('active' in req.body) f.active = !!req.body.active;
  const keys = Object.keys(f);
  if (keys.length) {
    await q(`UPDATE cars SET ${keys.map((k, i) => `${k}=$${i + 2}`).join(',')} WHERE id=$1`, [req.params.id, ...keys.map((k) => f[k])]);
  }
  res.json(carJson(await own(req)));
}));

// Invalidate the old sticker and issue a new secret QR URL
r.post('/:id/regenerate-qr', asyncH(async (req, res) => {
  await own(req);
  await q('UPDATE cars SET qr_code=$2, scan_count=0 WHERE id=$1', [req.params.id, newQrCode()]);
  res.json(carJson(await own(req)));
}));

r.delete('/:id', asyncH(async (req, res) => {
  await own(req);
  await q('DELETE FROM cars WHERE id=$1', [req.params.id]);
  res.json({ ok: true });
}));

r.get('/:id/qr.png', asyncH(async (req, res) => {
  const c = await own(req);
  const size = Math.min(Math.max(Number(req.query.size) || 1024, 128), 4096);
  const png = await QRCode.toBuffer(carUrl(c.qr_code), { errorCorrectionLevel: 'H', width: size, margin: 2 });
  res.type('png').set('Cache-Control', 'no-store').send(png);
}));

export const carsRouter = r;
