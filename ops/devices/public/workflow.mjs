// Narrow allowlist shared by the device UI and the offline result checker.
export const steps = [
    ['capture', 'Fotocamera e microfono', 'Avvia la prova locale. Muoviti e parla per qualche secondo. Due connessioni WebRTC sul telefono verificano i pacchetti audio e i fotogrammi ricevuti. Al termine controlla che microfono e fotocamera si spengano.'],
    ['permissions', 'Revoca e ripristino dei permessi', 'Nelle impostazioni del browser nega temporaneamente il microfono. Prova a chiamare in Aphrodite e verifica che compaia un avviso. Ripristina il permesso, riprova e termina la chiamata.'],
    ['push', 'Messaggio ad app chiusa', 'Installa Aphrodite, aprila dalla schermata Home e attiva le notifiche nelle Impostazioni. Chiudi le finestre di Aphrodite, compresa questa scheda. Un altro tester invia un messaggio. Tocca la notifica generica e verifica che apra la chat giusta. Riapri il collaudo nello stesso browser.'],
    ['ring', 'Chiamata ad app chiusa', 'Chiudi di nuovo Aphrodite e il collaudo. Un altro tester ti chiama. Tocca la notifica mentre squilla, rispondi e controlla che entrambi sentiate la voce. Poi disattiva le notifiche, verifica che non arrivino altri avvisi e riattivale.'],
    ['direct', 'Audio e video a due', 'Chiama un altro tester dalla chat. Per 30 secondi scambiate numeri scelti sul momento a voce e con le dita. Provate a silenziare e riattivare il microfono e a spegnere e riaccendere la videocamera. Confermate entrambi.'],
    ['handoff', 'Da Wi-Fi a rete mobile', 'Con la videochiamata aperta e i dati mobili attivi, spegni il Wi-Fi. Il tuo interlocutore misura i secondi prima che audio e video riprendano. Riattiva il Wi-Fi. Segna il risultato come negativo se dovete richiamare.'],
    ['group', 'Video di gruppo', 'Entrate nello stesso gruppo con tre account di prova. Verifica audio e video di entrambi gli altri partecipanti, poi prova uscita e rientro. Se un altro dispositivo condivide lo schermo, controlla il ritorno alla videocamera.'],
    ['turn', 'Chiamata con TURN obbligatorio', 'Chiedi al responsabile del collaudo di confermare la modalità relay su tutte le repliche di test. Avviate una nuova chiamata diretta, un telefono su Wi-Fi e uno su rete mobile. Verificate audio e video in entrambe le direzioni. Senza conferma del relay, lascia la prova in sospeso.'],
    ['garden', 'Open Garden · Scoprire e prenotare', 'A pubblica due incontri settimanali di videogiochi con tre posti, microfono facoltativo e inizio fra 20 minuti. B e C selezionano Videogiochi, aprono la prima data da Esplora e prenotano. Verificate i posti, il fuso orario, la data nel calendario e il promemoria. Aprite il file .ics senza condividerlo.'],
    ['gardenReturn', 'Open Garden · Partecipare e ritrovarsi', 'Da 15 minuti prima della prima data confermate tutti la presenza. C entra solo via testo e legge il compito. A chiede a C di restare in contatto. C rifiuta, partecipa ancora al gruppo e prenota anche la seconda data. Controllate che il rifiuto non crei un contatto privato e non annulli la prenotazione.'],
    ['consent', 'Segnalazione di testo cifrato', 'Usate solo due messaggi fittizi di un altro tester. Segnalate il primo senza allegare testo e il secondo dopo aver controllato l’anteprima e scelto di allegarlo. Il moderatore di prova deve vedere solo il testo scelto nel secondo caso. Ripetete la prova per chat e gruppo.'],
    ['transfer', 'Trasferimento delle chiavi', 'Usate solo account di prova. Da Impostazioni → Chiavi della cronologia esportate il file e conservate il codice a parte. Aprite lo stesso account in un altro profilo personale, controllate che lo storico sia illeggibile e importate file e codice. Riaprite chat e gruppo, verificate testo e foto. Revocate la vecchia sessione e verificate la nuova consegna. Eliminate file e codice di prova.']
];
// Confirmation flags are the entire evidence for these manual observations.
// Never collect screen captures, recovery codes, message text or other participant identities.
export const observations = {
    garden: {seats:'Posti e orari corretti', calendar:'Calendario e promemoria verificati'},
    gardenReturn: {attendance:'Accesso senza microfono riuscito', choice:'Contatto rifiutato, seconda data confermata'},
    consent: {private:'Nessun testo allegato per impostazione iniziale', shared:'Il moderatore vede solo il testo scelto'},
    transfer: {history:'Testo e foto leggibili dopo l’importazione', retired:'Vecchia sessione revocata, nuovi messaggi ricevuti sul nuovo profilo'}
};
export const required = role => role === 'C'
    ? steps.filter(([id]) => ['capture','group','garden','gardenReturn'].includes(id)) : steps;
