// Loaded as a bundled expression by both mobile clients. Return only the event
// presentation model. All HTTPS traffic and session handling stay in the app page.
(async function garden(origin, action, id, enabled) {
    const allowed = () => location.origin === origin && location.protocol === 'https:' &&
        window.APHRODITE?.meId && window.DevicePrivacy?.locked === false &&
        !document.querySelector('.call-overlay[data-state="incoming"], .screen-locked');
    const fail = status => JSON.stringify({status});
    const owner = window.APHRODITE?.meId;
    if (!allowed()) return fail('web');
    const validID = key => typeof key === 'string' && /^[a-zA-Z0-9_-]{1,128}$/.test(key);
    const send = async (path, method, data) => {
        const response = await fetch('/web/garden' + path, {
            method, credentials: 'same-origin', cache: 'no-store', redirect: 'error',
            headers: data ? {'Content-Type': 'application/json'} : {},
            body: data ? JSON.stringify(data) : undefined,
            signal: AbortSignal.timeout(12000)
        });
        if (response.status === 401) throw new Error('login');
        if (!response.ok) throw new Error('update');
        return response;
    };
    try {
        if (action !== 'list') {
            if (!validID(id) || !['join','leave','reminder','attend'].includes(action)) return fail('update');
            const data = action === 'reminder' ? {enabled: enabled === true} : undefined;
            const reply = await send('/events/' + id + '/' + action, 'POST', data);
            if ((await reply.json()).ok !== true) return fail('update');
            if (!allowed() || window.APHRODITE.meId !== owner) return fail('web');
            if (action === 'attend') return JSON.stringify({status:'room', roomId:id});
        }
        const {events, interests = [], survey} = await (await send('', 'GET')).json();
        if (!allowed() || window.APHRODITE.meId !== owner) return fail('web');
        const format = new Intl.DateTimeFormat('it-IT', {
            weekday:'short', day:'numeric', month:'short', hour:'2-digit', minute:'2-digit'
        });
        const labels = {gaming:'Videogiochi', art:'Arte', coding:'Programmazione', film:'Cinema',
            music:'Musica', books:'Libri', sport:'Sport', other:'Altro'};
        const now = Date.now();
        const past = e => e.cancelled || e.start + 60000 * e.duration <= now;
        const all = events.filter(e => validID(e.id) && Number.isFinite(e.start) && Number.isFinite(e.duration))
            .sort((a,b) => {
                if (past(a) !== past(b)) return past(a) ? 1 : -1;
                return past(a) ? b.start - a.start : a.start - b.start;
            }).map(e => {
                const end = e.start + 60000 * e.duration;
                const joined = !!e.joined, cancelled = !!e.cancelled;
                const status = cancelled ? 'Annullato' : end <= now ? 'Concluso' :
                    joined ? 'In agenda' : e.remaining === 1 ? 'Ultimo posto' :
                    e.remaining > 0 ? e.remaining + ' posti liberi' : 'Al completo';
                const match = !joined && interests.includes(e.interest);
                return {
                    id:e.id, title:e.title, task:e.task, status, joined, host:e.hostId === owner,
                    label:(labels[e.interest] || 'Altro') + '  ·  @' + e.host + (match ? '  ·  Tra i tuoi interessi' : ''),
                    timing:format.format(e.start) + '  ·  ' + e.duration + ' min',
                    extra: e.micOptional ? 'Microfono facoltativo' : 'Microfono richiesto',
                    active:!cancelled && end > now, remind:!!e.remind,
                    canAttend:joined && !cancelled && now >= e.start - 900000 && now < end,
                    canBook:!joined && !cancelled && e.remaining > 0 && end > now,
                    upcoming:e.start > now && !cancelled
                };
            });
        return JSON.stringify({status:'ok', events:all, checkIn:!!survey && !survey.answered});
    } catch (error) {
        return fail(error.message === 'login' ? 'login' : 'update');
    }
})
