// secret-chat.js — E2E secret chat: WS relay only, history in IndexedDB.
(function (global) {
    'use strict';

    const sessionKeys = new Map(); // peerId -> CryptoKey AES
    let initialized = false;

    async function init() {
        if (initialized) return;
        const { privateKey, publicKey } = await SecretChatCrypto.ensureIdentityKeyPair();
        const spki = await SecretChatCrypto.exportPublicKeySpki(publicKey);
        await fetch('/web/secret-chat/keys', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ publicKey: spki })
        });
        initialized = true;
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
            return record;
        }

        await SecretChatStore.queueOutbox(Object.assign({ id: payload.id, to: peerId }, envelope));
        return record;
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

    global.SecretChat = {
        init,
        sendSecretMessage,
        decryptIncoming,
        loadConversation,
        flushOutbox,
        clearSessionCache: () => sessionKeys.clear()
    };
})(typeof window !== 'undefined' ? window : globalThis);
