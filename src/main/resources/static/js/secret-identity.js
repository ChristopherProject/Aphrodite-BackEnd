// Pin both public identities on first contact. Always re-check the directory before a send.
window.SecretIdentity = (() => {
    const C = window.SecretChatCrypto;
    const owner = String(window.APHRODITE.meId);
    const prefix = 'box1:';
    const trustKey = peer => 'aphrodite.trust.' + owner + '.' + peer;
    const api = '/web/secret-chat/keys';
    let own;
    async function request(path, options) {
        const response = await fetch(path, {cache:'no-store', ...options});
        if (!response.ok) throw new Error('Public key unavailable');
        return response.json();
    }
    function valid(publicKey) {
        if (!publicKey?.startsWith(prefix)) return false;
        const raw = C.base64ToBytes(publicKey.slice(prefix.length));
        return raw.length === nacl.box.publicKeyLength && raw.some(Boolean);
    }
    async function activate() {
        await request(api, {method:'POST', headers:{'Content-Type':'application/json'},
            body:JSON.stringify({publicKey:own})});
    }
    async function init(userId) {
        if (!owner || owner !== String(userId)) throw new Error('Wrong account');
        const pair = await C.identity(owner);
        own = prefix + C.bytesToBase64(pair.publicKey);
        const remote = await request(api + '/me');
        if (!remote.ok || !valid(remote.public_key)) await activate();
        return {privateKey:pair.secretKey};
    }
    async function inspect(peer) {
        const [me, other] = await Promise.all([request(api + '/me'), request(api + '/' + encodeURIComponent(peer))]);
        const key = other.public_key;
        if (String(other.user_id) !== String(peer) || !valid(key)) throw new Error('Peer unavailable');
        const pair = [[owner, own], [String(peer), key]].sort(([a],[b]) => a < b ? -1 : 1);
        const digest = new Uint8Array(await crypto.subtle.digest('SHA-256',
            new TextEncoder().encode(JSON.stringify(['Aphrodite box1', ...pair]))));
        const code = Array.from(digest, b => b.toString(16).padStart(2, '0')).join('').toUpperCase();
        if (!localStorage.getItem(trustKey(peer)))
            localStorage.setItem(trustKey(peer), JSON.stringify({code, verified:false}));
        const previous = JSON.parse(localStorage.getItem(trustKey(peer)));
        const status = me.public_key !== own ? 'inactive' : previous.code !== code ? 'changed' :
            previous.verified ? 'verified' : 'compare';
        return {peer, code, key, status};
    }
    async function verify(peer, expected) {
        const state = await inspect(peer);
        if (state.status === 'inactive' || state.code !== expected) throw new Error('Identity mismatch');
        localStorage.setItem(trustKey(peer), JSON.stringify({code:state.code, verified:true}));
    }
    async function checked(peer) {
        const state = await inspect(peer);
        if (['inactive','changed'].includes(state.status)) {
            window.SecretUI.warn(state);
            throw new Error('Check contact identity');
        }
        return {...state, publicKey:C.base64ToBytes(state.key.slice(prefix.length))};
    }
    return {init, inspect, checked, activate, verify};
})();
