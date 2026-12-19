import assert from 'node:assert/strict';
import { execFile, fork } from 'node:child_process';
import { once } from 'node:events';
import { availableParallelism, platform, arch } from 'node:os';
import { fileURLToPath } from 'node:url';
import { promisify } from 'node:util';
import { scan } from './scan.mjs';

const app = fileURLToPath(new URL('../../test-fixtures/angular-ui-validation/build/load/', import.meta.url));
const script = fileURLToPath(import.meta.url);
const count = Number(process.env.TAIGA_BENCH_REPEATS ?? 40);
assert.ok(Number.isInteger(count) && count >= 12 && count <= 200, 'Use 12 to 200 repeats');

function check(result) {
    assert.equal(result.analyzed, 1000);
    assert.deepEqual(result.skipped, []);
    assert.equal(result.partial, false);
    // Duplicate event modifiers in this fixture are Doctor findings, not worker composition findings.
    assert.equal(result.status, 'clean');
    assert.deepEqual(result.findings, []);
}

function measure() {
    const cpu = process.cpuUsage();
    const start = performance.now();
    let checkpoints = 0;
    const result = scan(app, 50, { throwIfAborted: () => checkpoints++ });
    const elapsed = performance.now() - start;
    const { user, system } = process.cpuUsage(cpu);
    const { heapUsed, rss } = process.memoryUsage();
    check(result);
    return { elapsed, cpu: (user + system) / 1000, heap: heapUsed / 1048576, rss: rss / 1048576, checkpoints };
}

function samples() {
    const first = measure();
    const repeats = Array.from({ length: count }, measure);
    const peak = process.resourceUsage().maxRSS / 1024;
    for (const sample of repeats) assert.equal(sample.checkpoints, first.checkpoints);
    // Interrupt both discovery and analysis, including the final checkpoint.
    const cancellation = [10, Math.floor(first.checkpoints / 2), first.checkpoints].map((at) => {
        let checkpoints = 0;
        const reason = new DOMException('Cancelled', 'AbortError');
        const start = performance.now();
        assert.throws(
            () =>
                scan(app, 50, {
                    throwIfAborted() {
                        if (++checkpoints === at) throw reason;
                    },
                }),
            (error) => error === reason,
        );
        assert.equal(checkpoints, at);
        return { at, elapsed: performance.now() - start };
    });
    check(scan(app));
    return { first, repeats, peak, cancellation };
}

async function run(signal) {
    const { stdout } = await promisify(execFile)(process.execPath, [script, '--sample'], { timeout: 600_000, signal });
    return JSON.parse(stdout);
}

async function concurrent() {
    const load = fork(script, ['--load'], { stdio: ['ignore', 'ignore', 'inherit', 'ipc'] });
    const exited = once(load, 'exit');
    const controller = new AbortController();
    let completed = 0;
    load.on('message', () => completed++);
    try {
        // Do not sample until the companion has proved it can scan the same fixture.
        await Promise.race([
            once(load, 'message', { signal: AbortSignal.timeout(60_000) }),
            exited.then(() => {
                throw new Error('Companion exited before readiness');
            }),
        ]);
        const report = await Promise.race([
            run(controller.signal),
            exited.then(() => {
                throw new Error('Companion exited while measuring');
            }),
        ]);
        assert.ok(completed > 1, 'No concurrent scan completed during sampling');
        return { ...report, companionScans: completed };
    } finally {
        controller.abort();
        load.kill();
        await exited;
    }
}

function print(mode, report) {
    const { first, repeats, peak, cancellation, companionScans } = report;
    console.log(`\n${mode}`);
    console.log('| Metric | First | Repeat p50 | Repeat p95 |');
    console.log('| --- | ---: | ---: | ---: |');
    for (const key of ['elapsed', 'cpu']) {
        const values = repeats.map((sample) => sample[key]).sort((a, b) => a - b);
        const percentile = (q) => values[Math.ceil(q * values.length) - 1].toFixed(1);
        console.log(`| ${key} ms | ${first[key].toFixed(1)} | ${percentile(0.5)} | ${percentile(0.95)} |`);
    }
    for (const key of ['heap', 'rss']) {
        const max = Math.max(first[key], ...repeats.map((sample) => sample[key]));
        console.log(`- Max post-scan ${key}: ${max.toFixed(1)} MiB`);
    }
    console.log(`- Warm scans: ${count}, peak process RSS during measured scans: ${peak.toFixed(1)} MiB`);
    console.log(`- Analyzed: 1000, findings: 0, skipped: 0, partial: false, checkpoints: ${first.checkpoints}`);
    if (companionScans !== undefined)
        console.log(`- Companion scans completed (including readiness): ${companionScans}`);
    console.log(
        `- Cooperative abort (start to throw): ${cancellation.map(({ at, elapsed }) => `${at}: ${elapsed.toFixed(1)} ms`).join(', ')}`,
    );
}

switch (process.argv[2]) {
    case '--sample':
        console.log(JSON.stringify(samples()));
        break;
    case '--load': {
        function load() {
            if (!process.connected) return;
            check(scan(app));
            process.send('completed');
            setImmediate(load);
        }
        load();
        break;
    }
    default: {
        console.log(
            `Angular AST and declarations, 1,000 components (Node ${process.version}, ${platform()} ${arch()}, ${availableParallelism()} available CPUs)`,
        );
        const order = process.env.TAIGA_BENCH_CONCURRENT_FIRST === 'true';
        for (const mode of order ? ['Concurrent', 'Isolated'] : ['Isolated', 'Concurrent']) {
            print(mode, await (mode === 'Isolated' ? run() : concurrent()));
        }
    }
}
