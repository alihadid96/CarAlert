// End-to-end acceptance tests against a real PostgreSQL database.
// Run: DATABASE_URL=postgres://... npm test
// FCM and Telegram are replaced by local fakes; everything else is the real server process.
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import http from 'node:http';
import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import pg from 'pg';

const PORT = 3999;
const BASE = `http://127.0.0.1:${PORT}`;
const DB = process.env.DATABASE_URL || 'postgres://caralert:caralert@localhost:5432/caralert_test';
const outboxFile = path.join(os.tmpdir(), `caralert-fcm-${process.pid}.jsonl`);
let server, tg, tgPort;
const tgSent = [];
let tgUpdates = [];

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const outbox = () => (fs.existsSync(outboxFile) ? fs.readFileSync(outboxFile, 'utf8').trim().split('\n').filter(Boolean).map(JSON.parse) : []);

function startServer() {
  const env = {
    ...process.env, PORT: String(PORT), DATABASE_URL: DB, PUBLIC_BASE_URL: BASE, TRUST_PROXY: 'false',
    JWT_SECRET: 'x'.repeat(40), APP_SECRET: 'y'.repeat(40), POW_DIFFICULTY: '8', SUBMIT_RATE_LIMIT: '200',
    FCM_MOCK: 'true', FCM_MOCK_FILE: outboxFile,
    FIREBASE_API_KEY: 'k', FIREBASE_APP_ID: 'a', FIREBASE_PROJECT_ID: 'p', FIREBASE_SENDER_ID: 's',
    TELEGRAM_BOT_TOKEN: 'TEST', TELEGRAM_BOT_USERNAME: 'CarAlertTestBot', REMINDER_COUNT: '3', REMINDER_INTERVAL_SECONDS: '5', TELEGRAM_API_BASE: `http://127.0.0.1:${tgPort}`,
  };
  server = spawn(process.execPath, ['src/index.js'], { env, stdio: ['ignore', 'pipe', 'pipe'] });
  server.stdout.on('data', (d) => process.env.VERBOSE && process.stdout.write('[srv] ' + d));
  server.stderr.on('data', (d) => process.stderr.write('[srv:err] ' + d));
  return waitHealthy();
}
async function waitHealthy() {
  for (let i = 0; i < 100; i++) {
    try { const r = await fetch(BASE + '/health'); if (r.ok) return; } catch {}
    await sleep(100);
  }
  throw new Error('server did not start');
}
const stopServer = (signal = 'SIGTERM') => new Promise((r) => { server.once('exit', r); server.kill(signal); });

async function api(method, p, body, token) {
  const r = await fetch(BASE + p, { method, headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: 'Bearer ' + token } : {}) }, body: body ? JSON.stringify(body) : undefined });
  const text = await r.text();
  let json; try { json = JSON.parse(text); } catch { json = text; }
  return { status: r.status, body: json };
}
async function solvePow() {
  const c = (await api('GET', '/api/public/challenge')).body;
  for (let n = 0; ; n++) {
    const h = crypto.createHash('sha256').update(c.salt + n).digest();
    let bits = 0; for (const b of h) { if (b === 0) { bits += 8; continue; } bits += Math.clz32(b) - 24; break; }
    if (bits >= c.difficulty) return { ...c, nonce: String(n) };
  }
}
const codeOf = (car) => car.qrUrl.split('/c/')[1];
let ipCounter = 1;
async function submit(car, type, extra = {}) {
  // vary X-Forwarded-For is ignored (TRUST_PROXY=false); dedupe uses ip+type so we vary types / keys
  return api('POST', `/api/public/cars/${codeOf(car)}/alerts`, { type, idempotencyKey: crypto.randomUUID(), pow: await solvePow(), ...extra });
}

let token, custA, custB, carA, carB, carC;
const tgFrom = (chat, text, id) => ({ update_id: id, message: { chat: { id: chat }, from: { first_name: 'Cust' + chat }, text } });
const waitFor = async (fn, ms = 4000) => { for (let i = 0; i < ms / 50; i++) { const v = await fn(); if (v) return v; await sleep(50); } return null; };

