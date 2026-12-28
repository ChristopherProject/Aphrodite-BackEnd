// User-triggered snapshots. A recovery key is never submitted with a new backup.
window.SecretChatBackup = (() => {
    const C = window.SecretChatCrypto;
    const owner = window.APHRODITE.meId;
    const path = '/web/secret-chat/backup';
    async function request(url, options) {
        const response = await fetch(url, {cache:'no-store', ...options});
        if (!response.ok) throw new Error('Snapshot not available');
        return response.json();
    }
    const meta = () => request(path);
    const generate = async () => C.exportRawKey(await C.generateAesKey());
    async function save(key, expected) {
        const messages = await SecretChatStore.exportAllMessages();
        if (!messages.length) throw new Error('Empty snapshot');
        const version = Math.max(expected + 1, Date.now());
        const snapshot = await C.encryptJson(await C.importRawKey(key), {owner, version, messages});
        await request(path, {method:'PUT', headers:{'Content-Type':'application/json'},
            body:JSON.stringify({...snapshot, format:2, version, expected})});
    }
    async function restore(key, row) {
        if (!row.ok || ![1,2].includes(row.format)) throw new Error('Snapshot not available');
        if (row.format === 1) key = (await request('/web/secret-chat/legacy-recovery', {method:'POST'})).backupKey;
        const data = await C.decryptJson(await C.importRawKey(key), row.iv, row.ciphertext);
        if (!Array.isArray(data.messages) || (row.format === 2 &&
            (data.owner !== owner || data.version !== row.version))) throw new Error('Invalid snapshot');
        await SecretChatStore.importMessages(data.messages);
        document.dispatchEvent(new Event('secret-restored'));
    }
    const remove = version => request(path + '?version=' + encodeURIComponent(version), {method:'DELETE'});
    return {meta, generate, save, restore, remove};
})();
