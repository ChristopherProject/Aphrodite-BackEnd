// Shared account lookup and recipient selection. All user-supplied data is text.
window.AphroditePeople = (() => {
    const t = key => window.t(key);
    function element(tag, className, text) {
        const node = document.createElement(tag);
        node.className = className;
        if (text) node.textContent = text;
        return node;
    }

    function button(label, type, callback) {
        const btn = element('button', type, t(label));
        btn.type = 'button';
        btn.addEventListener('click', callback);
        return btn;
    }

    function person(user) {
        const row = element('div', 'person-row');
        const avatar = element('span', 'avatar placeholder', Array.from(user.username)[0]);
        const source = window.APHRODITE_SAFE_URL?.safeMediaUrl(user.profile_pic);
        if (source) {
            const image = element('img', 'avatar');
            image.alt = '';
            image.src = source;
            image.addEventListener('error', () => image.replaceWith(avatar), { once: true });
            row.append(image);
        } else row.append(avatar);
        row.append(element('strong', 'person-name', user.username));
        return row;
    }

    async function request(url, options = {}) {
        const res = await fetch(url, { cache: 'no-store', ...options });
        if (!res.ok) throw Object.assign(new Error('HTTP ' + res.status), { status: res.status });
        const json = await res.json();
        if (json.ok === false) throw new Error('Rejected');
        return json;
    }

    // Only send an exact username to the server after a deliberate search.
    function lookup(input, submit, result, onMatch, enabled = () => true) {
        let pending;
        function clear() {
            pending?.abort();
            pending = null;
            result.replaceChildren();
            submit.disabled = !input.value.trim();
        }

        async function find() {
            clear();
            const query = input.value.trim();
            if (!query || !enabled()) return;
            const controller = pending = new AbortController();
            submit.disabled = true;
            result.textContent = t('ui.feed.loading');
            try {
                const [user] = await request('/web/search?' + new URLSearchParams({ q: query }),
                    { signal: controller.signal });
                if (controller.signal.aborted) return;
                if (user) {
                    const row = person(user);
                    onMatch(row, user);
                    result.replaceChildren(row);
                } else result.textContent = t('ui.people.none');
            } catch {
                if (!controller.signal.aborted) result.textContent = t('ui.error.generic');
            } finally {
                if (controller === pending) submit.disabled = false;
            }
        }

        input.addEventListener('input', clear);
        input.addEventListener('keydown', e => {
            if (e.key === 'Enter' && !e.isComposing && !submit.disabled && enabled()) {
                e.preventDefault();
                find();
            }
        });
        submit.addEventListener('click', find);
        clear();
        return clear;
    }

    function directory(container, search, contacts) {
        const result = element('div', 'person-result');
        result.setAttribute('role', 'status');
        const requests = element('div', 'person-requests');
        const submit = element('button', 'primary', t('ui.people.lookup'));
        submit.id = 'findUserBtn';
        submit.type = 'button';
        container.append(submit, result, requests);
        const originalLabel = search.placeholder;
        let requestId = 0;
        function labels() {
            submit.textContent = t('ui.people.lookup');
            search.placeholder = container.hidden ? originalLabel : t('ui.people.exact');
            search.setAttribute('aria-label', search.placeholder);
        }
        document.addEventListener('i18n-ready', labels, { once: true });

        async function handle(row, btn, user, dismiss) {
            const controls = row.querySelectorAll('button');
            controls.forEach(control => control.disabled = true);
            row.querySelector('.person-error')?.remove();
            try {
                const id = encodeURIComponent(user.user_id);
                if (dismiss) {
                    await request('/web/friends/requests/' + id + '/dismiss', { method: 'POST' });
                    row.remove();
                    document.dispatchEvent(new Event('aphrodite-contact-requests'));
                    if (!requests.querySelector('.person-row')) requests.replaceChildren();
                    return;
                }
                if (contacts.has(user.user_id)) return contacts.get(user.user_id).querySelector('.contact-open').click();
                const data = await request('/web/friends/add/' + id, { method: 'POST' });
                // Reload the authoritative friend list and presence snapshot for the new peer.
                location.assign('/chat?peer=' + id + (data.mutual ? '' : '&requested=1'));
            } catch {
                controls.forEach(control => control.disabled = false);
                row.append(element('span', 'person-error', t('ui.error.generic')));
                btn.focus();
            }
        }

        const clear = lookup(search, submit, result, (row, user) => {
            const label = contacts.has(user.user_id) ? 'ui.people.open' : 'ui.people.add';
            row.append(button(label, 'primary', e => handle(row, e.currentTarget, user, false)));
        }, () => !container.hidden);

        async function refreshRequests() {
            if (container.hidden) return;
            const version = ++requestId;
            try {
                const invitations = await request('/web/friends/requests');
                if (version !== requestId) return;
                requests.replaceChildren();
                if (!invitations.length) return;
                requests.append(element('h3', '', t('ui.people.requests')));
                for (const user of invitations) {
                    const row = person(user);
                    row.append(button('ui.people.accept', 'primary', e => handle(row, e.currentTarget, user, false)),
                        button('ui.people.dismiss', 'link', e => handle(row, e.currentTarget, user, true)));
                    requests.append(row);
                }
            } catch {
                if (version === requestId) requests.textContent = t('ui.error.generic');
            }
        }

        document.addEventListener('aphrodite-requests-refresh', refreshRequests);
        return function show(visible) {
            requestId++;
            container.hidden = !visible;
            labels();
            clear();
            requests.replaceChildren();
            if (visible) refreshRequests();
        };
    }

    // Native dialog keeps focus within the recipient selector and supports Escape.
    function pickContact(contacts) {
        return new Promise(resolve => {
            const dialog = element('dialog', 'people-dialog');
            dialog.id = 'recipientDialog';
            const title = element('h2', '', t('ui.people.forward'));
            title.id = 'recipientTitle';
            dialog.setAttribute('aria-labelledby', title.id);
            const filter = element('input', 'people-query');
            filter.type = 'search';
            filter.placeholder = t('ui.chat.search');
            filter.setAttribute('aria-label', filter.placeholder);
            const recipients = element('div', 'recipient-list');
            const cancel = button('ui.action.cancel', 'link', () => dialog.close());
            let recipient = null;
            function draw() {
                recipients.replaceChildren();
                const query = filter.value.trim().toLocaleLowerCase();
                for (const [id, item] of contacts) {
                    if (!item.dataset.username.toLocaleLowerCase().includes(query)) continue;
                    const choice = button('ui.action.forward', 'recipient', () => {
                        recipient = id;
                        dialog.close();
                    });
                    choice.replaceChildren(item.querySelector('.avatar-wrap').firstElementChild.cloneNode(true),
                        element('span', 'person-name', item.dataset.username));
                    recipients.append(choice);
                }
                if (!recipients.childElementCount) recipients.textContent = t('ui.chat.empty');
            }
            filter.addEventListener('input', draw);
            dialog.addEventListener('close', () => {
                dialog.remove();
                resolve(recipient);
            }, { once: true });
            dialog.append(title, filter, recipients, cancel);
            document.body.append(dialog);
            draw();
            dialog.showModal();
        });
    }
    return { element, button, request, lookup, directory, pickContact };
})();