before(async () => {
  // fresh database
  const admin = new pg.Client({ connectionString: DB.replace(/\/[^/]+$/, '/postgres') });
  await admin.connect();
  const dbName = DB.split('/').pop();
  await admin.query(`DROP DATABASE IF EXISTS ${dbName}`);
  await admin.query(`CREATE DATABASE ${dbName}`);
  await admin.end();
  // fake Telegram Bot API
  tg = http.createServer((req, res) => {
    let b = ''; req.on('data', (d) => (b += d)); req.on('end', async () => {
      const method = req.url.split('/').pop();
      const body = b ? JSON.parse(b) : {};
      let result = true;
      if (method === 'getMe') result = { id: 1, username: 'CarAlertTestBot' };
      if (method === 'sendMessage') { tgSent.push(body); result = { message_id: tgSent.length }; }
      if (method === 'getUpdates') {
        const deadline = Date.now() + 1000;
        while (!tgUpdates.length && Date.now() < deadline) await sleep(50);
        result = tgUpdates.filter((u) => u.update_id >= (body.offset || 0)); tgUpdates = [];
      }
      res.end(JSON.stringify({ ok: true, result }));
    });
  });
  await new Promise((r) => tg.listen(0, '127.0.0.1', r));
  tgPort = tg.address().port;
  fs.rmSync(outboxFile, { force: true });
  await startServer();
});
after(async () => { await stopServer(); tg.close(); });

test('single admin registers; second registration is closed', async () => {
  const r = await api('POST', '/api/auth/register', { name: 'Ali', email: 'ali@example.com', password: 'secret123', phone: '+963944000999' });
  assert.equal(r.status, 201); token = r.body.token;
  const r2 = await api('POST', '/api/auth/register', { name: 'X', email: 'x@example.com', password: 'secret123' });
  assert.equal(r2.status, 403); assert.equal(r2.body.error, 'registration_closed');
  assert.equal((await api('POST', '/api/devices', { fcmToken: 'admin-token-'.padEnd(40, 'x') }, token)).status, 200);
  await api('PATCH', '/api/settings', { escalationSeconds: 15 }, token);
});

test('admin creates customers and cars; car requires a customer', async () => {
  custA = (await api('POST', '/api/customers', { name: 'أحمد', phone: '+963944000111' }, token)).body;
  custB = (await api('POST', '/api/customers', { name: 'سامر', phone: '+963944000222' }, token)).body;
  assert.match(custA.linkUrl, /^https:\/\/t\.me\/CarAlertTestBot\?start=[0-9A-Za-z]{24}$/);
  assert.equal((await api('POST', '/api/cars', { name: 'x' }, token)).status, 400);
  carA = (await api('POST', '/api/cars', { customerId: custA.id, name: 'سيارة أحمد', brand: 'Kia', model: 'Rio', color: 'أبيض', plate: '123456' }, token)).body;
  carB = (await api('POST', '/api/cars', { customerId: custA.id, name: 'سيارة أحمد 2', brand: 'Hyundai', model: 'Accent', color: 'رمادي' }, token)).body;
  carC = (await api('POST', '/api/cars', { customerId: custB.id, name: 'سيارة سامر', brand: 'Toyota' }, token)).body;
  assert.ok(carA.qrUrl.match(/\/c\/[0-9A-Za-z]{22}$/)); assert.equal(carA.customerName, 'أحمد');
  const onlyA = (await api('GET', '/api/cars?customerId=' + custA.id, null, token)).body;
  assert.equal(onlyA.length, 2);
});

test('customer links Telegram once with the one-time link; link cannot be reused or hijacked', async () => {
  const code = custA.linkUrl.split('start=')[1];
  tgUpdates.push(tgFrom(1001, '/start ' + code, 1));
  const linked = await waitFor(async () => (await api('GET', '/api/customers/' + custA.id, null, token)).body.telegramLinked);
  assert.ok(linked);
  const c = (await api('GET', '/api/customers/' + custA.id, null, token)).body;
  assert.equal(c.linkUrl, null); assert.equal(c.telegramName, 'Cust1001');
  assert.ok(await waitFor(() => tgSent.find((m) => String(m.chat_id) === '1001' && /تم تفعيل/.test(m.text))));
  // a stranger tries the same code
  tgUpdates.push(tgFrom(6666, '/start ' + code, 2));
  assert.ok(await waitFor(() => tgSent.find((m) => String(m.chat_id) === '6666' && /غير صالح/.test(m.text))));
  assert.equal((await api('GET', '/api/customers/' + custA.id, null, token)).body.telegramName, 'Cust1001');
  // test message to customer
  assert.equal((await api('POST', `/api/customers/${custA.id}/test`, null, token)).status, 200);
  assert.equal((await api('POST', `/api/customers/${custB.id}/test`, null, token)).status, 400);
});

