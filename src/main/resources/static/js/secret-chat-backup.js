// secret-chat-backup.js — automatic encrypted backup (server issues key, user does nothing).
(function (global) {
    'use strict';

    const VERSION_KEY = 'aphrodite_secret_backup_version';
    let cachedBackupKey = null;
    let syncTimer = null;

    async function fetchBackupKey() {
        if (cachedBackupKey) return cachedBackupKey;
        const res = await fetch('/web/secret-chat/backup-key');
        if (!res.ok) throw new Error('backup key unavailable');
        const json = await res.json();
        if (!json.ok || !json.backupKey) throw new Error('backup key missing');
        cachedBackupKey = await SecretChatCrypto.importRawKey(json.backupKey);
        return cachedBackupKey;
    }

    async function remoteBackupMeta() {
        const res = await fetch('/web/secret-chat/backup');
        if (!res.ok) return { ok: false };
        return res.json();
    }

    async function pushBackup() {
        const backupKey = await fetchBackupKey();
        const remote = await remoteBackupMeta();
        const localVersion = Number(localStorage.getItem(VERSION_KEY) || '0');
        if (remote.ok && remote.version > localVersion) {
            const localCount = await SecretChatStore.countMessages();
            if (localCount === 0) {
                await pullBackup(backupKey, remote);
                return { ok: true, pulled: true };
            }
        }
        const payload = {
            messages: await SecretChatStore.exportAllMessages(),
            exportedAt: new Date().toISOString()
        };
        const { iv, ciphertext } = await SecretChatCrypto.encryptJson(backupKey, payload);
        const version = Date.now();
        const res = await fetch('/web/secret-chat/backup', {
            method: 'PUT',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ iv, ciphertext, version })
        });
        if (!res.ok) return { ok: false };
        localStorage.setItem(VERSION_KEY, String(version));
        return { ok: true, version, count: payload.messages.length };
    }

    async function pullBackup(backupKey, remote) {
        const meta = remote || await remoteBackupMeta();
        if (!meta.ok) return { ok: false, reason: 'no_backup' };
        const key = backupKey || await fetchBackupKey();
        const data = await SecretChatCrypto.decryptJson(key, meta.iv, meta.ciphertext);
        const merged = await SecretChatStore.importMessages(data.messages || []);
        localStorage.setItem(VERSION_KEY, String(meta.version || Date.now()));
        return { ok: true, merged, version: meta.version };
    }

    /** Called once after login — restores cloud history when this device is empty. */
    async function autoSetup() {
        try {
            const backupKey = await fetchBackupKey();
            const remote = await remoteBackupMeta();
            const localVersion = Number(localStorage.getItem(VERSION_KEY) || '0');
            const localCount = await SecretChatStore.countMessages();
            if (remote.ok && (localCount === 0 || remote.version > localVersion)) {
                await pullBackup(backupKey, remote);
            } else if (localCount > 0) {
                await pushBackup();
            }
        } catch (e) {
            console.warn('secret backup auto-setup skipped', e);
        }
    }

    function scheduleSync() {
        if (syncTimer) clearTimeout(syncTimer);
        syncTimer = setTimeout(() => {
            pushBackup().catch(e => console.warn('backup sync failed', e));
        }, 3000);
    }

    global.SecretChatBackup = {
        autoSetup,
        scheduleSync
    };
})(typeof window !== 'undefined' ? window : globalThis);
