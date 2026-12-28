// Apply the device preference before first paint, including on the sign-in page.
(() => {
    const root = document.documentElement;
    const system = matchMedia('(prefers-color-scheme: dark)');
    const options = { theme: ['light', 'dark', 'auto'], wall: ['sea', 'iris', 'sky', 'plain'] };
    function get(key) {
        try {
            const value = localStorage.getItem('aphrodite.' + key);
            return options[key].includes(value) ? value : options[key][0];
        } catch { return options[key][0]; }
    }
    function apply() {
        const theme = get('theme');
        root.dataset.theme = theme === 'auto' ? (system.matches ? 'dark' : 'light') : theme;
        root.dataset.wall = get('wall');
        document.querySelector('meta[name=theme-color]').content = root.dataset.theme === 'dark' ? '#1d1d30' : '#ffffff';
        for (const key of Object.keys(options)) {
            const field = document.getElementById(key + 'Choice');
            if (field) field.value = get(key);
        }
    }
    apply();
    system.addEventListener('change', apply);
    window.addEventListener('storage', apply);
    document.addEventListener('DOMContentLoaded', () => {
        apply();
        for (const key of Object.keys(options)) {
            const field = document.getElementById(key + 'Choice');
            field?.addEventListener('change', () => {
                try { localStorage.setItem('aphrodite.' + key, field.value); }
                catch { return; }
                apply();
            });
        }
    });
})();
