import { execFileSync } from 'node:child_process';
import { copyFileSync, mkdirSync, readFileSync, writeFileSync, rmSync } from 'node:fs';
import { join } from 'node:path';

const cwd = process.argv[2];
const target = join(cwd, 'resources');
mkdirSync(cwd, { recursive: true });
for (const file of ['package.json', 'package-lock.json']) copyFileSync(file, join(cwd, file));
execFileSync(
    process.platform === 'win32' ? 'cmd.exe' : 'npm',
    [...(process.platform === 'win32' ? ['/d', '/c', 'npm'] : []), 'ci', '--ignore-scripts', '--no-audit', '--no-fund'],
    { cwd, stdio: 'inherit' },
);
rmSync(target, { recursive: true, force: true });
mkdirSync(target);
for (const [file, out] of Object.entries({
    'typescript/lib/typescript.js': 'typescript.cjs',
    'typescript/LICENSE.txt': 'TYPESCRIPT-LICENSE.txt',
    'typescript/ThirdPartyNoticeText.txt': 'TYPESCRIPT-NOTICE.txt',
    '@angular/compiler/fesm2022/compiler.mjs': 'compiler.mjs',
    '@angular/compiler/LICENSE': 'ANGULAR-LICENSE.txt',
}))
    copyFileSync(join(cwd, 'node_modules', file), join(target, out));
for (const file of ['contracts', 'packages', 'integrations', 'rules', 'scan', 'worker']) {
    const name = file + '.mjs';
    writeFileSync(
        join(target, name),
        readFileSync(name, 'utf8')
            .replace("'typescript'", "'./typescript.cjs'")
            .replace("'@angular/compiler'", "'./compiler.mjs'"),
    );
}
