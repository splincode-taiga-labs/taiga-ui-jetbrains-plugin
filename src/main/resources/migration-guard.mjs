import { realpathSync } from 'node:fs';
import { isMainThread } from 'node:worker_threads';

// Only count launches of this CLI, not workers or unrelated Node helpers.
function isMigrationEntry() {
    const entry = process.env.TAIGA_MIGRATION_ENTRY;
    const argument = process.argv[1];
    // Eval/print/stdin positional arguments are not script paths.
    if (
        !isMainThread ||
        !entry ||
        !argument ||
        argument === '-' ||
        process.execArgv.some((arg) => /^(?:--(?:eval|print)(?:=|$)|-[ep]+$)/.test(arg))
    ) {
        return false;
    }
    if (argument === entry) return true;
    try {
        return realpathSync(argument) === entry;
    } catch (error) {
        if (error.code === 'ENOENT' || error.code === 'ENOTDIR') return false;
        throw error;
    }
}

if (isMigrationEntry()) {
    const key = JSON.stringify(process.argv.slice(2));
    const previous = JSON.parse(process.env.TAIGA_MIGRATION_CHAIN || '[]');
    if (previous.includes(key) || previous.length >= 4) {
        console.error('Recursive migration command rejected.');
        process.exit(70);
    }
    process.env.TAIGA_MIGRATION_CHAIN = JSON.stringify([...previous, key]);
}
