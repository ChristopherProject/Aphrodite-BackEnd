// secret-chat-backup.js — encrypted multi-device backup (passphrase + opaque server blob).
(function (global) {
    'use strict';

    const VERSION_KEY = 'aphrodite_secret_backup_version';
    const SALT_KEY = 'aphrodite_secret_backup_salt';
    let cachedPassphrase = null;
    let syncTimer = null;

    function setPassphrase(passphrase) {
        cachedPassphrase = passphrase || null;
    }

    function getPassphrase() {
        return cachedPassphrase;
    }

    async function ensurePassphrase(promptFn) {
        if (cachedPassphrase) return cachedPassphrase;
        const ask = promptFn || (() => prompt('Secret chat backup passphrase (same on every device):'));
        const p = ask();
        if (!p || !p.trim()) return null;
        cachedPassphrase = p.trim();
        return cachedPassphrase;
    }

    async function resolveSalt(remote) {
        if (remote && remote.ok && remote.salt) {
            localStorage.setItem(SALT_KEY, remote.salt);
            return remote.salt;
        }
        let salt = localStorage.getItem(SALT_KEY);
        if (!salt) {
            salt = SecretChatCrypto.randomSaltHex();
            localStorage.setItem(SALT_KEY, salt);
        }
        return salt;
    }

    async function pushBackup(userId, passphrase) {
        const pass = passphrase || cachedPassphrase;
        if (!pass) return { ok: false, reason: 'no_passphrase' };

        const remoteRes = await fetch('/web/secret-chat/backup');
        const remote = remoteRes.ok ? await remoteRes.json() : { ok: false };
        const localVersion = Number(localStorage.getItem(VERSION_KEY) || '0');
        if (remote.ok && remote.version && remote.version >= localVersion) {
            const localCount = await SecretChatStore.countMessages();
            if (localCount === 0) return { ok: false, reason: 'remote_newer' };
        }

        const salt = await resolveSalt(remote);
        const backupKey = await SecretChatCrypto.deriveBackupKey(pass, userId, salt);
        const payload = {
            messages: await SecretChatStore.exportAllMessages(),
            exportedAt: new Date().toISOString()
        };
        const { iv, ciphertext } = await SecretChatCrypto.encryptJson(backupKey, payload);
        const version = Date.now();
        const res = await fetch('/web/secret-chat/backup', {
            method: 'PUT',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ salt, iv, ciphertext, version })
        });
        if (!res.ok) return { ok: false, reason: 'upload_failed' };
        localStorage.setItem(VERSION_KEY, String(version));
        return { ok: true, version, count: payload.messages.length };
    }

    async function pullBackup(userId, passphrase) {
        const pass = passphrase || cachedPassphrase;
        if (!pass) return { ok: false, reason: 'no_passphrase' };

        const res = await fetch('/web/secret-chat/backup');
        if (!res.ok) return { ok: false, reason: 'fetch_failed' };
        const remote = await res.json();
        if (!remote.ok) return { ok: false, reason: 'no_backup' };

        localStorage.setItem(SALT_KEY, remote.salt);
        const backupKey = await SecretChatCrypto.deriveBackupKey(pass, userId, remote.salt);
        const data = await SecretChatCrypto.decryptJson(backupKey, remote.iv, remote.ciphertext);
        const merged = await SecretChatStore.importMessages(data.messages || []);
        localStorage.setItem(VERSION_KEY, String(remote.version || Date.now()));
        return { ok: true, merged, version: remote.version };
    }

    async function restoreIfEmpty(userId, promptFn) {
        const count = await SecretChatStore.countMessages();
        if (count > 0) return { ok: false, reason: 'local_exists' };
        const pass = await ensurePassphrase(promptFn);
        if (!pass) return { ok: false, reason: 'no_passphrase' };
        return pullBackup(userId, pass);
    }

    function scheduleSync(userId) {
        if (syncTimer) clearTimeout(syncTimer);
        syncTimer = setTimeout(async () => {
            if (!cachedPassphrase) return;
            try {
                await pushBackup(userId, cachedPassphrase);
            } catch (e) {
                console.warn('backup sync failed', e);
            }
        }, 3000);
    }

    global.SecretChatBackup = {
        setPassphrase,
        getPassphrase,
        ensurePassphrase,
        pushBackup,
        pullBackup,
        restoreIfEmpty,
        scheduleSync
    };
})(typeof window !== 'undefined' ? window : globalThis);
