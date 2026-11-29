// Free, self-hosted, privacy-friendly CAPTCHA: SHA-256 proof-of-work (no third-party service).
// The browser must find a nonce such that sha256(salt + nonce) has `difficulty` leading zero bits.
import crypto from 'node:crypto';
import { config } from '../config.js';
import { hmac, safeEqual, HttpError } from '../util.js';
import { q } from '../db.js';

const TTL_MS = 10 * 60 * 1000;

export function issueChallenge() {
  const salt = crypto.randomBytes(16).toString('hex');
  const expires = Date.now() + TTL_MS;
  const difficulty = config.powDifficulty;
  const sig = hmac(`pow:${salt}:${expires}:${difficulty}`);
  return { salt, expires, difficulty, sig };
}

function leadingZeroBits(buf) {
  let bits = 0;
  for (const byte of buf) {
    if (byte === 0) { bits += 8; continue; }
    bits += Math.clz32(byte) - 24;
    break;
  }
  return bits;
}

export async function verifyChallenge(p) {
  if (!p || typeof p !== 'object') throw new HttpError(400, 'captcha_required', 'Verification required');
  const { salt, expires, difficulty, sig, nonce } = p;
  if (typeof salt !== 'string' || !/^[0-9a-f]{32}$/.test(salt)) throw new HttpError(400, 'captcha_invalid');
  if (!safeEqual(sig, hmac(`pow:${salt}:${expires}:${difficulty}`))) throw new HttpError(400, 'captcha_invalid');
  if (Number(expires) < Date.now()) throw new HttpError(400, 'captcha_expired');
  if (Number(difficulty) < Math.min(config.powDifficulty, 8)) throw new HttpError(400, 'captcha_invalid');
  const n = String(nonce ?? '');
  if (n.length > 32) throw new HttpError(400, 'captcha_invalid');
  const h = crypto.createHash('sha256').update(salt + n).digest();
  if (leadingZeroBits(h) < Number(difficulty)) throw new HttpError(400, 'captcha_invalid');
  const r = await q('INSERT INTO used_challenges(salt) VALUES ($1) ON CONFLICT DO NOTHING RETURNING salt', [salt]);
  if (!r.rowCount) throw new HttpError(400, 'captcha_reused');
}

export async function cleanupChallenges() {
  await q("DELETE FROM used_challenges WHERE used_at < now() - interval '1 hour'");
}
