// safe-url.js — blocks javascript:/data: URLs before inserting into innerHTML.
(function () {
    function safeMediaUrl(raw) {
        if (typeof raw !== 'string') return null;
        const s = raw.trim();
        if (!s || /[\s"'<>]/.test(s)) return null;
        try {
            const u = new URL(s, window.location.origin);
            if (u.protocol === 'blob:') return u.href;
            if (u.protocol !== 'http:' && u.protocol !== 'https:') return null;
            return u.href;
        } catch (e) {
            return null;
        }
    }

    window.APHRODITE_SAFE_URL = { safeMediaUrl };
})();
