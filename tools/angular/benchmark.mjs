import assert from 'node:assert/strict';
import { fileURLToPath } from 'node:url';
import { scan } from './scan.mjs';

const app = fileURLToPath(new URL('../../test-fixtures/angular-ui-validation/build/load/', import.meta.url));

function measure() {
    const cpu = process.cpuUsage();
    const start = performance.now();
    const result = scan(app);
    const elapsed = performance.now() - start;
    const { user, system } = process.cpuUsage(cpu);
    const { heapUsed, rss } = process.memoryUsage();
    assert.equal(result.analyzed, 1000);
    assert.deepEqual(result.skipped, []);
    assert.equal(result.partial, false);
    return { elapsed, cpu: (user + system) / 1000, heap: heapUsed / 1048576, rss: rss / 1048576 };
}

const first = measure();
const repeats = Array.from({ length: 12 }, measure);
console.log('Angular AST and declarations, 1,000 components (Node ' + process.version + ')');
console.log('');
console.log('| Metric | First | Repeat p50 | Repeat p95 |');
console.log('| --- | ---: | ---: | ---: |');
for (const key of ['elapsed', 'cpu']) {
    const values = repeats.map((sample) => sample[key]).sort((a, b) => a - b);
    const percentile = (q) => values[Math.ceil(q * values.length) - 1].toFixed(1);
    console.log(`| ${key} ms | ${first[key].toFixed(1)} | ${percentile(0.5)} | ${percentile(0.95)} |`);
}
console.log('');
for (const key of ['heap', 'rss']) {
    const max = Math.max(first[key], ...repeats.map((sample) => sample[key]));
    console.log(`- Max post-scan ${key}: ${max.toFixed(1)} MiB`);
}
