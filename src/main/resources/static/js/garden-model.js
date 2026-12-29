// The server owns membership and time checks. These functions only decide what to show.
(() => {
    'use strict';
    const minute = 60000;

    function when(event, now) {
        if (event.cancelled) return 'cancelled';
        if (now >= event.start + event.duration * minute) return 'ended';
        if (now >= event.start) return 'live';
        if (now >= event.start - 15 * minute) return 'opening';
        return 'upcoming';
    }

    function following(events, current, now) {
        if (!current.series) return null;
        return events.filter(e => e.id !== current.id && e.series === current.series &&
            e.start > current.start && e.start > now && !e.cancelled && (e.joined || e.remaining > 0))
            .sort((a,b) => a.start - b.start)[0] || null;
    }

    // Full proposals still have a waitlist.
    function proposals(events, current, now) {
        if (!current.joined || !current.attended || current.cancelled) return [];
        return events.filter(e => e.reunionOf === current.id && !['ended','cancelled'].includes(when(e,now)))
            .sort((a,b) => a.start - b.start);
    }

    function nextWeek(event, now) {
        const date = new Date(event.start);
        do { date.setDate(date.getDate() + 7); } while (+date < now + minute);
        return date;
    }

    // Only filtered dates and visible guests with a common check-in.
    function highlights(list, events, me, now, personalize = true) {
        const hosts = new Set(personalize ? encounters(events,me,now).map(row => row.person.id) : []);
        const open = list.filter(e => !e.joined && e.remaining > 0 && !['ended','cancelled'].includes(when(e,now)))
            .sort((a,b) => a.start - b.start);
        const picked = [];
        function pick(reason, matches) {
            const event = open.find(e => matches(e) && !picked.some(p => p.event.id === e.id));
            if (event) picked.push({reason,event});
        }
        pick('startingSoon',e => e.start <= now + 60 * minute);
        pick('oneLeft',e => e.remaining === 1);
        if (personalize) pick('togetherAgain',e => e.reunionOf);
        if (personalize && picked.length < 3) pick('knownHost',e => hosts.has(e.hostId));
        return picked;
    }

    // Only the viewer's own check-ins. No messages or survey answers enter the ranking.
    function experience(events, now) {
        const previous = events.filter(e => e.attended && !e.cancelled && when(e, now) === 'ended'
            && e.start + e.duration * minute > now - 30 * 86400000);
        const series = new Set(previous.map(e => e.series).filter(Boolean));
        const topics = new Set(previous.map(e => e.interest));
        return event => {
            if (event.joined || !event.remaining || ['cancelled','ended'].includes(when(event,now))) return '';
            if (series.has(event.series)) return 'sameSeries';
            return topics.has(event.interest) ? 'similar' : '';
        };
    }

    function encounters(events, me, now) {
        const contacts = new Map();
        const dates = events.filter(e => e.joined && e.attended && !e.cancelled &&
            e.start + e.duration * minute > now - 30 * 86400000).sort((a,b) => b.start - a.start);
        for (const event of dates) for (const person of event.people) {
            if (person.attended && person.id !== me && !contacts.has(person.id))
                contacts.set(person.id, {person,event});
        }
        return [...contacts.values()];
    }

    // Fill the top of Explore with joinable opportunities. Keep ongoing sessions first.
    function visible(events, interests, filter, calendar, now, area = '', todayOnly = false, includeFull = false, personalize = true) {
        if (calendar) {
            return events.filter(e => e.joined || e.attended || (e.watching && !['ended','cancelled'].includes(when(e,now)))).sort((a,b) => {
                const past = row => ['ended', 'cancelled'].includes(when(row, now));
                if (past(a) !== past(b)) return past(a) ? 1 : -1;
                return past(a) ? b.start - a.start : a.start - b.start;
            });
        }
        const today = new Date(now).toDateString();
        const sameDay = event => new Date(event.start).toDateString() === today;
        const suggestion = personalize ? experience(events,now) : () => '';
        const rank = event => {
            if (!event.remaining && !event.joined) return event.watching ? 9 : 10;
            if (event.opportunity) return -1;
            if (['live', 'opening'].includes(when(event, now))) return 0;
            const match = suggestion(event);
            return (sameDay(event) ? 1 : 5) + (match === 'sameSeries' ? 0 : match ? 1
                : interests.includes(event.interest) ? 2 : 3);
        };
        return events.filter(e => !['cancelled', 'ended'].includes(when(e, now)) &&
            (!area || area === (e.area || 'online')) &&
            (!todayOnly || sameDay(e) || when(e, now) === 'live') &&
            (includeFull || e.remaining > 0 || e.joined) && (!filter || filter === e.interest))
            .sort((a,b) => rank(a) - rank(b) || a.start - b.start);
    }

    // Count only dates already visible to this viewer. Dropping one filter is
    // always an explicit choice and does not change a saved Tonight watch.
    function alternatives(events, topic, area, todayOnly, now) {
        const options = [];
        function tryWithout(action, filter, where, today) {
            const count = visible(events, [], filter, false, now, where, today, true, false).length;
            if (count) options.push({action,count});
        }
        if (todayOnly) tryWithout('allDates',topic,area,false);
        if (topic) tryWithout('allTopics','',area,todayOnly);
        if (area) tryWithout('allAreas',topic,'',todayOnly);
        return options;
    }

    function localStamp(date) {
        return new Date(+date - date.getTimezoneOffset() * minute).toISOString().slice(0, 16);
    }

    // Keep host text in iCalendar text values. Fold by UTF-8 bytes, including continuation spaces.
    function calendarFile(event, href, now) {
        const utc = ms => new Date(ms).toISOString().replace(/[-:]/g, '').replace(/\.\d{3}Z$/, 'Z');
        const clean = text => String(text).replace(/([\\;,])/g, '\\$1').replace(/\r\n?|\n/g, '\\n');
        const encoder = new TextEncoder();
        function fold(line) {
            let count = 0, out = '';
            for (const point of line) {
                const size = encoder.encode(point).length;
                if (count + size > 75) { out += '\r\n '; count = 1; }
                count += size;
                out += point;
            }
            return out;
        }
        return ['BEGIN:VCALENDAR','VERSION:2.0','PRODID:-//Aphrodite//Open Garden//EN',
            'BEGIN:VEVENT','UID:' + clean(event.id) + '@' + new URL(href).host, 'DTSTAMP:' + utc(now),
            'DTSTART:' + utc(event.start), 'DTEND:' + utc(event.start + event.duration * minute),
            'SUMMARY:' + clean(event.title), 'DESCRIPTION:' + clean(event.task),
            ...(['milano','bergamo'].includes(event.area) ? ['LOCATION:' + (event.area === 'milano' ? 'Milano' : 'Bergamo')] : []),
            'URL:' + href, 'CLASS:PRIVATE', 'END:VEVENT','END:VCALENDAR',''].map(fold).join('\r\n');
    }

    const model = Object.freeze({when, following, proposals, nextWeek, highlights, visible, alternatives, experience, encounters, localStamp, calendarFile});
    if (typeof module !== 'undefined') module.exports = model;
    else window.GardenModel = model;
})();
