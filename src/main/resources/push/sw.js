/* No fetch handler: school pages and authentication are never cached. */
self.addEventListener('push', event => {
  let data = {};
  try { data = event.data?.json() || {}; } catch (_) { /* Safe generic notice. */ }
  event.waitUntil(self.registration.showNotification(data.title || '学校情報ライブラリ', {
    body: data.body || '登録した学校の公開情報が更新されました。',
    tag: data.tag || 'school-update', icon: '/push/icon.svg',
    data: { url: typeof data.url === 'string' && /^\/schools-v2-table(?:#school-\d+)?$/.test(data.url) ? data.url : '/schools-v2-table' }
  }));
});
self.addEventListener('notificationclick', event => {
  event.notification.close();
  const url = new URL(event.notification.data?.url || '/schools-v2-table', self.location.origin);
  if (url.origin !== self.location.origin) return;
  event.waitUntil(clients.openWindow(url.href));
});