test('1. QR code generated (PNG) and never contains phone numbers', async () => {
  const r = await fetch(`${BASE}/api/cars/${carA.id}/qr.png?size=512`, { headers: { Authorization: 'Bearer ' + token } });
  assert.equal(r.status, 200); assert.equal(r.headers.get('content-type'), 'image/png');
  assert.ok(!carA.qrUrl.includes('963'));
  assert.equal((await fetch(`${BASE}/api/cars/${carA.id}/qr.png`)).status, 401);
});

test('2. scanning opens the public page and counts the scan', async () => {
  const r = await fetch(BASE + '/c/' + codeOf(carA));
  assert.equal(r.status, 200); assert.match(await r.text(), /كيف يمكنني مساعدتك/);
  await fetch(BASE + '/c/' + codeOf(carA));
  assert.equal((await api('GET', '/api/cars/' + carA.id, null, token)).body.scanCount, 1);
});

test('3+4. every alert type reaches the CUSTOMER on Telegram immediately (no app needed)', async () => {
  for (const type of ['double_parked', 'window_open', 'door_open', 'hit']) {
    const t0 = Date.now(); const before = tgSent.length;
    const r = await submit(carA, type);
    assert.equal(r.status, 201, JSON.stringify(r.body));
    const msg = await waitFor(() => tgSent.slice(before).find((m) => String(m.chat_id) === '1001' && m.text.includes(r.body.ref)));
    assert.ok(msg, 'telegram for ' + type); assert.ok(Date.now() - t0 < 3000);
    assert.match(msg.reply_markup.inline_keyboard[0][0].callback_data, /^ack:/);
  }
  assert.equal((await submit(carA, 'other')).status, 400);
  assert.equal((await submit(carA, 'other', { message: 'الأضواء مشتعلة' })).status, 201);
  // linked customer + adminCopyAll=false → admin not disturbed
  assert.ok(!outbox().some((m) => m.data.kind === 'alert'));
});

test('unlinked customer → admin is pushed immediately with the customer phone', async () => {
  const r = await submit(carC, 'hit');
  const push = await waitFor(() => outbox().find((m) => m.data.kind === 'alert' && m.data.ref === r.body.ref));
  assert.ok(push); assert.equal(push.data.customerPhone, '+963944000222'); assert.equal(push.data.customerLinked, '0');
});

test('duplicate submissions are prevented', async () => {
  const key = crypto.randomUUID();
  const body = { type: 'hit', idempotencyKey: key, pow: await solvePow() };
  const a = await api('POST', `/api/public/cars/${codeOf(carB)}/alerts`, body);
  const b = await api('POST', `/api/public/cars/${codeOf(carB)}/alerts`, body);
  assert.equal(a.status, 201); assert.equal(b.body.duplicate, true); assert.equal(a.body.ref, b.body.ref);
  assert.equal((await submit(carB, 'hit')).body.duplicate, true);
  const pow = await solvePow();
  await api('POST', `/api/public/cars/${codeOf(carB)}/alerts`, { type: 'door_open', idempotencyKey: crypto.randomUUID(), pow });
  const reuse = await api('POST', `/api/public/cars/${codeOf(carB)}/alerts`, { type: 'window_open', idempotencyKey: crypto.randomUUID(), pow });
  assert.equal(reuse.body.error, 'captcha_reused');
  assert.equal((await api('POST', `/api/public/cars/${codeOf(carB)}/alerts`, { type: 'window_open', idempotencyKey: crypto.randomUUID() })).status, 400);
});

