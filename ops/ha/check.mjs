// Offline checks for the deployment contract. This command never reads credentials
// and never contacts a cluster. Kustomize rendering is covered in verify.sh.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = name => readFileSync(new URL(name,import.meta.url), 'utf8');
const env = Object.fromEntries(read('settings.env').split('\n')
    .filter(line => line && !line.startsWith('#')).map(line => line.split('=')));
for (const key of ['MONGO_MEMBERS','SPRING_DATA_REDIS_SENTINEL_NODES']) {
    const nodes = env[key].split(',');
    assert.ok(new Set(nodes.map(endpoint => endpoint.split(':')[0])).size >= 3, 'Need three distinct '+key);
    for (const host of nodes) assert.match(host,/^[a-z0-9.-]+:[0-9]+$/i);
}
for (const key of ['MONGO_DATABASE','MONGO_REPLICA_SET','SPRING_DATA_REDIS_SENTINEL_MASTER']) {
    assert.match(env[key],/^[A-Za-z0-9_.-]+$/);
}
const app = read('application.yaml'), edge = read('ingress.yaml'), metrics = read('monitoring.yaml');
if (process.argv.includes('--deployment')) {
    assert.ok(!read('settings.env').includes('.invalid'), 'Replace the sample domains');
    assert.match(app,/image: \S+@sha256:[a-f0-9]{64}/,'Pin your app image by digest');
}
for (const file of [app, edge]) {
    assert.match(file, /replicas: 3/);
    assert.ok(file.includes('maxUnavailable: 0'));
    assert.ok(file.includes('minAvailable: 2'));
    assert.ok(file.includes('topology.kubernetes.io/zone'));
}
for (const key of ['&replicaSet=$(MONGO_REPLICA_SET)', 'tls=true', '&w=majority',
    'SPRING_DATA_REDIS_SENTINEL_PASSWORD', 'SPRING_DATA_REDIS_SSL_ENABLED',
    'APHRODITE_CHAT_REDIS_ENABLED', 'APHRODITE_CALLS_REDIS_ENABLED', 'identity-keys']) {
    assert.ok(app.includes(key), key);
}
assert.ok(!app.includes('LoadBalancer') && !metrics.includes('LoadBalancer'));
assert.equal((edge.match(/type: LoadBalancer/g) || []).length, 1);
assert.ok(read('nginx.conf').includes('proxy_buffering off;'));
assert.ok(read('alertmanager.yml').includes('url_file: /etc/receiver/webhook-url'));
assert.ok(metrics.includes('secretName: alert-receiver'));
assert.ok(read('prometheus.yml').includes('alerts.aphrodite.svc.cluster.local'));
assert.equal((metrics.match(/replicas: 2/g)||[]).length,2);
assert.ok(!read('kustomization.yaml').includes('secretGenerator'));
console.log('HA_CONFIG_OK edge=3 app=3 mongo=replicaSet redis=sentinel prometheus=2 alertmanager=2');
