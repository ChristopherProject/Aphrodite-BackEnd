// Directory and shared task boards. Conversation and member management use the existing group UI.
(() => {
    'use strict';
    const get = id => document.getElementById(id);
    const panel = get('gardenClubs');
    if (!panel) return;
    const me = window.APHRODITE.meId;
    const t = (key, ...args) => window.t('ui.garden.' + key, ...args);
    const list = get('clubList'), status = get('clubStatus'), create = get('clubCreate');
    const topic = get('clubTopic'), search = get('clubSearch');
    const path = '/web/garden/clubs';
    let busy = false;
    let focusId = new URLSearchParams(location.search).get('club');

    function el(tag, label, style) {
        const node = document.createElement(tag);
        if (style) node.className = style;
        if (label != null) node.textContent = label;
        return node;
    }

    function button(key, action, style = 'garden-button') {
        const control = el('button', t(key), style);
        control.type = 'button';
        control.dataset.clubAction = key;
        control.onclick = action;
        return control;
    }

    function field(form, key, max, multi = false) {
        const label = el('label', t(key));
        const input = el(multi ? 'textarea' : 'input');
        input.maxLength = max;
        input.required = true;
        if (multi) input.rows = 3;
        label.append(input);
        form.append(label);
        return input;
    }

    async function request(url, method = 'GET', body) {
        const options = {method, cache:'no-store', redirect:'error'};
        if (body !== undefined) {
            options.headers = {'Content-Type':'application/json'};
            options.body = JSON.stringify(body);
        }
        const res = await fetch(url, options);
        if (!res.ok) throw Object.assign(new Error('Club request failed'), {status:res.status});
        return res.json();
    }

    function filter() {
        const term = search.value.trim().toLocaleLowerCase();
        let count = 0;
        for (const card of list.children) {
            card.hidden = !!(topic.value && topic.value !== card.dataset.topic)
                || !card.querySelector('h3').textContent.toLocaleLowerCase().includes(term);
            if (!card.hidden) count++;
        }
        status.textContent = count ? '' : t(list.childElementCount ? 'clubNoMatch' : 'clubEmpty');
    }

    async function refresh() {
        const rows = await request(path);
        list.replaceChildren(...rows.map(render));
        filter();
        if (focusId) {
            const target = Array.from(list.children).find(item => item.dataset.clubId === focusId);
            if (target && !target.hidden) target.focus();
            focusId = null;
        }
    }

    // One writer or read at a time. Never replay a mutation on a failed refresh.
    async function run(url, data, clubId, method = 'POST') {
        if (busy) return;
        busy = true;
        panel.setAttribute('aria-busy','true');
        status.textContent = window.t('ui.feed.loading');
        let committed = false;
        try {
            if (url) {
                const result = await request(url, method, data);
                committed = true;
                focusId = result.id || clubId;
                if (url === path) {
                    create.reset();
                    get('clubNew').open = false;
                    search.value = topic.value = '';
                }
            }
            await refresh();
        } catch (error) {
            if ([404,409].includes(error.status)) {
                try { await refresh(); } catch { list.replaceChildren(); }
                status.textContent = t('clubChanged');
            } else {
                if (committed || !url) list.replaceChildren();
                status.textContent = t(committed ? 'clubSaved' : 'clubError');
            }
        } finally {
            busy = false;
            panel.setAttribute('aria-busy','false');
        }
    }

    function editor(club, box) {
        const section = el('details');
        const project = club.project;
        const key = project ? 'clubAdd' : 'clubStart';
        section.append(el('summary', t(key)));
        const form = el('form');
        const title = field(form, project ? 'clubTask' : 'clubProject', project ? 120 : 100);
        const lines = project ? null : field(form, 'clubTasks', 1500, true);
        const warning = el('small', t('clubPrivacy'));
        const submit = el('button', t(key), 'primary');
        submit.type = 'submit';
        form.append(warning, submit);
        form.onsubmit = event => {
            event.preventDefault();
            const endpoint = path + '/' + club.id + '/projects';
            if (project) return run(endpoint + '/' + project.id + '/tasks', {text:title.value}, club.id);
            const tasks = lines.value.split(/\r?\n/).map(s => s.trim()).filter(Boolean);
            if (!tasks.length || tasks.length > 12 || tasks.some(text => text.length > 120)) {
                lines.setCustomValidity(t('clubTasks'));
                lines.reportValidity();
                return;
            }
            run(endpoint, {title:title.value, tasks}, club.id);
        };
        if (lines) lines.oninput = () => lines.setCustomValidity('');
        section.append(form);
        box.append(section);
    }

    function board(club, owner) {
        const project = club.project, box = el('section');
        const complete = project.tasks.filter(task => task.state === 'done').length;
        const label = t('clubProgress', complete, project.tasks.length);
        const meter = el('progress');
        meter.max = project.tasks.length;
        meter.value = complete;
        meter.setAttribute('aria-label', label);
        const tasks = el('ul');
        for (const task of project.tasks) {
            const row = el('li');
            row.dataset.state = task.state;
            row.append(el('strong', task.text), el('small', t('clubState.' + task.state)));
            const controls = el('div', null, 'garden-actions');
            function action(verb) {
                const url = path + '/' + club.id + '/tasks/' + task.id + '/' + verb;
                const control = button('clubAction.' + verb, () => run(url, undefined, club.id));
                control.setAttribute('aria-label', control.textContent + ' · ' + task.text);
                controls.append(control);
            }
            if (task.state === 'free' && club.writable) action('claim');
            if (task.state === 'mine') {
                if (club.writable) action('complete');
                action('release');
            }
            if (task.state === 'done' && owner) action('reopen');
            if (controls.childElementCount) row.append(controls);
            tasks.append(row);
        }
        box.append(el('h4', project.title), el('small', label), meter, tasks);
        if (owner) {
            if (project.tasks.length < 12) editor(club, box);
            box.append(button('clubClear', () => {
                if (window.confirm(t('clubClearConfirm')))
                    run(path + '/' + club.id + '/projects/' + project.id + '/clear', undefined, club.id);
            }, 'link'));
        }
        return box;
    }

    function render(club) {
        const owner = club.ownerId === me;
        const article = el('article');
        article.dataset.clubId = club.id;
        article.dataset.topic = club.topic;
        article.tabIndex = -1;
        const header = el('div', null, 'garden-brow');
        header.append(el('span', t(club.topic), 'garden-tag tag-' + club.topic),
            el('small', t('clubCount', club.members, club.capacity)));
        article.append(header, el('h3', club.name), el('p', club.description), el('small', '@' + club.owner));
        if (club.joined) {
            if (club.project) article.append(board(club, owner));
            else if (owner) editor(club, article);
            if (!club.open) article.append(el('p', t('clubClosed')));
        }
        const actions = el('div', null, 'garden-actions');
        const endpoint = path + '/' + club.id;
        if (club.joined) {
            const chat = el('a', t('clubChat'), 'garden-button');
            chat.href = '/groups?room=' + encodeURIComponent(club.id);
            actions.append(chat);
            if (owner) actions.append(button(club.open ? 'clubPause' : 'clubResume', () =>
                run(endpoint + '/admission', {open:!club.open}, club.id)));
            else actions.append(button('leave', () => {
                if (window.confirm(t('clubLeavePrompt')))
                    run('/web/groups/' + club.id + '/membership', undefined, club.id, 'DELETE');
            }, 'link'));
        } else if (club.members < club.capacity) {
            actions.append(button('clubJoin', () => run(endpoint + '/join', undefined, club.id)));
        } else actions.append(el('small', t('full')));
        if (!owner) {
            const report = button('clubReport', null, 'link');
            report.dataset.reportKind = 'user';
            report.dataset.reportId = club.ownerId;
            actions.append(report);
        }
        article.append(actions);
        return article;
    }

    function init() {
        create.onsubmit = event => {
            event.preventDefault();
            run(path, Object.fromEntries(new FormData(create)));
        };
        search.oninput = filter;
        topic.onchange = filter;
        get('clubRefresh').onclick = () => run();
        panel.ontoggle = () => {
            if (panel.open) run();
        };
        if (panel.open) run();
        else if (new URLSearchParams(location.search).get('view') === 'clubs') panel.open = true;
        window.addEventListener('pageshow', event => { if (event.persisted && panel.open) run(); });
    }
    if (window.aphroditeI18nReady) init();
    else document.addEventListener('i18n-ready', init, {once:true});
})();
