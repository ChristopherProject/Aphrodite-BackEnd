import {createCode, normalize, readLocal, result, required, observations} from './workflow.mjs';
import {loopback} from './loopback.mjs';

const key = 'aphrodite.device-check.v1';
const byId = id => document.getElementById(id);
const warn = message => byId('warning').textContent = message;
function remember() {
    try {
        localStorage.setItem(key, JSON.stringify({expiry:Date.now()+86400000, data:normalize(run)}));
    } catch { warn('Archiviazione locale non disponibile. Esporta i risultati prima di chiudere.'); }
}
function element(tag, text, parent) {
    const node = document.createElement(tag);
    node.textContent = text;
    parent.append(node);
    return node;
}
function action(parent, title, handle) {
    const node = element('button', title, parent);
    node.type = 'button';
    node.addEventListener('click', handle);
    return node;
}
function show() {
    byId('pairing').hidden = !!run;
    byId('run').hidden = !run;
    if (!run) return;
    byId('assignment').textContent = run.pair + ' · ' + run.role + ' · ' + run.system + (run.revision ? ' · ' + run.revision.slice(0,8) : '');
    byId('steps').replaceChildren();
    for (const [step, title, instructions] of required(run.role)) {
        const card = element('details', '', byId('steps'));
        card.id = step;
        const summary = element('summary', title, card);
        element('span', '', summary);
        element('p', instructions, card);
        let relay, seconds;
        const checks = new Map();
        for (const [field, text] of Object.entries(observations[step] || {})) {
            const label = element('label', ' ' + text, card);
            const input = document.createElement('input');
            input.type = 'checkbox';
            input.checked = run.checks[step][field] === true;
            input.onchange = () => { if (run.checks[step].status === 'pass') save('pending'); };
            checks.set(field, input);
            label.prepend(input);
        }
        if (step === 'turn') {
            const label = element('label', ' Il responsabile conferma la modalità relay', card);
            relay = document.createElement('input');
            relay.type = 'checkbox';
            relay.checked = !!run.checks.turn.relayConfirmed;
            relay.onchange = () => { if (run.checks.turn.status === 'pass') save('pending'); };
            label.prepend(relay);
        }
        if (step === 'handoff') {
            const label = element('label', 'Secondi per il ripristino (0–300) ', card);
            seconds = element('input', '', label);
            seconds.type = 'number';
            seconds.inputMode = 'numeric';
            seconds.min = 0;
            seconds.max = 300;
            seconds.value = run.checks.handoff.seconds ?? '';
            seconds.oninput = () => { if (run.checks.handoff.status === 'pass') save('pending'); };
        }
        const controls = element('div', '', card);
        controls.className = 'row';
        const issue = element('p', '', card);
        issue.setAttribute('role','alert');
        function save(status, evidence = {}) {
            try {
                run.checks[step] = result(step, status, evidence);
                issue.textContent = '';
                update();
                remember();
            } catch {
                issue.textContent = checks.size ? 'Conferma entrambe le verifiche prima di registrare il successo.'
                    : step === 'turn' ? 'Verifica prima la modalità relay.' : 'Inserisci un numero intero tra 0 e 300.';
            }
        }
        if (step === 'capture') {
            const test = action(controls, 'Prova audio e video', async () => {
                if (capture) return;
                const controller = capture = new AbortController();
                save('pending');
                test.disabled = true;
                stop.hidden = false;
                issue.textContent = 'Misura in corso…';
                const data = await loopback(controller.signal);
                if (controller !== capture) return;
                save(data.status, data);
                capture = null;
                test.disabled = false;
                stop.hidden = true;
            });
            const stop = action(controls, 'Interrompi', () => capture?.abort());
            stop.hidden = true;
        } else {
            action(controls, 'Superata', () => save('pass',{
                relayConfirmed:relay?.checked,seconds:seconds?.valueAsNumber,
                ...Object.fromEntries([...checks].map(([key,input]) => [key,input.checked]))
            }));
            action(controls, 'Fallita', () => save('fail'));
            action(controls, 'Da ripetere', () => save('pending'));
        }
    }
    update();
    const first = byId('steps').querySelector('[data-state=pending]');
    if (first) first.open = true;
}
function update() {
    let count = 0, failed = 0;
    const steps = required(run.role);
    for (const [id] of steps) {
        const card = byId(id), check = run.checks[id];
        card.dataset.state = check.status;
        let label = 'Da eseguire';
        if (check.status === 'pass') {
            count++;
            label = 'Confermata dal tester';
            if (id === 'capture') label = check.audioPackets + ' pacchetti audio · ' + check.videoFrames + ' fotogrammi · tracce chiuse';
            if (id === 'handoff') label += ' · ' + check.seconds + ' s';
        }
        if (check.status === 'fail') {
            failed++;
            label = 'Fallita';
            if (id === 'capture') label += ' · ' + ({permission:'permesso negato', unavailable:'funzione assente',
                timeout:'tempo scaduto', cancelled:'interrotta', media:'controlla fotocamera e microfono'})[check.reason];
        }
        card.querySelector('summary span').textContent = label;
    }
    byId('progress').max = steps.length;
    byId('progress').value = count;
    byId('score').textContent = count + ' di ' + steps.length + ' superate · ' + failed + ' fallite';
}
let run = null, capture;
byId('generate').onclick = () => byId('pair').value = createCode();
document.querySelector('form').onsubmit = event => {
    event.preventDefault();
    run = normalize({schema:1, revision:byId('revision').value.toLowerCase(), pair:byId('pair').value.toUpperCase(), role:byId('role').value, system:byId('system').value});
    remember();
    show();
};
window.addEventListener('pagehide', () => capture?.abort());
byId('save').onclick = () => {
    const blob = new Blob([JSON.stringify(normalize(run), null, 2)], {type:'application/json'});
    const link = element('a', '', document.body);
    link.download = 'aphrodite-' + run.role + '.json';
    link.href = URL.createObjectURL(blob);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(link.href), 5000);
};
byId('reset').onclick = () => {
    if (!confirm('Eliminare i risultati salvati su questo telefono?')) return;
    capture?.abort();
    capture = null;
    run = null;
    try { localStorage.removeItem(key); } catch { warn('Cancella manualmente i dati del sito.'); }
    byId('steps').replaceChildren();
    document.querySelector('form').reset();
    show();
};

if (location.protocol !== 'https:' || !window.isSecureContext || window !== window.top) {
    warn('Apri questa pagina direttamente su HTTPS.');
} else {
    try {
        run = readLocal(localStorage.getItem(key));
        if (!run) localStorage.removeItem(key);
    } catch { warn('Archiviazione locale non disponibile.'); }
    show();
}
