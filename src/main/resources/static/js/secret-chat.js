// One active secret-chat identity per account. Only public keys and opaque envelopes leave this device.
(function (global) {
    'use strict';

    const C = global.SecretChatCrypto;
    const mediaUrlCache = new Map();
    const {init, checked} = global.SecretIdentity;

    async function sendSecretMessage(meId, peerId, plaintext, privateKey) {
        const state = await checked(peerId);
        const id = crypto.randomUUID();
        const timestamp = new Date().toISOString();
        const encrypted = C.seal(privateKey, state.publicKey, {id, timestamp, from:meId, to:peerId, plaintext});
        const payload = {id, v:2, ...encrypted};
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

        if (global.APHRODITE_SIGNALING && await global.APHRODITE_SIGNALING.send(envelope)) {
            record.delivered = true;
            await SecretChatStore.saveMessage(meId, peerId, record);
            return record;
        }

        await SecretChatStore.queueOutbox({id, code:state.code, ...envelope});
        return record;
    }

    async function sendSecretMedia(meId, peerId, fileOrBlob, privateKey, meta) {
        const mime = (meta && meta.mime) || fileOrBlob.type || 'application/octet-stream';
        const name = (meta && meta.name) || (fileOrBlob.name || 'file');
        const bytes = fileOrBlob instanceof ArrayBuffer
            ? new Uint8Array(fileOrBlob)
            : new Uint8Array(await fileOrBlob.arrayBuffer());

        await checked(peerId);
        const fileKey = await SecretChatCrypto.generateAesKey();
        const encrypted = await SecretChatCrypto.encryptBinary(fileKey, bytes);
        const encBytes = SecretChatCrypto.base64ToBytes(encrypted.ciphertext);
        const blob = new Blob([encBytes], { type: 'application/octet-stream' });
        const fd = new FormData();
        fd.append('file', blob, 'file.enc');

        const up = await fetch('/web/secret-chat/media?peerId=' + encodeURIComponent(peerId), { method: 'POST', body: fd });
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
        if (payload.v !== 2) throw new Error('Unsupported envelope');
        const state = await checked(peerId);
        const data = C.open(privateKey, state.publicKey, payload);
        if (data.id !== payload.id || data.from !== peerId || data.to !== meId ||
            typeof data.plaintext !== 'string' || typeof data.timestamp !== 'string') throw new Error('Invalid message');
        const record = {
            id: payload.id,
            from: peerId,
            to: meId,
            plaintext:data.plaintext,
            timestamp:data.timestamp,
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
        if (!pending.length) return;
        const state = await checked(peerId);
        for (const item of pending) {
            if (item.code !== state.code) continue;
            const {type, to, payload} = item;
            if (await global.APHRODITE_SIGNALING.send({type, to, payload})) {
                await SecretChatStore.removeOutbox(item.id);
            }
        }
    }

    async function decryptMediaBlob(meta) {
        const cacheKey = meta.url + ':' + meta.fileIv;
        if (mediaUrlCache.has(cacheKey)) return mediaUrlCache.get(cacheKey);

        const location = new URL(meta.url, global.location.origin);
        if (location.origin !== global.location.origin && location.protocol !== 'https:') throw new Error('Invalid source');
        const res = await fetch(location, {referrerPolicy:'no-referrer', credentials:'same-origin'});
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
        clearSessionCache() {
            for (const url of mediaUrlCache.values()) URL.revokeObjectURL(url);
            mediaUrlCache.clear();
        }
    };
})(typeof window !== 'undefined' ? window : globalThis);
