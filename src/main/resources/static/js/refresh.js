// refresh.js — periodically rotates the JWT cookie via the long-lived refresh
// cookie. Loaded on every authenticated page so the session is kept alive
// without requiring the user to re-login.
(function () {
    const REFRESH_INTERVAL_MS = 14 * 60 * 1000;            // ~14m for a 15m JWT
    async function rotate() {
        try {
            const res = await fetch('/web/auth/refresh', { method: 'POST' });
            if (!res.ok) return;
            const json = await res.json();
            if (json.ok === false) {
                // Refresh failed (token reuse / expired): force re-login.
                window.location.href = '/login';
                return;
            }
            if (window.AphroditeRequestAuth && json.chainKeyId) {
                await AphroditeRequestAuth.initChain(json);
            }
        } catch (e) {
            // network blip — try again next tick
        }
    }
    if (window.AphroditeRequestAuth && !AphroditeRequestAuth.hasChain()) {
        AphroditeRequestAuth.ensureChain().catch(() => {});
    }
    setInterval(() => {
        if (navigator.locks) navigator.locks.request("aphrodite-refresh", rotate);
        else rotate();
    }, REFRESH_INTERVAL_MS);
})();
