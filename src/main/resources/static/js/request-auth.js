// request-auth.js — symmetric chain ratchet signing for /api/* clients.
// Root chain keys rotate on JWT refresh, every 15m, and after 500 requests.
(function (global) {
    'use strict';

    const HEADER_KEY_ID = 'X-Chain-Key-Id';
    const HEADER_INDEX = 'X-Chain-Index';
    const HEADER_TIMESTAMP = 'X-Chain-Timestamp';
    const HEADER_NONCE = 'X-Chain-Nonce';
    const HEADER_SIGNATURE = 'X-Chain-Signature';
    const ROTATION_REQUIRED = 'chain rotation required';
    const REFRESH_TOKEN_KEY = 'aphrodite_refresh_token';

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

    /** Store bootstrap + refresh token from login / register / refresh responses. */
    function initSession(authResponse) {
        if (!authResponse) return;
        if (authResponse.refreshToken) setRefreshToken(authResponse.refreshToken);
        initChain(authResponse);
    }
    function initChain(bootstrap) {
        if (!bootstrap || !bootstrap.chainKeyId || !bootstrap.chainKey) return;
        state = {
            keyId: bootstrap.chainKeyId,
            chainKey: base64ToBytes(bootstrap.chainKey),
            index: bootstrap.chainIndex != null ? bootstrap.chainIndex : 0
        };
        persistState();
    }

    function setRefreshToken(token) {
        if (token) sessionStorage.setItem(REFRESH_TOKEN_KEY, token);
    }

    function getRefreshToken() {
        return sessionStorage.getItem(REFRESH_TOKEN_KEY);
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

    /** Rotate root chain key via refresh token (same flow as JWT refresh). */
    async function rotateChainViaRefresh() {
        const refreshToken = getRefreshToken();
        if (!refreshToken) throw new Error('no refresh token for chain rotation');
        const res = await fetch('/api/auth/refresh', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ refreshToken })
        });
        if (!res.ok) throw new Error('chain rotation via refresh failed');
        const json = await res.json();
        if (json.refreshToken) setRefreshToken(json.refreshToken);
        initSession(json);
        return json;
    }

    /**
     * Drop-in fetch wrapper with automatic chain rotation on expiry.
     */
    async function signedFetch(url, options, _retried) {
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
        const res = await fetch(url, options);

        if (!_retried && res.status === 401) {
            try {
                const err = await res.clone().json();
                if (err.message === ROTATION_REQUIRED && getRefreshToken()) {
                    await rotateChainViaRefresh();
                    return signedFetch(url, options, true);
                }
            } catch (_) { /* not a rotation error */ }
        }
        if (res.status === 429) {
            try {
                const err = await res.clone().json();
                const waitMs = err.retryAfterMs || 20000;
                await new Promise(r => setTimeout(r, waitMs));
                return signedFetch(url, options, _retried);
            } catch (_) { /* give up */ }
        }
        return res;
    }

    global.AphroditeRequestAuth = {
        initSession,
        initChain,
        setRefreshToken,
        clearChain,
        signedFetch,
        rotateChainViaRefresh,
        hasChain: () => !!state
    };
})(typeof window !== 'undefined' ? window : globalThis);