let pendingAlertIds;
test('5. acknowledgement within the window cancels escalation (customer Telegram button, admin app, link)', async () => {
  const list = (await api('GET', '/api/alerts?carId=' + carA.id, null, token)).body;
  const [a1, a2, a3] = list;
  // a stranger's chat cannot acknowledge
  tgUpdates.push({ update_id: 10, callback_query: { id: 'x', data: 'ack:' + a1.id, message: { chat: { id: 6666 }, message_id: 1 } } });
  await sleep(700);
  assert.equal((await api('GET', '/api/alerts/' + a1.id, null, token)).body.acknowledgedAt, null);
  // customer presses the Telegram button
  tgUpdates.push({ update_id: 11, callback_query: { id: 'cb', data: 'ack:' + a1.id, message: { chat: { id: 1001 }, message_id: 1 } } });
  // admin acknowledges in the app
  assert.equal((await api('POST', `/api/alerts/${a2.id}/ack`, {}, token)).body.alert.escalationState, 'cancelled');
  // secure link
  const linkToken = a3.id + '.' + crypto.createHmac('sha256', 'y'.repeat(40)).update('ack:' + a3.id).digest('base64url');
  assert.equal((await api('POST', '/api/public/ack', { token: linkToken })).body.changed, true);
  assert.equal((await api('POST', '/api/public/ack', { token: a3.id + '.forged' })).status, 404);
  await sleep(1200);
  const after = (await api('GET', '/api/alerts?carId=' + carA.id, null, token)).body;
  const x1 = after.find((x) => x.id === a1.id);
  assert.equal(x1.ackVia, 'customer_telegram');
  for (const id of [a1.id, a2.id, a3.id]) {
    const a = after.find((x) => x.id === id);
    assert.ok(a.acknowledgedAt, 'acked ' + id); assert.equal(a.escalationState, 'cancelled');
  }
  pendingAlertIds = after.filter((a) => !a.acknowledgedAt).map((a) => a.id);
  assert.ok(pendingAlertIds.length >= 1);
});

test('6. no acknowledgement → escalation: urgent Telegram to customer + alarm to admin with phone', { timeout: 40000 }, async () => {
  const id = pendingAlertIds[0];
  let a;
  for (let i = 0; i < 300; i++) { a = (await api('GET', '/api/alerts/' + id, null, token)).body; if (a.escalatedAt) break; await sleep(100); }
  assert.ok(a.escalatedAt);
  const secs = (new Date(a.escalatedAt) - new Date(a.createdAt)) / 1000;
  assert.ok(secs >= 15 && secs < 20, 'escalated after ' + secs + 's');
  assert.ok(tgSent.some((m) => String(m.chat_id) === '1001' && /عاجل/.test(m.text) && m.text.includes(a.ref)));
  const alarm = outbox().find((m) => m.data.kind === 'escalation' && m.data.alertId === id);
  assert.ok(alarm); assert.equal(alarm.data.customerPhone, '+963944000111');
});

test('6b. urgent reminders repeat (3 total, every interval) and the admin is alarmed only once', { timeout: 40000 }, async () => {
  const id = pendingAlertIds[0];
  let a;
  for (let i = 0; i < 300; i++) { a = (await api('GET', '/api/alerts/' + id, null, token)).body; if (a.escalationState === 'done') break; await sleep(100); }
  assert.equal(a.escalationState, 'done'); assert.equal(a.escalationCount, 3);
  const urgent = tgSent.filter((m) => String(m.chat_id) === '1001' && /عاجل/.test(m.text) && m.text.includes(a.ref));
  assert.equal(urgent.length, 3); assert.match(urgent[2].text, /\(3\/3\)/);
  assert.equal(outbox().filter((m) => m.data.kind === 'escalation' && m.data.alertId === id).length, 1);
});

test('6c. acknowledging after the first reminder stops further reminders', { timeout: 40000 }, async () => {
  const r = await submit(carB, 'double_parked', {});
  assert.equal(r.status, 201);
  const a0 = (await api('GET', '/api/alerts?carId=' + carB.id, null, token)).body.find((x) => x.ref === r.body.ref);
  let a;
  for (let i = 0; i < 300; i++) { a = (await api('GET', '/api/alerts/' + a0.id, null, token)).body; if (a.escalatedAt) break; await sleep(100); }
  await api('POST', `/api/alerts/${a0.id}/ack`, {}, token);
  await sleep(7000);
  a = (await api('GET', '/api/alerts/' + a0.id, null, token)).body;
  assert.equal(a.escalationState, 'cancelled'); assert.equal(a.escalationCount, 1);
  assert.equal(tgSent.filter((m) => /عاجل/.test(m.text) && m.text.includes(a.ref)).length, 1);
});

