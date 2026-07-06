// secret-chat.js — E2E secret chat: WS relay only, history in IndexedDB + encrypted backup.
(function (global) {
    'use strict';

    const sessionKeys = new Map();
    const mediaUrlCache = new Map();
    let initialized = false;

    async function init(userId) {
        if (initialized) return;
        const { privateKey, publicKey } = await SecretChatCrypto.ensureIdentityKeyPair();
        const spki = await SecretChatCrypto.exportPublicKeySpki(publicKey);
        await fetch('/web/secret-chat/keys', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ publicKey: spki })
        });
        initialized = true;
        if (userId) {
            SecretChatBackup.restoreIfEmpty(userId).catch(() => {});
        }
        return { privateKey, publicKey };
    }

    async function sessionKeyForPeer(meId, peerId, privateKey) {
        if (sessionKeys.has(peerId)) return sessionKeys.get(peerId);
        const res = await fetch(`/web/secret-chat/keys/${peerId}`);
        if (!res.ok) throw new Error('peer E2E key unavailable');
        const json = await res.json();
        const peerPub = await SecretChatCrypto.importPeerPublicKeySpki(json.public_key);
        const aes = await SecretChatCrypto.deriveAesKey(privateKey, peerPub);
        sessionKeys.set(peerId, aes);
        return aes;
    }

    function uuid() {
        return crypto.randomUUID ? crypto.randomUUID()
            : 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, c => {
                const r = Math.random() * 16 | 0;
                return (c === 'x' ? r : (r & 0x3 | 0x8)).toString(16);
            });
    }

    async function sendSecretMessage(meId, peerId, plaintext, privateKey) {
        const aes = await sessionKeyForPeer(meId, peerId, privateKey);
        const { iv, ciphertext } = await SecretChatCrypto.encryptMessage(aes, plaintext);
        const id = uuid();
        const timestamp = new Date().toISOString();
        const payload = { id, iv, ciphertext, timestamp };
        const envelope = { type: 'secret-message', to: peerId, payload };

        const record = {
            id,
            from: meId,
            to: peerId,
            plaintext,
            timestamp,
            mine: true,
            delivered: false
        };
        await SecretChatStore.saveMessage(meId, peerId, record);

        if (global.APHRODITE_SIGNALING && global.APHRODITE_SIGNALING.send(envelope)) {
            record.delivered = true;
            await SecretChatStore.saveMessage(meId, peerId, record);
            SecretChatBackup.scheduleSync(meId);
            return record;
        }

        await SecretChatStore.queueOutbox(Object.assign({ id: payload.id, to: peerId }, envelope));
        SecretChatBackup.scheduleSync(meId);
        return record;
    }

    async function sendSecretMedia(meId, peerId, fileOrBlob, privateKey, meta) {
        const mime = (meta && meta.mime) || fileOrBlob.type || 'application/octet-stream';
        const name = (meta && meta.name) || (fileOrBlob.name || 'file');
        const bytes = fileOrBlob instanceof ArrayBuffer
            ? new Uint8Array(fileOrBlob)
            : new Uint8Array(await fileOrBlob.arrayBuffer());

        const fileKey = await SecretChatCrypto.generateAesKey();
        const encrypted = await SecretChatCrypto.encryptBinary(fileKey, bytes);
        const encBytes = SecretChatCrypto.base64ToBytes(encrypted.ciphertext);
        const blob = new Blob([encBytes], { type: 'application/octet-stream' });
        const fd = new FormData();
        fd.append('file', blob, name + '.enc');

        const up = await fetch('/web/secret-chat/media', { method: 'POST', body: fd });
        if (!up.ok) throw new Error('encrypted media upload failed');
        const { url } = await up.json();

        const payload = JSON.stringify({
            kind: 'media',
            url,
            fileIv: encrypted.iv,
            fileKey: await SecretChatCrypto.exportRawKey(fileKey),
            mime,
            name
        });
        return sendSecretMessage(meId, peerId, payload, privateKey);
    }

    async function decryptIncoming(meId, peerId, payload, privateKey) {
        const aes = await sessionKeyForPeer(meId, peerId, privateKey);
        const plaintext = await SecretChatCrypto.decryptMessage(aes, payload.iv, payload.ciphertext);
        const record = {
            id: payload.id,
            from: peerId,
            to: meId,
            plaintext,
            timestamp: payload.timestamp || new Date().toISOString(),
            mine: false
        };
        await SecretChatStore.saveMessage(meId, peerId, record);
        SecretChatBackup.scheduleSync(meId);
        return record;
    }

    async function loadConversation(meId, peerId) {
        return SecretChatStore.listMessages(meId, peerId);
    }

    async function flushOutbox(meId, peerId, privateKey) {
        if (!global.APHRODITE_SIGNALING) return;
        const pending = await SecretChatStore.listOutbox(peerId);
        for (const item of pending) {
            if (global.APHRODITE_SIGNALING.send(item)) {
                await SecretChatStore.removeOutbox(item.id);
            }
        }
    }

    async function decryptMediaBlob(meta) {
        const cacheKey = meta.url + ':' + meta.fileIv;
        if (mediaUrlCache.has(cacheKey)) return mediaUrlCache.get(cacheKey);

        const res = await fetch(meta.url);
        if (!res.ok) throw new Error('media fetch failed');
        const encBytes = new Uint8Array(await res.arrayBuffer());
        const fileKey = await SecretChatCrypto.importRawKey(meta.fileKey);
        const plainBuf = await crypto.subtle.decrypt(
            { name: 'AES-GCM', iv: SecretChatCrypto.base64ToBytes(meta.fileIv) },
            fileKey,
            encBytes
        );
        const blob = new Blob([plainBuf], { type: meta.mime || 'application/octet-stream' });
        const objectUrl = URL.createObjectURL(blob);
        mediaUrlCache.set(cacheKey, objectUrl);
        return objectUrl;
    }

    function parsePayload(plaintext) {
        return SecretChatCrypto.tryParseSecretPayload(plaintext);
    }

    global.SecretChat = {
        init,
        sendSecretMessage,
        sendSecretMedia,
        decryptIncoming,
        loadConversation,
        flushOutbox,
        decryptMediaBlob,
        parsePayload,
        clearSessionCache: () => sessionKeys.clear()
    };
})(typeof window !== 'undefined' ? window : globalThis);
