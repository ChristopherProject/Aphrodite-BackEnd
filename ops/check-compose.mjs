// Feed the normalized Compose model into this check before starting any services.
// docker compose config --format json | node ops/check-compose.mjs
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const { services } = JSON.parse(readFileSync(0, 'utf8'));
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
    ['web', 8080, 8080]
], 'Only the four documented local UIs should publish ports');

const { app, grafana, mailpit, mongo, redis, s3 } = services;
assert.ok(mongo && redis, 'Both local data services must be present');
assert.match(mailpit.image, /^axllent\/mailpit:/);
assert.match(s3.image, /^adobe\/s3mock:/);
assert.equal(grafana.environment.GF_AUTH_ANONYMOUS_ORG_ROLE, 'Viewer');
assert.ok(!app.user || ['aphrodite', '10001'].includes(app.user.split(':')[0]),
    'Do not override the image application user with a different account');

for (const [name, expected] of Object.entries({
    APHRODITE_PORT: '8080',
    MANAGEMENT_SERVER_PORT: '9091',
    MONGO_URI: 'mongodb://mongo:27017',
    SPRING_DATA_REDIS_HOST: 'redis',
    R2_ENDPOINT: 'http://s3:9090',
    R2_PUBLIC_DOMAIN: 'http://127.0.0.1:8080/media/',
    SMTP_HOST: 'mailpit',
    SMTP_PORT: '1025',
    SMS_PROVIDER: 'noop'
})) {
    assert.ok(app.environment[name] === expected, 'Unexpected local setting for ' + name);
}
console.log('OK local port bindings, internal app and data services, test mail and storage');
