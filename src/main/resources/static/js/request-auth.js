// request-auth.js — symmetric chain ratchet signing for /api/* clients.
// Every request gets a fresh nonce + a new HMAC key (ratchet index advances).
// Replaying a captured request fails even with a valid JWT.
(function (global) {
    'use strict';

    const HEADER_KEY_ID = 'X-Chain-Key-Id';
    const HEADER_INDEX = 'X-Chain-Index';
    const HEADER_TIMESTAMP = 'X-Chain-Timestamp';
    const HEADER_NONCE = 'X-Chain-Nonce';
    const HEADER_SIGNATURE = 'X-Chain-Signature';

    let state = loadState();

    function loadState() {
        try {
            const raw = sessionStorage.getItem('aphrodite_chain');
            if (!raw) return null;
            const parsed = JSON.parse(raw);
            if (parsed.chainKey && typeof parsed.chainKey === 'string') {
                parsed.chainKey = base64ToBytes(parsed.chainKey);
            }
            return parsed;
        } catch (_) {
            return null;
        }
    }

    function persistState() {
        if (!state) {
            sessionStorage.removeItem('aphrodite_chain');
            return;
        }
        sessionStorage.setItem('aphrodite_chain', JSON.stringify({
            keyId: state.keyId,
            chainKey: bytesToBase64(state.chainKey),
            index: state.index
        }));
    }

    function bytesToBase64(bytes) {
        let bin = '';
        bytes.forEach(b => { bin += String.fromCharCode(b); });
        return btoa(bin);
    }

    /** Store bootstrap material returned by the server (base64 chain key). */
    function initChain(bootstrap) {
        if (!bootstrap || !bootstrap.chainKeyId || !bootstrap.chainKey) return;
        state = {
            keyId: bootstrap.chainKeyId,
            chainKey: base64ToBytes(bootstrap.chainKey),
            index: bootstrap.chainIndex != null ? bootstrap.chainIndex : 0
        };
        persistState();
    }

    function clearChain() {
        state = null;
        persistState();
    }

    async function hmacSha256(keyBytes, dataBytes) {
        const key = await crypto.subtle.importKey(
            'raw', keyBytes, { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']
        );
        const sig = await crypto.subtle.sign('HMAC', key, dataBytes);
        return new Uint8Array(sig);
    }

    function utf8(s) {
        return new TextEncoder().encode(s);
    }

    function base64ToBytes(b64) {
        const bin = atob(b64);
        const out = new Uint8Array(bin.length);
        for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
        return out;
    }

    function bytesToHex(bytes) {
        return Array.from(bytes).map(b => b.toString(16).padStart(2, '0')).join('');
    }

    function randomNonceHex() {
        const buf = new Uint8Array(16);
        crypto.getRandomValues(buf);
        return bytesToHex(buf);
    }

    async function deriveMessageKey(chainKey) {
        return hmacSha256(chainKey, utf8('message'));
    }

    async function deriveNextChainKey(chainKey) {
        return hmacSha256(chainKey, utf8('chain'));
    }

    function signingPath(url) {
        const u = new URL(url, global.location.origin);
        return u.pathname + (u.search || '');
    }

    async function signRequest(method, url, body) {
        if (!state) throw new Error('chain not bootstrapped');
        const messageKey = await deriveMessageKey(state.chainKey);
        const nextChainKey = await deriveNextChainKey(state.chainKey);
        const timestamp = Math.floor(Date.now() / 1000);
        const nonce = randomNonceHex();
        const path = signingPath(url);
        const payload = method.toUpperCase() + '\n' + path + '\n' + timestamp + '\n' + nonce + '\n' + (body || '');
        const signature = await hmacSha256(messageKey, utf8(payload));

        const headers = {
            [HEADER_KEY_ID]: state.keyId,
            [HEADER_INDEX]: String(state.index),
            [HEADER_TIMESTAMP]: String(timestamp),
            [HEADER_NONCE]: nonce,
            [HEADER_SIGNATURE]: bytesToHex(signature)
        };

        state.chainKey = nextChainKey;
        state.index += 1;
        persistState();
        return headers;
    }

    /**
     * Drop-in fetch wrapper: signs each request with a unique nonce + ratchet key.
     * @param {string} url absolute or relative URL
     * @param {RequestInit} options standard fetch options
     */
    async function signedFetch(url, options) {
        options = options || {};
        const method = options.method || 'GET';
        let body = options.body;
        if (body != null && typeof body !== 'string') {
            body = JSON.stringify(body);
            options.body = body;
            options.headers = Object.assign({ 'Content-Type': 'application/json' }, options.headers || {});
        }
        const chainHeaders = await signRequest(method, url, body || '');
        options.headers = Object.assign({}, options.headers || {}, chainHeaders);
        return fetch(url, options);
    }

    global.AphroditeRequestAuth = {
        initChain,
        clearChain,
        signedFetch,
        hasChain: () => !!state
    };
})(typeof window !== 'undefined' ? window : globalThis);
