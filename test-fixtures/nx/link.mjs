import {readFileSync, realpathSync, statSync, symlinkSync} from 'node:fs';
import {resolve} from 'node:path';

const modules = realpathSync('node_modules');
const {bin} = JSON.parse(readFileSync('node_modules/nx/package.json', 'utf8'));
if (!statSync(resolve(modules, 'nx', bin.nx)).isFile()) throw Error('Missing installed Nx CLI');

for (const workspace of ['fresh', 'saved']) {
    const target = resolve(workspace, 'node_modules');
    try {
        symlinkSync(modules, target, 'junction');
    } catch (error) {
        if (error.code !== 'EEXIST' || realpathSync(target) !== modules) throw error;
    }
}
