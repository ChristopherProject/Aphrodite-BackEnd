// Ordinary chat encryption. Keep the existing secret chat key space and signaling protocol separate.
window.ChatE2EE = (() => {
    'use strict';
    const me = String(window.APHRODITE.meId);
    const shared = !!window.DevicePrivacy?.shared;
    const C = window.SecretChatCrypto;
    const prefix = 'e2e1:';
    const base = '/web/chat-keys';
    const b64 = bytes => C.bytesToBase64(bytes);
    const raw = str => C.base64ToBytes(str);
    const hash = async data => new Uint8Array(await crypto.subtle.digest('SHA-256',
        new TextEncoder().encode(JSON.stringify(data))));
    const hex = bytes => Array.from(bytes, b => b.toString(16).padStart(2, '0')).join('').toUpperCase();
    const lang = document.documentElement.lang.slice(0, 2);
    const t = (it, en, ru) => ({it, en, ru})[lang] || en;
    const unavailable = t('Cifratura non disponibile. Nessun messaggio inviato.',
        'Encryption unavailable. Nothing sent.', 'Шифрование недоступно. Сообщение не отправлено.');
    const missing = t('Ogni partecipante deve aprire la chat su un dispositivo connesso prima di poter ricevere messaggi.',
        'Each participant must open chat on a signed-in device before receiving messages.',
        'Каждый участник должен открыть чат на своём устройстве для получения сообщений.');
    const partial = count => t(
        'Membri senza un dispositivo registrato: ' + count + '. Non potranno leggere questo messaggio.',
        'Members without a registered device: ' + count + '. They cannot read this message.',
        'Участники без зарегистрированного устройства: ' + count + '. Они не смогут прочитать это сообщение.');
    const locked = t('Messaggio cifrato non disponibile su questo dispositivo',
        'Encrypted message unavailable on this device', 'Зашифрованное сообщение недоступно на этом устройстве');
    const status = document.getElementById('e2eeStatus');

    function fail(message = unavailable) {
        if (status) { status.hidden = false; status.textContent = message; }
        throw Object.assign(new Error(message), {permanent: true});
    }

    async function identity() {
        if (!window.nacl || !C || !window.crypto?.subtle) fail();
        if (!shared) return C.identity('chat-v1.' + me);
        // Shared devices use tab lifetime only. No private identity goes into a persistent store.
        const name = 'aphrodite.tab-chat.' + me;
        const saved = sessionStorage.getItem(name);
        if (saved) return nacl.box.keyPair.fromSecretKey(raw(saved));
        const pair = nacl.box.keyPair();
        sessionStorage.setItem(name, b64(pair.secretKey));
        return pair;
    }

    let pair, pending;
    const localPair = () => pair ||= identity().catch(() => { pair = null; fail(); });
    // Coordinate publication with voluntary replacement on personal devices.
    // Read IndexedDB inside the lock so a suspended tab cannot publish a retired key.
    const lockName = 'aphrodite.chat-device.' + me;
    const locks = !shared && window.navigator?.locks;
    function invalidatePair() { pair = pending = null; }
    if (locks) {
        window.addEventListener('storage', e => { if (e.key === lockName) invalidatePair(); });
        window.addEventListener('pageshow', e => { if (e.persisted) invalidatePair(); });
    }

    async function publish(device) {
        const response = await fetch(base, {method: 'POST', cache: 'no-store',
            headers: {'Content-Type': 'application/json'}, body: JSON.stringify({publicKey: b64(device.publicKey)})});
        if (!response.ok || !(await response.json()).ok) throw new Error(unavailable);
        return device;
    }
    function register() {
        if (!locks) return localPair().then(publish);
        return locks.request(lockName, async () => {
            pair = null;
            return publish(await localPair());
        });
    }

    const replaceDevice = locks && (operation => locks.request(lockName, async () => {
        await localPair();
        await operation(async device => {
            invalidatePair();
            localStorage.setItem(lockName,crypto.randomUUID());
            await publish(device);
        });
    }));

    function ready() {
        return pending ||= register().catch(error => { pending = null; throw error; });
    }
    if (!document.getElementById('chatKeyTransfer')) {
        ready().catch(() => { /* retry on reconnection or before sending */ });
        window.addEventListener('online', () => ready().catch(() => {}));
    }

    async function directory(kind, target) {
        const device = await ready();
        const res = await fetch(base + '/' + kind + '/' + encodeURIComponent(target), {cache: 'no-store'});
        if (res.status === 409) fail(missing);
        if (!res.ok) {
            if (res.status >= 400 && res.status < 500 && res.status !== 429) fail();
            throw new Error(unavailable);
        }
        const roster = await res.json();
        if (!Array.isArray(roster) || !roster.length || roster.length > 768 ||
            !roster.some(d => d.user === me && d.key === b64(device.publicKey))) fail();
        if (kind === 'direct' && (!roster.some(d => d.user === target) ||
                roster.some(d => d.user !== me && d.user !== target))) fail();
        for (const d of roster) {
            const key = raw(d.key);
            if (key.length !== nacl.box.publicKeyLength || !key.some(Boolean)) fail();
        }
        const absent = kind === 'group' ? Number(res.headers?.get('X-Aphrodite-Unavailable-Members') || 0) : 0;
        return {roster, absent};
    }

    function checkDevices(roster) {
        const store = shared ? sessionStorage : localStorage;
        const devices = new Map();
        for (const {user, key} of roster) {
            if (!devices.has(user)) devices.set(user, []);
            devices.get(user).push(key);
        }
        const changes = [];
        for (const [user, keys] of devices) {
            const name = 'aphrodite.chat-pins.' + me + '.' + user;
            const before = JSON.parse(store.getItem(name) || 'null');
            if (before && keys.some(key => !before.includes(key))) changes.push(user);
        }
        if (changes.length && !window.confirm(t(
            'Nuovo dispositivo. Verifica il codice di sicurezza prima di continuare. Accetti il cambiamento per ',
            'New device. Compare the safety code before continuing. Accept the change for ',
            'Новое устройство. Сверьте код безопасности. Принять изменение для ') + changes.join(', ') + '?')) fail();
        for (const [user, keys] of devices) {
            store.setItem('aphrodite.chat-pins.' + me + '.' + user, JSON.stringify(keys));
        }
    }

    const binding = frame => hash([prefix, frame.kind, frame.from, frame.to, frame.sender,
        frame.slots.map(({user, key}) => [user, key]), frame.iv, frame.ciphertext]);
    const acknowledged = new Map();

    async function seal(kind, target, payload) {
        target = String(target);
        if (!['direct', 'group'].includes(kind) || typeof payload.text !== 'string' || payload.text.length > 4096) fail();
        const {roster, absent} = await directory(kind, target);
        if (kind === 'group') {
            const recipients = JSON.stringify([absent, roster]);
            if (absent && acknowledged.get(target) !== recipients) {
                if (!window.confirm(partial(absent) + ' ' + t('Inviare comunque?', 'Send anyway?', 'Всё равно отправить?'))) {
                    fail(partial(absent));
                }
            }
            acknowledged.set(target, recipients);
        }
        checkDevices(roster);
        const device = await localPair();
        const contentKey = await C.generateAesKey();
        const encrypted = await C.encryptJson(contentKey, payload);
        const frame = {kind, from: me, to: target, sender: b64(device.publicKey), ...encrypted, slots: roster};
        // Bind the entire encrypted record and recipient list inside every recipient box.
        const material = new Uint8Array(64);
        material.set(raw(await C.exportRawKey(contentKey)));
        material.set(await binding(frame), 32);
        frame.slots = roster.map(({user, key}) => {
            const nonce = nacl.randomBytes(nacl.box.nonceLength);
            const box = nacl.box(material, nonce, raw(key), device.secretKey);
            return {user, key, nonce: b64(nonce), box: b64(box)};
        });
        material.fill(0);
        const wire = prefix + JSON.stringify(frame);
        if (wire.length > 262144) fail();
        if (status) {
            status.hidden = !absent;
            if (absent) status.textContent = partial(absent);
        }
        return wire;
    }

    async function contentKey(kind, target, from, frame, retired) {
        const device = retired || await localPair();
        const here = b64(device.publicKey);
        const matches = kind === 'group' ? frame.to === target :
            (frame.from === me && frame.to === target || frame.from === target && frame.to === me);
        if (frame.kind !== kind || !matches || (from && frame.from !== String(from)) ||
                !frame.slots.some(d => d.user === frame.from && d.key === frame.sender)) throw Error(locked);
        const slot = frame.slots.find(d => d.user === me && d.key === here);
        if (!frame.slots.some(d => d.user === me)) throw Error(locked);
        const digest = await binding(frame);
        const id = b64(digest);
        if (!slot) {
            const key = await readArchived?.(id);
            if (!key) throw Error(locked);
            return {id, key};
        }
        const material = nacl.box.open(raw(slot.box), raw(slot.nonce), raw(frame.sender), device.secretKey);
        if (!material || material.length !== 64 || !nacl.verify(material.subarray(32), digest)) {
            throw Error(locked);
        }
        const key = await C.importRawKey(b64(material.subarray(0, 32)));
        material.fill(0);
        return {id, key};
    }

    // Export only keys for authenticated, still accessible records. Static device secrets
    // never travel to a new phone. Each phone registers its own independent identity.
    const readArchived = shared ? undefined : window.ChatArchive?.(me, t, async (row, retired) => {
        if (row.channel || row.expires_at || !row.message?.startsWith(prefix)) return null;
        const frame = JSON.parse(row.message.slice(prefix.length));
        if (retired && !frame.slots.some(d => d.user === me && d.key === b64(retired.publicKey))) return null;
        const {id, key} = await contentKey(row.group_id ? 'group' : 'direct',
            row.group_id || row.peerId, row.from, frame, retired);
        await C.decryptJson(key, frame.iv, frame.ciphertext);
        return [id, await C.exportRawKey(key)];
    }, replaceDevice);

    async function open(kind, target, from, wire) {
        const frame = JSON.parse(wire.slice(prefix.length));
        const {key} = await contentKey(kind, target, from, frame);
        const payload = await C.decryptJson(key, frame.iv, frame.ciphertext);
        if (typeof payload?.text !== 'string' || payload.text.length > 4096) throw Error(locked);
        return payload;
    }

    const files = new WeakMap();
    const urls = new Map();
    const mediaTypes = new Set(['image/jpeg', 'image/png', 'image/gif', 'image/webp',
        'audio/webm', 'audio/mp4', 'audio/mpeg', 'audio/ogg', 'audio/wav', 'video/mp4', 'video/webm']);
    const mime = type => mediaTypes.has(type) ? type : 'application/octet-stream';

    async function decoded(kind, target, original) {
        const row = {...original};
        if (!row.message?.startsWith(prefix)) return {...row, encrypted: false};
        try {
            const payload = await open(kind, target, row.from, row.message);
            row.message = payload.text;
            row.encrypted = true;
            if (row.poll) {
                if (!Array.isArray(payload.options) || !payload.options.every(o => typeof o === 'string') ||
                        payload.options.length !== row.poll.counts.length) throw Error(locked);
                row.poll = {...row.poll, choices: payload.options};
            }
            if (payload.file) {
                const {name, type, size, key, iv} = payload.file;
                if (typeof name !== 'string' || !Number.isSafeInteger(size) || size <= 0 ||
                    size > 49 * 1024 * 1024 || raw(key).length !== 32 || raw(iv).length !== 12) throw Error(locked);
                row.file = {name, type: mime(type), size};
                files.set(row.file, {key, iv});
            } else if (row.file || row.document_size) throw Error(locked);
            for (const [field, prop] of [['quote', 'text'], ['reply_to', 'message']]) {
                const parent = row[field];
                if (!parent) continue;
                let text = payload.quote;
                if (typeof text !== 'string' && parent[prop]?.startsWith(prefix)) {
                    try { text = (await open(kind, target, parent.from, parent[prop])).text; }
                    catch { text = locked; }
                }
                row[field] = {...parent, [prop]: Array.from(text || '…').slice(0, 180).join('')};
            }
            return row;
        } catch {
            return {...row, encrypted: true, locked: true, message: locked, file: null,
                poll: null, document_size: null, reply_to: null, quote: null};
        }
    }

    async function rows(kind, target, records) {
        return Promise.all(records.map(row => decoded(kind, String(target), row)));
    }

    async function sealFile(kind, target, file) {
        const name = file.name || 'file';
        const type = mime(file.type.split(';')[0]);
        const limit = type === 'application/octet-stream' ? 8 : 49;
        if (!file.size || file.size > limit * 1024 * 1024) fail();
        const key = await C.generateAesKey();
        const iv = crypto.getRandomValues(new Uint8Array(12));
        const contents = await crypto.subtle.encrypt({name: 'AES-GCM', iv}, key, await file.arrayBuffer());
        const message = await seal(kind, target, {text: name, file: {
            name, type, size: file.size, iv: b64(iv), key: await C.exportRawKey(key)
        }});
        return {file: new Blob([contents], {type: 'application/octet-stream'}), message};
    }

    async function fileURL(row, url) {
        const meta = files.get(row.file);
        if (!meta || new URL(url, location.origin).origin !== location.origin) throw Error(locked);
        const id = url + '#' + meta.iv;
        if (urls.has(id)) return urls.get(id);
        const res = await fetch(url, {cache: 'no-store', redirect: 'error'});
        if (!res.ok) throw Error(locked);
        const data = await res.arrayBuffer();
        if (data.byteLength !== row.file.size + 16) throw Error(locked);
        const plain = await crypto.subtle.decrypt({name: 'AES-GCM', iv: raw(meta.iv)},
            await C.importRawKey(meta.key), data);
        if (urls.has(id)) return urls.get(id);
        const result = URL.createObjectURL(new Blob([plain], {type: mime(row.file.type)}));
        urls.set(id, result);
        if (urls.size > 64) {
            const oldest = urls.keys().next().value;
            URL.revokeObjectURL(urls.get(oldest));
            urls.delete(oldest);
        }
        return result;
    }
    window.addEventListener('pagehide', event => {
        if (event.persisted) return;
        urls.forEach(url => URL.revokeObjectURL(url));
        urls.clear();
    });

    const details = document.getElementById('e2eeDetails');
    const transfer = document.getElementById('chatTransferLink');
    if (!shared && transfer && readArchived) {
        transfer.textContent = t('Trasferisci le chiavi della cronologia', 'Transfer history keys', 'Перенести ключи истории');
        transfer.hidden = false;
    }
    if (details) {
        details.textContent = '🔒 ' + t('Cifratura end-to-end', 'End-to-end encrypted', 'Сквозное шифрование');
        details.onclick = async () => {
            const group = document.querySelector('.room-open[aria-pressed=true]');
            const kind = group ? 'group' : 'direct';
            const target = group?.dataset.groupId || document.querySelector('#chatList .contact.active')?.dataset.userId;
            if (!target) return;
            try {
                const {roster, absent} = await directory(kind, target);
                const code = hex(await hash(['Aphrodite e2e1', kind, group ? target : '',
                    roster.map(d => [d.user, d.key])])).match(/.{8}/g).join(' ');
                const dialog = document.getElementById('e2eeDialog');
                dialog.querySelector('p').textContent = t(
                    'Confrontate il codice completo di persona o tramite un altro canale fidato. Cambia quando cambiano dispositivi o partecipanti. I nuovi dispositivi possono leggere solo i messaggi successivi.',
                    'Compare the full code in person or over another trusted channel. It changes with devices or members. New devices only receive future messages.',
                    'Сверьте весь код лично или через другой надёжный канал. При смене устройств или участников код изменится. Новые устройства получат только новые сообщения.');
                if (absent) dialog.querySelector('p').append(' ' + partial(absent));
                dialog.querySelector('output').textContent = code;
                dialog.showModal();
            } catch {
                if (status.hidden) { status.hidden = false; status.textContent = unavailable; }
            }
        };
    }
    return {ready: async () => { await ready(); }, seal, rows, sealFile, fileURL};
})();
