import {closeSync, constants, existsSync, fstatSync, openSync, readSync, realpathSync, statSync} from 'node:fs';
import {dirname, join, relative, resolve, isAbsolute, sep} from 'node:path';

export function within(root, file) {
    const path = relative(root, file);
    return path !== '..' && !path.startsWith('..' + sep) && !isAbsolute(path);
}
export function read(file, limit = 1048576) {
    const fd = openSync(file, constants.O_RDONLY | constants.O_NONBLOCK);
    try {
        const stat = fstatSync(fd);
        if (!stat.isFile() || stat.size > limit) throw Error('unsupported file');
        // One extra byte detects growth without buffering an unbounded file.
        const bytes = Buffer.allocUnsafe(stat.size + 1);
        let offset = 0;
        while (offset < bytes.length) {
            const count = readSync(fd, bytes, offset, bytes.length - offset, null);
            if (!count) break;
            offset += count;
        }
        if (offset !== stat.size) throw Error('file changed while reading');
        return new TextDecoder('utf-8', {fatal: true, ignoreBOM: true}).decode(bytes.subarray(0, offset));
    } finally {
        closeSync(fd);
    }
}
// Node accepts a leading UTF-8 BOM in package.json. Keep it in source
// reads for offsets, but remove it only at the JSON boundary.
export function readManifest(file) {
    if (realpathSync(file) !== file) throw Error('unsupported manifest');
    const manifest = JSON.parse(read(file).replace(/^\uFEFF/, ''));
    if (!manifest || typeof manifest !== 'object' || Array.isArray(manifest)) throw Error('unsupported manifest');
    return manifest;
}
export function workspace(app) {
    let root = app;
    for (let dir = app; dir !== dirname(dir); dir = dirname(dir)) {
        if (['angular.json', 'nx.json', 'pnpm-workspace.yaml'].some((name) => existsSync(join(dir, name)))) root = dir;
        const pkg = join(dir, 'package.json');
        if (existsSync(pkg) && readManifest(pkg).workspaces) root = dir;
        if (existsSync(join(dir, '.git'))) break;
    }
    return root;
}
export function installed(app, name, root = workspace(app), canonical = name) {
    for (let dir = app; within(root, dir); dir = dirname(dir)) {
        const folder = join(dir, 'node_modules', name);
        if (existsSync(folder)) {
            const path = realpathSync(folder);
            if (!within(root, path)) return;
            const pkg = readManifest(join(path, 'package.json'));
            if (pkg.name !== canonical || typeof pkg.version !== 'string' || !/^\d+\.\d+\.\d+$/.test(pkg.version))
                return;
            return {path, pkg};
        }
        if (dir === root) break;
    }
}
export function entry(pack, kind, key = '.') {
    const spec = pack?.pkg.exports?.[key];
    // Conditional exports are ordered. A later types entry may be shadowed
    // by an earlier runtime or custom condition; without the consumer's
    // compiler options only a first types condition proves the declaration.
    if (kind === 'types' && pack?.pkg.exports && Object.keys(spec ?? {})[0] !== 'types') return;
    const value = spec?.[kind] ?? (kind === 'types' && !pack?.pkg.exports ? pack?.pkg.typings : undefined);
    if (typeof value !== 'string') return;
    // Public exports are relative URL targets, not arbitrary normalized file paths.
    // Only literal relative export paths are supported: URL escapes, queries and
    // fragments may resolve to a different file than the one inspected here.
    // Legacy typings is a file path and does not require the './' prefix.
    if (
        pack?.pkg.exports &&
        (!value.startsWith('./') ||
            value.endsWith('/') ||
            /[%?#\\]/.test(value) ||
            value
                .slice(2)
                .split('/')
                .some((part) => /^(?:\.{1,2}|node_modules)$/i.test(part)))
    )
        return;
    const file = resolve(pack.path, value);
    if (!within(pack.path, file) || !existsSync(file) || !statSync(file).isFile() || realpathSync(file) !== file)
        return;
    return file;
}
