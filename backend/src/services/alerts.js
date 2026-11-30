// Alert lifecycle: create → notify (job) → wait N seconds → escalate (job) unless acknowledged.
// Both jobs live in PostgreSQL rows, so nothing is lost if the backend restarts.
import { q, tx } from '../db.js';
import { config } from '../config.js';
import { newAlertRef, sha256, hmac, safeEqual, alertText, HttpError } from '../util.js';
import { pushToUser } from './fcm.js';
import { sendTelegram } from './telegram.js';

const esc = (s) => String(s ?? '').replace(/[&<>]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;' }[c]));
const fmtTime = (d) => new Date(d).toLocaleString('ar-SY', { timeZone: process.env.TZ || 'Asia/Damascus', hour: '2-digit', minute: '2-digit', day: '2-digit', month: '2-digit' });

/** Create an alert from a public submission. Returns { alert, duplicate }. */
export async function createAlert({ car, type, message, idempotencyKey, ipHash }) {
  return tx(async (c) => {
    // 1) Same idempotency key (double tap / retry) → same alert
    const same = await c.query('SELECT * FROM alerts WHERE car_id=$1 AND idempotency_key=$2', [car.id, idempotencyKey]);
    if (same.rowCount) return { alert: same.rows[0], duplicate: true };
    // 2) Same visitor, same car, same type within 2 minutes → treat as duplicate
    const recent = await c.query(
      `SELECT * FROM alerts WHERE car_id=$1 AND ip_hash=$2 AND type=$3 AND created_at > now() - interval '2 minutes'
       ORDER BY created_at DESC LIMIT 1`, [car.id, ipHash, type]);
    if (recent.rowCount) return { alert: recent.rows[0], duplicate: true };
    // 3) Abuse cap per car
    const hour = await c.query("SELECT count(*)::int n FROM alerts WHERE car_id=$1 AND created_at > now() - interval '1 hour'", [car.id]);
    if (hour.rows[0].n >= 15) throw new HttpError(429, 'too_many_alerts', 'Too many alerts for this car, try later');

    const s = await c.query('SELECT escalation_seconds FROM notification_settings WHERE user_id=$1', [car.user_id]);
    const seconds = s.rows[0]?.escalation_seconds || config.escalationDefaultSeconds;
    const ins = await c.query(
      `INSERT INTO alerts (ref, car_id, customer_id, user_id, type, message, idempotency_key, ip_hash, ack_token_hash, escalate_at)
       VALUES ($1,$2,$3,$4,$5,$6,$7,$8,'-', now() + make_interval(secs => $9)) RETURNING *`,
      [newAlertRef(), car.id, car.customer_id, car.user_id, type, message, idempotencyKey, ipHash, seconds]);
    const alert = ins.rows[0];
    await c.query('UPDATE alerts SET ack_token_hash=$2 WHERE id=$1', [alert.id, sha256(ackToken(alert.id))]);
    return { alert, duplicate: false };
  });
}

/** Acknowledge. Cancels a pending escalation and tells devices to stop ringing. Returns true if newly acked. */
export async function acknowledge(alertId, via) {
  const r = await q(
    `UPDATE alerts SET acknowledged_at = now(), ack_via = $2,
       escalation_state = CASE WHEN escalation_state = 'scheduled' THEN 'cancelled' ELSE escalation_state END
     WHERE id = $1 AND acknowledged_at IS NULL RETURNING id, user_id`, [alertId, via]);
  if (!r.rowCount) return false;
  console.log(`[alert] ${alertId} acknowledged via ${via}`);
  const { user_id } = r.rows[0];
  // Stop any alarm on the admin's phone
  pushToUser(user_id, 'owner', { kind: 'dismiss', alertId }).catch(() => {});
  return true;
}

/** Secret per-alert token for the acknowledgement link (only ever sent to the owner). */
export const ackToken = (alertId) => hmac('ack:' + alertId);

export async function acknowledgeByToken(alertId, token) {
  const r = await q('SELECT ack_token_hash FROM alerts WHERE id=$1', [alertId]);
  if (!r.rowCount || !safeEqual(r.rows[0].ack_token_hash, sha256(String(token || '')))) throw new HttpError(404, 'not_found', 'Invalid link');
  return acknowledge(alertId, 'link');
}

/** Telegram button: accepted only from the alert's customer chat or the admin's chat. */
export async function acknowledgeFromTelegram(alertId, chatId) {
  const r = await q(
    `SELECT CASE WHEN cu.telegram_chat_id = $2 THEN 'customer_telegram' ELSE 'admin_telegram' END via
     FROM alerts a JOIN customers cu ON cu.id = a.customer_id JOIN notification_settings s ON s.user_id = a.user_id
     WHERE a.id=$1 AND (cu.telegram_chat_id=$2 OR s.telegram_chat_id=$2)`, [alertId, chatId]);
  if (!r.rowCount) return false;
  return acknowledge(alertId, r.rows[0].via);
}

async function loadContext(alert) {
  const { rows } = await q(
    `SELECT c.name car_name, c.brand, c.model, c.color,
            cu.name customer_name, cu.phone customer_phone, cu.telegram_chat_id customer_chat,
            s.*
     FROM cars c JOIN customers cu ON cu.id=c.customer_id LEFT JOIN notification_settings s ON s.user_id=c.user_id
     WHERE c.id=$1`, [alert.car_id]);
  return rows[0];
}

export const ackUrl = (alertId) => `${config.publicBaseUrl}/ack/${alertId}.${ackToken(alertId)}`;
const carLabel = (ctx) => [ctx.car_name, ctx.brand, ctx.model, ctx.color].filter(Boolean).join(' · ');
const adminData = (kind, alert, ctx) => ({
  kind, alertId: alert.id, ref: alert.ref, type: alert.type, message: alert.message || '',
  carName: ctx.car_name, customerName: ctx.customer_name, customerPhone: ctx.customer_phone || '',
  customerLinked: ctx.customer_chat ? '1' : '0', createdAt: new Date(alert.created_at).toISOString(),
});

/** Job 1: immediately – Telegram to the customer (free); admin copy when configured or when the customer can't be reached. */
async function runNotify(alert) {
  const ctx = await loadContext(alert);
  const result = {};
  const secs = Math.round((new Date(alert.escalate_at) - new Date(alert.created_at)) / 1000);
  if (ctx.customer_chat) {
    const text = `🔔 <b>تنبيه بخصوص سيارتك</b>\n🚗 ${esc(carLabel(ctx))}\n\n${esc(alertText(alert.type))}` +
      (alert.message ? `\n📝 ${esc(alert.message)}` : '') +
      `\n\n🕒 ${fmtTime(alert.created_at)}  ·  🆔 ${alert.ref}\nاضغط «تم الاطلاع» عند قراءة الرسالة.`;
    result.customerTelegram = await sendTelegram(ctx.customer_chat, text, alert.id);
  } else {
    result.customerTelegram = { ok: false, reason: 'customer_not_linked' };
  }
  const customerReached = result.customerTelegram.ok;
  // Admin gets a copy if he asked for every alert, or immediately if the customer could not be reached.
  if (ctx.push_enabled !== false && (ctx.admin_copy_all || !customerReached)) {
    result.adminPush = await pushToUser(alert.user_id, 'owner', adminData('alert', alert, ctx)).catch((e) => ({ ok: false, reason: e.message }));
  }
  if (ctx.telegram_enabled && ctx.telegram_chat_id && (ctx.admin_copy_all || !customerReached)) {
    result.adminTelegram = await sendTelegram(ctx.telegram_chat_id,
      `📋 نسخة للمدير – ${esc(ctx.customer_name)}${customerReached ? '' : ' ⚠️ (لم يصل للزبون)'}\n🚗 ${esc(carLabel(ctx))}\n${esc(alertText(alert.type))}` +
      (alert.message ? `\n📝 ${esc(alert.message)}` : '') + (ctx.customer_phone ? `\n📞 ${esc(ctx.customer_phone)}` : '') + `\n🆔 ${alert.ref}`, alert.id);
  }
  result.escalationSeconds = secs;
  return result;
}

/** Job 2: not acknowledged in time – urgent Telegram reminder to the customer + alarm to the admin (so he can phone the customer). */
async function runEscalation(alert) {
  const ctx = await loadContext(alert);
  const result = {};
  const round = alert.escalation_count + 1, total = config.reminderCount;
  if (ctx.customer_chat) {
    result.customerTelegram = await sendTelegram(ctx.customer_chat,
      `🚨🚨 <b>تنبيه عاجل – لم تطّلع عليه بعد!</b>${total > 1 ? ` (${round}/${total})` : ''}\n🚗 ${esc(carLabel(ctx))}\n${esc(alertText(alert.type))}` +
      (alert.message ? `\n📝 ${esc(alert.message)}` : '') + `\n🆔 ${alert.ref}\n\nاضغط «تم الاطلاع» لإيقاف التذكير.`, alert.id);
  }
  if (round > 1) return result;   // the admin is alerted once (first round only)
  if (ctx.push_enabled !== false && ctx.admin_on_escalation) {
    result.adminAlarm = await pushToUser(alert.user_id, 'owner', adminData('escalation', alert, ctx)).catch((e) => ({ ok: false, reason: e.message }));
  }
  if (ctx.telegram_enabled && ctx.telegram_chat_id && ctx.admin_on_escalation) {
    result.adminTelegram = await sendTelegram(ctx.telegram_chat_id,
      `🚨 الزبون ${esc(ctx.customer_name)} لم يطّلع على التنبيه\n🚗 ${esc(carLabel(ctx))}\n${esc(alertText(alert.type))}` +
      (ctx.customer_phone ? `\n📞 اتصل به: ${esc(ctx.customer_phone)}` : '') + `\n🆔 ${alert.ref}`, alert.id);
  }
  return result;
}

// ---------------- worker ----------------
let timer = null;
let running = false;

async function tick() {
  if (running) return;
  running = true;
  try {
    // Recover jobs interrupted by a crash/restart
    await q(`UPDATE alerts SET notify_state='queued' WHERE notify_state='sending' AND created_at < now() - interval '30 seconds'`);
    await q(`UPDATE alerts SET escalation_state='scheduled' WHERE escalation_state='running' AND acknowledged_at IS NULL AND escalate_at < now() - interval '60 seconds'`);

    const notify = await q(
      `UPDATE alerts SET notify_state='sending' WHERE id IN (
         SELECT id FROM alerts WHERE notify_state='queued' ORDER BY created_at LIMIT 20 FOR UPDATE SKIP LOCKED)
       RETURNING *`);
    for (const a of notify.rows) {
      const res = await runNotify(a).catch((e) => ({ error: e.message }));
      await q(`UPDATE alerts SET notify_state='done', notify_result=$2 WHERE id=$1`, [a.id, res]);
      console.log(`[alert] ${a.ref} notified: ${JSON.stringify(res)}`);
    }

    const due = await q(
      `UPDATE alerts SET escalation_state='running' WHERE id IN (
         SELECT id FROM alerts WHERE escalation_state='scheduled' AND acknowledged_at IS NULL AND escalate_at <= now()
         ORDER BY escalate_at LIMIT 20 FOR UPDATE SKIP LOCKED)
       RETURNING *`);
    for (const a of due.rows) {
      const res = await runEscalation(a).catch((e) => ({ error: e.message }));
      // Schedule the next reminder unless this was the last one or the alert was acknowledged meanwhile
      await q(`UPDATE alerts SET
                 escalation_count = escalation_count + 1,
                 escalated_at = COALESCE(escalated_at, now()),
                 escalation_result = CASE WHEN escalation_count = 0 THEN COALESCE(escalation_result,'{}'::jsonb) || $2::jsonb
                                          ELSE COALESCE(escalation_result,'{}'::jsonb) || jsonb_build_object('reminder' || (escalation_count + 1), $2::jsonb) END,
                 escalation_state = CASE WHEN acknowledged_at IS NULL AND escalation_count + 1 < $3 THEN 'scheduled' ELSE 'done' END,
                 escalate_at = CASE WHEN acknowledged_at IS NULL AND escalation_count + 1 < $3 THEN now() + make_interval(secs => $4) ELSE escalate_at END
               WHERE id=$1`, [a.id, JSON.stringify(res), config.reminderCount, config.reminderIntervalSeconds]);
      console.log(`[alert] ${a.ref} ESCALATED: ${JSON.stringify(res)}`);
    }
  } catch (e) {
    console.error('[worker]', e.message);
  } finally {
    running = false;
  }
}

export function kickWorker() { setImmediate(tick); }
/** On startup, anything left "in progress" by a crashed process is re-queued immediately. */
export async function recoverInterrupted() {
  const n = await q(`UPDATE alerts SET notify_state='queued' WHERE notify_state='sending'`);
  const e = await q(`UPDATE alerts SET escalation_state='scheduled' WHERE escalation_state='running' AND acknowledged_at IS NULL`);
  if (n.rowCount || e.rowCount) console.log(`[worker] recovered ${n.rowCount} notifications, ${e.rowCount} escalations`);
}
export async function startWorker() { await recoverInterrupted().catch((err) => console.error('[worker] recover', err.message)); if (!timer) timer = setInterval(tick, 1000); tick(); }
export function stopWorker() { clearInterval(timer); timer = null; }
