(() => {
    'use strict';
    const form = document.getElementById('privacyForm');
    if (!form) return;
    const url = '/web/settings/privacy';
    const submit = form.querySelector('button');
    const output = form.querySelector('output');
    const relay = document.getElementById('privacyRelay');
    const locale = document.documentElement.lang.slice(0, 2).toLowerCase();
    const messages = {
        it: {
            last_seen: 'Ultimo accesso', online: 'Stato online', avatar: 'Foto profilo',
            calls: 'Chi può chiamarmi', messages: 'Chi può scrivermi', read_receipts: 'Conferme di lettura',
            typing: 'Indicatore di digitazione', invites: 'Chi può aggiungermi a gruppi e canali',
            discovery: 'Chi può trovarmi nella ricerca', everyone: 'Tutti', friends: 'Contatti reciproci',
            nobody: 'Nessuno', exceptions: 'Eccezioni', allow: 'Consenti', deny: 'Escludi', normal: 'Usa la regola',
            contact: 'Cerca un contatto', former: 'Ex contatto', empty: 'Nessun contatto reciproco.',
            limit: 'Puoi scegliere fino a 100 eccezioni per voce.', more: 'Affina la ricerca per vedere altri contatti.',
            relay: 'Proteggi il mio indirizzo IP nelle chiamate',
            relayHint: 'Usa soltanto il server TURN. Può aumentare la latenza. Se il server non è disponibile la chiamata non parte.',
            required: 'Il server richiede già TURN per tutte le chiamate dirette.',
            unavailable: 'Il server TURN non è configurato.',
            saved: 'Privacy aggiornata', failed: 'Salvataggio non riuscito. Riprova o ricarica la pagina.',
            offline: 'Impossibile caricare le preferenze. Ricarica la pagina.'
        },
        en: {
            last_seen: 'Last seen', online: 'Online status', avatar: 'Profile photo', calls: 'Who can call me',
            messages: 'Who can message me', read_receipts: 'Read receipts', typing: 'Typing indicator',
            invites: 'Who can add me to groups and channels', discovery: 'Who can find me in search',
            everyone: 'Everyone', friends: 'Mutual contacts', nobody: 'Nobody', exceptions: 'Exceptions',
            allow: 'Allow', deny: 'Exclude', normal: 'Use rule', contact: 'Find a contact', former: 'Former contact',
            empty: 'No mutual contacts.', limit: 'You can set up to 100 exceptions per rule.',
            more: 'Narrow your search to see other contacts.', relay: 'Protect my IP address during calls',
            relayHint: 'Only use the TURN server. Calls may have more delay and will fail if the relay is unavailable.',
            required: 'This server already requires TURN for all direct calls.', unavailable: 'TURN is unavailable.',
            saved: 'Privacy updated', failed: 'Could not save your settings. Try again or reload the page.',
            offline: 'Could not load preferences. Reload the page.'
        },
        ru: {
            last_seen: 'Последний визит', online: 'Статус в сети', avatar: 'Фото профиля', calls: 'Кто может звонить',
            messages: 'Кто может писать', read_receipts: 'Отчёты о прочтении', typing: 'Статус набора текста',
            invites: 'Кто может добавлять меня в группы и каналы', discovery: 'Кто может найти меня в поиске',
            everyone: 'Все', friends: 'Взаимные контакты', nobody: 'Никто', exceptions: 'Исключения',
            allow: 'Разрешить', deny: 'Исключить', normal: 'По правилу', contact: 'Поиск контакта', former: 'Бывший контакт',
            empty: 'Нет взаимных контактов.', limit: 'До 100 исключений для каждого правила.',
            more: 'Уточните поиск, чтобы увидеть другие контакты.', relay: 'Скрывать мой IP-адрес при звонках',
            relayHint: 'Использовать только сервер TURN. Возможна задержка. Если сервер недоступен, звонок не начнётся.',
            required: 'Сервер уже требует TURN для всех личных звонков.', unavailable: 'Сервер TURN не настроен.',
            saved: 'Настройки конфиденциальности сохранены', failed: 'Не удалось сохранить. Повторите попытку или обновите страницу.',
            offline: 'Не удалось загрузить настройки. Обновите страницу.'
        }
    };
    const t = messages[locale] || messages.en;
    function element(tag, value = '', className = '') {
        const node = document.createElement(tag);
        node.textContent = value;
        if (className) node.className = className;
        return node;
    }
    function notice(value = '', error = false) {
        output.dataset.error = String(error);
        output.textContent = value;
    }
    function choice(container, label, values, current) {
        const wrapper = element('label');
        const select = element('select');
        for (const value of values) select.add(new Option(t[value], value, false, value === current));
        wrapper.append(element('span', label), select);
        container.append(wrapper);
        return select;
    }
    function addRule(field, settings, contacts) {
        const row = element('div', '', 'privacy-row');
        row.dataset.rule = field;
        const audience = choice(row, t[field], ['everyone', 'friends', 'nobody'], settings.audience[field]);
        audience.name = field;
        audience.onchange = () => { settings.audience[field] = audience.value; };
        const exceptions = settings.exceptions[field];
        const counter = () => exceptions.allow.length + exceptions.deny.length;
        const details = element('details');
        const summary = element('summary');
        const update = () => { summary.textContent = t.exceptions + ' · ' + counter(); };
        update();
        details.append(summary);
        details.addEventListener('toggle', () => {
            if (!details.open) return;
            const search = element('input');
            search.type = 'search';
            search.placeholder = t.contact;
            search.setAttribute('aria-label', t.contact);
            const list = element('div', '', 'exception-list');
            const people = new Map(contacts);
            for (const id of [...exceptions.allow, ...exceptions.deny]) {
                if (!people.has(id)) people.set(id, t.former + ' · ' + id);
            }
            const render = () => {
                const query = search.value.toLowerCase().trim();
                const ids = [...people].filter(([, name]) => name.toLowerCase().includes(query));
                function special(id) { return exceptions.allow.includes(id) || exceptions.deny.includes(id); }
                ids.sort(([a], [b]) => Number(special(b)) - Number(special(a)));
                list.replaceChildren();
                if (!ids.length) list.append(element('p', t.empty, 'muted'));
                for (const [id, name] of ids.slice(0, 100)) {
                    const value = () => exceptions.allow.includes(id) ? 'allow' : exceptions.deny.includes(id) ? 'deny' : 'normal';
                    const options = contacts.has(id) ? ['normal', 'allow', 'deny'] : [...new Set(['normal', value()])];
                    const select = choice(list, name, options, value());
                    select.dataset.contact = id;
                    select.onchange = () => {
                        if (select.value !== 'normal' && value() === 'normal' && counter() >= 100) {
                            select.value = 'normal';
                            notice(t.limit, true);
                            return;
                        }
                        for (const key of ['allow', 'deny']) exceptions[key] = exceptions[key].filter(item => item !== id);
                        if (select.value !== 'normal') exceptions[select.value].push(id);
                        update();
                    };
                }
                if (ids.length > 100) list.append(element('p', t.more, 'muted'));
            };
            search.oninput = render;
            search.onkeydown = event => { if (event.key === 'Enter') event.preventDefault(); };
            if (people.size > 6) details.append(search);
            details.append(list);
            render();
        }, { once: true });
        row.append(details);
        document.getElementById('privacyRows').append(row);
    }
    async function init() {
        const response = await fetch(url, { cache: 'no-store' });
        if (!response.ok) throw new Error('Privacy unavailable');
        const { preferences, contacts, turnAvailable, relayRequired } = await response.json();
        const people = new Map(contacts.map(person => [person.id, person.username || person.id]));
        for (const field of Object.keys(preferences.audience)) addRule(field, preferences, people);
        relay.checked = relayRequired || preferences.relayOnly;
        relay.disabled = relayRequired || (!turnAvailable && !preferences.relayOnly);
        relay.parentElement.hidden = false;
        document.getElementById('privacyRelayLabel').textContent = t.relay;
        document.getElementById('privacyRelayHint').textContent = relayRequired ? t.required :
            (turnAvailable ? t.relayHint : t.unavailable + ' ' + (preferences.relayOnly ? t.relayHint : ''));
        submit.disabled = false;
        notice();
        form.addEventListener('input', () => notice());
        form.onsubmit = async event => {
            event.preventDefault();
            if (submit.disabled) return;
            if (!relay.disabled) preferences.relayOnly = relay.checked;
            submit.disabled = true;
            form.inert = true;
            try {
                const saved = await fetch(url, { method: 'PUT', headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify(preferences) });
                if (saved.status !== 204) throw new Error('Update failed');
                notice(t.saved);
            } catch (_) { notice(t.failed, true); }
            finally { form.inert = false; submit.disabled = false; }
        };
    }
    init().catch(() => notice(t.offline, true));
})();
