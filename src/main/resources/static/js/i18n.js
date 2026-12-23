// i18n.js — fetches the active locale bundle and exposes window.t(key, ...args)
(function () {
    const cookieMatch = document.cookie.match(/(?:^|;\s*)aphrodite_lang=([^;]+)/);
    const lang = cookieMatch ? decodeURIComponent(cookieMatch[1]) : 'it';
    let bundle = {};
    fetch(`/web/i18n/${lang}.json`).then(r => r.json()).then(b => {
        bundle = b;
        window.aphroditeI18nReady = true;
        document.dispatchEvent(new Event('i18n-ready'));
    });
    window.t = function (key, ...args) {
        let s = bundle[key] || key;
        args.forEach((arg, i) => { s = s.replace(`{${i}}`, arg); });
        return s;
    };
    window.formatLastSeen = function (status) {
        if (!status) return '';
        if (status.last_seen === 'private') return window.t('ui.time.private');
        if (status.is_online === true || status.is_online === 'true') return window.t('ui.time.now');
        if (status.last_seen === 'never' || status.last_seen == null) return window.t('ui.time.never');
        const seen = Number(status.last_seen);
        const diff = Math.floor(Date.now() / 1000 - seen);
        if (diff < 3600) return window.t('ui.time.minutes_ago', Math.max(1, Math.floor(diff / 60)));
        if (diff < 86400) return window.t('ui.time.hours_ago', Math.floor(diff / 3600));
        return window.t('ui.time.days_ago', Math.floor(diff / 86400));
    };
})();