export const roles = ['A','B','C'];
export const systems = ['Android','iOS'];
export const validCode = code => typeof code === 'string' && /^[A-Z]{8}$/.test(code);
export function createCode(generator = globalThis.crypto) {
    return Array.from(generator.getRandomValues(new Uint8Array(8)), n => String.fromCharCode(65 + n % 26)).join('');
}
const bounded = (x, max) => Number.isInteger(x) && x >= 0 && x <= max;
export function result(step, status, data = {}) {
    if (!steps.some(([key]) => key === step) || !['pass','fail','pending'].includes(status)) throw Error('invalid step');
    const item = { status };
    if (status === 'pending') return item;
    if (step === 'capture') {
        if (status === 'pass') {
            if (![data.audioPackets, data.videoFrames].every(n => bounded(n, 100000) && n > 0) || data.released !== true) {
                throw Error('missing media evidence');
            }
            Object.assign(item, { audioPackets:data.audioPackets, videoFrames:data.videoFrames, released:true });
        } else item.reason = ['permission','unavailable','timeout','cancelled','media'].includes(data.reason) ? data.reason : 'media';
    }
    if (step === 'turn' && status === 'pass') {
        if (data.relayConfirmed !== true) throw Error('verify relay first');
        item.relayConfirmed = true;
    }
    if (step === 'handoff' && status === 'pass') {
        if (!bounded(data.seconds, 300)) throw Error('missing recovery time');
        item.seconds = data.seconds;
    }
    if (status === 'pass' && Object.hasOwn(observations, step)) {
        for (const field of Object.keys(observations[step])) {
            if (data[field] !== true) throw Error('missing manual confirmation');
            item[field] = true;
        }
    }
    return item;
}
export function normalize(raw) {
    if (raw?.schema !== 1 || !validCode(raw.pair) || !roles.includes(raw.role) || !systems.includes(raw.system)) {
        throw Error('invalid test assignment');
    }
    const checks = {};
    for (const [step] of steps) {
        const test = raw.checks?.[step] ?? { status:'pending' };
        checks[step] = result(step, test.status, test);
    }
    return { schema:1, pair:raw.pair, role:raw.role, system:raw.system, checks };
}
export function readLocal(value, now = Date.now()) {
    try {
        const record = JSON.parse(value);
        if (!Number.isFinite(record?.expiry) || record.expiry <= now || record.expiry > now + 86400000) return null;
        return normalize(record.data);
    } catch { return null; }
}
export function compare(input) {
    const reports = input.map(normalize);
    if (!reports.length || reports.some(r => r.pair !== reports[0].pair)) throw Error('different or missing run');
    const participants = new Set(reports.map(r => r.role));
    if (participants.size !== reports.length) throw Error('duplicate participant');
    const gaps = [];
    for (const role of roles) if (!participants.has(role)) gaps.push(role + '/missing');
    for (const system of systems) if (!reports.some(r => r.role !== 'C' && r.system === system)) gaps.push(system + '/missing');
    for (const report of reports) {
        for (const [step] of required(report.role)) {
            const state = report.checks[step].status;
            if (state !== 'pass') gaps.push(report.role + '/' + step + '/' + state);
        }
    }
    return { complete:gaps.length === 0, devices:reports.length, gaps };
}
