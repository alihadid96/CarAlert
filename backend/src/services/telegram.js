// Official Telegram Bot API (free). Uses long polling, so no webhook / extra domain is needed.
import { config } from '../config.js';
import { q } from '../db.js';

const enabled = () => !!config.telegram.botToken;
export const telegramAvailable = enabled;

async function api(method, body, timeoutMs = 15000) {
  const res = await fetch(`${config.telegram.apiBase}/bot${config.telegram.botToken}/${method}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body || {}),
    signal: AbortSignal.timeout(timeoutMs),
  });
  const json = await res.json().catch(() => ({ ok: false, description: `http_${res.status}` }));
  if (!json.ok) throw new Error(json.description || 'telegram_error');
  return json.result;
}

export async function sendTelegram(chatId, text, ackAlertId) {
  if (!enabled()) return { ok: false, reason: 'telegram_not_configured' };
  if (!chatId) return { ok: false, reason: 'not_linked' };
  try {
    const body = { chat_id: chatId, text, parse_mode: 'HTML', disable_web_page_preview: true };
    if (ackAlertId) body.reply_markup = { inline_keyboard: [[{ text: '✅ تم الاطلاع على التنبيه', callback_data: `ack:${ackAlertId}` }]] };
    const m = await api('sendMessage', body);
    return { ok: true, messageId: m.message_id };
  } catch (e) {
    return { ok: false, reason: e.message };
  }
}

let stopped = false;
export function stopTelegram() { stopped = true; }

/**
 * Long-poll getUpdates. Handles:
 *  - "/start <code>" → links the admin or a customer (one-time code)
 *  - "/stop", "/status" for customers
 *  - callback "ack:<alertId>" → acknowledges the alert (only from the customer's or admin's chat)
 */
export async function startTelegramPolling(onAck) {
  if (!enabled()) { console.warn('[telegram] not configured – disabled'); return; }
  try {
    const me = await api('getMe');
    if (!config.telegram.botUsername) config.telegram.botUsername = me.username;
    await api('deleteWebhook', {}).catch(() => {});
    console.log('[telegram] polling as @' + me.username);
  } catch (e) {
    console.error('[telegram] cannot reach bot API:', e.message);
  }
  stopped = false;
  (async function loop() {
    let offset = Number((await q("SELECT value FROM kv WHERE key='tg_offset'")).rows[0]?.value || 0);
    while (!stopped) {
      try {
        const updates = await api('getUpdates', { offset, timeout: 25, allowed_updates: ['message', 'callback_query'] }, 35000);
        for (const u of updates) {
          offset = u.update_id + 1;
          await handleUpdate(u, onAck).catch((e) => console.error('[telegram] update error', e.message));
        }
        if (updates.length) await q("INSERT INTO kv(key,value) VALUES('tg_offset',$1) ON CONFLICT (key) DO UPDATE SET value=$1", [String(offset)]);
      } catch (e) {
        if (!stopped) { console.error('[telegram] poll error:', e.message); await new Promise((r) => setTimeout(r, 5000)); }
      }
    }
  })();
}

const BOT_HELP = 'مرحباً! هذا بوت CarAlert لتنبيهات السيارات.\n/status – حالة الربط\n/stop – إيقاف التنبيهات';

async function reply(chatId, text) { await api('sendMessage', { chat_id: chatId, text, parse_mode: 'HTML' }); }

async function handleUpdate(u, onAck) {
  if (u.message?.text) {
    const chatId = u.message.chat.id;
    const from = [u.message.from?.first_name, u.message.from?.last_name].filter(Boolean).join(' ') || u.message.from?.username || '';
    const text = u.message.text.trim();

    const m = text.match(/^\/start(?:\s+([A-Za-z0-9_-]{8,64}))?$/);
    if (m && m[1]) {
      // 1) Admin linking his own Telegram (one-time code from the admin app)
      const admin = await q('DELETE FROM telegram_links WHERE code=$1 AND expires_at > now() RETURNING user_id', [m[1]]);
      if (admin.rowCount) {
        await q('UPDATE notification_settings SET telegram_chat_id=$2, telegram_enabled=true WHERE user_id=$1', [admin.rows[0].user_id, chatId]);
        return reply(chatId, '✅ تم ربط تيليجرام بحساب المدير. ستصلك نسخ التنبيهات هنا.');
      }
      // 2) Customer linking (one-time code shared by the admin; cleared after use so it can't be reused)
      const c = await q(`UPDATE customers SET telegram_chat_id=$2, telegram_name=$3, linked_at=now(), link_code=NULL
                         WHERE link_code=$1 RETURNING id, name`, [m[1], chatId, from.slice(0, 80)]);
      if (c.rowCount) {
        const cars = (await q('SELECT name, brand, model, color FROM cars WHERE customer_id=$1 ORDER BY created_at', [c.rows[0].id])).rows;
        const list = cars.length ? cars.map((x) => `🚗 ${esc([x.name, x.brand, x.model, x.color].filter(Boolean).join(' · '))}`).join('\n') : '';
        return reply(chatId, `✅ أهلاً ${esc(c.rows[0].name)}! تم تفعيل تنبيهات CarAlert.\nعندما يمسح أحدهم الملصق على سيارتك ستصلك رسالة هنا فوراً، اضغط «تم الاطلاع» عند قراءتها.\n${list}\n\n🔔 <b>مهم:</b> ضع نغمة قوية مميزة لهذه المحادثة حتى تنتبه للتنبيه فوراً:\nاضغط على اسم البوت في الأعلى ← الإشعارات ← النغمة (Sound) ← اختر نغمة عالية.\n\n⚠️ لا تكتم هذه المحادثة ولا تحذفها ولا توقف البوت.`);
      }
      return reply(chatId, '❌ رابط التفعيل غير صالح أو استُخدم من قبل. اطلب رابطاً جديداً من مقدم الخدمة.');
    }
    if (/^\/stop\b/.test(text)) {
      const r = await q('UPDATE customers SET telegram_chat_id=NULL, linked_at=NULL WHERE telegram_chat_id=$1 RETURNING id', [chatId]);
      return reply(chatId, r.rowCount ? '⏸️ تم إيقاف التنبيهات. لإعادة التفعيل اطلب رابطاً جديداً من مقدم الخدمة.' : 'هذه المحادثة غير مربوطة بأي سيارة.');
    }
    if (/^\/status\b/.test(text)) {
      const r = await q(`SELECT cu.name, count(c.id)::int n FROM customers cu LEFT JOIN cars c ON c.customer_id=cu.id
                         WHERE cu.telegram_chat_id=$1 GROUP BY cu.id`, [chatId]);
      return reply(chatId, r.rowCount ? `✅ مربوط باسم ${esc(r.rows[0].name)} – عدد السيارات: ${r.rows[0].n}` : 'هذه المحادثة غير مربوطة. افتح رابط التفعيل الذي أرسله لك مقدم الخدمة.');
    }
    return reply(chatId, BOT_HELP);
  } else if (u.callback_query) {
    const cq = u.callback_query;
    const m = String(cq.data || '').match(/^ack:([0-9a-f-]{36})$/);
    let answer = '';
    if (m) {
      const chatId = cq.message?.chat?.id;
      const ok = await onAck(m[1], chatId);
      answer = ok ? '✅ شكراً، تم تسجيل الاطلاع' : 'تم الاطلاع مسبقاً';
      if (cq.message) {
        await api('editMessageReplyMarkup', { chat_id: chatId, message_id: cq.message.message_id, reply_markup: { inline_keyboard: [] } }).catch(() => {});
      }
    }
    await api('answerCallbackQuery', { callback_query_id: cq.id, text: answer }).catch(() => {});
  }
}

const esc = (s) => String(s ?? '').replace(/[&<>]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;' }[c]));
