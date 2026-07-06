// secret-chat-crypto.js — E2E encryption (ECDH P-256 + AES-GCM). Private keys stay in IndexedDB.
(function (global) {
    'use strict';

    const IDB_NAME = 'aphrodite_secret_keys';
    const IDB_STORE = 'identity';
    const PBKDF2_ITERATIONS = 310000;

    async function openKeyDb() {
        return new Promise((resolve, reject) => {
            const req = indexedDB.open(IDB_NAME, 1);
            req.onupgradeneeded = () => req.result.createObjectStore(IDB_STORE);
            req.onsuccess = () => resolve(req.result);
            req.onerror = () => reject(req.error);
        });
    }

    async function loadPrivateKeyJwk() {
        const db = await openKeyDb();
        return new Promise((resolve, reject) => {
            const tx = db.transaction(IDB_STORE, 'readonly');
            const req = tx.objectStore(IDB_STORE).get('private');
            req.onsuccess = () => resolve(req.result || null);
            req.onerror = () => reject(req.error);
        });
    }

    async function savePrivateKeyJwk(jwk) {
        const db = await openKeyDb();
        return new Promise((resolve, reject) => {
            const tx = db.transaction(IDB_STORE, 'readwrite');
            tx.objectStore(IDB_STORE).put(jwk, 'private');
            tx.oncomplete = () => resolve();
            tx.onerror = () => reject(tx.error);
        });
    }

    async function ensureIdentityKeyPair() {
        const existing = await loadPrivateKeyJwk();
        if (existing) {
            const privateKey = await crypto.subtle.importKey(
                'jwk', existing, { name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveKey']
            );
            const publicJwk = await publicJwkFromPrivate(existing);
            const publicKey = await crypto.subtle.importKey(
                'jwk', publicJwk, { name: 'ECDH', namedCurve: 'P-256' }, true, []
            );
            return { privateKey, publicKey };
        }
        const pair = await crypto.subtle.generateKey(
            { name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveKey']
        );
        const exported = await crypto.subtle.exportKey('jwk', pair.privateKey);
        await savePrivateKeyJwk(exported);
        return pair;
    }

    async function publicJwkFromPrivate(privateJwk) {
        const pub = Object.assign({}, privateJwk);
        delete pub.d;
        pub.key_ops = [];
        return pub;
    }

    async function exportPublicKeySpki(publicKey) {
        const spki = await crypto.subtle.exportKey('spki', publicKey);
        return bytesToBase64(new Uint8Array(spki));
    }

    async function importPeerPublicKeySpki(b64) {
        const raw = base64ToBytes(b64);
        return crypto.subtle.importKey('spki', raw, { name: 'ECDH', namedCurve: 'P-256' }, true, []);
    }

    async function deriveAesKey(privateKey, peerPublicKey) {
        return crypto.subtle.deriveKey(
            { name: 'ECDH', public: peerPublicKey },
            privateKey,
            { name: 'AES-GCM', length: 256 },
            false,
            ['encrypt', 'decrypt']
        );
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

    function randomSaltHex() {
        const buf = crypto.getRandomValues(new Uint8Array(16));
        return bytesToHex(buf);
    }

    async function deriveBackupKey(passphrase, userId, saltHex) {
        const keyMaterial = await crypto.subtle.importKey(
            'raw', utf8(passphrase), 'PBKDF2', false, ['deriveKey']
        );
        return crypto.subtle.deriveKey(
            {
                name: 'PBKDF2',
                salt: utf8(userId + ':' + saltHex),
                iterations: PBKDF2_ITERATIONS,
                hash: 'SHA-256'
            },
            keyMaterial,
            { name: 'AES-GCM', length: 256 },
            false,
            ['encrypt', 'decrypt']
        );
    }

    async function encryptMessage(aesKey, plaintext) {
        return encryptBinary(aesKey, utf8(plaintext)).then(r => ({
            iv: r.iv,
            ciphertext: r.ciphertext
        }));
    }

    async function decryptMessage(aesKey, ivB64, ciphertextB64) {
        const plain = await decryptBinary(aesKey, ivB64, ciphertextB64);
        return new TextDecoder().decode(plain);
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

    function bytesToHex(bytes) {
        return Array.from(bytes).map(b => b.toString(16).padStart(2, '0')).join('');
    }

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
        ensureIdentityKeyPair,
        exportPublicKeySpki,
        importPeerPublicKeySpki,
        deriveAesKey,
        generateAesKey,
        exportRawKey,
        importRawKey,
        randomSaltHex,
        deriveBackupKey,
        encryptMessage,
        decryptMessage,
        encryptBinary,
        decryptBinary,
        encryptJson,
        decryptJson,
        tryParseSecretPayload,
        base64ToBytes,
        bytesToBase64
    };
})(typeof window !== 'undefined' ? window : globalThis);
