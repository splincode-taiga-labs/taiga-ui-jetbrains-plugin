import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('./build/load/', import.meta.url));
mkdirSync(root, { recursive: true });
writeFileSync(join(root, 'project.json'), '{"projectType":"application"}');
writeFileSync(join(root, 'tsconfig.json'), JSON.stringify({
    compilerOptions: {
        strict: true, noEmit: true, skipLibCheck: true, experimentalDecorators: true,
        target: 'ES2022', module: 'ESNext', moduleResolution: 'bundler', types: [],
    },
    angularCompilerOptions: { strictTemplates: true },
    include: ['feature-*/*.ts'],
}));

for (let feature = 0; feature < 5; feature++) {
    const dir = join(root, 'feature-' + feature);
    mkdirSync(dir, { recursive: true });
    writeFileSync(join(dir, 'project.json'), '{"projectType":"library"}');
    for (let index = 0; index < 200; index++) {
        const id = feature * 200 + index;
        const name = 'view-' + id;
        const event = index % 25 === 0 ? 'click.stop.stop' : 'click.stop';
        writeFileSync(join(dir, name + '.ts'), `import {Component} from '@angular/core';
import {TuiButton} from '@taiga-ui/core';

@Component({
    standalone: true,
    imports: [TuiButton],
    selector: 'app-${name}',
    templateUrl: './${name}.html',
})
export class View${id} {
    count = 0;
    increment(): void { this.count++; }
}
`);
        writeFileSync(join(dir, name + '.html'),
            `<button tuiButton type="button" (${event})="increment()">Item ${id}: {{count}}</button>\n`);
    }
}
