(function () {
  'use strict';
  var code = location.pathname.split('/').filter(Boolean)[1] || '';
  var $ = function (id) { return document.getElementById(id); };
  var views = ['formView', 'doneView', 'msgView'];
  function show(id) { views.forEach(function (v) { $(v).hidden = v !== id; }); }
  function msg(icon, title, text) { $('msgIcon').textContent = icon; $('msgTitle').textContent = title; $('msgText').textContent = text || ''; show('msgView'); }
  function uuid() {
    if (crypto.randomUUID) return crypto.randomUUID();
    var b = crypto.getRandomValues(new Uint8Array(16)); return Array.prototype.map.call(b, function (x) { return ('0' + x.toString(16)).slice(-2); }).join('');
  }
  // One idempotency key per page load → double taps / retries never create duplicate alerts
  var idemKey = uuid();
  var challenge = null, solving = null, sending = false;

  async function sha256(str) { return new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(str))); }
  function zeroBits(h) { var n = 0; for (var i = 0; i < h.length; i++) { if (h[i] === 0) { n += 8; continue; } return n + Math.clz32(h[i]) - 24; } return n; }

  async function fetchChallenge() {
    var r = await fetch('/api/public/challenge', { cache: 'no-store' });
    if (!r.ok) throw new Error('challenge');
    return r.json();
  }
  // Free self-hosted anti-spam: small proof-of-work solved in the background while the user chooses.
  async function solve() {
    var c = await fetchChallenge();
    for (var n = 0; n < 50000000; n++) {
      if (zeroBits(await sha256(c.salt + n)) >= c.difficulty) { c.nonce = String(n); return c; }
      if (n % 2000 === 0) await new Promise(function (r) { setTimeout(r, 0); });
    }
    throw new Error('pow');
  }
  function startSolving() { solving = solve().then(function (c) { challenge = c; return c; }); solving.catch(function () {}); }

  function selectedType() { var el = document.querySelector('input[name=type]:checked'); return el ? el.value : ''; }
  function refresh() {
    var t = selectedType();
    $('otherBox').hidden = t !== 'other';
    $('sendBtn').disabled = !t || (t === 'other' && !$('message').value.trim()) || sending;
    $('error').hidden = true;
  }

  async function init() {
    if (!/^[0-9A-Za-z]{22}$/.test(code)) return msg('❓', 'الكود غير صالح', 'تأكد من مسح الملصق الصحيح.');
    if (!window.crypto || !crypto.subtle) return msg('⚠️', 'المتصفح غير مدعوم', 'يرجى فتح الرابط بمتصفح حديث.');
    try {
      var r = await fetch('/api/public/cars/' + code, { cache: 'no-store' });
      if (r.status === 404) return msg('❓', 'الكود غير موجود', 'ربما تم حذف هذا الملصق.');
      if (!r.ok) throw new Error();
      var car = await r.json();
      if (!car.active) return msg('⏸️', 'هذا الكود غير مفعّل حالياً', 'قام صاحب السيارة بإيقاف التنبيهات.');
      var d = [car.brand, car.model, car.color].filter(Boolean).join(' · ');
      if (d) $('carDesc').textContent = d;
      show('formView');
      startSolving();
    } catch (e) {
      msg('📶', 'تعذر الاتصال', 'تحقق من الإنترنت ثم أعد تحميل الصفحة.');
    }
  }

  document.querySelectorAll('input[name=type]').forEach(function (el) { el.addEventListener('change', refresh); });
  $('message').addEventListener('input', function () { $('msgCount').textContent = $('message').value.length; refresh(); });

  $('alertForm').addEventListener('submit', async function (ev) {
    ev.preventDefault();
    if (sending) return;
    var type = selectedType(); if (!type) return;
    sending = true; refresh();
    var btn = $('sendBtn'); btn.classList.add('loading'); btn.textContent = 'جارٍ الإرسال…';
    try {
      var pow = challenge || await solving;
      var res = await fetch('/api/public/cars/' + code + '/alerts', {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ type: type, message: type === 'other' ? $('message').value.trim() : undefined, idempotencyKey: idemKey, pow: pow, website: $('website').value }),
      });
      var data = await res.json().catch(function () { return {}; });
      if (!res.ok) {
        if (String(data.error || '').indexOf('captcha') === 0) { challenge = null; startSolving(); }
        throw new Error(data.message || 'تعذر إرسال التنبيه، حاول مرة أخرى.');
      }
      $('alertRef').textContent = data.ref;
      $('alertTime').textContent = new Date(data.createdAt).toLocaleString('ar', { dateStyle: 'medium', timeStyle: 'short' });
      show('doneView');
    } catch (e) {
      $('error').textContent = e.message && e.message !== 'pow' ? e.message : 'تعذر إرسال التنبيه، حاول مرة أخرى.';
      $('error').hidden = false;
      sending = false; btn.classList.remove('loading'); btn.textContent = 'إرسال التنبيه'; refresh();
    }
  });

  init();
})();
