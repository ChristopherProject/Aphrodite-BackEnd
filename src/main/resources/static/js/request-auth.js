// request-auth.js — symmetric chain ratchet signing for /api/* clients.
// Requires chain bootstrap material (chainKeyId, chainKey, chainIndex) from login
// or POST /api/auth/chain/bootstrap.
(function (global) {
    'use strict';

    const HEADER_KEY_ID = 'X-Chain-Key-Id';
    const HEADER_INDEX = 'X-Chain-Index';
    const HEADER_TIMESTAMP = 'X-Chain-Timestamp';
    const HEADER_SIGNATURE = 'X-Chain-Signature';

    let state = loadState();

    function loadState() {
        try {
            const raw = sessionStorage.getItem('aphrodite_chain');
            return raw ? JSON.parse(raw) : null;
        } catch (_) {
            return null;
        }
    }

    function persistState() {
        if (state) sessionStorage.setItem('aphrodite_chain', JSON.stringify(state));
        else sessionStorage.removeItem('aphrodite_chain');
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
        const path = signingPath(url);
        const payload = method.toUpperCase() + '\n' + path + '\n' + timestamp + '\n' + (body || '');
        const signature = await hmacSha256(messageKey, utf8(payload));

        const headers = {
            [HEADER_KEY_ID]: state.keyId,
            [HEADER_INDEX]: String(state.index),
            [HEADER_TIMESTAMP]: String(timestamp),
            [HEADER_SIGNATURE]: bytesToHex(signature)
        };

        state.chainKey = nextChainKey;
        state.index += 1;
        persistState();
        return headers;
    }

    /**
     * Drop-in fetch wrapper: signs the request then sends it.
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
