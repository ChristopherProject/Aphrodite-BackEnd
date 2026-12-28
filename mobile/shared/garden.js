// Loaded as a bundled expression by both mobile clients. Return only the event
// presentation model. All HTTPS traffic and session handling stay in the app page.
(async function garden(origin, action, id, enabled, view) {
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
            if (!validID(id) || !['join','joinSolo','leave','reminder','attend'].includes(action)) return fail('update');
            const data = action === 'reminder' ? {enabled: enabled === true} :
                action === 'joinSolo' ? {solo:true} : undefined;
            const operation = action === 'joinSolo' ? 'join' : action;
            const reply = await send('/events/' + id + '/' + operation, 'POST', data);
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
        const area = e => e.area === 'milano' ? 'Milano' : e.area === 'bergamo' ? 'Bergamo' : 'Online';
        const now = Date.now();
        const past = e => e.cancelled || e.start + 60000 * e.duration <= now;
        const ordered = events.filter(e => validID(e.id) && Number.isFinite(e.start) && Number.isFinite(e.duration))
            .sort((a,b) => {
                if (past(a) !== past(b)) return past(a) ? 1 : -1;
                return past(a) ? b.start - a.start : a.start - b.start;
            });
        // Only offer the earliest available future occurrence in each series.
        // An existing reservation takes precedence over a later free date.
        const following = new Map();
        for (const e of ordered) {
            if (e.series && !following.has(e.series) && !e.cancelled && e.start > now && (e.joined || e.remaining > 0))
                following.set(e.series, e);
        }
        const booking = e => ({
            id:e.id, soloAvailable:e.soloRemaining > 0 || !!e.onlySolo, onlySolo:!!e.onlySolo
        });
        const canBook = e => !e.joined && !past(e) && e.remaining > 0;
        const today = new Date(now).toDateString();
        const rank = e => {
            if (e.start <= now + 900000) return 0;
            return (new Date(e.start).toDateString() === today ? 1 : 3) + (interests.includes(e.interest) ? 0 : 1);
        };
        // Keep the full set until repeat dates are resolved, even when the
        // selected view contains only the member's own reservations.
        let visible = ordered;
        if (view === 'calendar') visible = ordered.filter(e => e.joined);
        if (view === 'explore') visible = ordered.filter(e => !past(e) && (e.joined || canBook(e)))
            .sort((a,b) => rank(a) - rank(b) || a.start - b.start);
        const all = visible.map(e => {
            const end = e.start + 60000 * e.duration;
            const joined = !!e.joined, cancelled = !!e.cancelled;
            const status = cancelled ? 'Annullato' : end <= now ? 'Concluso' :
                joined ? 'In agenda' : e.remaining === 1 ? 'Ultimo posto' :
                e.remaining > 0 ? e.remaining + ' posti liberi' : 'Al completo';
            const match = !joined && interests.includes(e.interest);
            const next = joined && !cancelled && end <= now && e.hostId !== owner && following.get(e.series);
            const contact = joined && !cancelled && e.attended &&
                e.people?.some(p => p.id !== owner && p.attended);
            return {
                id:e.id, title:e.title, task:e.task, status, joined, host:e.hostId === owner,
                label:(labels[e.interest] || 'Altro') + '  ·  @' + e.host + (match ? '  ·  Tra i tuoi interessi' : ''),
                timing:format.format(e.start) + '  ·  ' + e.duration + ' min  ·  ' + area(e),
                extra: e.micOptional ? 'Microfono facoltativo' : 'Microfono richiesto',
                active:!cancelled && end > now, remind:!!e.remind,
                canAttend:joined && !cancelled && now >= e.start - 900000 && now < end,
                details:contact ? 'Partecipanti e richieste di contatto' : 'Dettagli e partecipanti',
                calendar:joined && !cancelled && e.start > now ? {start:e.start,end,area:area(e)} : null,
                canBook:canBook(e), booking:canBook(e) ? booking(e) : next && !next.joined ? booking(next) : null,
                next:next ? 'Prossimo incontro · ' + format.format(next.start) + ' · ' + area(next)
                    + (next.joined ? ' · Già in agenda' : '') : null,
                upcoming:e.start > now && !cancelled
            };
        });
        return JSON.stringify({status:'ok', events:all, checkIn:!!survey && !survey.answered});
    } catch (error) {
        return fail(error.message === 'login' ? 'login' : 'update');
    }
})
