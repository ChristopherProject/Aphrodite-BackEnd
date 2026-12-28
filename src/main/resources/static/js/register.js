// Both steps are POSTs, including when a page loads before its scripts.
(() => {
    const start = document.getElementById('registerStartForm');
    const confirm = document.getElementById('registerConfirmForm');
    const error = document.querySelector('[data-error]');
    const channel = start.elements.channel;
    const update = () => { start.elements.email.required = channel.value === 'email'; };
    channel.addEventListener('change', update);
    update();
    for (const form of [start, confirm]) {
        form.addEventListener('submit', async event => {
            event.preventDefault();
            const button = form.querySelector('button[type=submit]');
            if (button.disabled) return;
            error.hidden = true;
            const data = new URLSearchParams(new FormData(form));
            if (data.has('interests')) data.set('interests', data.getAll('interests').join(','));
            button.disabled = true;
            try {
                const response = await fetch(form.action, {method:'POST', body:data, redirect:'error'});
                const result = await response.json();
                if (result.ok && form === start && result.challenge_id) {
                    confirm.elements.challenge_id.value = result.challenge_id;
                    start.hidden = true;
                    confirm.hidden = false;
                    confirm.elements.otp_code.focus();
                } else if (result.ok && ['/chat','/garden'].includes(result.redirect)) {
                    location.assign(result.redirect);
                } else {
                    error.textContent = result.error || error.dataset.retry;
                    error.hidden = false;
                }
            } catch {
                error.textContent = error.dataset.retry;
                error.hidden = false;
            } finally {
                button.disabled = false;
                if (!error.hidden) error.scrollIntoView({block:'nearest'});
            }
        });
    }
})();
