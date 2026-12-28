// Cache only the offline notice and brand icon. Never cache authenticated HTML or API data.
const offlineCache = 'aphrodite-offline-v3';
const reader = '/js/local-history.js';
const icon = '/images/aphrodite-192.png';
self.addEventListener('install', event => {
    event.waitUntil(caches.open(offlineCache).then(c => c.addAll(['/offline.html', icon, reader])));
});
self.addEventListener('activate', event => {
    event.waitUntil((async () => {
        for (const key of await caches.keys()) {
            if (key.startsWith('aphrodite-offline-') && key !== offlineCache) await caches.delete(key);
        }
        await self.clients.claim();
    })());
});
self.addEventListener('fetch', event => {
    const { request } = event;
    if (request.method !== 'GET' || new URL(request.url).origin !== self.location.origin) return;
    if (request.mode === 'navigate') {
        event.respondWith(fetch(request).catch(() => caches.match('/offline.html')));
    } else if (new URL(request.url).pathname === reader) {
        event.respondWith(fetch(request).catch(() => caches.match(reader)));
    } else if (new URL(request.url).pathname === icon) {
        event.respondWith(caches.match(icon).then(r => r || fetch(request)));
    }
});
const labels = {
    it: ['Nuovo messaggio', 'Chiamata in arrivo', 'Nuova richiesta di contatto', 'Nuovo accesso al tuo account', 'Novità in Open Garden'],
    en: ['New message', 'Incoming call', 'New contact request', 'New sign-in to your account', 'Open Garden update'],
    ru: ['Новое сообщение', 'Входящий звонок', 'Новый запрос на добавление', 'Новый вход в аккаунт', 'Новости Open Garden']
};
self.addEventListener('push', event => {
    event.waitUntil((async () => {
        let data;
        try { data = event.data.json(); } catch { data = {}; }
        const call = data?.kind === 'call';
        const request = data?.kind === 'request';
        const peer = String(data?.peer || '');
        const lang = Object.hasOwn(labels, data?.lang) ? data.lang : 'it';
        if (data?.kind === 'garden') {
            await self.registration.showNotification('Aphrodite', {
                body: labels[lang][4], icon, tag: 'garden', renotify: true, data: {target:'/garden'}
            });
            return;
        }
        if (data?.kind === 'login') {
            await self.registration.showNotification('Aphrodite', {
                body: labels[lang][3], icon, tag: 'login', renotify: true,
                data: { target: '/settings#signInHistory' }
            });
            return;
        }
        const target = call ? '/chat#calls' : request ? '/chat#requests' : '/chat?peer=' + encodeURIComponent(peer);
        await self.registration.showNotification('Aphrodite', {
            body: labels[lang][call ? 1 : request ? 2 : 0], icon,
            tag: call ? 'call' : request ? 'requests' : 'message-' + peer,
            data: { target, call }, renotify: call
        });
    })());
});
self.addEventListener('notificationclick', event => {
    event.notification.close();
    event.waitUntil((async () => {
        const { target, call } = event.notification.data || {};
        const path = new URL(target || '/chat', self.location.origin);
        if (target === '/garden' || target === '/settings#signInHistory') {
            await self.clients.openWindow(path.href);
            return;
        }
        if (path.origin !== self.location.origin || path.pathname !== '/chat') return;
        const windows = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
        const chat = windows.find(client => new URL(client.url).pathname === '/chat');
        if (chat) {
            await chat.focus();
            if (path.hash === '#requests') chat.postMessage({ type: 'open-requests' });
            else chat.postMessage({ type: call ? 'open-calls' : 'open-peer', peer: path.searchParams.get('peer') });
        } else {
            await self.clients.openWindow(path.href);
        }
    })());
});
