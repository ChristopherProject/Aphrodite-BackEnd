// The QR contains only a digest of the two account IDs and public keys.
window.SecretUI = (() => {
    const lang = document.documentElement.lang.slice(0,2);
    const words = {
        it: {
            title:'Chat segreta', unavailable:'Chiave non disponibile su questo dispositivo',
            inactive:'Chat segreta attiva su un altro dispositivo', activate:'Sposta la chat segreta qui',
            switchKey:'I tuoi contatti dovranno verificare la nuova chiave. Continuare?',
            compare:'Confronta il codice di sicurezza', changed:'Chiave cambiata · invio sospeso', verified:'Identità verificata',
            hint:'Confrontate i codici di persona o tramite un canale fidato. Puoi anche leggere una foto del QR del contatto.',
            match:'I codici coincidono', scan:'Leggi QR', error:'Verifica non riuscita. Controlla il codice o la chiave.',
            backup:'Backup personale', info:'Copia manuale di tutte le tue chat segrete su questo dispositivo. Custodisci la chiave separatamente. Se la perdi non possiamo recuperarla.',
            newKey:'Genera chiave di recupero', saved:'Ho conservato la chiave', create:'Salva copia cifrata',
            replace:'La copia attuale sarà sostituita. Continuare?', restore:'Ripristina', legacy:'Importa vecchia copia con chiave del server',
            remove:'Elimina copia dal server', confirm:'Eliminare la copia dal server? I dati locali restano su questo dispositivo.',
            key:'Chiave di recupero', done:'Operazione completata', close:'Chiudi'
        },
        en: {
            title:'Secret chat', unavailable:'Key unavailable on this device', inactive:'Secret chat active on another device',
            activate:'Move secret chat here', switchKey:'Contacts must verify your new key. Continue?',
            compare:'Compare safety code', changed:'Key changed · sending paused', verified:'Identity verified',
            hint:'Compare codes in person or through a trusted channel. You can also read a photo of your contact’s QR code.',
            match:'Codes match', scan:'Read QR', error:'Verification failed. Check the code or key.',
            backup:'Personal backup', info:'Manual snapshot of all your secret chats on this device. Save the key separately. We cannot recover a lost key.',
            newKey:'Generate recovery key', saved:'I saved the key', create:'Save encrypted snapshot',
            replace:'Replace the current snapshot?', restore:'Restore', legacy:'Import old snapshot using the server key',
            remove:'Delete server copy', confirm:'Delete server copy? Local data stays on this device.',
            key:'Recovery key', done:'Completed', close:'Close'
        },
        ru: {
            title:'Секретный чат', unavailable:'Ключ недоступен на этом устройстве', inactive:'Чат активен на другом устройстве',
            activate:'Перенести секретный чат сюда', switchKey:'Контактам придётся проверить ваш новый ключ. Продолжить?',
            compare:'Сравнить код безопасности', changed:'Ключ изменён · отправка приостановлена', verified:'Личность подтверждена',
            hint:'Сравните коды лично или по доверенному каналу. Можно загрузить фото QR-кода собеседника.',
            match:'Коды совпадают', scan:'Считать QR', error:'Ошибка проверки. Проверьте код или ключ.',
            backup:'Личная копия', info:'Копия всех секретных чатов на этом устройстве. Храните ключ отдельно. Потерянный ключ нельзя восстановить.',
            newKey:'Создать ключ восстановления', saved:'Ключ сохранён', create:'Сохранить зашифрованную копию',
            replace:'Заменить текущую копию?', restore:'Восстановить', legacy:'Импорт старой копии с серверным ключом',
            remove:'Удалить копию с сервера', confirm:'Удалить копию с сервера? Локальные данные останутся.',
            key:'Ключ восстановления', done:'Готово', close:'Закрыть'
        }
    };
    const t = words[lang] || words.en;
    const bar = document.getElementById('safetyCheck');
    const dialog = document.createElement('dialog');
    dialog.className = 'device-dialog';
    dialog.id = 'secretPanel';
    document.body.append(dialog);
    let active, generation = 0;
    function warn(state) {
        if (state.peer !== active) return;
        bar.textContent = t[state.status];
        bar.dataset.status = state.status;
    }
    function select(peer) {
        active = peer;
        bar.hidden = !peer;
        if (dialog.open) dialog.close();
        if (!peer) return;
        bar.textContent = t.title;
        SecretIdentity.inspect(peer).then(warn).catch(() => {
            if (active === peer) bar.textContent = t.unavailable;
        });
    }
    document.addEventListener('visibilitychange', () => {
        if (active && !document.hidden && !dialog.open) select(active);
    });
    function node(tag, value = '', parent = dialog) {
        const element = document.createElement(tag);
        element.textContent = value;
        parent.append(element);
        return element;
    }
    async function readCode(file) {
        if (!file || file.size > 12000000) throw new Error();
        const bitmap = await createImageBitmap(file);
        const scale = Math.min(1, 1200 / Math.max(bitmap.width, bitmap.height));
        const canvas = document.createElement('canvas');
        canvas.width = bitmap.width * scale;
        canvas.height = bitmap.height * scale;
        const ctx = canvas.getContext('2d');
        ctx.drawImage(bitmap, 0, 0, canvas.width, canvas.height);
        bitmap.close();
        return jsQR(ctx.getImageData(0, 0, canvas.width, canvas.height).data, canvas.width, canvas.height)?.data;
    }
    dialog.onclose = () => { ++generation; dialog.replaceChildren(); };
    bar.onclick = async () => {
        const id = ++generation, peer = active;
        dialog.replaceChildren();
        const close = node('button', t.close);
        close.className = 'close-device';
        close.onclick = () => dialog.close();
        node('h3', t.title);
        const out = node('output');
        out.setAttribute('role','status');
        dialog.showModal();
        function button(label, name, action) {
            const b = node('button', label);
            b.id = name;
            b.onclick = async () => {
                b.disabled = true;
                out.textContent = '';
                try { await action(); } catch { out.textContent = t.error; }
                finally { b.disabled = false; }
            };
            return b;
        }
        try {
            const state = await SecretIdentity.inspect(peer);
            if (id !== generation) return;
            warn(state);
            node('strong', t[state.status]);
            if (state.status === 'inactive') {
                button(t.activate, 'activateSecret', async () => {
                    if (!confirm(t.switchKey)) return;
                    await SecretIdentity.activate();
                    select(peer);
                });
            } else {
                const expected = 'aphrodite:box1:' + state.code;
                const qr = qrcode(0, 'M');
                qr.addData(expected);
                qr.make();
                const image = node('img');
                image.src = qr.createDataURL(5);
                image.alt = 'QR';
                image.id = 'safetyQr';
                node('code', state.code.match(/.{4}/g).join(' ')).id = 'safetyCode';
                node('p', t.hint);
                const accept = async () => {
                    await SecretIdentity.verify(peer, state.code);
                    select(peer);
                };
                button(t.match, 'confirmIdentity', accept);
                const input = node('input', '', node('label', t.scan));
                input.type = 'file';
                input.accept = 'image/*';
                input.id = 'readSafetyQr';
                input.onchange = async () => {
                    try {
                        if (await readCode(input.files[0]) !== expected || id !== generation) throw new Error();
                        await accept();
                    } catch { out.textContent = t.error; }
                };
            }
        } catch { if (id === generation) node('p', t.unavailable); }
        if (id !== generation) return;
        node('h3', t.backup);
        node('p', t.info);
        const backup = window.SecretChatBackup;
        let row;
        try { row = await backup.meta(); }
        catch { out.textContent = t.error; return; }
        if (id !== generation) return;
        const result = () => {
            dialog.querySelectorAll('input').forEach(i => i.value = '');
            dialog.querySelectorAll('button:not(.close-device),input,code,img,label,p,strong,h3').forEach(i => i.remove());
            out.textContent = t.done;
        };
        if (row.ok) {
            node('small', new Date(row.updated_at * 1000).toLocaleString());
            const key = node('input');
            key.hidden = row.format === 1;
            key.type = 'password';
            key.autocomplete = 'off';
            key.id = 'restoreKey';
            key.placeholder = t.key;
            key.setAttribute('aria-label', t.key);
            button(row.format === 1 ? t.legacy : t.restore, 'restoreSnapshot', async () => {
                await backup.restore(key.value.trim(), row);
                if (id === generation) result();
            });
            button(t.remove, 'removeSnapshot', async () => {
                if (!confirm(t.confirm)) return;
                await backup.remove(row.version);
                if (id === generation) result();
            });
        }
        const generate = button(t.newKey, 'generateRecovery', async () => {
            const key = await backup.generate();
            if (id !== generation) return;
            generate.remove();
            const displayKey = node('code', key);
            displayKey.id = 'snapshotKey';
            displayKey.scrollIntoView({block:'nearest'});
            const saved = node('input', '', node('label', t.saved));
            saved.type = 'checkbox';
            saved.id = 'snapshotSaved';
            const save = button(t.create, 'createSnapshot', async () => {
                if (!saved.checked || (row.ok && !confirm(t.replace))) return;
                await backup.save(key, row.version || 0);
                if (id === generation) result();
            });
            save.disabled = true;
            saved.onchange = () => { save.disabled = !saved.checked; };
        });
    };
    return {select, warn, words:t};
})();
