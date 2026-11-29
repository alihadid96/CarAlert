import { Router } from 'express';
import bcrypt from 'bcryptjs';
import jwt from 'jsonwebtoken';
import rateLimit from 'express-rate-limit';
import { config } from '../config.js';
import { q, tx } from '../db.js';
import { asyncH, HttpError, str } from '../util.js';

export function requireAuth(req, _res, next) {
  const h = req.headers.authorization || '';
  const token = h.startsWith('Bearer ') ? h.slice(7) : '';
  try {
    const p = jwt.verify(token, config.jwtSecret, { algorithms: ['HS256'] });
    req.userId = p.sub;
    next();
  } catch {
    next(new HttpError(401, 'unauthorized', 'Please sign in'));
  }
}

const sign = (userId) => jwt.sign({ sub: userId }, config.jwtSecret, { algorithm: 'HS256', expiresIn: '180d' });

export const publicUser = (u) => ({ id: u.id, name: u.name, email: u.email, phone: u.phone, lang: u.lang, createdAt: u.created_at });

function phone(v) {
  const p = str(v, { max: 20, name: 'phone' });
  if (p && !/^\+?[0-9 ]{7,18}$/.test(p)) throw new HttpError(400, 'validation', 'Invalid phone number (use international format, e.g. +9639xxxxxxxx)');
  return p ? p.replace(/ /g, '') : null;
}
function email(v) {
  const e = str(v, { max: 120, required: true, name: 'email' }).toLowerCase();
  if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(e)) throw new HttpError(400, 'validation', 'Invalid email');
  return e;
}
function password(v) {
  if (typeof v !== 'string' || v.length < 8 || v.length > 128) throw new HttpError(400, 'validation', 'Password must be 8–128 characters');
  return v;
}

const r = Router();
const authLimiter = rateLimit({ windowMs: 15 * 60 * 1000, limit: 30, standardHeaders: true, legacyHeaders: false });

r.post('/register', authLimiter, asyncH(async (req, res) => {
  const name = str(req.body.name, { max: 80, required: true, name: 'name' });
  const e = email(req.body.email);
  const pw = password(req.body.password);
  const ph = phone(req.body.phone);
  const lang = req.body.lang === 'en' ? 'en' : 'ar';
  const hash = await bcrypt.hash(pw, 11);
  const user = await tx(async (c) => {
    // Single-admin system: only the first account can be created (the business owner).
    await c.query('LOCK TABLE users IN EXCLUSIVE MODE');
    if ((await c.query('SELECT 1 FROM users LIMIT 1')).rowCount) throw new HttpError(403, 'registration_closed', 'التسجيل مغلق: هذا الخادم له مدير واحد فقط');
    const ex = await c.query('SELECT 1 FROM users WHERE email=$1', [e]);
    if (ex.rowCount) throw new HttpError(409, 'email_taken', 'Email already registered');
    const u = (await c.query('INSERT INTO users(name,email,password_hash,phone,lang) VALUES ($1,$2,$3,$4,$5) RETURNING *', [name, e, hash, ph, lang])).rows[0];
    await c.query('INSERT INTO notification_settings(user_id, escalation_seconds) VALUES ($1,$2)', [u.id, config.escalationDefaultSeconds]);
    return u;
  });
  res.status(201).json({ token: sign(user.id), user: publicUser(user) });
}));

r.post('/login', authLimiter, asyncH(async (req, res) => {
  const e = email(req.body.email);
  const u = (await q('SELECT * FROM users WHERE email=$1', [e])).rows[0];
  const ok = u && await bcrypt.compare(String(req.body.password || ''), u.password_hash);
  if (!ok) throw new HttpError(401, 'bad_credentials', 'Wrong email or password');
  res.json({ token: sign(u.id), user: publicUser(u) });
}));

export const authRouter = r;

// ---------- /api/me ----------
const me = Router();
me.use(requireAuth);
me.get('/', asyncH(async (req, res) => {
  const u = (await q('SELECT * FROM users WHERE id=$1', [req.userId])).rows[0];
  if (!u) throw new HttpError(401, 'unauthorized');
  res.json(publicUser(u));
}));
me.patch('/', asyncH(async (req, res) => {
  const sets = [], vals = [req.userId];
  if ('name' in req.body) { vals.push(str(req.body.name, { max: 80, required: true, name: 'name' })); sets.push(`name=$${vals.length}`); }
  if ('phone' in req.body) { vals.push(phone(req.body.phone)); sets.push(`phone=$${vals.length}`); }
  if ('lang' in req.body) { vals.push(req.body.lang === 'en' ? 'en' : 'ar'); sets.push(`lang=$${vals.length}`); }
  if (sets.length) await q(`UPDATE users SET ${sets.join(',')} WHERE id=$1`, vals);
  res.json(publicUser((await q('SELECT * FROM users WHERE id=$1', [req.userId])).rows[0]));
}));
me.post('/password', asyncH(async (req, res) => {
  const u = (await q('SELECT * FROM users WHERE id=$1', [req.userId])).rows[0];
  if (!await bcrypt.compare(String(req.body.currentPassword || ''), u.password_hash)) throw new HttpError(400, 'bad_credentials', 'Current password is wrong');
  await q('UPDATE users SET password_hash=$2 WHERE id=$1', [req.userId, await bcrypt.hash(password(req.body.newPassword), 11)]);
  res.json({ ok: true });
}));
me.delete('/', asyncH(async (req, res) => {
  const u = (await q('SELECT * FROM users WHERE id=$1', [req.userId])).rows[0];
  if (!await bcrypt.compare(String(req.body?.password || ''), u.password_hash)) throw new HttpError(400, 'bad_credentials', 'Password is wrong');
  await q('DELETE FROM users WHERE id=$1', [req.userId]);
  res.json({ ok: true });
}));
export const meRouter = me;
