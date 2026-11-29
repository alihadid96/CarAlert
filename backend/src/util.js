import crypto from 'node:crypto';
import { config } from './config.js';

const B62 = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz';
export function randomId(len) {
  // Unbiased base62 using rejection sampling
  let out = '';
  while (out.length < len) {
    for (const b of crypto.randomBytes(len * 2)) {
      if (b < 248 && out.length < len) out += B62[b % 62];
    }
  }
  return out;
}
export const newQrCode = () => randomId(22);            // ~131 bits of entropy
export const newAlertRef = () => 'CA-' + randomId(8).toUpperCase().replace(/[^A-Z0-9]/g, 'X');
export const newToken = () => crypto.randomBytes(32).toString('base64url');
export const sha256 = (s) => crypto.createHash('sha256').update(s).digest('hex');
export const hmac = (s) => crypto.createHmac('sha256', config.appSecret).update(s).digest('base64url');
export const hashIp = (ip) => hmac('ip:' + (ip || ''));

export function safeEqual(a, b) {
  const ba = Buffer.from(String(a)), bb = Buffer.from(String(b));
  return ba.length === bb.length && crypto.timingSafeEqual(ba, bb);
}

export class HttpError extends Error {
  constructor(status, code, message) { super(message || code); this.status = status; this.code = code; }
}

export const ALERT_TYPES = ['double_parked', 'window_open', 'door_open', 'hit', 'other'];
export const ALERT_TEXT = {
  ar: {
    double_parked: '🚗 صافف رتل ثاني، ممكن تحرك سيارتك؟',
    window_open: '🪟 نسيت الشباك مفتوح.',
    door_open: '🚪 نسيت الباب مفتوح.',
    hit: '⚠️ بالغلط ضربت سيارتك.',
    other: '🆘 أمر آخر',
  },
  en: {
    double_parked: '🚗 You are double-parked, can you move your car?',
    window_open: '🪟 You left a window open.',
    door_open: '🚪 You left a door open.',
    hit: '⚠️ I accidentally hit your car.',
    other: '🆘 Something else',
  },
};
export const alertText = (type, lang = 'ar') => (ALERT_TEXT[lang] || ALERT_TEXT.ar)[type] || type;

export const asyncH = (fn) => (req, res, next) => Promise.resolve(fn(req, res, next)).catch(next);

export function str(v, { max = 200, required = false, name = 'field' } = {}) {
  if (v === undefined || v === null || v === '') {
    if (required) throw new HttpError(400, 'validation', `${name} is required`);
    return null;
  }
  if (typeof v !== 'string') throw new HttpError(400, 'validation', `${name} must be text`);
  const t = v.trim();
  if (required && !t) throw new HttpError(400, 'validation', `${name} is required`);
  if (t.length > max) throw new HttpError(400, 'validation', `${name} is too long`);
  return t;
}
