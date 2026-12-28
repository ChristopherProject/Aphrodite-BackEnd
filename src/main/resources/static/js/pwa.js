// Installable web client. Permission is requested only after tapping the explicit opt-in.
(() => {
    const install = document.getElementById('installApp');
    const hint = document.getElementById('installHint');
    const toggle = document.getElementById('pushToggle');
    const status = document.getElementById('pushStatus');
    const owner = window.APHRODITE.meId;
    const ownerKey = 'aphrodite.push.owner';
    const lang = document.documentElement.lang.slice(0, 2);
    let registration, subscription, publicKey, promptEvent;
    let message = '';
    function render() {
        if (!toggle || !window.aphroditeI18nReady) return;
        toggle.textContent = window.t(subscription ? 'ui.push.disable' : 'ui.push.enable');
        toggle.disabled = !subscription && !publicKey;
        status.textContent = message ? window.t('ui.push.' + message) : '';
    }
    function inform(key) { message = key; render(); }
    document.addEventListener('i18n-ready', render);
    if (install) {
        if (matchMedia('(display-mode: standalone)').matches || navigator.standalone) hint.hidden = true;
        window.addEventListener('beforeinstallprompt', event => {
            event.preventDefault();
            promptEvent = event;
            install.hidden = false;
            hint.hidden = true;
        });
        install.addEventListener('click', async () => {
            if (!promptEvent) return;
            await promptEvent.prompt();
            const { outcome } = await promptEvent.userChoice;
            promptEvent = null;
            install.hidden = true;
            hint.hidden = outcome !== 'accepted';
        });
    }

    if (!window.isSecureContext || !('serviceWorker' in navigator)) return inform('unsupported');
    navigator.serviceWorker.addEventListener('message', e => {
        if (e.data?.type === 'open-calls' && !document.querySelector('.call-overlay.open')) {
            document.getElementById('callHistoryBtn')?.click();
        } else if (e.data?.type === 'open-peer') {
            const target = Array.from(document.querySelectorAll('#chatList .contact'))
                .find(item => item.dataset.userId === e.data.peer);
            target?.click();
        }
    });
    const api = window.aphroditePush = { enabled: false, disconnect };
    async function disconnect() {
        const device = subscription || await registration?.pushManager?.getSubscription();
        if (!device) return;
        const endpoint = device.endpoint;
        const removed = await device.unsubscribe();
        const response = await fetch('/web/push/unsubscribe', {
            method: 'POST', body: new URLSearchParams({ endpoint }), signal: AbortSignal.timeout(3500)
        }).catch(() => null);
        if (!removed && !response?.ok) throw new Error('Unsubscribe failed');
        subscription = null;
        api.enabled = false;
        localStorage.removeItem(ownerKey);
        for (const notice of await registration.getNotifications()) notice.close();
    }

    async function save(device) {
        const res = await fetch('/web/push/subscribe?lang=' + encodeURIComponent(lang), {
            method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(device)
        });
        if (!res.ok) throw new Error('Subscription rejected');
        localStorage.setItem(ownerKey, owner);
        subscription = device;
        api.enabled = true;
    }

    toggle?.addEventListener('click', async () => {
        toggle.disabled = true;
        try {
            if (subscription) {
                await disconnect();
                inform('off');
            } else {
                if (await Notification.requestPermission() !== 'granted') return inform('blocked');
                const device = await registration.pushManager.subscribe({
                    userVisibleOnly: true, applicationServerKey: publicKey
                });
                try { await save(device); }
                catch (e) { await device.unsubscribe(); throw e; }
                inform('on');
            }
        } catch { inform('failed'); }
        finally { render(); }
    });

    async function setup() {
        await navigator.serviceWorker.register('/sw.js');
        registration = await navigator.serviceWorker.ready;
        if (!registration.pushManager || !('Notification' in window)) return inform('unsupported');
        subscription = await registration.pushManager.getSubscription();
        if (window.DevicePrivacy?.shared) {
            if (subscription) await disconnect();
            return inform('off');
        }
        if (subscription && localStorage.getItem(ownerKey) !== owner) await disconnect();
        if (!toggle && !subscription) return;
        const res = await fetch('/web/push/key', {cache: 'no-store'});
        if (!res.ok) throw new Error('No push configuration');
        const { key } = await res.json();
        if (!key) return inform('setup');
        const raw = key.replace(/-/g, '+').replace(/_/g, '/');
        publicKey = Uint8Array.from(atob(raw.padEnd(Math.ceil(raw.length / 4) * 4, '=')), c => c.charCodeAt(0));
        if (subscription) {
            const old = new Uint8Array(subscription.options.applicationServerKey);
            if (old.length !== publicKey.length || old.some((v, i) => v !== publicKey[i])) await disconnect();
            else await save(subscription);
        }
        inform(subscription ? 'on' : Notification.permission === 'denied' ? 'blocked' : 'off');
    }
    setup().catch(() => inform('failed'));
})();
