// Device privacy is scoped to this browser. The visual lock complements server session limits.
window.DevicePrivacy = (() => {
    const shared = localStorage.getItem('aphrodite.shared') === '1';
    const language = document.documentElement.lang.slice(0,2);
    const t = (it,en,ru) => ({it,en,ru})[language] || en;
    const label = t('Dispositivo condiviso','Shared device','Общее устройство');
    const notice = t('Niente cronologia offline, bozze salvate, notifiche push o chat segrete. Gli invii in attesa si perdono chiudendo la pagina.',
        'No offline history, saved drafts, push notifications or secret chats. Closing the page discards pending messages.',
        'Без офлайн-истории, черновиков, уведомлений и секретных чатов. При закрытии страницы очередь будет потеряна.');
    const setShared = value => {
        if (value) {
            for (const suffix of ['owner','history','drafts','enabled']) localStorage.removeItem('aphrodite.read.' + suffix);
        }
        localStorage.setItem('aphrodite.shared', value ? '1' : '0');
        document.cookie = 'aphrodite_shared=' + Number(value) + '; Path=/; Max-Age=31536000; SameSite=Strict' +
            (location.protocol === 'https:' ? '; Secure' : '');
    };
    const login = document.getElementById('sharedLogin');
    if (login) {
        login.checked = shared;
        login.nextElementSibling.textContent = label;
        login.closest('label').title = notice;
        setShared(shared);
        login.onchange = () => setShared(login.checked);
        return {shared};
    }

    const owner = window.APHRODITE.meId;
    const key = 'aphrodite.guard.' + owner;
    const lastKey = key + '.time';
    const status = t('Salvato','Saved','Сохранено');
    const failed = t('Operazione non riuscita','Action failed','Ошибка');
    const unlock = t('Sblocca','Unlock','Разблокировать');
    const pinLabel = t('PIN da 6 a 12 cifre','PIN of 6–12 digits','PIN из 6–12 цифр');
    const guard = JSON.parse(localStorage.getItem(key) || 'null');
    let timer, attempts = 0, cooldown = 0;
    let last = Number(sessionStorage.getItem(lastKey) || 0);
    function element(parent, tag, text = '') {
        const child = document.createElement(tag);
        child.textContent = text;
        parent.append(child);
        return child;
    }
    function pin(parent) {
        const field = element(parent, 'input');
        field.inputMode = 'numeric';
        field.pattern = '[0-9]{6,12}';
        field.required = true;
        field.autocomplete = 'off';
        field.type = 'password';
        field.placeholder = pinLabel;
        field.setAttribute('aria-label', pinLabel);
        return field;
    }
    function button(parent, id, label, action) {
        const b = element(parent, 'button', label);
        b.id = id;
        b.type = action ? 'button' : 'submit';
        b.className = 'primary';
        if (action) b.onclick = action;
        return b;
    }
    async function digest(pin, salt) {
        const key = await crypto.subtle.importKey('raw', new TextEncoder().encode(pin), 'PBKDF2', false, ['deriveBits']);
        const bits = await crypto.subtle.deriveBits({name:'PBKDF2', hash:'SHA-256', iterations:600000,
            salt:Uint8Array.from(atob(salt), ch => ch.charCodeAt(0))}, key, 256);
        return btoa(String.fromCharCode(...new Uint8Array(bits)));
    }
    function clear() { sessionStorage.removeItem(lastKey); }
    const modal = element(document.body, 'dialog');
    modal.id = 'screenGuard';
    modal.className = 'device-dialog';
    function touch() {
        last = Date.now();
        sessionStorage.setItem(lastKey, String(last));
        clearTimeout(timer);
        timer = setTimeout(check, guard.minutes * 60000);
    }
    function check(event) {
        if (modal.open || !guard) return;
        const elapsed = Date.now() - last;
        if (elapsed < 0 || elapsed >= guard.minutes * 60000) return lock();
        if (!event) {
            clearTimeout(timer);
            timer = setTimeout(check, guard.minutes * 60000 - elapsed);
        }
        if (event?.isTrusted && !document.hidden && Date.now() - last > 1000 &&
            ['pointerdown','keydown','wheel'].includes(event.type)) touch();
    }
    function lock() {
        if (!guard || modal.open) return;
        clear();
        clearTimeout(timer);
        for (const other of document.querySelectorAll('dialog[open]')) other.close();
        document.documentElement.classList.add('screen-locked');
        modal.replaceChildren();
        element(modal, 'h3', 'Aphrodite');
        const form = element(modal, 'form');
        const input = pin(form);
        button(form, 'openGuard', unlock);
        const output = element(modal, 'output');
        output.setAttribute('role','alert');
        const done = () => {
            document.documentElement.classList.remove('screen-locked');
            modal.close();
            modal.replaceChildren();
            touch();
        };
        form.onsubmit = async e => {
            e.preventDefault();
            if (Date.now() < cooldown) { output.textContent = failed; return; }
            const value = input.value;
            input.value = '';
            if (await digest(value, guard.salt) === guard.hash) { attempts = 0; done(); }
            else {
                if (++attempts >= 5) cooldown = Date.now() + 30000;
                output.textContent = t('PIN errato','Incorrect PIN','Неверный PIN');
            }
        };
        if (window.PublicKeyCredential?.parseRequestOptionsFromJSON && navigator.credentials) {
            button(modal, 'guardPasskey', t('Usa passkey','Use passkey','Использовать ключ доступа'), async () => {
                try {
                    const path = '/web/account/unlock/';
                    const response = await fetch(path + 'start', {method:'POST'});
                    if (!response.ok) throw new Error();
                    const {challenge, options} = await response.json();
                    const publicKey = PublicKeyCredential.parseRequestOptionsFromJSON(JSON.parse(options).publicKey);
                    const assertion = await navigator.credentials.get({publicKey});
                    const res = await fetch(path + 'finish', {method:'POST',
                        body:new URLSearchParams({challenge, credential:JSON.stringify(assertion.toJSON())})});
                    if (res.ok && (await res.json()).ok) done();
                    else throw new Error();
                } catch { output.textContent = failed; }
            });
        }
        button(modal, 'guardLogout', t('Esci','Sign out','Выйти'), () => document.querySelector('[data-logout]').click());
        modal.oncancel = event => event.preventDefault();
        modal.showModal();
        input.focus();
    }
    if (guard) {
        for (const type of ['pointerdown','keydown','wheel','visibilitychange']) {
            document.addEventListener(type, check, {capture:true, passive:true});
        }
        window.addEventListener('pageshow', check);
        check();
    }
    window.addEventListener('storage', event => {
        if (event.key === key || event.key === 'aphrodite.shared') {
            clear();
            location.reload();
        }
    });
    document.addEventListener('DOMContentLoaded', () => {
        const panel = document.getElementById('deviceSettings');
        if (panel) settings(panel);
    });
    return {shared, notice, clear, get locked() { return modal.open; }};

    // Settings are mounted after the JSP finishes parsing.
    function settings(panel) {
        element(panel, 'h3', t('Su questo dispositivo','On this device','На этом устройстве'));
        const details = element(panel, 'details');
        element(details,'summary',label);
        element(details, 'p', notice);
        const action = button(details, 'sharedMode', shared ? t('Disattiva','Disable','Отключить') :
            t('Attiva e disconnetti','Enable and sign out','Включить и выйти'), async () => {
            if (!shared && !confirm(t('Eliminare bozze, chiavi e cronologia segreta da questo browser? Potresti perdere la lettura delle vecchie chat e dei gruppi cifrati. Il backup della chat segreta non li include.',
                'Erase drafts, keys and secret history from this browser? You may lose access to earlier encrypted chats and groups. Secret chat backups do not cover them.',
                'Удалить локальные черновики, ключи и секретную историю? Старые зашифрованные чаты и группы могут стать недоступны. Копии секретного чата их не включают.'))) return;
            action.disabled = true;
            if (!shared) {
                window.AphroditeLocal?.purge();
                await window.aphroditeSession.forgetLocal();
            }
            setShared(!shared);
            document.querySelector('[data-logout]').click();
        });
        if (!shared) lockSettings(panel);
        retention(panel);
    }
    function choices(parent, title, values, units, id) {
        const select = element(element(parent, 'label', title), 'select');
        select.id = id;
        for (const value of values) {
            element(select, 'option', value ? value + ' ' + units : t('Mai','Never','Никогда')).value = value;
        }
        return select;
    }
    function lockSettings(panel) {
        const details = element(panel, 'details');
        element(details, 'summary', t('Blocco automatico','Auto-lock','Автоблокировка'));
        element(details,'p', t('Nasconde lo schermo dopo un periodo di inattività. Puoi usare anche una passkey registrata. Non cifra i dati del browser.',
            'Hides the screen after inactivity. A registered passkey also works. This does not encrypt browser data.',
            'Скрывает экран при бездействии. Можно использовать ключ доступа. Данные браузера не шифруются.'));
        const form = element(details, 'form');
        form.className = 'profile-form device-form';
        if (guard) button(form, 'lockNow', t('Blocca ora','Lock now','Заблокировать'), lock);
        const minutes = choices(form, t('Intervallo','Delay','Интервал'),[1,5,15,30],'min','lockMinutes');
        minutes.value = guard?.minutes || 5;
        const field = pin(form);
        field.id = 'lockPin';
        const repeat = pin(form);
        repeat.id = 'lockRepeat';
        repeat.placeholder = t('Ripeti il PIN','Repeat PIN','Повторите PIN');
        button(form, 'saveGuard', t('Salva PIN','Save PIN','Сохранить PIN'));
        const out = element(form, 'output');
        form.onsubmit = async e => {
            e.preventDefault();
            if (!field.checkValidity() || field.value !== repeat.value) { out.textContent = failed; return; }
            const salt = btoa(String.fromCharCode(...crypto.getRandomValues(new Uint8Array(16))));
            const hash = await digest(field.value, salt);
            localStorage.setItem(key, JSON.stringify({salt,hash,minutes:Number(minutes.value)}));
            clear();
            location.reload();
        };
        if (guard) button(form, 'disableGuard', t('Disattiva blocco','Turn off lock','Отключить блокировку'), () => {
            localStorage.removeItem(key);
            clear();
            location.reload();
        });
    }
    async function retention(panel) {
        const details = element(panel, 'details');
        element(details,'summary',t('Eliminazione automatica','Auto-delete','Автоудаление'));
        element(details,'p',t('I nuovi messaggi di testo che invii nelle chat dirette scadono per entrambi. Restano validi i timer più brevi.',
            'New direct texts you send expire for both people. Shorter timers still apply.',
            'Ваши новые личные сообщения удаляются у обоих участников. Более короткие сроки остаются в силе.'));
        const form = element(details, 'form');
        form.className = 'profile-form';
        const units = t('giorni','days','дн.');
        const texts = choices(form,t('Testi diretti inviati','Sent direct texts','Отправленные тексты'),[0,1,7,30],units,'keepTexts');
        const events = choices(form,t('Notifiche e accessi','Notifications and sign-ins','Уведомления и входы'),[1,7,30],units,'keepEvents');
        const save = button(form,'saveRetention',t('Salva','Save','Сохранить'));
        save.disabled = true;
        const out = element(form, 'output');
        out.setAttribute('role','status');
        const url = '/web/account/retention';
        try {
            const response = await fetch(url,{cache:'no-store'});
            if (!response.ok) throw new Error();
            const data = await response.json();
            texts.value = data.texts;
            events.value = data.events;
            save.disabled = false;
        } catch { out.textContent = failed; }
        form.onsubmit = async e => {
            e.preventDefault();
            try {
                const response = await fetch(url, {method:'POST', body:new URLSearchParams({texts:texts.value, events:events.value})});
                out.textContent = response.ok ? status : failed;
            } catch { out.textContent = failed; }
        };
    }
})();