test('7. restarting the backend does not lose pending alerts', { timeout: 60000 }, async () => {
  const r = await submit(carB, 'window_open');
  assert.equal(r.status, 201);
  await stopServer('SIGKILL');
  await sleep(2000);
  await startServer();
  const a0 = (await api('GET', '/api/alerts?carId=' + carB.id, null, token)).body.find((x) => x.ref === r.body.ref);
  assert.ok(a0, 'alert persisted');
  let a;
  for (let i = 0; i < 300; i++) { a = (await api('GET', '/api/alerts/' + a0.id, null, token)).body; if (a.escalatedAt) break; await sleep(100); }
  assert.ok(a.notifyResult?.customerTelegram?.ok, 'initial telegram sent ' + JSON.stringify(a.notifyResult));
  assert.ok(a.escalatedAt, 'escalation survived restart');
});

test('8. multiple cars and customers have separate histories and stats', async () => {
  const A = (await api('GET', '/api/alerts?carId=' + carA.id, null, token)).body;
  const B = (await api('GET', '/api/alerts?carId=' + carB.id, null, token)).body;
  const byCust = (await api('GET', '/api/alerts?customerId=' + custB.id, null, token)).body;
  assert.ok(A.every((x) => x.carId === carA.id) && B.every((x) => x.carId === carB.id));
  assert.ok(byCust.length >= 1 && byCust.every((x) => x.customerId === custB.id));
  const s = (await api('GET', '/api/stats', null, token)).body;
  assert.equal(s.byCar.length, 3); assert.equal(s.customers, 2); assert.equal(s.customersLinked, 1);
});

test('10. visitor cannot discover any phone number or identity', async () => {
  const page = await (await fetch(BASE + '/c/' + codeOf(carA))).text();
  const pub = await (await fetch(BASE + '/api/public/cars/' + codeOf(carA))).text();
  const sub = JSON.stringify((await submit(carA, 'door_open')).body);
  for (const s of [page, pub, sub]) {
    for (const secret of ['963944000111', '963944000999', 'ali@example.com', 'أحمد', '123456', 't.me']) assert.ok(!s.includes(secret), 'leaked ' + secret);
  }
  assert.deepEqual(Object.keys(JSON.parse(pub)).sort(), ['active', 'brand', 'color', 'model']);
});

test('customer /stop unlinks; new link re-activates; deactivate & regenerate QR', async () => {
  tgUpdates.push(tgFrom(1001, '/stop', 20));
  assert.ok(await waitFor(async () => !(await api('GET', '/api/customers/' + custA.id, null, token)).body.telegramLinked));
  const nl = (await api('POST', `/api/customers/${custA.id}/telegram-link`, null, token)).body;
  tgUpdates.push(tgFrom(1002, '/start ' + nl.linkUrl.split('start=')[1], 21));
  assert.ok(await waitFor(async () => (await api('GET', '/api/customers/' + custA.id, null, token)).body.telegramLinked));

  await api('PATCH', '/api/cars/' + carB.id, { active: false }, token);
  assert.equal((await submit(carB, 'hit', {})).status, 410);
  await api('PATCH', '/api/cars/' + carB.id, { active: true }, token);
  const oldCode = codeOf(carB);
  const nb = (await api('POST', `/api/cars/${carB.id}/regenerate-qr`, null, token)).body;
  assert.notEqual(codeOf(nb), oldCode);
  assert.equal((await fetch(BASE + '/api/public/cars/' + oldCode)).status, 404);
});

test('deleting a customer removes their cars and stops their QR codes', async () => {
  assert.equal((await api('DELETE', '/api/customers/' + custB.id, null, token)).status, 200);
  assert.equal((await fetch(BASE + '/api/public/cars/' + codeOf(carC))).status, 404);
});
