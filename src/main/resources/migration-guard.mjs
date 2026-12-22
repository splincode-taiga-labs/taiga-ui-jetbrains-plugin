import { realpathSync } from 'node:fs';
import { isMainThread } from 'node:worker_threads';

// Only count launches of this CLI, not workers or unrelated Node helpers.
if (isMainThread && process.argv[1] && realpathSync(process.argv[1]) === process.env.TAIGA_MIGRATION_ENTRY) {
    const key = JSON.stringify(process.argv.slice(2));
    const previous = JSON.parse(process.env.TAIGA_MIGRATION_CHAIN || '[]');
    if (previous.includes(key) || previous.length >= 4) {
        console.error('Recursive migration command rejected.');
        process.exit(70);
    }
    process.env.TAIGA_MIGRATION_CHAIN = JSON.stringify([...previous, key]);
}
