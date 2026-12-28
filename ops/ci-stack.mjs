import assert from 'node:assert/strict';
import { promisify } from 'node:util';
import { execFile } from 'node:child_process';
import { setTimeout as delay } from 'node:timers/promises';

const docker = promisify(execFile);

// Redis can answer PING before the two applications have renewed their subscriptions.
// Check the known channels of this disposable stack before starting a separate failover test.
async function waitForRelays() {
    const channels = ['aphrodite:aphrodite:direct-chat', 'aphrodite:aphrodite:calls:find'];
    const until = Date.now() + 60000;
    do {
        const {stdout} = await docker('docker', ['compose', 'exec', '-T', 'redis',
            'redis-cli', '--raw', 'PUBSUB', 'NUMSUB', ...channels], {timeout: 5000});
        const fields = stdout.trim().split(/\r?\n/);
        if (channels.every((channel, i) => fields[i * 2] === channel && Number(fields[i * 2 + 1]) >= 2)) {
            console.log('RELAYS_READY both replicas subscribed to chat and calls');
            return;
        }
        await delay(1000);
    } while (Date.now() < until);
    assert.fail('Both replicas must resume chat and call subscriptions after Redis recovery');
}

// The interruption tests must only control their own disposable runner project.
export async function withStopped(service, test) {
    assert.equal(process.env.GITHUB_ACTIONS, 'true');
    assert.match(process.env.GITHUB_RUN_ID ?? '', /^\d+$/);
    assert.match(process.env.GITHUB_RUN_ATTEMPT ?? '', /^\d+$/);
    assert.equal(process.env.COMPOSE_PROJECT_NAME,
        'aphrodite_ci_' + process.env.GITHUB_RUN_ID + '_' + process.env.GITHUB_RUN_ATTEMPT);
    assert.equal(process.env.COMPOSE_FILE, 'compose.yaml:compose.scale.yaml');
    assert.ok(['app', 'app2', 'redis'].includes(service));
    try {
        await docker('docker', ['compose', 'stop', service], { timeout: 60000 });
        await test();
    } finally {
        // 'up' supports health waiting even on Compose releases where 'start' does not.
        await docker('docker', ['compose', 'up', '-d', '--no-deps', '--no-recreate',
            '--wait', '--wait-timeout', '120', service], { timeout: 140000 });
    }
    if (service === 'redis') await waitForRelays();
}
