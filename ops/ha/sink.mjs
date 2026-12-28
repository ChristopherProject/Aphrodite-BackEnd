// Disposable HTTP receiver used only inside the isolated Docker test network.
import { createServer } from 'node:http';
createServer(async (req,res) => {
    try {
        if (req.method !== 'POST' || req.url !== '/ci') throw Error();
        let body = '';
        for await (const chunk of req) {
            if (body.length > 65536) throw Error();
            body += chunk;
        }
        const data = JSON.parse(body);
        if (data.receiver !== 'on-call' || !data.alerts.some(a =>
            a.labels.alertname === 'AphroditeDeliveryProbe' && a.status === 'firing')) throw Error();
        console.log('HA_RECEIVER_OK synthetic_firing_webhook');
        res.writeHead(204).end();
    } catch { res.writeHead(400).end(); }
}).listen(9000,'0.0.0.0');
