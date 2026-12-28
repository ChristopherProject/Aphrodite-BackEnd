// Offline completeness check. Only fixed gap names leave the private evidence files.
import {readFileSync, statSync} from 'node:fs';
import {compare} from '../devices/public/workflow.mjs';

function read(path) {
    const stat = statSync(path);
    if (!stat.isFile() || stat.size > 65536) throw Error();
    return readFileSync(path, 'utf8');
}
const positive = n => Number.isSafeInteger(n) && n > 0;
const reference = ref => typeof ref === 'string' && /^[A-Z][A-Z0-9-]{1,24}-[1-9][0-9]{0,9}$/.test(ref);

function assess(summary, reviews, phones, notice) {
    const lines = summary.trim().split(/\r?\n/);
    const [build, recovery, vps, journey, load, bookings, completion] = lines;
    const commit = /^STAGING_REVISION ([0-9a-f]{40})$/.exec(build)?.[1];
    const elapsed = /^VPS_RECOVERY_OK garden gridfs keyring login elapsed_ms=([1-9]\d*)$/.exec(recovery)?.[1];
    const p95 = /^STACK_LOAD users=12 lanes=24 replicas=1 count=720 p50_ms=\d+\.\d p95_ms=(\d+\.\d) p99_ms=\d+\.\d writes=120 rps=\d+\.\d$/.exec(load)?.[1];
    const {gaps} = compare(phones);
    if (lines.length !== 7 || completion !== 'STAGING_COMPLETE') gaps.push('staging/incomplete');
    if (!commit || reviews.revision !== commit || phones.some(p => p.revision !== commit)) gaps.push('build/mismatch');
    if (vps !== 'VPS_OK prod tls keyring mongo_authenticated gridfs turn_listener no_redis no_s3 offline_import backup restore')
        gaps.push('staging/stack');
    if (!elapsed || !positive(reviews.maxRehearsalMs) || Number(elapsed) > reviews.maxRehearsalMs)
        gaps.push('staging/recovery');
    if (!/^GARDEN_SINGLE_OK users=3 jvms=1 journey_ms=[1-9]\d*$/.test(journey)) gaps.push('staging/journey');
    if (!p95 || !positive(reviews.maxP95Ms) || Number(p95) <= 0 || Number(p95) > reviews.maxP95Ms)
        gaps.push('staging/load');
    if (!/^GARDEN_BOOKINGS users=12 accepted=5 solo=2 conflicts=6 released=5 count=11 p50_ms=\d+\.\d p95_ms=\d+\.\d p99_ms=\d+\.\d$/.test(bookings))
        gaps.push('staging/bookings');
    for (const key of ['independentReview', 'capacityReview', 'moderatorReview']) {
        if (!reference(reviews[key])) gaps.push('review/' + key);
    }
    for (const key of ['staticKeyLimitsAccepted', 'cleanupConfirmed']) {
        if (reviews[key] !== true) gaps.push('review/' + key);
    }
    if (notice !== undefined) {
        for (const key of ['noticeReview', 'staffCoverage', 'alertDelivery', 'rollbackRehearsal',
            'offHostRecovery', 'newcomerTrial', 'meetingSupply', 'signedBuilds']) {
            if (!reference(reviews[key])) gaps.push('public/' + key);
        }
        // Check a public /web/beta snapshot, never the private site.env.
        const fields = ['operator','contact','basis','recipients','retention'];
        if (!notice || !notice.managed || !['paused','pilot','public'].includes(notice.mode)
                || !fields.every(k => typeof notice[k] === 'string' && notice[k].trim())
                || typeof notice.version !== 'string' || !notice.version || reviews.noticeVersion !== notice.version
                || /@(example[.](org|net|com)|[^@]+[.](test|invalid|example))$/i.test(notice.contact))
            gaps.push('public/notice');
        const supply = reviews.week;
        if (!positive(supply?.hosts) || !positive(supply?.free) || !positive(supply?.solo)
                || !positive(supply?.expectedGuests) || supply.free < supply.expectedGuests || supply.solo > supply.free)
            gaps.push('public/week');
    }
    return {complete:gaps.length === 0, gaps};
}

try {
    const args = process.argv.slice(2);
    const publicMode = args[0] === '--public';
    const notice = publicMode ? JSON.parse(read(args[1])) : undefined;
    const [staging, review, ...phones] = args.slice(publicMode ? 2 : 0);
    if (phones.length !== 3) throw Error();
    const result = assess(read(staging), JSON.parse(read(review)), phones.map(path => JSON.parse(read(path))), notice);
    console.log(JSON.stringify(result));
    if (!result.complete) process.exitCode = 1;
} catch {
    console.error('Expected [--public notice.json] staging.txt reviews.json and three different phone exports from one run.');
    process.exitCode = 2;
}
