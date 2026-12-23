// Feed the normalized Compose model into this check before starting any services.
// docker compose config --format json | node ops/check-compose.mjs
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const { services } = JSON.parse(readFileSync(0, 'utf8'));
const scaled = Boolean(services.app2);
const published = [];
for (const [service, spec] of Object.entries(services)) {
    assert.notEqual(spec.network_mode, 'host', service + ' must use the Compose network');
    for (const port of spec.ports ?? []) {
        assert.equal(port.host_ip, '127.0.0.1', service + ' must bind only to IPv4 loopback');
        published.push([service, Number(port.published), Number(port.target)]);
    }
}
assert.deepEqual(published.sort(), [
    ['grafana', 3000, 3000],
    ['mailpit', 8025, 8025],
    ['prometheus', 9090, 9090],
    ['web', 8080, 8080],
    ...(scaled ? [['web', 8081, 8081], ['web', 8082, 8082]] : [])
], 'Only the documented local UIs and test listeners should publish ports');

const { grafana, mailpit, mongo, redis, s3 } = services;
assert.ok(mongo && redis, 'Both local data services must be present');
assert.match(mailpit.image, /^axllent\/mailpit:/);
assert.match(s3.image, /^adobe\/s3mock:/);
assert.equal(grafana.environment.GF_AUTH_ANONYMOUS_ORG_ROLE, 'Viewer');
const settings = {
    APHRODITE_PORT: '8080',
    APHRODITE_CHAT_REDIS_ENABLED: 'true',
    APHRODITE_CALLS_REDIS_ENABLED: 'true',
    MANAGEMENT_SERVER_PORT: '9091',
    MONGO_URI: 'mongodb://mongo:27017',
    MONGO_DATABASE: 'aphrodite',
    SPRING_DATA_REDIS_HOST: 'redis',
    R2_ENDPOINT: 'http://s3:9090',
    R2_PUBLIC_DOMAIN: scaled ? '/media/' : 'http://127.0.0.1:8080/media/',
    SMTP_HOST: 'mailpit',
    SMTP_PORT: '1025',
    SMS_PROVIDER: 'noop'
};
for (const name of scaled ? ['app', 'app2'] : ['app']) {
    const node = services[name];
    assert.ok(!node.user || ['aphrodite', '10001'].includes(node.user.split(':')[0]),
        'Do not override the image application user with a different account');
    assert.ok(node.volumes.some(v => v.source === 'local-config' && v.target === '/app/local'),
        'The application nodes should use the same local configuration');
    assert.equal(services.web.depends_on[name].condition, 'service_healthy');
    for (const [key, expected] of Object.entries(settings)) {
        assert.ok(node.environment[key] === expected, 'Unexpected local setting for ' + name + '.' + key);
    }
}
console.log('OK local port bindings, internal app and data services, test mail and storage');
