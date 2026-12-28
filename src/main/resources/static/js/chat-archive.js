// Per-record recovery for ordinary messages. No device private key or backup code goes over HTTP.
window.ChatArchive = (owner, t, recover, replaceDevice) => {
    'use strict';
    if (window.DevicePrivacy?.shared) return;
    const C = window.SecretChatCrypto;
    const format = 'aphrodite-history-1';
    const name = 'history.chat-v1.' + owner;
    const limit = 50000;
    let cached;

    // Settings can import in another tab after chat has cached an empty archive.
    // Send only a wake-up signal. Each reader reopens its own IndexedDB record.
    let channel;
    function invalidate() {
        cached = null;
        document.dispatchEvent(new Event('chat-history-restored'));
    }
    try {
        if (window.BroadcastChannel) channel = new window.BroadcastChannel(name);
    } catch { /* Local key lookup also works without cross-tab messaging. */ }
    if (channel) channel.onmessage = event => { if (event.data === 'imported') invalidate(); };
    else window.addEventListener('focus', () => { cached = null; });
    window.addEventListener('pageshow', event => { if (event.persisted) invalidate(); });

    // "Forget this device" erases both kinds of key. The local copy uses its own
    // non-exportable key. Imports merge atomically, including across simultaneous tabs.
    function record(replacement, expected) {
        return new Promise((resolve, reject) => {
            const req = indexedDB.open('aphrodite_secret_keys', 1);
            req.onupgradeneeded = () => req.result.createObjectStore('identity');
            req.onerror = req.onblocked = () => reject(new Error('Storage unavailable'));
            req.onsuccess = () => {
                const db = req.result;
                const tx = db.transaction('identity', replacement ? 'readwrite' : 'readonly');
                const store = tx.objectStore('identity');
                const row = store.get(name);
                row.onsuccess = () => {
                    if (!replacement) return;
                    if (row.result?.revision !== expected) return tx.abort();
                    store.put(replacement, name);
                };
                tx.oncomplete = () => { db.close(); resolve(row.result); };
                tx.onabort = () => { db.close(); reject(new Error('Storage conflict')); };
            };
        });
    }

    function validKey(value) {
        return typeof value === 'string' && value.length === 44 && C.base64ToBytes(value).length === 32;
    }

    async function unpack(body, key) {
        if (body?.format !== format || typeof body.iv !== 'string' || body.iv.length !== 16 ||
            typeof body.ciphertext !== 'string' || body.ciphertext.length > 8 * 1024 * 1024) throw Error();
        const data = await C.decryptJson(key, body.iv, body.ciphertext);
        if (data?.owner !== owner || data.format !== format || !Array.isArray(data.keys) ||
            !data.keys.length || data.keys.length > limit) throw Error();
        const result = new Map();
        for (const pair of data.keys) {
            if (!Array.isArray(pair) || pair.length !== 2 ||
                !validKey(pair[0]) || !validKey(pair[1]) || result.has(pair[0])) throw Error();
            result.set(pair[0], pair[1]);
        }
        return result;
    }

    async function pack(keys, key) {
        if (!keys.size || keys.size > limit) throw Error();
        return {format, ...await C.encryptJson(key, {owner, format, keys:[...keys]})};
    }

    async function lookup(id) {
        cached ||= record().then(row => row ? unpack(row, row.key) : new Map())
            .catch(error => { cached = null; throw error; });
        const value = (await cached).get(id);
        return value && C.importRawKey(value);
    }

    async function merge(body, code, signal) {
        if (!validKey(code)) throw Error();
        const incoming = await unpack(body, await C.importRawKey(code));
        return mergeKeys(incoming,signal);
    }

    async function mergeKeys(incoming,signal) {
        const old = await record();
        const merged = old ? await unpack(old, old.key) : new Map();
        for (const [id, value] of incoming) {
            if (merged.has(id) && merged.get(id) !== value) throw Error();
            merged.set(id, value);
        }
        const key = await crypto.subtle.generateKey({name:'AES-GCM', length:256}, false, ['encrypt','decrypt']);
        const next = {...await pack(merged, key), key, revision:crypto.randomUUID()};
        if (signal.aborted) return;
        await record(next, old?.revision);
        cached = null;
        channel?.postMessage('imported');
        return incoming.size;
    }

    const card = document.getElementById('chatKeyTransfer');
    if (!card || !window.crypto?.subtle || !C || !window.nacl) return lookup;
    function add(parent, tag, text, props = {}) {
        const node = Object.assign(document.createElement(tag), {textContent:text}, props);
        parent.append(node);
        return node;
    }

    const label = t('Chiavi della cronologia', 'History keys', 'Ключи истории');
    const invalid = t('Impossibile importare. Controlla account, file, codice e spazio disponibile.',
        'Import failed. Check the account, file, code and available storage.',
        'Ошибка импорта. Проверьте аккаунт, файл, код и свободное место.');
    const exported = t('Chiavi salvate', 'Keys exported', 'Ключей сохранено');
    const skipped = t('Messaggi non disponibili', 'Unavailable messages', 'Недоступных сообщений');
    const restored = t('Chiavi importate. Riapri le chat per leggere lo storico.',
        'Keys imported. Reopen chats to read restored history.',
        'Ключи импортированы. Откройте чаты заново, чтобы увидеть историю.');
    const working = t('Preparazione…', 'Working…', 'Подготовка…');
    const tooMany = t('Troppe chiavi per un singolo archivio.', 'Too many keys for one archive.',
        'Слишком много ключей для одного архива.');
    const empty = t('Nessuna chiave disponibile.', 'No accessible keys.', 'Нет доступных ключей.');
    const errorText = t('Esportazione non riuscita. Controlla la rete e riprova.',
        'Export failed. Check your connection and try again.',
        'Ошибка экспорта. Проверьте соединение и повторите попытку.');

    const panel = add(card, 'details', '', {id:'chatKeyPanel'});
    add(panel, 'summary', label);
    const box = add(panel, 'div', '', {className:'profile-form'});
    add(box, 'p', t(
        'Prima di cambiare dispositivo salva le chiavi dei messaggi che puoi leggere nelle chat e nei gruppi. Sono esclusi messaggi a scadenza, chat segrete e canali. Non vengono copiati i messaggi né le chiavi del dispositivo.',
        'Before switching devices, save keys for readable chat and group messages. Expiring messages, secret chats and channels are excluded. Messages and device keys are never copied.',
        'Перед сменой устройства сохраните ключи доступных сообщений и групп. Исчезающие сообщения, секретные чаты и каналы исключены. Сообщения и ключи устройства не копируются.'), {className:'muted'});
    add(box, 'p', t(
        'Conserva il file e il codice separatamente. Entrambi servono per importare le chiavi con lo stesso account. Ripeti il salvataggio per i nuovi messaggi.',
        'Store the file and code separately. Import requires both on the same account. Export again for newer messages.',
        'Храните файл и код отдельно. Для импорта нужны оба и тот же аккаунт. Повторите экспорт для новых сообщений.'));
    const save = add(box, 'button', t('Esporta chiavi', 'Export keys', 'Экспорт ключей'),
        {id:'chatExport', type:'button', className:'primary'});
    const download = add(box, 'a', t('Scarica di nuovo lo stesso file', 'Download the same file again',
        'Скачать тот же файл ещё раз'), {id:'chatDownload', className:'link', hidden:true, download:'aphrodite-history-keys.json'});
    const codeLabel = add(box, 'label', t('Codice di recupero', 'Recovery code', 'Код восстановления'), {hidden:true});
    const code = add(codeLabel, 'input', '', {readOnly:true, id:'chatExportCode', autocomplete:'off', dir:'ltr'});
    code.onclick = () => code.select();
    const file = add(add(box, 'label', t('File delle chiavi', 'Keys file', 'Файл ключей')), 'input', '',
        {type:'file', id:'chatImportFile', accept:'.json,application/json'});
    const secret = add(add(box, 'label', t('Codice da importare', 'Code to import', 'Код для импорта')), 'input', '',
        {type:'password', id:'chatImportCode', autocomplete:'off', maxLength:48, dir:'ltr'});
    const restore = add(box, 'button', t('Importa chiavi', 'Import keys', 'Импорт ключей'),
        {id:'chatImport', type:'button', className:'primary'});
    const status = add(box, 'output', '', {id:'chatTransferStatus'});
    status.setAttribute('role','status');
    card.hidden = false;
    let active;
    const wipe = () => {
        active?.abort();
        code.value = secret.value = file.value = status.textContent = '';
        codeLabel.hidden = true;
        if (!download.hidden) {
            URL.revokeObjectURL(download.href);
            download.removeAttribute('href');
            download.hidden = true;
        }
    };
    panel.ontoggle = () => { if (!panel.open) wipe(); };
    window.addEventListener('pagehide', wipe);
    if (location.hash === '#chatKeyTransfer') {
        panel.open = true;
        card.scrollIntoView();
    }
    const begin = () => {
        status.dataset.error = 'false';
        status.textContent = working;
        save.disabled = restore.disabled = true;
        if (rotate) rotate.disabled = true;
        active = new AbortController();
        return active.signal;
    };
    const finish = () => {
        save.disabled = restore.disabled = false;
        if (rotate) rotate.disabled = false;
        active = null;
    };
    const showError = text => {
        status.dataset.error = 'true';
        status.textContent = text;
    };

    // Keep the previous device key until publication, scan and local archive commit
    // have all succeeded. A retry resumes exactly that transition, even after reload.
    function deviceTransition(action, expected) {
        const current = 'box.chat-v1.' + owner, previous = 'retiring.chat-v1.' + owner;
        return new Promise((resolve,reject) => {
            const req = indexedDB.open('aphrodite_secret_keys',1);
            req.onupgradeneeded = () => req.result.createObjectStore('identity');
            req.onerror = req.onblocked = () => reject(Error());
            req.onsuccess = () => {
                const db = req.result;
                const tx = db.transaction('identity',action === 'check' ? 'readonly' : 'readwrite');
                const store = tx.objectStore('identity');
                const key = store.get(current), old = store.get(previous);
                let result;
                old.onsuccess = () => {
                    if (action === 'check') { result = !!old.result; return; }
                    if (!key.result) return tx.abort();
                    if (action === 'finish') {
                        if (!old.result || !nacl.verify(key.result,expected)) return tx.abort();
                        store.delete(previous);
                        return;
                    }
                    const device = old.result ? nacl.box.keyPair.fromSecretKey(key.result) : nacl.box.keyPair();
                    const retired = nacl.box.keyPair.fromSecretKey(old.result || key.result);
                    if (!old.result) {
                        store.add(key.result,previous);
                        store.put(device.secretKey,current);
                    }
                    result = {device, retired};
                };
                tx.oncomplete = () => { db.close(); resolve(result); };
                tx.onabort = () => { db.close(); reject(Error()); };
            };
        });
    }

    const notice = t(
        'Rinnova la chiave di questo browser per chat e gruppi. Gli altri vedranno un nuovo codice di sicurezza. Lo storico accessibile resta su questo dispositivo. La rotazione manuale non fornisce forward secrecy per singolo messaggio.',
        'Replace this browser’s chat and group key. Others will see a new safety code. Accessible history stays on this device. Manual replacement does not provide per-message forward secrecy.',
        'Замените ключ чатов и групп в этом браузере. Другие увидят новый код. Доступная история останется на устройстве. Ручная смена ключа не обеспечивает прямую секретность для каждого сообщения.');
    const warning = t(
        'Esporta prima le chiavi. I messaggi a scadenza, programmati, in transito o non accessibili potrebbero diventare illeggibili qui. Vuoi sostituire la chiave e ritirare quella precedente?',
        'Export keys first. Expiring, scheduled, in-flight or inaccessible messages may become unreadable here. Replace the key and retire the previous one?',
        'Сначала экспортируйте ключи. Исчезающие, отложенные, находящиеся в пути и недоступные сообщения могут стать нечитаемыми. Заменить ключ и удалить предыдущий?');
    const interrupted = t(
        'Rinnovo incompleto. Riprova qui per finire il trasferimento dello storico prima di rimuovere la vecchia chiave.',
        'Replacement incomplete. Retry here to finish moving history before removing the old key.',
        'Смена ключа не завершена. Повторите перенос истории до удаления старого ключа.');
    const complete = t(
        'Chiave rinnovata. Riapri le chat e verifica i nuovi codici. Chiavi dei messaggi conservate',
        'Key replaced. Reopen chats and verify the new codes. Message keys kept',
        'Ключ заменён. Откройте чаты заново и проверьте коды. Ключей сообщений сохранено');
    let rotate;
    if (replaceDevice) {
        add(box,'p',notice,{className:'muted'});
        rotate = add(box,'button',t('Rinnova chiave chat','Replace chat key','Сменить ключ чата'),
            {id:'chatRotate',type:'button',className:'link'});
        deviceTransition('check').then(pending => {
            if (pending && !active) showError(interrupted);
        }).catch(() => { rotate.disabled = true; });
        rotate.onclick = async () => {
            if (active || !window.confirm(warning)) return;
            wipe();
            const signal = begin();
            try {
                await replaceDevice(async publish => {
                    signal.throwIfAborted();
                    const {device, retired} = await deviceTransition('start');
                    try {
                        await publish(device);
                        const {keys, unavailable} = await scan(signal,retired);
                        if (unavailable) throw Error();
                        if (keys.size) await mergeKeys(keys,signal);
                        signal.throwIfAborted();
                        await deviceTransition('finish',device.secretKey);
                        status.textContent = complete + ' · ' + keys.size;
                    } finally {
                        retired.secretKey.fill(0);
                        device.secretKey.fill(0);
                    }
                });
            } catch { if (!signal.aborted) showError(interrupted); }
            finally { finish(); }
        };
    }

    async function scan(signal,retired) {
        const keys = new Map();
        let cursor = '', unavailable = 0;
        do {
            const response = await fetch('/web/chat/window' + cursor, {cache:'no-store', signal});
            if (!response.ok) throw Error();
            const page = await response.json();
            if (!Array.isArray(page.items)) throw Error();
            const results = await Promise.allSettled(page.items.map(row => recover(row,retired)));
            for (const result of results) {
                if (result.status === 'rejected') unavailable++;
                else if (result.value) keys.set(...result.value);
            }
            signal.throwIfAborted();
            if (keys.size > limit) throw Error(tooMany);
            status.textContent = working + ' ' + keys.size;
            if (!page.hasMore) break;
            const next = '?' + new URLSearchParams({before:page.before, beforeId:page.beforeId});
            if (!page.before || !page.beforeId || next === cursor) throw Error();
            cursor = next;
        } while (!signal.aborted);
        return {keys,unavailable};
    }

    save.onclick = async () => {
        wipe();
        const signal = begin();
        try {
            const {keys,unavailable} = await scan(signal);
            if (!keys.size) return showError(empty);
            const key = await C.generateAesKey();
            const body = await pack(keys, key);
            const recovery = await C.exportRawKey(key);
            if (signal.aborted) return;
            // Some browsers require a fresh tap after the asynchronous export.
            // Keep the identical file paired with its code until the panel closes.
            download.href = URL.createObjectURL(new Blob([JSON.stringify(body)], {type:'application/json'}));
            download.hidden = false;
            code.value = recovery;
            codeLabel.hidden = false;
            status.textContent = exported + ' · ' + keys.size + (unavailable ? ' · ' + skipped + ' ' + unavailable : '');
            download.click();
        } catch (error) { if (!signal.aborted) showError(error.message === tooMany ? tooMany : errorText); }
        finally { finish(); }
    };
    restore.onclick = async () => {
        const signal = begin();
        try {
            const source = file.files[0];
            if (!source || source.size > 8 * 1024 * 1024) throw Error();
            const data = JSON.parse(await source.text());
            if (signal.aborted) return;
            const count = await merge(data, secret.value.trim(), signal);
            if (!signal.aborted) status.textContent = restored + ' (' + count + ')';
        } catch { if (!signal.aborted) showError(invalid); }
        finally { file.value = secret.value = ''; finish(); }
    };
    return lookup;
};
