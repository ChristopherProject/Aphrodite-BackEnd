// request-auth.js — chain ratchet for /api/* and signed signaling envelopes (SSE/HTTP).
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
            if (parsed.wsChainKey && typeof parsed.wsChainKey === 'string') {
                parsed.wsChainKey = base64ToBytes(parsed.wsChainKey);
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
            index: state.index,
            wsChainKey: bytesToBase64(state.wsChainKey),
            wsIndex: state.wsIndex
        }));
    }

    async function deriveWsBootstrap(chainKey) {
        return hmacSha256(chainKey, utf8('ws-bootstrap'));
    }

    async function deriveWsMessageKey(wsChainKey) {
        return hmacSha256(wsChainKey, utf8('ws-message'));
    }

    async function deriveNextWsChainKey(wsChainKey) {
        return hmacSha256(wsChainKey, utf8('ws-chain'));
    }

    function bytesToBase64(bytes) {
        let bin = '';
        bytes.forEach(b => { bin += String.fromCharCode(b); });
        return btoa(bin);
    }

    /** Store bootstrap + refresh token from login / register / refresh responses. */
    function initSession(authResponse) {
        if (!authResponse) return Promise.resolve();
        if (authResponse.refreshToken) setRefreshToken(authResponse.refreshToken);
        return initChain(authResponse);
    }
    async function initChain(bootstrap) {
        if (!bootstrap || !bootstrap.chainKeyId || !bootstrap.chainKey) return;
        const chainKey = base64ToBytes(bootstrap.chainKey);
        state = {
            keyId: bootstrap.chainKeyId,
            chainKey: chainKey,
            index: bootstrap.chainIndex != null ? bootstrap.chainIndex : 0,
            wsChainKey: await deriveWsBootstrap(chainKey),
            wsIndex: 0
        };
        persistState();
    }

    /** Bootstrap chain material for the browser session (cookie auth). */
    async function ensureChain() {
        if (state) return;
        const res = await fetch('/web/auth/chain', { method: 'POST' });
        if (!res.ok) throw new Error('chain bootstrap failed');
        const json = await res.json();
        if (!json.ok) throw new Error(json.error || 'chain bootstrap failed');
        await initChain(json);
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

    /** Signs a signaling envelope with the independent WS ratchet counter (SSE/HTTP transport). */
    async function signSignalingEnvelope(payload) {
        if (!state) throw new Error('chain not bootstrapped');
        const body = JSON.stringify(payload);
        const type = payload.type;
        const to = payload.to;
        const timestamp = Math.floor(Date.now() / 1000);
        const nonce = randomNonceHex();
        const messageKey = await deriveWsMessageKey(state.wsChainKey);
        const nextWsChainKey = await deriveNextWsChainKey(state.wsChainKey);
        const signingPayload = 'WS\n' + type + '\n' + to + '\n' + timestamp + '\n' + nonce + '\n' + body;
        const signature = await hmacSha256(messageKey, utf8(signingPayload));
        const index = state.wsIndex;

        state.wsChainKey = nextWsChainKey;
        state.wsIndex += 1;
        persistState();

        const signed = JSON.parse(body);
        signed._auth = {
            keyId: state.keyId,
            index: String(index),
            timestamp: String(timestamp),
            nonce: nonce,
            signature: bytesToHex(signature)
        };
        return signed;
    }

    /** Re-bootstrap WS/HTTP chain via cookie refresh (browser UI). */
    async function rotateChainViaWebRefresh() {
        const res = await fetch('/web/auth/refresh', { method: 'POST' });
        if (!res.ok) throw new Error('chain rotation via web refresh failed');
        const json = await res.json();
        if (!json.ok) throw new Error(json.error || 'chain rotation failed');
        await initChain(json);
        return json;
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
        await initSession(json);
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
        return res;
    }

    global.AphroditeRequestAuth = {
        initSession,
        initChain,
        setRefreshToken,
        clearChain,
        signedFetch,
        signSignalingEnvelope,
        signWsFrame: signSignalingEnvelope,
        ensureChain,
        rotateChainViaRefresh,
        rotateChainViaWebRefresh,
        hasChain: () => !!state
    };
})(typeof window !== 'undefined' ? window : globalThis);
