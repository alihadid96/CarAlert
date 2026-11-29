(function () {
  'use strict';
  var token = location.pathname.split('/').filter(Boolean)[1] || '';
  var $ = function (id) { return document.getElementById(id); };
  $('ackBtn').addEventListener('click', async function () {
    var b = $('ackBtn'); b.disabled = true; b.textContent = 'جارٍ التأكيد…';
    try {
      var r = await fetch('/api/public/ack', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ token: token }) });
      if (!r.ok) throw new Error();
      var d = await r.json();
      $('icon').textContent = '✅';
      $('title').textContent = d.changed ? 'تم تسجيل الاطلاع وإلغاء التصعيد' : 'تم الاطلاع على هذا التنبيه مسبقاً';
      b.hidden = true;
    } catch (e) {
      $('title').textContent = 'الرابط غير صالح أو منتهي';
      b.disabled = false; b.textContent = 'إعادة المحاولة';
    }
  });
})();
