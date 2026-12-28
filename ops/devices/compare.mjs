#!/usr/bin/env node
import {readFileSync, statSync} from 'node:fs';
import {compare} from './public/workflow.mjs';

try {
    const paths = process.argv.slice(2);
    if (!paths.length || paths.length > 3) throw Error();
    const reports = paths.map(path => {
        const stats = statSync(path);
        if (!stats.isFile() || stats.size > 16384) throw Error();
        return JSON.parse(readFileSync(path, 'utf8'));
    });
    const check = compare(reports);
    console.log(JSON.stringify(check));
    if (!check.complete) process.exitCode = 1;
} catch {
    // Do not echo file names, untrusted JSON or arbitrary validation inputs.
    console.error('Use up to three distinct role exports from the same run.');
    process.exitCode = 2;
}
