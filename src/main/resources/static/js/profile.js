// profile.js — biography update, photo upload, friend / enemy management.
(function () {
    const intent = document.getElementById('gardenIntent');
    async function showIntent() {
        const subject = intent.dataset.peer || window.APHRODITE.meId;
        try {
            const response = await fetch('/web/garden/profile/' + encodeURIComponent(subject), { cache: 'no-store' });
            if (!response.ok) return;
            const data = await response.json();
            if (!['friends', 'collab', 'both'].includes(data.intent)) return;
            intent.textContent = window.t('ui.garden.' + data.intent);
            intent.hidden = false;
        } catch { /* The optional profile badge can stay hidden while offline. */ }
    }
    if (intent) {
        if (window.aphroditeI18nReady) showIntent();
        else document.addEventListener('i18n-ready', showIntent, {once:true});
    }

    // These optional answers have a separate audience from private Garden interests.
    function profileCard() {
        const card = document.getElementById('gardenCard');
        if (!card || !intent) return;
        const form = document.getElementById('gardenCardForm');
        const fields = form?.querySelector('fieldset');
        const feedback = form?.querySelector('[role=status]');
        const retry = document.getElementById('gardenCardRetry');
        const labels = {making:'cardMaking', learning:'cardLearning', ask:'cardAsk'};
        const subject = intent.dataset.peer || window.APHRODITE.meId;
        const url = '/web/garden/card';
        const t = key => window.t('ui.garden.' + key);
        let busy = false;

        function draw(data) {
            card.replaceChildren();
            for (const [field, key] of Object.entries(labels)) {
                if (form) form.elements[field].value = data[field];
                if (!data[field]) continue;
                const prompt = document.createElement('dt'), answer = document.createElement('dd');
                prompt.textContent = t(key);
                answer.textContent = data[field];
                card.append(prompt, answer);
            }
            card.hidden = !card.childElementCount;
            if (form) form.elements.audience.value = data.audience;
        }

        async function update(values) {
            if (busy) return;
            busy = true;
            if (form) {
                fields.disabled = true;
                feedback.textContent = '';
                retry.hidden = true;
            }
            try {
                const options = {cache:'no-store', redirect:'error'};
                if (values) {
                    options.method = 'POST';
                    options.headers = {'Content-Type':'application/json'};
                    options.body = JSON.stringify(values);
                }
                const res = await fetch(values ? url : url + '/' + encodeURIComponent(subject), options);
                if (!res.ok) throw new Error();
                const data = await res.json();
                if (typeof data.making !== 'string') throw new Error();
                draw(data);
                if (values) feedback.textContent = t(card.hidden ? 'cardRemoved' : 'cardSaved');
            } catch {
                if (form) {
                    feedback.textContent = window.t('ui.error.generic');
                    retry.hidden = Boolean(values);
                }
            } finally {
                if (fields) fields.disabled = !retry.hidden;
                busy = false;
            }
        }

        if (form) {
            form.onsubmit = event => {
                event.preventDefault();
                if (!fields.disabled) update(Object.fromEntries(new FormData(form)));
            };
            document.getElementById('gardenCardClear').onclick = () => {
                if (window.confirm(t('cardConfirm'))) update({making:'', learning:'', ask:'', audience:'friends'});
            };
            retry.onclick = () => update();
        } else {
            // Clear prior visibility decisions on history navigation.
            window.addEventListener('pagehide', () => { card.hidden = true; card.replaceChildren(); });
            window.addEventListener('pageshow', event => { if (event.persisted) update(); });
        }
        update();
    }
    if (window.aphroditeI18nReady) profileCard();
    else document.addEventListener('i18n-ready', profileCard, {once:true});

    const bioForm = document.getElementById('bioForm');
    if (bioForm) {
        bioForm.addEventListener('submit', async e => {
            e.preventDefault();
            const fd = new URLSearchParams({ biography: bioForm.querySelector('textarea[name="biography"]').value });
            const res = await fetch('/web/profile/biography', { method: 'POST', body: fd });
            if (res.ok) location.reload();
        });
    }
    const photoForm = document.getElementById('photoForm');
    if (photoForm) {
        photoForm.addEventListener('submit', async e => {
            e.preventDefault();
            const fd = new FormData(photoForm);
            const res = await fetch('/web/profile/photo', { method: 'POST', body: fd });
            if (res.ok) location.reload();
        });
    }
    document.body.addEventListener('click', async e => {
        const btn = e.target.closest('button[data-action]');
        if (!btn) return;
        const userId = btn.dataset.userId;
        if (!userId) return;
        const action = btn.dataset.action;
        let url;
        if (action === 'add-friend') url = `/web/friends/add/${userId}`;
        else if (action === 'remove-friend') url = `/web/friends/remove/${userId}`;
        else if (action === 'add-enemy') url = `/web/enemies/add/${userId}`;
        else if (action === 'remove-enemy') url = `/web/enemies/remove/${userId}`;
        if (url) {
            const res = await fetch(url, { method: 'POST' });
            if (res.ok) location.reload();
        }
    });
})();
