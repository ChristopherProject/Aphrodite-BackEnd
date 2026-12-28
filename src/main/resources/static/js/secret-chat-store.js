// secret-chat-store.js — local-only message history (IndexedDB). Nothing hits the server DB.
(function (global) {
    'use strict';

    const IDB_NAME = 'aphrodite_secret_messages';
    const owner = String(global.APHRODITE.meId);
    function belongs(row) {
        return row && (row.mine ? row.from === owner : row.to === owner) &&
            row.peer === peerKey(row.from, row.to) && row.peerId === (row.mine ? row.to : row.from);
    }
    const MSG_STORE = 'messages';
    const OUTBOX_STORE = 'outbox';

    function peerKey(a, b) {
        return [String(a), String(b)].sort().join(':');
    }

    async function openDb() {
        return new Promise((resolve, reject) => {
            const req = indexedDB.open(IDB_NAME, 1);
            req.onupgradeneeded = e => {
                const db = e.target.result;
                if (!db.objectStoreNames.contains(MSG_STORE)) {
                    const s = db.createObjectStore(MSG_STORE, { keyPath: 'id' });
                    s.createIndex('peer', 'peer', { unique: false });
                }
                if (!db.objectStoreNames.contains(OUTBOX_STORE)) {
                    db.createObjectStore(OUTBOX_STORE, { keyPath: 'id' });
                }
            };
            req.onsuccess = () => resolve(req.result);
            req.onerror = () => reject(req.error);
        });
    }

    async function saveMessage(meId, peerId, message) {
        const db = await openDb();
        const record = Object.assign({}, message, {
            peer: peerKey(meId, peerId),
            peerId: String(peerId)
        });
        return new Promise((resolve, reject) => {
            const tx = db.transaction(MSG_STORE, 'readwrite');
            tx.objectStore(MSG_STORE).put(record);
            tx.oncomplete = () => resolve(record);
            tx.onerror = () => reject(tx.error);
        });
    }

    async function listMessages(meId, peerId) {
        const db = await openDb();
        const key = peerKey(meId, peerId);
        return new Promise((resolve, reject) => {
            const tx = db.transaction(MSG_STORE, 'readonly');
            const idx = tx.objectStore(MSG_STORE).index('peer');
            const req = idx.getAll(key);
            req.onsuccess = () => {
                const list = (req.result || []).filter(belongs).sort((a, b) => (a.timestamp || '').localeCompare(b.timestamp || ''));
                resolve(list);
            };
            req.onerror = () => reject(req.error);
        });
    }

    async function exportAllMessages() {
        const db = await openDb();
        return new Promise((resolve, reject) => {
            const tx = db.transaction(MSG_STORE, 'readonly');
            const req = tx.objectStore(MSG_STORE).getAll();
            req.onsuccess = () => resolve((req.result || []).filter(belongs));
            req.onerror = () => reject(req.error);
        });
    }

    async function importMessages(records) {
        if (!records || !records.length) return 0;
        const db = await openDb();
        return new Promise((resolve, reject) => {
            const tx = db.transaction(MSG_STORE, 'readwrite');
            const store = tx.objectStore(MSG_STORE);
            let merged = 0;
            records.forEach(r => {
                if (belongs(r) && typeof r.id === 'string' && typeof r.plaintext === 'string' && typeof r.timestamp === 'string') {
                    store.put(r);
                    merged += 1;
                }
            });
            tx.oncomplete = () => resolve(merged);
            tx.onerror = () => reject(tx.error);
        });
    }

    async function countMessages() {
        const all = await exportAllMessages();
        return all.length;
    }

    async function queueOutbox(entry) {
        const db = await openDb();
        return new Promise((resolve, reject) => {
            const tx = db.transaction(OUTBOX_STORE, 'readwrite');
            tx.objectStore(OUTBOX_STORE).put({...entry, owner});
            tx.oncomplete = () => resolve();
            tx.onerror = () => reject(tx.error);
        });
    }

    async function listOutbox(peerId) {
        const db = await openDb();
        return new Promise((resolve, reject) => {
            const tx = db.transaction(OUTBOX_STORE, 'readonly');
            const req = tx.objectStore(OUTBOX_STORE).getAll();
            req.onsuccess = () => {
                resolve((req.result || []).filter(m => m.owner === owner && String(m.to) === String(peerId)));
            };
            req.onerror = () => reject(req.error);
        });
    }

    async function removeOutbox(id) {
        const db = await openDb();
        return new Promise((resolve, reject) => {
            const tx = db.transaction(OUTBOX_STORE, 'readwrite');
            tx.objectStore(OUTBOX_STORE).delete(id);
            tx.oncomplete = () => resolve();
            tx.onerror = () => reject(tx.error);
        });
    }

    global.SecretChatStore = {
        saveMessage,
        listMessages,
        exportAllMessages,
        importMessages,
        countMessages,
        queueOutbox,
        listOutbox,
        removeOutbox
    };
})(typeof window !== 'undefined' ? window : globalThis);
