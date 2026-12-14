import assert from 'node:assert/strict';
import { fileURLToPath } from 'node:url';
import { scan } from './scan.mjs';
const app = fileURLToPath(new URL('../../test-fixtures/angular-ui-validation/build/load/', import.meta.url));
const start = performance.now();
const result = scan(app);
assert.equal(result.analyzed, 1000);
assert.deepEqual(result.skipped, []);
console.log(
    'Angular AST and declarations, 1,000 components, one cold scan: ' +
        Math.round(performance.now() - start) +
        ' ms (Node ' +
        process.version +
        ').',
);
