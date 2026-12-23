import assert from 'node:assert/strict';
import { promisify } from 'node:util';
import { execFile } from 'node:child_process';

const docker = promisify(execFile);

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
}
