(() => {
    const t = name => window.t('ui.report.' + name);
    function element(tag, value = '', css = '') {
        const node = document.createElement(tag);
        node.textContent = value;
        node.className = css;
        return node;
    }
    function action(label, handler) {
        const button = element('button', label, 'link');
        button.type = 'button';
        button.onclick = handler;
        return button;
    }
    const dialog = element('dialog', '', 'community-dialog');
    dialog.id = 'reportDialog';
    dialog.setAttribute('aria-labelledby', 'reportTitle');
    document.body.append(dialog);

    function show(kind, target, context, text) {
        const form = element('form');
        const title = element('h2', window.t('ui.action.report') + ' · ' + t(kind));
        title.id = 'reportTitle';
        const label = element('label', t('reason'));
        const select = element('select');
        select.name = 'reason';
        for (const reason of ['spam','abuse','impersonation','other']) {
            const option = element('option', t(reason));
            option.value = reason;
            select.append(option);
        }
        label.append(select);
        const detail = element('textarea');
        detail.maxLength = 600;
        detail.rows = 3;
        detail.name = 'detail';
        detail.placeholder = t('detail');
        detail.setAttribute('aria-label', t('detail'));
        const issue = element('p');
        issue.setAttribute('role','status');
        const actions = element('div','','dialog-actions');
        const cancel = action(window.t('ui.action.cancel'), () => dialog.close());
        const submit = element('button', window.t('ui.action.send'), 'primary');
        submit.type = 'submit';
        actions.append(cancel, submit);
        form.append(title, element('p',t('explain'),'muted'), label, detail, issue, actions);
        const consent = element('input');
        consent.type = 'checkbox';
        consent.name = 'consent';
        if (typeof text === 'string' && text.trim()) {
            const review = element('label',t('evidence'));
            review.prepend(consent);
            const excerpt = element('blockquote',text);
            excerpt.hidden = true;
            consent.onchange = () => { excerpt.hidden = !consent.checked; };
            form.insertBefore(review, issue);
            form.insertBefore(excerpt, issue);
        }
        dialog.replaceChildren(form);
        dialog.onclose = () => dialog.replaceChildren();
        dialog.showModal();
        form.onsubmit = async e => {
            e.preventDefault();
            submit.disabled = true;
            const body = new URLSearchParams({kind, target, context, reason:select.value, detail:detail.value});
            if (consent.checked) {
                body.set('consent','true');
                body.set('excerpt',text);
            }
            try {
                const res = await fetch('/web/reports', {method:'POST', body});
                if (!res.ok || !(await res.json()).ok) throw new Error();
                if (form.isConnected) {
                    const close = action(window.t('ui.story.close'), () => dialog.close());
                    cancel.remove();
                    submit.remove();
                    issue.textContent = t('sent');
                    form.replaceChildren(issue, close);
                    close.focus();
                }
            } catch {
                issue.textContent = window.t('ui.error.generic');
                submit.disabled = false;
            }
        };
    }

    document.addEventListener('click', event => {
        const button = event.target.closest('button[data-report-kind], button[data-action="report"]');
        if (!button) return;
        const line = button.closest('.message-line');
        const kind = button.dataset.reportKind || 'direct';
        const target = button.dataset.reportId || button.dataset.id || line?.dataset.id;
        const context = button.dataset.reportContext || line?.dataset.peer ||
            button.closest('.post-card')?.dataset.postId || '';
        if (target && !dialog.open) show(kind, target, context, event.reportText);
    });

    const admin = document.getElementById('reportQueue');
    if (!admin) return;
    const queue = admin.querySelector('ol');
    const status = admin.querySelector('[role=status]');
    function render(row) {
        const entry = element('li');
        const path = '/web/admin/reports/' + encodeURIComponent(row._id);
        const subject = element('div', '', 'case-subject');
        const profile = element('a', row.author, 'link');
        profile.href = '/admin/inspect/' + encodeURIComponent(row.author);
        const controls = element('div', '', 'case-controls');
        controls.append(action(t('inspect'), async () => {
            try {
                const res = await fetch(path, {cache:'no-store'});
                if (!res.ok) throw new Error();
                const data = await res.json();
                subject.replaceChildren();
                if (data.encrypted) subject.append(element('strong', t(data.supplied ? 'evidenceGiven' : 'evidenceNone')));
                if (data.text) subject.append(element('p', data.text));
                const url = window.APHRODITE_SAFE_URL.safeMediaUrl(data.media);
                if (url) {
                    const link = element('a',t('open'),'link');
                    link.href = url;
                    link.target = '_blank';
                    link.rel = 'noopener noreferrer';
                    subject.append(link);
                }
            } catch { subject.textContent = t('unavailable'); }
        }));
        const decisions = row.kind === 'garden' ? ['cancelEvent','resolved','dismissed'] : ['resolved','dismissed'];
        for (const decision of decisions) controls.append(action(t(decision), async () => {
            if (decision === 'cancelEvent' && !window.confirm(t('cancelEventPrompt'))) return;
            try {
                const res = await fetch(path, {method:'POST',body:new URLSearchParams({decision})});
                if (res.status === 404 && decision === 'cancelEvent') {
                    status.textContent = t('unavailable');
                    return;
                }
                if (!res.ok) throw new Error();
                await load();
            } catch { status.textContent = window.t('ui.error.generic'); }
        }));
        entry.append(element('strong', t(row.kind) + ' · ' + t(row.reason)), ' · ', profile,
            element('time', new Date(row.createdAt).toLocaleString(), 'muted'),
            element('p',row.detail), subject, controls);
        return entry;
    }
    async function load() {
        try {
            const res = await fetch('/web/admin/reports', {cache:'no-store'});
            if (!res.ok) throw new Error();
            const cases = await res.json();
            status.textContent = cases.length ? '' : t('empty');
            queue.replaceChildren(...cases.map(render));
        } catch { status.textContent = window.t('ui.error.generic'); }
    }
    admin.addEventListener('toggle', () => { if (admin.open) load(); });
})();
