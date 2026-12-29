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
            const availability = action === 'tonight' || action === 'tonightSolo';
            const wait = action === 'waitlist' || action === 'waitSolo';
            if (!availability && (!validID(id) || (!wait && !['join','joinSolo','leave','reminder','attend'].includes(action))))
                return fail('update');
            const data = action === 'reminder' ? {enabled: enabled === true} :
                action === 'joinSolo' ? {solo:true} : undefined;
            const operation = action === 'joinSolo' ? 'join' : wait ? 'waitlist' : action;
            const reply = availability ? await send('/tonight', 'POST', {
                enabled:enabled === true, solo:action === 'tonightSolo', topic:'', area:'',
                zone:Intl.DateTimeFormat().resolvedOptions().timeZone
            }) : await send('/events/' + id + '/' + operation, 'POST',
                wait ? {enabled:enabled === true, solo:action === 'waitSolo'} : data);
            if ((await reply.json()).ok !== true) return fail('update');
            if (!allowed() || window.APHRODITE.meId !== owner) return fail('web');
            if (action === 'attend') return JSON.stringify({status:'room', roomId:id});
        }
        const {events, interests = [], survey, suggestions = true, tonight} = await (await send('', 'GET')).json();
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
        const previous = suggestions ? ordered.filter(e => e.attended && !e.cancelled && past(e)
            && e.start + e.duration*60000 > now - 30*86400000) : [];
        const series = new Set(previous.map(e => e.series).filter(Boolean));
        const topics = new Set(previous.map(e => e.interest));
        const met = new Set(previous.filter(e => e.joined).flatMap(e =>
            (e.people || []).filter(p => p.attended && p.id && p.id !== owner).map(p => p.id)));
        const again = e => suggestions && !!e.reunionOf;
        const reason = e => !canBook(e) ? '' : e.opportunity ? 'Posto segnalato' : series.has(e.series) ? 'Di nuovo nello stesso gruppo'
            : again(e) ? 'Di nuovo insieme' : met.has(e.hostId) ? 'Conosci chi organizza'
            : topics.has(e.interest) ? 'Simile a un incontro a cui hai partecipato'
            : interests.includes(e.interest) ? 'Tra i tuoi interessi' : '';
        const rank = e => {
            if (!e.remaining && !e.joined) return e.watching ? 9 : 10;
            if (e.opportunity) return -1;
            if (e.start <= now + 900000) return 0;
            return (new Date(e.start).toDateString() === today ? 1 : 5) +
                (canBook(e) && (series.has(e.series) || again(e)) ? 0 :
                    canBook(e) && met.has(e.hostId) ? 0.5 : canBook(e) && topics.has(e.interest) ? 1 :
                    interests.includes(e.interest) ? 2 : 3);
        };
        let visible = ordered;
        if (view === 'calendar') visible = ordered.filter(e => e.joined || e.attended || (e.watching && !past(e)));
        if (view === 'explore') visible = ordered.filter(e => !past(e))
            .sort((a,b) => rank(a) - rank(b) || a.start - b.start);
        const all = visible.map(e => {
            const end = e.start + 60000 * e.duration;
            const joined = !!e.joined, cancelled = !!e.cancelled;
            const status = cancelled ? 'Annullato' : end <= now ? 'Concluso' :
                joined ? 'In agenda' : e.remaining === 1 ? 'Ultimo posto' :
                e.remaining > 0 ? e.remaining + ' posti liberi' : 'Al completo';
            const match = reason(e);
            const waiting = !joined && !past(e) && (e.watching || e.remaining === 0 || e.onlySolo);
            const score = e.reliability;
            const next = joined && !cancelled && end <= now && e.hostId !== owner && following.get(e.series);
            const contact = joined && !cancelled && e.attended &&
                e.people?.some(p => p.id !== owner && p.attended);
            return {
                id:e.id, title:e.title, task:e.task, status, joined, host:e.hostId === owner,
                label:(labels[e.interest] || 'Altro') + '  ·  @' + e.host + (match ? '  ·  ' + match : ''),
                reliability:score ? 'Host e ospite presenti in ' + score.confirmed + ' incontri su ' + score.dates +
                    ' negli ultimi 90 giorni' : null,
                wait:waiting ? {watching:!!e.watching, solo:!!e.watchSolo, onlySolo:!!e.onlySolo} : null,
                timing:format.format(e.start) + '  ·  ' + e.duration + ' min  ·  ' + area(e),
                extra: e.micOptional ? 'Microfono facoltativo' : 'Microfono richiesto',
                active:!cancelled && end > now, remind:!!e.remind,
                canAttend:joined && !cancelled && now >= e.start - 900000 && now < end,
                details:(contact ? 'Partecipanti e richieste di contatto' : 'Dettagli e partecipanti')
                    + (joined && e.attended && !cancelled ? ' · Rifacciamolo!' : ''),
                calendar:joined && !cancelled && e.start > now ? {start:e.start,end,area:area(e)} : null,
                canBook:canBook(e), booking:canBook(e) ? booking(e) : next && !next.joined ? booking(next) : null,
                next:next ? 'Prossimo incontro · ' + format.format(next.start) + ' · ' + area(next)
                    + (next.joined ? ' · Già in agenda' : '') : null,
                upcoming:e.start > now && !cancelled
            };
        });
        const availability = tonight ? [labels[tonight.topic] || 'Tutti gli interessi',
            tonight.area ? area(tonight) : 'Tutte le zone', tonight.solo ? 'Vengo da solo' : '',
            'Fino a ' + format.format(tonight.expires)].filter(Boolean).join(' · ') : null;
        return JSON.stringify({status:'ok', events:all, tonight:availability, checkIn:!!survey && !survey.answered});
    } catch (error) {
        return fail(error.message === 'login' ? 'login' : 'update');
    }
})
