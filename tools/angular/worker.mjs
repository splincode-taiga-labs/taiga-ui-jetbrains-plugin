import { pathToFileURL } from 'node:url';

// Check the runtime before loading compiler modules that may require newer syntax.
export function runtimeGap(version) {
    const [major, minor, patch] = version.split('.').map(Number);
    if (
        (major === 22 && (minor > 22 || (minor === 22 && patch >= 3))) ||
        (major === 24 && minor >= 15) ||
        major === 26
    ) {
        return null;
    }
    return {
        schemaVersion: 1,
        status: 'incomplete',
        analyzed: 0,
        partial: true,
        findings: [],
        skipped: [
            {
                file: '.',
                reason: 'unsupported_node',
                version,
                message: `Node.js ${version} is unsupported. Select 22.22.3+ (22.x), 24.15+ (24.x) or 26.x in WebStorm Settings | Languages & Frameworks | JavaScript Runtime or on the CLI PATH.`,
            },
        ],
        integrations: { playwright: null, webmcp: null },
    };
}

if (process.argv[1] && pathToFileURL(process.argv[1]).href === import.meta.url) {
    const gap = runtimeGap(process.versions.node);
    if (gap) {
        process.stdout.write(JSON.stringify(gap));
    } else {
        import('./scan.mjs')
            .then(({ scan }) => {
                process.stdout.write(JSON.stringify(scan(process.argv[2], Number(process.argv[3] ?? 50))));
            })
            .catch(() => {
                process.exitCode = 1;
            });
    }
}
