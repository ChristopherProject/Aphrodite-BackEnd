(() => {
    'use strict';
    const get = id => document.getElementById(id);
    const staff = get('support').dataset.staff === 'true';
    const base = staff ? '/web/admin/support' : '/web/support';
    const form = get('supportForm'), list = get('supportList'), status = get('supportStatus');
    const refresh = get('supportRefresh'), more = get('supportMore');
    const t = (name, ...args) => window.t('ui.support.' + name, ...args);
    const dates = new Intl.DateTimeFormat(document.documentElement.lang.replace('_', '-'),
        {dateStyle:'medium', timeStyle:'short'});
    let cursor = '', version = 0, writing = false;

    function node(tag, value = '', css = '') {
        const element = document.createElement(tag);
        element.textContent = value;
        element.className = css;
        return element;
    }
    function note(output, text, failed = false) {
        output.dataset.error = String(failed);
        output.textContent = text;
    }
    function failure(output, error) {
        note(output, error.status === 429 ? t('limit') :
            [404,409].includes(error.status) ? t('changed') : window.t('ui.error.generic'), true);
    }
    async function request(path, data) {
        const options = {cache:'no-store', redirect:'error'};
        if (data) Object.assign(options, {method:'POST', body:new URLSearchParams(data)});
        const response = await fetch(base + path, options);
        if (!response.ok) throw response;
        return response.json();
    }
    function button(key, css = 'link') {
        const control = node('button', t(key), css);
        control.type = 'button';
        control.dataset.action = key;
        return control;
    }

    async function save(source, path, data, message) {
        if (writing) return;
        const output = source.querySelector('output');
        const field = source.querySelector('textarea');
        if (field && !field.value.trim()) {
            note(output, t('required'), true);
            field.focus();
            return;
        }
        writing = true;
        note(output, '');
        for (const control of source.querySelectorAll('button,textarea,select')) control.disabled = true;
        try {
            await request(path, data);
            if (source === form) {
                form.reset();
                note(output, t(message));
            }
            await load('', source === form ? '' : t(message));
        } catch (error) {
            failure(output, error);
        } finally {
            writing = false;
            for (const control of source.querySelectorAll('button,textarea,select')) control.disabled = false;
        }
    }

    function display(panel, path, {ticket, text, reply}) {
        const message = node('p', text, 'support-body');
        message.dir = 'auto';
        const output = node('output');
        output.setAttribute('role','status');
        panel.replaceChildren(message);
        if (reply) {
            const answer = node('p', reply, 'support-body support-reply');
            answer.dir = 'auto';
            panel.append(node('strong', t('answer')), answer);
        }
        panel.append(node('small',t('expires',dates.format(ticket.expires))));
        if (staff) {
            const response = node('form','','profile-form');
            response.method = 'post';
            const label = node('label',t('answer'));
            const body = node('textarea');
            body.autocomplete = 'off';
            body.rows = 3;
            body.required = true;
            body.maxLength = 1500;
            label.append(body);
            const submit = button('reply','primary');
            submit.type = 'submit';
            response.append(label, submit, output);
            response.onsubmit = event => {
                event.preventDefault();
                save(response,path + '/reply',{reply:body.value},'replied');
            };
            panel.append(response);
        } else {
            const actions = node('div','','security-actions');
            for (const name of ticket.status === 'closed' ? ['delete'] : ['close','delete']) {
                const control = button(name, name === 'delete' ? 'danger' : 'link');
                control.onclick = () => {
                    if (confirm(t(name + 'Confirm'))) save(panel,path + '/' + name,{},'saved');
                };
                actions.append(control);
            }
            panel.append(actions,output);
        }
    }

    function row(ticket) {
        const details = node('details');
        const summary = node('summary',t(ticket.category) + ' · ' + t(ticket.status));
        summary.append(node('small',dates.format(ticket.created)));
        const panel = node('div');
        const path = '/' + encodeURIComponent(ticket.id);
        details.append(summary,panel);
        let turn = 0;
        details.ontoggle = async () => {
            const current = ++turn;
            panel.replaceChildren();
            if (!details.open) return;
            const output = node('output',t('loading'));
            output.setAttribute('role','status');
            panel.append(output);
            try {
                const result = await request(path);
                if (turn === current && details.isConnected) display(panel,path,result);
            } catch (error) {
                failure(output,error);
            }
        };
        return details;
    }

    async function load(after = '', message = '') {
        const current = ++version;
        refresh.disabled = more.disabled = true;
        if (!after) {
            list.replaceChildren();
            more.hidden = true;
        }
        note(status,t('loading'));
        try {
            const page = await request(after ? '?cursor=' + encodeURIComponent(after) : '');
            if (current !== version) return;
            for (const item of page.items) list.append(row(item));
            cursor = page.next;
            more.hidden = !cursor;
            note(status, message || (list.childElementCount ? '' : t(staff ? 'clear' : 'empty')));
        } catch (error) {
            if (current === version) failure(status,error);
        } finally {
            if (current === version) refresh.disabled = more.disabled = false;
        }
    }

    function start() {
        if (form) {
            form.onsubmit = event => {
                event.preventDefault();
                save(form, '', new FormData(form), 'sent');
            };
            form.querySelector('button').disabled = false;
        }
        refresh.onclick = () => { if (!writing) load(); };
        more.onclick = () => { if (!writing) load(cursor); };
        window.addEventListener('pagehide', () => {
            version++;
            list.replaceChildren();
            form?.reset();
        });
        window.addEventListener('pageshow', event => { if (event.persisted) load(); });
        load();
    }
    if (window.aphroditeI18nReady) start();
    else document.addEventListener('i18n-ready',start,{once:true});
})();
