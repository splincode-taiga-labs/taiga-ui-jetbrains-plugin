import { existsSync, readFileSync, realpathSync, statSync } from 'node:fs';
import { dirname, join, relative, resolve, isAbsolute, sep } from 'node:path';

export function within(root, file) {
    const path = relative(root, file);
    return path !== '..' && !path.startsWith('..' + sep) && !isAbsolute(path);
}
export function read(file, limit = 1048576) {
    const stat = statSync(file);
    if (!stat.isFile() || stat.size > limit) throw Error('unsupported file');
    return readFileSync(file, 'utf8');
}
export function workspace(app) {
    let root = app;
    for (let dir = app; dir !== dirname(dir); dir = dirname(dir)) {
        if (['angular.json', 'nx.json', 'pnpm-workspace.yaml'].some((name) => existsSync(join(dir, name)))) root = dir;
        const pkg = join(dir, 'package.json');
        if (existsSync(pkg) && JSON.parse(read(pkg)).workspaces) root = dir;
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
            const pkg = JSON.parse(read(join(path, 'package.json')));
            if (pkg.name !== canonical || !/^\d+\.\d+\.\d+$/.test(pkg.version)) return;
            return { path, pkg };
        }
        if (dir === root) break;
    }
}
export function entry(pack, kind, key = '.') {
    const spec = pack?.pkg.exports?.[key];
    const value = spec?.[kind] ?? (kind === 'types' && !pack?.pkg.exports ? pack?.pkg.typings : undefined);
    if (typeof value !== 'string') return;
    const file = resolve(pack.path, value);
    if (!within(pack.path, file) || !existsSync(file) || !statSync(file).isFile() || realpathSync(file) !== file)
        return;
    return file;
}
