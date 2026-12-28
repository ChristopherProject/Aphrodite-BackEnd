// Authenticated secret messages use TweetNaCl box. Attachments and personal snapshots use Web Crypto.
(function (global) {
    'use strict';

    const IDB_NAME = 'aphrodite_secret_keys';
    const IDB_STORE = 'identity';

    async function openKeyDb() {
        return new Promise((resolve, reject) => {
            const req = indexedDB.open(IDB_NAME, 1);
            req.onupgradeneeded = () => req.result.createObjectStore(IDB_STORE);
            req.onsuccess = () => resolve(req.result);
            req.onerror = () => reject(req.error);
        });
    }

    // The transaction prevents two tabs from publishing different identities on first use.
    async function identity(owner) {
        const db = await openKeyDb();
        try {
            return await new Promise((resolve, reject) => {
                const tx = db.transaction(IDB_STORE, 'readwrite');
                const store = tx.objectStore(IDB_STORE);
                const id = 'box.' + owner;
                let pair;
                const request = store.get(id);
                request.onsuccess = () => {
                    pair = request.result ? nacl.box.keyPair.fromSecretKey(request.result) : nacl.box.keyPair();
                    if (!request.result) store.add(pair.secretKey, id);
                };
                tx.oncomplete = () => resolve(pair);
                tx.onabort = () => reject(tx.error);
            });
        } finally { db.close(); }
    }

    function seal(key, peer, data) {
        const nonce = nacl.randomBytes(nacl.box.nonceLength);
        return {iv:bytesToBase64(nonce), ciphertext:bytesToBase64(
            nacl.box(utf8(JSON.stringify(data)), nonce, peer, key))};
    }

    function open(key, peer, payload) {
        const decoded = nacl.box.open(base64ToBytes(payload.ciphertext), base64ToBytes(payload.iv), peer, key);
        if (!decoded) throw new Error('Unverified message');
        return JSON.parse(new TextDecoder().decode(decoded));
    }

    async function generateAesKey() {
        return crypto.subtle.generateKey({ name: 'AES-GCM', length: 256 }, true, ['encrypt', 'decrypt']);
    }

    async function exportRawKey(aesKey) {
        const raw = await crypto.subtle.exportKey('raw', aesKey);
        return bytesToBase64(new Uint8Array(raw));
    }

    async function importRawKey(b64) {
        return crypto.subtle.importKey(
            'raw', base64ToBytes(b64), { name: 'AES-GCM', length: 256 }, true, ['encrypt', 'decrypt']
        );
    }

    async function encryptBinary(aesKey, bytes) {
        const iv = crypto.getRandomValues(new Uint8Array(12));
        const ct = await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, aesKey, bytes);
        return {
            iv: bytesToBase64(iv),
            ciphertext: bytesToBase64(new Uint8Array(ct))
        };
    }

    async function decryptBinary(aesKey, ivB64, ciphertextB64) {
        return crypto.subtle.decrypt(
            { name: 'AES-GCM', iv: base64ToBytes(ivB64) },
            aesKey,
            base64ToBytes(ciphertextB64)
        );
    }

    async function encryptJson(aesKey, obj) {
        return encryptBinary(aesKey, utf8(JSON.stringify(obj)));
    }

    async function decryptJson(aesKey, ivB64, ciphertextB64) {
        const buf = await decryptBinary(aesKey, ivB64, ciphertextB64);
        return JSON.parse(new TextDecoder().decode(buf));
    }

    function tryParseSecretPayload(plaintext) {
        if (!plaintext || plaintext[0] !== '{') return { kind: 'text', text: plaintext || '' };
        try {
            const obj = JSON.parse(plaintext);
            if (obj && obj.kind === 'media') return obj;
        } catch (_) { /* plain text */ }
        return { kind: 'text', text: plaintext };
    }

    function utf8(s) { return new TextEncoder().encode(s); }

    function bytesToBase64(bytes) {
        let bin = '';
        bytes.forEach(b => { bin += String.fromCharCode(b); });
        return btoa(bin);
    }

    function base64ToBytes(b64) {
        const bin = atob(b64);
        const out = new Uint8Array(bin.length);
        for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
        return out;
    }

    global.SecretChatCrypto = {
        identity, seal, open,
        generateAesKey,
        exportRawKey,
        importRawKey,
        encryptBinary,
        decryptBinary,
        encryptJson,
        decryptJson,
        tryParseSecretPayload,
        base64ToBytes,
        bytesToBase64
    };
})(typeof window !== 'undefined' ? window : globalThis);
