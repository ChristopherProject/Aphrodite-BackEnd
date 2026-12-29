(() => {
    'use strict';
    const get = id => document.getElementById(id);
    const t = (key, ...args) => window.t('ui.garden.' + key, ...args);
    const {when, visible, following, alternatives, experience, encounters, localStamp, calendarFile} = window.GardenModel;
    const {highlights, proposals, nextWeek} = window.GardenModel;
    const base = '/web/garden';
    const me = window.APHRODITE.meId;
    const zone = Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC';
    const locale = document.documentElement.lang.replace('_', '-') || 'it';
    const date = new Intl.DateTimeFormat(locale, {weekday:'short', day:'numeric', month:'short'});
    const clock = new Intl.DateTimeFormat(locale, {hour:'2-digit', minute:'2-digit'});
    const options = get('gardenPrefs'), create = get('gardenCreate'), survey = get('gardenSurvey');
    const detail = get('gardenDetail'), results = get('gardenEvents'), status = get('gardenStatus');
    const filters = get('gardenFilters'), tune = get('gardenTune');
    const area = get('gardenArea'), today = get('gardenTonight');
    const pageSize = 6;
    let shown = pageSize;
    const params = new URLSearchParams(location.search);
    let calendar = params.get('view') === 'calendar', met = params.get('view') === 'met';
    const watch = get('gardenWatch'), availability = get('gardenAvailability');
    const guide = get('gardenGuide'), guideOpen = get('gardenGuideOpen');
    let suggest = () => '';
    let initial = true, topic = '', current, state, pending = false, revision = 0;

    function el(tag, label, style) {
        const node = document.createElement(tag);
        if (style) node.className = style;
        if (label != null) node.textContent = label;
        return node;
    }
    function button(label, action, style = 'garden-button') {
        const node = el('button', label, style);
        node.type = 'button';
        node.dataset.action = action;
        return node;
    }
    function link(label, target, style) {
        const node = el('a', label, style);
        node.href = target;
        return node;
    }
    function notice(area, message = '') {
        area.querySelector('[role=status]').textContent = message;
    }
    function fail(error) {
        return error.status === 409 ? t('changed') : error.status === 403 ? t('denied')
            : error.status === 404 ? t('gone') : error.status === 400 ? t('invalid') : window.t('ui.error.generic');
    }
    async function request(url, method = 'GET', body) {
        const opts = {method, cache:'no-store', redirect:'error'};
        if (body !== undefined) {
            opts.headers = {'Content-Type':'application/json'};
            opts.body = JSON.stringify(body);
        }
        const res = await fetch(url, opts);
        if (!res.ok) throw Object.assign(new Error('Garden request failed'), {status:res.status});
        const data = await res.json();
        if (data.ok === false) throw new Error('Rejected');
        return data;
    }

    // Ignore slow background reads that overlap a change. Leave forms and dialogs intact.
    async function load() {
        const stamp = ++revision;
        const data = await request(base);
        if (stamp !== revision) return;
        state = data;
        status.textContent = '';
        get('gardenRetry').hidden = true;
        tune.disabled = false;
        get('gardenChoose').disabled = false;
        render();
        if (initial) {
            initial = false;
            if (params.get('event')) show(params.get('event'));
            else if (params.get('view') === 'preferences') preferences();
            else if (params.get('view') === 'create') newEvent();
            else if (params.get('view') === 'quick') newEvent(true);
            else if (params.get('view') === 'evening') get('gardenEveningLink').click();
            else if (params.get('view') === 'survey' && state.survey && !state.survey.answered)
                get('gardenAnswer').click();
        }
    }

    async function refresh() {
        try { await load(); }
        catch (error) {
            status.textContent = fail(error);
            get('gardenRetry').hidden = false;
        }
    }

    async function change(control, area, url, data, complete) {
        if (pending) return;
        pending = true;
        revision++;
        control.disabled = true;
        notice(area);
        try {
            const response = await request(url, 'POST', data);
            await complete(response);
        } catch (error) {
            if (error.status === 409 || error.status === 404) {
                const before = current;
                await refresh();
                if (area === detail && detail.open && current === before) show(before.id, false);
            }
            if (area === detail && !detail.open) status.textContent = fail(error);
            else notice(area, fail(error));
        } finally {
            pending = false;
            control.disabled = false;
        }
    }

    function reason(event) {
        if (event.hostId === me) return t('organizer');
        if (event.joined) return t(event.attended ? 'attended' : 'reserved');
        if (event.watching) return t('watching');
        if (event.reunionOf && state.suggestions !== false) return t('togetherAgain');
        if (event.opportunity) return t('available');
        if (!event.remaining) return t('waitlist');
        if (suggest(event)) return t(suggest(event));
        if (state.interests.includes(event.interest)) return t('match');
        if (new Date(event.start).toDateString() === new Date().toDateString()) return t('today');
        return t('open');
    }

    function timing(event, now) {
        const time = el('time', date.format(event.start) + ' · ' + clock.format(event.start) +
            ' · ' + t('minutes', event.duration));
        time.dateTime = new Date(event.start).toISOString();
        const line = el('div', null, 'garden-time');
        const phase = when(event, now);
        if (phase !== 'upcoming') line.append(el('strong', t(phase), 'garden-phase ' + phase));
        line.append(time);
        return line;
    }

    function places(event) {
        const line = el('div', null, 'garden-seats');
        const label = event.remaining === 0 ? t('full') : event.remaining === 1 ? t('lastSeat') : t('seats', event.remaining);
        const icons = el('span', null, 'garden-dots');
        icons.setAttribute('aria-hidden', 'true');
        for (let i = 0; i < event.capacity; i++)
            icons.append(el('i', null, i < event.capacity - event.remaining ? 'taken' : ''));
        line.append(icons, el('span', label));
        if (event.soloRemaining > 0) line.append(el('small', event.onlySolo ? t('onlySolo') : t('soloLeft', event.soloRemaining)));
        return line;
    }

    function tag(event) {
        return el('span', t(event.interest), 'garden-tag tag-' + event.interest);
    }

    function card(event, now, spotlight) {
        const article = el('article', null, 'garden-card');
        article.dataset.eventId = event.id;
        const eyebrow = el('div', null, 'garden-brow');
        if (spotlight) article.dataset.highlight = spotlight;
        const label = spotlight === 'startingSoon' && when(event,now) === 'live' ? 'live' : spotlight;
        eyebrow.append(tag(event), el('small', label ? t(label) : reason(event)));
        const footer = el('footer');
        const action = button(t('details') + ' →', 'open', 'garden-open');
        action.setAttribute('aria-label', t('details') + ' · ' + event.title);
        const hint = event.cancelled || when(event, now) === 'ended' ? t('closed') : null;
        footer.append(hint ? el('span', hint) : places(event), action);
        article.append(eyebrow, timing(event, now), el('h3', event.title), el('p', event.task, 'garden-preview'),
            el('small', t(event.area || 'online') + ' · @' + event.host + ' · ' + t(event.micOptional ? 'silent' : 'voice')), footer);
        return article;
    }

    function renderTonight() {
        const active = state.tonight;
        const chosen = active || {topic, area:area.value};
        const label = t(chosen.topic || 'all') + ' · ' + t(chosen.area || 'anywhere');
        get('gardenWatchHint').textContent = active
            ? t('watchOn',label + (active.solo ? ' · ' + t('includeSolo') : ''),clock.format(active.expires))
            : t('watchHint',label);
        get('gardenSoloLabel').hidden = !!active;
        watch.textContent = t(active ? 'watchOff' : 'watchStart');
        watch.disabled = false;
    }

    watch.onclick = () => {
        const data = state.tonight ? {enabled:false} :
            {enabled:true,topic,area:area.value,solo:get('gardenWatchSolo').checked,zone};
        change(watch, availability, base + '/tonight', data, refresh);
    };

    function renderMet() {
        const list = encounters(state.events,me,Date.now());
        results.replaceChildren(el('h2',t('metTitle'),'garden-section'),
            el('p',t(list.length ? 'metHint' : 'metEmpty'),'garden-note'));
        const feedback = el('p',null,'garden-note');
        feedback.setAttribute('role','status');
        results.append(feedback);
        if (!list.length) results.append(button(t('explore'),'explore'));
        for (const {event,person} of list) {
            const row = el('article',null,'garden-encounter');
            row.dataset.eventId = event.id;
            const label = el('div');
            label.append(link('@' + person.username,'/profile/' + encodeURIComponent(person.id),'garden-name'),
                el('p',date.format(event.start) + ' · ' + event.title));
            const actions = contactActions(person,event);
            actions.append(button(t('meetAgain'),'open','garden-button garden-secondary'));
            for (const control of actions.children) control.dataset.peer = person.id;
            row.append(label,actions);
            results.append(row);
        }
    }

    function noDates(now) {
        const empty = el('section',null,'garden-empty');
        if (calendar) {
            empty.append(el('h2',t('noPlans')),el('p',t('calendarHint')),button(t('explore'),'explore'));
            return empty;
        }
        const narrowed = topic || area.value || today.checked;
        const actions = el('div',null,'garden-actions');
        if (narrowed) {
            const choices = alternatives(state.events,topic,area.value,today.checked,now);
            for (const {action,count} of choices) actions.append(button(t(action,count),action));
            if (!choices.length || [topic,area.value,today.checked].filter(Boolean).length > 1)
                actions.append(button(t('reset'),'reset'));
        }
        actions.append(button(t(state.tonight ? 'reviewWatch' : 'showWatch'),'showWatch'),
            button(t('draft'),'draft'));
        empty.append(el('h2',t(narrowed ? 'noMatch' : 'noEvents')),
            el('p',t(narrowed ? 'tryAll' : 'emptyHint')),actions);
        return empty;
    }

    function render() {
        // A periodic refresh replaces the cards. Keep keyboard focus on the
        // same action for the same date, even if its position has changed.
        const previous = document.activeElement;
        const focused = results.contains(previous) && previous.dataset.action;
        const dateId = focused && previous.closest('article')?.dataset.eventId;
        draw();
        if (focused && !previous.isConnected) {
            const target = Array.from(results.querySelectorAll('button')).find(node =>
                node.dataset.action === focused && node.closest('article')?.dataset.eventId === dateId
                && node.dataset.peer === previous.dataset.peer) ||
                (previous.dataset.peer && [...results.querySelectorAll('[data-peer]')].find(node =>
                    node.dataset.peer === previous.dataset.peer && node.matches('a,button')));
            (target || results).focus({preventScroll:true});
        }
    }

    function draw() {
        get('gardenExplore').setAttribute('aria-pressed', String(!calendar && !met));
        get('gardenCalendar').setAttribute('aria-pressed', String(calendar));
        get('gardenMet').setAttribute('aria-pressed',String(met));
        get('gardenDiscovery').hidden = get('gardenEvening').hidden = calendar || met;
        for (const chip of filters.children) chip.setAttribute('aria-pressed', String(chip.dataset.slug === topic));
        if (!state) return;
        get('gardenWelcome').hidden = calendar || met || Boolean(state.tonight) ||
            state.events.some(row => row.joined || row.watching || row.attended);
        const check = state.survey;
        get('gardenCheck').hidden = !check || check.answered;
        if (check && !check.answered) get('gardenQuestion').textContent = t('day' + check.day);
        const now = Date.now();
        if (met) return renderMet();
        renderTonight();
        suggest = state.suggestions === false ? () => '' : experience(state.events,now);
        const list = visible(state.events, state.interests, topic, calendar, now, area.value, today.checked, true, state.suggestions);
        const cards = document.createDocumentFragment();
        if (!list.length) cards.append(noDates(now));
        const top = calendar ? [] : highlights(list,state.events,me,now,state.suggestions);
        if (top.length) {
            const row = el('div',null,'garden-grid garden-highlights');
            for (const item of top) row.append(card(item.event,now,item.reason));
            cards.append(el('h2',t('featured'),'garden-section'),row);
        }
        const others = list.filter(event => !top.some(item => item.event.id === event.id));
        let section = '', grid;
        for (const event of calendar ? list : others.slice(0, shown - top.length)) {
            const group = calendar ? event.watching ? 'watching' :
                ['ended','cancelled'].includes(when(event, now)) ? 'past' : 'next'
                : !event.joined && !event.remaining ? 'waitlist' : 'discover';
            if (group !== section) {
                section = group;
                grid = el('div', null, 'garden-grid');
                cards.append(el('h2', t(group), 'garden-section'), grid);
            }
            grid.append(card(event, now));
        }
        if (!calendar && shown < list.length) {
            const more = button(t('more'), 'more');
            more.id = 'gardenMore';
            cards.append(more);
        }
        results.replaceChildren(cards);
    }

    function resetFilters() {
        topic = '';
        area.value = '';
        today.checked = false;
        shown = pageSize;
    }

    function view(mine, people = false) {
        calendar = mine;
        met = people;
        resetFilters();
        history.replaceState(null, '', met ? '/garden?view=met' : mine ? '/garden?view=calendar' : '/garden');
        render();
        if (!pending) refresh();
    }
    get('gardenExplore').onclick = () => view(false);
    get('gardenCalendar').onclick = () => view(true);
    get('gardenEveningLink').onclick = e => {
        e.preventDefault();
        get('gardenEvening').scrollIntoView({block:'center'});
        get('gardenPresenceToggle').focus({preventScroll:true});
    };
    get('gardenMet').onclick = () => view(false,true);
    get('gardenClubsOpen').onclick = () => {
        const panel = get('gardenClubs');
        panel.open = true;
        panel.querySelector('summary').focus();
        panel.scrollIntoView({block:'start'});
    };
    guideOpen.onclick = () => { guide.showModal(); guide.scrollTop = 0; };
    guide.onclose = () => {
        if (new URLSearchParams(location.search).get('view') === 'guide') {
            history.replaceState(null,'','/garden');
            if (document.activeElement === document.body) guideOpen.focus();
        }
    };
    get('gardenBrowse').onclick = () => {
        guide.close();
        if (calendar || met) view(false);
        get('gardenExplore').focus();
    };
    get('gardenChoose').onclick = () => {
        guide.close();
        tune.focus();
        preferences();
    };
    get('gardenRetry').onclick = refresh;
    area.onchange = today.onchange = () => { shown = pageSize; render(); };
    filters.onclick = e => {
        const chip = e.target.closest('button');
        if (!chip) return;
        topic = chip.dataset.slug;
        shown = pageSize;
        render();
    };
    results.onclick = e => {
        const control = e.target.closest('button');
        if (!control) return;
        const action = control.dataset.action;
        if (met && (action === 'connect' || action === 'decline')) {
            const peer = control.dataset.peer, id = control.closest('article').dataset.eventId;
            const accept = action === 'connect';
            const path = accept ? base + '/events/' + encodeURIComponent(id) + '/contact'
                : '/web/friends/requests/' + encodeURIComponent(peer) + '/dismiss';
            return change(control,results,path,accept ? {peer} : undefined,refresh);
        }
        if (action === 'explore') { view(false); get('gardenExplore').focus(); }
        if (action === 'draft') newEvent(true);
        if (action === 'showWatch') {
            availability.scrollIntoView({block:'center'});
            (state.tonight ? watch : get('gardenWatchSolo')).focus({preventScroll:true});
        }
        if (['allDates','allTopics','allAreas','reset'].includes(action)) {
            if (action === 'allDates') today.checked = false;
            if (action === 'allTopics') topic = '';
            if (action === 'allAreas') area.value = '';
            if (action === 'reset') resetFilters();
            shown = pageSize;
            render();
            results.focus();
            results.scrollIntoView({block:'start'});
        }
        if (control.dataset.action === 'more') {
            const offset = shown;
            shown += pageSize;
            render();
            results.querySelectorAll('.garden-open')[offset]?.focus();
        }
        if (control.dataset.action === 'open') {
            show(control.closest('article').dataset.eventId);
            if (control.dataset.peer) {
                const row = [...detail.querySelectorAll('[data-peer]')].find(el => el.dataset.peer === control.dataset.peer);
                row?.querySelector('a')?.focus();
            }
        }
    };

    function capacityLimits() {
        const fields = create.elements;
        fields.capacity.max = fields.micOptional.checked ? '12' : '6';
        fields.soloSeats.max = String(Math.max(0, (fields.capacity.valueAsNumber || 1) - 1));
    }
    create.elements.capacity.oninput = create.elements.micOptional.onchange = capacityLimits;

    function newEvent(draft = false, source = null) {
        const fields = create.elements;
        const now = Date.now();
        create.reset();
        create.dataset.source = source?.id || '';
        get('gardenWeeks').hidden = !!source;
        get('gardenAgainHint').hidden = !source;
        get('gardenNewTitle').textContent = t(source ? 'again' : draft ? 'quick' : 'host');
        capacityLimits();
        fields.area.value = area.value || 'online';
        fields.interest.value = topic || state?.interests[0] || 'gaming';
        get('gardenDraftHint').hidden = !draft;
        if (draft) {
            const interest = fields.interest.value;
            fields.namedItem('title').value = t('draftTitle',t(interest));
            fields.task.value = t('draftTask.' + interest);
            fields.soloSeats.value = '1';
        }
        fields.start.min = localStamp(new Date(now + 60000));
        fields.start.max = localStamp(new Date(now + 180 * 86400000));
        fields.start.value = localStamp(new Date(Math.ceil((now + 1800000) / 1800000) * 1800000));
        if (source) {
            fields.namedItem('title').value = source.title;
            fields.task.value = source.task;
            fields.area.value = source.area || 'online';
            fields.interest.value = source.interest;
            fields.duration.value = source.duration;
            fields.capacity.value = source.capacity;
            fields.micOptional.checked = source.micOptional;
            fields.start.value = localStamp(nextWeek(source,now));
            fields.start.min = localStamp(new Date(Math.max(now + 60000,source.start + source.duration * 60000)));
            capacityLimits();
        }
        get('gardenZone').textContent = zone;
        notice(create);
        get('gardenNew').showModal();
        get('gardenNew').scrollTop = 0;
    }
    get('gardenHost').onclick = () => newEvent();
    get('gardenQuick').onclick = () => newEvent(true);
    create.onsubmit = e => {
        e.preventDefault();
        const fields = create.elements;
        const start = new Date(fields.start.value);
        const title = fields.namedItem('title').value.trim(), task = fields.task.value.trim();
        if (!title || !task || +start <= Date.now() || localStamp(start) !== fields.start.value)
            return notice(create, t('invalid'));
        const source = create.dataset.source;
        const endpoint = base + '/events' + (source ? '/' + encodeURIComponent(source) + '/again' : '');
        change(create.querySelector('[type=submit]'), create, endpoint, {
            title, task, interest:fields.interest.value, start:+start, zone,
            area:fields.area.value, soloSeats:fields.soloSeats.valueAsNumber,
            duration:fields.duration.valueAsNumber, capacity:fields.capacity.valueAsNumber,
            weeks:fields.weeks.valueAsNumber, micOptional:fields.micOptional.checked
        }, async result => {
            get('gardenNew').close();
            resetFilters();
            await refresh();
            if (state?.events.some(row => row.id === result.id)) show(result.id);
            else status.textContent = t('created');
        });
    };

    function preferences() {
        if (!state) return;
        for (const box of options.querySelectorAll('[name=interests]')) box.checked = state.interests.includes(box.value);
        options.elements.intent.value = state.intent || '';
        get('gardenSuggest').checked = state.suggestions !== false;
        notice(options);
        get('gardenOptions').showModal();
    }
    tune.disabled = true;
    tune.onclick = preferences;
    options.onsubmit = e => {
        e.preventDefault();
        const data = new FormData(options);
        change(options.querySelector('[type=submit]'), options, base + '/profile',
            {interests:data.getAll('interests'), intent:data.get('intent'), suggestions:get('gardenSuggest').checked}, async () => {
                get('gardenOptions').close();
                resetFilters();
                await refresh();
            });
    };
    get('gardenOptions').onclose = () => {
        if (params.get('view') === 'preferences') history.replaceState(null, '', '/garden');
    };

    function report(kind, id) {
        const node = button(window.t('ui.action.report'), 'report', 'link');
        node.dataset.reportKind = kind;
        node.dataset.reportId = id;
        return node;
    }

    function contactActions(peer,event) {
        const actions = el('div', null, 'garden-actions');
        if (peer.contact === 'mutual') actions.append(link(t('chat'), '/chat?peer=' + encodeURIComponent(peer.id), 'garden-button'));
        else if (event.attended && peer.attended && !event.cancelled) {
            if (peer.contact === 'sent') actions.append(el('small', t('pending')));
            else if (peer.contact === 'received') actions.append(el('small',t('received')),
                button(t('accept'), 'connect'), button(t('decline'), 'decline', 'link'));
            else actions.append(button(t('keep'), 'connect'));
        }
        return actions;
    }

    function person(peer, event) {
        const row = el('div', null, 'garden-person');
        row.dataset.peer = peer.id;
        const identity = link('@' + peer.username, '/profile/' + encodeURIComponent(peer.id), 'garden-name');
        if (peer.attended) identity.append(el('small', t('checked')));
        if (peer.intent) identity.append(el('small', t(peer.intent)));
        const actions = contactActions(peer,event);
        actions.append(report('user', peer.id), button(window.t('ui.action.block'), 'block', 'link garden-remove'));
        row.append(identity, actions);
        return row;
    }

    function show(id, reset = true) {
        const event = state.events.find(row => row.id === id);
        if (!event) {
            if (detail.open) detail.close();
            status.textContent = t('gone');
            return;
        }
        const wasSolo = !reset && current?.id === id && get('gardenSolo')?.checked;
        current = event;
        const now = Date.now(), phase = when(event, now);
        const active = phase === 'live' || phase === 'opening';
        const done = phase === 'ended' || event.cancelled;
        const mine = me === event.hostId;
        const body = get('gardenBody');
        detail.dataset.phase = phase;
        detail.dataset.id = id;
        get('gardenDetailTitle').textContent = event.title;
        const creator = el('div', null, 'garden-brow');
        creator.append(tag(event), link('@' + event.host, '/profile/' + encodeURIComponent(event.hostId)));
        body.replaceChildren(creator, timing(event, now),
            el('p', t(event.area || 'online') + ' · ' + t(event.micOptional ? 'silent' : 'voice') + ' · ' + zone, 'garden-note'),
            el('h3', t('mission')), el('p', event.task, 'garden-task'));
        const score = event.reliability;
        body.append(el('p',score ? t('reliability',score.confirmed,score.dates) : t('newHost'),'garden-note'));
        if (!done) body.append(places(event));
        const actions = el('div', null, 'garden-actions');
        if (!event.joined && !done && event.remaining > 0) {
            body.append(el('p', t('bookingHint'), 'garden-note'));
            const reserve = button(t('book'), 'reserve', 'primary');
            if (event.soloRemaining > 0) {
                const line = el('label', null, 'garden-line garden-solo');
                const solo = el('input');
                solo.id = 'gardenSolo';
                solo.type = 'checkbox';
                solo.checked = Boolean(wasSolo);
                solo.onchange = () => { reserve.disabled = event.onlySolo && !solo.checked; };
                solo.onchange();
                line.append(solo, document.createTextNode(t('solo')));
                body.append(line);
            }
            actions.append(reserve);
        }
        if (!event.joined && !done && (event.watching || !event.remaining || event.onlySolo)) {
            const wait = el('section',null,'garden-repeat');
            wait.append(el('h3',t(event.watching ? 'watching' : 'waitlist')),
                el('p',t(event.watching ? (event.watchSolo ? 'waitSolo' : 'waitRegular') : 'waitHint'),'garden-note'));
            if (!event.watching && !event.remaining) {
                const line = el('label',null,'garden-line garden-solo');
                const box = el('input');
                box.type = 'checkbox';
                box.id = 'gardenQueueSolo';
                line.append(box,document.createTextNode(t('includeSolo')));
                wait.append(line);
            }
            const toggle = button(t(event.watching ? 'watchOff' : 'waitStart'),'waitlist');
            toggle.setAttribute('aria-pressed',String(event.watching));
            wait.append(toggle);
            body.append(wait);
        }
        if (event.joined && !done) {
            if (active) actions.append(button(t('enter'), 'join', 'primary'));
            else body.append(el('p', t('door'), 'garden-note'));
            if (event.start > now) {
                const remind = button(t(event.remind ? 'reminderOn' : 'reminderOff'), 'remind');
                remind.setAttribute('aria-pressed', String(event.remind));
                actions.append(remind, button(t('export'), 'export', 'link'));
            }
        }
        if (actions.childElementCount) body.append(actions);
        const next = event.joined && following(state.events, event, now);
        if (next) {
            const later = el('div', null, 'garden-repeat');
            later.append(el('h3', t('another')), timing(next, now), button(t(next.joined ? 'seeNext' : 'repeat'), 'repeat'));
            body.append(later);
        }
        if (event.joined && event.attended && !event.cancelled) {
            const box = el('section',null,'garden-repeat');
            const dates = proposals(state.events,event,now);
            if (dates.length) box.append(el('h3',t('togetherAgain')));
            for (const planned of dates) {
                const open = button(planned.title + ' · @' + planned.host,'proposal');
                open.dataset.target = planned.id;
                box.append(timing(planned,now),open);
            }
            box.append(el('p',t('againTeaser'),'garden-note'),button(t('again'),'again','primary'));
            body.append(box);
        }
        const attendees = event.joined ? event.people.filter(peer => peer.id !== me) : [];
        if (event.joined && !event.cancelled) {
            body.append(el('h3', t('people')), el('p', t(attendees.length ? 'intro' : 'waiting'), 'garden-note'));
            for (const peer of attendees) body.append(person(peer, event));
        }
        const manage = el('div', null, 'garden-actions');
        if (!mine) manage.append(report('garden', id));
        if (event.joined && !done) manage.append(button(t(mine ? 'cancel' : 'leave'), mine ? 'cancel' : 'leave', 'link garden-remove'));
        body.append(manage);
        notice(detail);
        if (!detail.open) detail.showModal();
        if (reset) detail.scrollTop = 0;
    }

    function exportFile(event) {
        const url = new URL('/garden', location.href);
        url.searchParams.set('event', event.id);
        const file = new Blob([calendarFile(event, url.href, Date.now())], {type:'text/calendar;charset=utf-8'});
        const temp = URL.createObjectURL(file);
        const download = link('', temp);
        download.download = 'open-garden.ics';
        detail.append(download);
        download.click();
        download.remove();
        setTimeout(() => URL.revokeObjectURL(temp), 30000);
    }

    detail.onclick = event => {
        const control = event.target.closest('button[data-action]');
        if (!control || !current || pending) return;
        const action = control.dataset.action;
        const row = current, peer = control.closest('[data-peer]')?.dataset.peer;
        const path = base + '/events/' + encodeURIComponent(row.id) + '/';
        const update = async () => {
            await refresh();
            if (detail.open && current?.id === row.id) show(row.id, false);
        };
        switch (action) {
            case 'reserve':
                return change(control, detail, path + 'join', {solo:Boolean(get('gardenSolo')?.checked)}, update);
            case 'leave':
            case 'cancel':
                if (window.confirm(t(action + 'Prompt'))) change(control, detail, path + action, undefined, async () => {
                    detail.close();
                    await refresh();
                });
                break;
            case 'join':
                return change(control, detail, path + 'attend', undefined, () => {
                    location.assign('/groups?room=' + encodeURIComponent(row.id));
                });
            case 'waitlist':
                return change(control, detail, path + 'waitlist',
                    {enabled:!row.watching,solo:Boolean(get('gardenQueueSolo')?.checked)}, update);
            case 'remind':
                return change(control, detail, path + 'reminder', {enabled:!row.remind}, update);
            case 'export':
                return exportFile(row);
            case 'proposal':
                return show(control.dataset.target);
            case 'again':
                detail.close();
                return newEvent(false,row);
            case 'repeat': {
                const next = following(state.events, row, Date.now());
                if (next) show(next.id);
                else notice(detail, t('changed'));
                break;
            }
            case 'connect':
                return change(control, detail, path + 'contact', {peer}, update);
            case 'decline':
                return change(control, detail, '/web/friends/requests/' + encodeURIComponent(peer) + '/dismiss', undefined, update);
            case 'block':
                if (window.confirm(t('blockPrompt'))) change(control, detail, '/web/enemies/add/' + encodeURIComponent(peer), undefined, async () => {
                    detail.close();
                    await refresh();
                });
                break;
        }
    };
    detail.onclose = () => {
        current = null;
        if (params.get('event')) history.replaceState(null, '', met ? '/garden?view=met' : calendar ? '/garden?view=calendar' : '/garden');
    };

    get('gardenAnswer').onclick = () => {
        const {day, people} = state.survey;
        get('gardenResearchTitle').textContent = t('day' + day);
        survey.dataset.day = String(day);
        const choices = get('gardenPeople');
        choices.replaceChildren();
        for (const peer of people) {
            const label = el('label', null, 'garden-line');
            const input = el('input');
            input.type = 'checkbox';
            input.name = 'people';
            input.value = peer.id;
            label.append(input, document.createTextNode('@' + peer.username));
            choices.append(label);
        }
        notice(survey);
        get('gardenResearch').showModal();
    };
    survey.onsubmit = e => {
        e.preventDefault();
        const people = new FormData(survey).getAll('people');
        if (!people.length && !window.confirm(t('none'))) return;
        change(survey.querySelector('[type=submit]'), survey, base + '/survey',
            {day:Number(survey.dataset.day), people}, async () => {
                get('gardenResearch').close();
                await refresh();
                status.textContent = t('thanks');
            });
    };
    get('gardenResearch').onclose = () => {
        get('gardenPeople').replaceChildren();
        if (params.get('view') === 'survey') history.replaceState(null, '', '/garden');
    };
    get('gardenNew').onclose = () => {
        if (['create','quick'].includes(params.get('view'))) history.replaceState(null, '', '/garden');
    };

    const totals = get('gardenTotals');
    const invitations = '/web/admin/garden/invitations';
    async function seats() {
        const panel = get('gardenInvitations');
        const {capacity, used, pending, week, areas} = await request(invitations);
        if (!totals.open) return;
        const supply = get('gardenAreaSupply');
        supply.replaceChildren();
        get('gardenSupply').hidden = !week;
        if (week) {
            get('gardenWeek').textContent = capacity
                ? t('weekSupply',week.hosts,week.meetings,week.free,week.solo,pending.length)
                : t('areaSupply',t('all'),week.hosts,week.meetings,week.free,week.solo);
            for (const option of area.options) {
                const row = areas?.[option.value];
                if (!row) continue;
                const entry = el('li',t('areaSupply',option.textContent,row.hosts,row.meetings,row.free,row.solo));
                const plan = button(t('plan',option.textContent),'plan');
                plan.onclick = () => { newEvent(); create.elements.area.value = option.value; };
                entry.append(plan);
                supply.append(entry);
            }
            const warning = get('gardenShortage');
            warning.hidden = week.free > 0 && (!capacity || week.free > pending.length);
            warning.textContent = t(!week.free ? 'noSupply' : 'shortage');
        }
        panel.hidden = !capacity;
        if (!capacity) return;
        get('gardenSeats').textContent = t('used') + ' ' + used + '/' + capacity;
        const list = get('gardenPending');
        list.replaceChildren();
        const issue = get('gardenIssue');
        issue.disabled = used + pending.length >= capacity;
        const code = get('gardenCode');
        async function change(control, path) {
            control.disabled = true;
            notice(totals);
            try {
                const result = await request(path, 'POST');
                if (totals.open) code.textContent = result.code ? result.code : '';
                await seats();
            } catch (error) {
                notice(totals,fail(error));
                control.disabled = false;
            }
        }
        issue.onclick = () => change(issue,invitations);
        for (const ticket of pending) {
            const row = el('li','#' + ticket.slot + ' · ' + t('expires') + ' ' +
                    new Date(ticket.expires).toLocaleString(locale));
            const revoke = button(t('revokeInvite'),'revoke','link garden-remove');
            revoke.onclick = () => change(revoke,invitations + '/' + encodeURIComponent(ticket.ref) + '/revoke');
            row.append(revoke);
            list.append(row);
        }
    }
    if (totals) totals.ontoggle = async () => {
        get('gardenCode').textContent = '';
        get('gardenSupply').hidden = true;
        get('gardenInvitations').hidden = true;
        if (!totals.open) return;
        const list = totals.querySelector('dl');
        list.replaceChildren();
        notice(totals, window.t('ui.feed.loading'));
        try {
            const data = await request('/web/admin/garden');
            list.replaceChildren();
            window.renderGardenStats(list,data);
            await seats();
            notice(totals);
        } catch (error) { notice(totals, fail(error)); }
    };

    function start() {
        for (const close of document.querySelectorAll('.garden-dialog [data-close]'))
            close.onclick = () => close.closest('dialog').close();
        if (params.get('view') === 'guide' && !params.get('event')) guideOpen.click();
        for (const value of ['', ...Array.from(create.elements.interest.options, item => item.value)]) {
            const chip = button(t(value || 'all'), 'filter');
            chip.dataset.slug = value;
            filters.append(chip);
        }
        const sync = async () => {
            if (document.hidden || pending || document.querySelector('.garden-dialog[open]:not(#gardenDetail)')) return;
            const before = current;
            await refresh();
            if (!detail.open || before !== current || pending) return;
            const newer = state.events.find(row => row.id === before.id);
            if (!newer || when(newer, Date.now()) !== detail.dataset.phase ||
                JSON.stringify(before) !== JSON.stringify(newer)) show(before.id, false);
        };
        document.addEventListener('visibilitychange', sync);
        document.addEventListener('aphrodite-contact-requests', sync);
        window.addEventListener('online', sync);
        window.addEventListener('pageshow', event => { if (event.persisted) sync(); });
        setInterval(sync, 45000);
        refresh();
    }
    if (window.aphroditeI18nReady) start();
    else document.addEventListener('i18n-ready', start, {once:true});
})();
