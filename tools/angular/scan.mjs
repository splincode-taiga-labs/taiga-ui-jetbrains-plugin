import {createHash} from 'node:crypto';
import {realpathSync, readdirSync, existsSync} from 'node:fs';
import {dirname, join, relative, resolve} from 'node:path';
import {pathToFileURL} from 'node:url';
import ts from 'typescript';
import {packages, resolver, UnverifiedStandaloneError} from './contracts.mjs';
import {integrationReport} from './integrations.mjs';
import {inspect} from './rules.mjs';
import {within, workspace, read, readManifest, installed} from './packages.mjs';

function owner(dir, root) {
    for (let current = dir; within(root, current); current = dirname(current)) {
        if (
            current === root ||
            ['project.json', 'package.json', 'angular.json'].some((name) => existsSync(join(current, name)))
        )
            return current;
    }
}

const prop = (obj, key) => obj.properties?.find((p) => p.name?.text === key)?.initializer;
function aliases(dir, boundary) {
    const result = new Map();
    const seen = new Set();
    for (let path = dir; within(boundary, path); path = dirname(path)) {
        const manifest = join(path, 'package.json');
        if (existsSync(manifest)) {
            const pkg = readManifest(manifest);
            for (const [name, value] of Object.entries({
                ...pkg.devDependencies,
                ...pkg.dependencies,
                ...pkg.optionalDependencies,
            })) {
                if (!/^(?:@[a-z0-9_-]+\/)?[a-z0-9_-][a-z0-9_.-]*$/i.test(name) || packages.includes(name)) continue;
                // Even a non-Taiga dependency shadows the same alias declared by a parent.
                if (seen.has(name)) continue;
                seen.add(name);
                const canonical = packages.find(
                    (p) => typeof value === 'string' && (value === 'npm:' + p || value.startsWith('npm:' + p + '@')),
                );
                if (canonical) result.set(name, canonical);
            }
        }
        if (path === boundary) break;
    }
    return result;
}

function components(source, skip, aliases) {
    const imports = new Map();
    const namespaces = new Map();
    for (const stmt of source.statements) {
        if (!ts.isImportDeclaration(stmt) || stmt.importClause?.isTypeOnly) continue;
        const defaultImport = stmt.importClause?.name;
        if (defaultImport)
            imports.set(defaultImport.text, [
                stmt.moduleSpecifier.text,
                'default',
                defaultImport.getStart(source),
                defaultImport.end,
            ]);
        const bindings = stmt.importClause?.namedBindings;
        if (bindings && ts.isNamespaceImport(bindings)) {
            namespaces.set(bindings.name.text, stmt.moduleSpecifier.text);
            continue;
        }
        for (const item of bindings?.elements ?? []) {
            if (!item.isTypeOnly)
                imports.set(item.name.text, [
                    stmt.moduleSpecifier.text,
                    item.propertyName?.text ?? item.name.text,
                    (item.propertyName ?? item.name).getStart(source),
                    (item.propertyName ?? item.name).end,
                ]);
        }
    }
    function dependency(node) {
        if (ts.isIdentifier(node)) {
            if (namespaces.has(node.text)) return null;
            const dependency = imports.get(node.text);
            if (!dependency)
                skip('unconfirmed_scope_import', {
                    symbol: node.text,
                    start: node.getStart(source),
                    end: node.end,
                    verification: 'unconfirmed',
                });
            return dependency;
        }
        if (
            ts.isPropertyAccessExpression(node) &&
            !node.questionDotToken &&
            ts.isIdentifier(node.expression) &&
            ts.isIdentifier(node.name)
        ) {
            const pkg = namespaces.get(node.expression.text);
            // Treat a static namespace member like a named import. Non-Taiga
            // dependencies are filtered from the contract scope below.
            if (pkg !== undefined) return [pkg, node.name.text, node.name.getStart(source), node.name.end];
        }
        return null;
    }
    const result = [];
    for (const cls of source.statements.filter(ts.isClassDeclaration)) {
        for (const {expression: e} of ts.getDecorators(cls) ?? []) {
            if (!ts.isCallExpression(e)) continue;
            const decorator = e.expression;
            const qualified = ts.isPropertyAccessExpression(decorator) && ts.isIdentifier(decorator.expression);
            const [module, name] = qualified
                ? [namespaces.get(decorator.expression.text), decorator.name.text]
                : (imports.get(decorator.text) ?? []);
            if (module !== '@angular/core' || name !== 'Component') continue;
            const meta = e.arguments[0];
            const deps = meta && prop(meta, 'imports');
            const fields = meta?.properties?.map((p) => p.name?.text) ?? [];
            const dependencies = fields.includes('imports')
                ? deps && ts.isArrayLiteralExpression(deps) && deps.elements.map(dependency)
                : [];
            if (
                !meta ||
                !ts.isObjectLiteralExpression(meta) ||
                !dependencies ||
                fields.includes(undefined) ||
                new Set(fields).size !== fields.length ||
                dependencies.includes(null)
            ) {
                skip('dynamic_scope');
                continue;
            }
            // An explicit false, shorthand or dynamic standalone value does not establish a standalone scope.
            const explicitStandalone = fields.includes('standalone');
            if (explicitStandalone && prop(meta, 'standalone')?.kind !== ts.SyntaxKind.TrueKeyword) {
                skip('unverified_component_standalone');
                continue;
            }
            // An unconfirmed identifier isn't an absent slot. Other verified imports
            // cannot make this component's standalone scope complete.
            if (dependencies.includes(undefined)) continue;
            const inline = prop(meta, 'template');
            const value = inline ?? prop(meta, 'templateUrl');
            if (!value || !ts.isStringLiteralLike(value) || (inline && prop(meta, 'templateUrl'))) {
                skip('dynamic_template');
                continue;
            }
            result.push({
                deps: dependencies.filter((d) => d && (packages.includes(d[0]) || aliases.has(d[0]))),
                inline: Boolean(inline),
                explicitStandalone,
                value,
            });
        }
    }
    return result;
}

export function scan(path, limit = 50, signal) {
    signal?.throwIfAborted();
    const root = realpathSync(path);
    let boundary;
    const angularVersions = new Map();
    const aliasCache = new Map();
    const findings = [],
        skipped = [],
        cache = new Map(),
        templates = new Map();
    const local = (file) => relative(root, file).replaceAll('\\', '/');
    let files = 0,
        bytes = 0,
        analyzed = 0,
        partial = false;
    function skip(file, reason, detail) {
        partial = true;
        if (skipped.length < limit) skipped.push({file: local(file), reason, ...detail});
    }
    try {
        boundary = workspace(root);
    } catch {
        skip(root, 'unavailable_workspace', {
            file: '.',
            message: 'Cannot resolve the workspace. Check the syntax and readability of package.json.',
        });
    }
    function load(file) {
        if (!within(root, file) || realpathSync(file) !== file) throw Error('external');
        const text = read(file).replaceAll('\r\n', '\n');
        bytes += text.length;
        if (bytes > 32000000) throw Error('budget');
        return text;
    }
    function discover(dir, depth) {
        if (depth > 32 || files >= 5000 || bytes > 32000000) {
            skip(dir, 'scan_limit');
            return;
        }
        let entries;
        try {
            entries = readdirSync(dir, {withFileTypes: true});
        } catch (error) {
            if (!['EACCES', 'EPERM', 'ENOENT', 'ENOTDIR'].includes(error.code)) throw error;
            skip(dir, 'unavailable_directory');
            return;
        }
        for (const item of entries) {
            signal?.throwIfAborted();
            if (item.name.startsWith('.') || ['node_modules', 'dist', 'build', 'coverage', 'out'].includes(item.name))
                continue;
            const file = join(dir, item.name);
            if (++files > 5000) {
                skip(dir, 'scan_limit');
                return;
            }
            if (item.isDirectory()) {
                discover(file, depth + 1);
                continue;
            }
            if (item.isSymbolicLink()) {
                skip(file, 'symlink');
                continue;
            }
            if (!item.isFile() || !item.name.endsWith('.ts') || item.name.endsWith('.d.ts')) continue;
            try {
                const text = load(file);
                const ordinary = text.includes('@angular/core') && text.includes('Component');
                // Escaped module specifiers and identifier names are decoded by
                // TypeScript. The fast text prefilter must not hide those imports.
                if (!ordinary && (!text.includes('import') || !text.includes('\\'))) continue;
                const src = ts.createSourceFile(file, text, ts.ScriptTarget.Latest, true);
                if (
                    !ordinary &&
                    !src.statements.some((stmt) => {
                        if (
                            !ts.isImportDeclaration(stmt) ||
                            !ts.isStringLiteral(stmt.moduleSpecifier) ||
                            stmt.moduleSpecifier.text !== '@angular/core' ||
                            stmt.importClause?.isTypeOnly
                        )
                            return false;
                        const bindings = stmt.importClause?.namedBindings;
                        return (
                            bindings &&
                            (ts.isNamespaceImport(bindings) ||
                                bindings.elements.some(
                                    (item) => !item.isTypeOnly && (item.propertyName ?? item.name).text === 'Component',
                                ))
                        );
                    })
                )
                    continue;
                if (src.parseDiagnostics.length) {
                    skip(file, 'malformed_source');
                    continue;
                }
                if (!aliasCache.has(dir)) aliasCache.set(dir, aliases(dir, boundary));
                const mapping = aliasCache.get(dir);
                for (const {deps, inline, value, explicitStandalone} of components(
                    src,
                    (reason, detail) => skip(file, reason, detail),
                    mapping,
                )) {
                    const target = inline ? file : resolve(dir, value.text);
                    if (!within(root, target)) {
                        skip(file, 'outside_scope');
                        continue;
                    }
                    const key = inline ? file + ':' + value.pos : target;
                    if (templates.has(key)) {
                        templates.set(key, null);
                        skip(target, 'shared_template');
                        continue;
                    }
                    if (!inline && (!target.endsWith('.html') || owner(dirname(target), root) !== owner(dir, root))) {
                        skip(file, 'ambiguous_owner');
                        continue;
                    }
                    templates.set(key, {
                        file,
                        dir,
                        deps,
                        mapping,
                        target,
                        inline,
                        explicitStandalone,
                        inlineTaigaMarker: inline && /\btui[A-Z-]/.test(value.text),
                        source: inline ? text : load(target),
                        offset: inline ? value.getStart(src) + 1 : 0,
                        end: inline ? value.end - 1 : undefined,
                    });
                }
            } catch {
                skip(file, 'unavailable_source');
            }
        }
    }
    if (boundary) discover(root, 0);
    for (const descriptor of templates.values()) {
        signal?.throwIfAborted();
        if (!descriptor) continue;
        const {dir, deps, target, inline, source, offset, end} = descriptor;
        const reject = (reason) => skip(target, reason);
        try {
            const text = source.slice(offset, end);
            if (!angularVersions.has(dir)) {
                angularVersions.set(dir, installed(dir, '@angular/core', boundary)?.pkg.version);
            }
            const angularVersion = angularVersions.get(dir);
            if (angularVersion && !/^(1[7-9]|2[0-2])\./.test(angularVersion)) {
                reject('unsupported_angular');
                continue;
            }
            // Angular 17/18 default to non-standalone; 19–22 default to standalone.
            // If Angular is not resolved, only explicit standalone metadata is evidence.
            if (!descriptor.explicitStandalone && !/^(19|2[0-2])\./.test(angularVersion)) {
                reject('unverified_component_standalone');
                continue;
            }
            if (!deps.length) {
                if (descriptor.inlineTaigaMarker || /\btui[A-Z-]/.test(text)) reject('unknown_imports');
                continue;
            }
            const selected = new Map();
            const canonical = (name) => descriptor.mapping.get(name) ?? name;
            for (const [name] of deps) selected.set(canonical(name), name);
            const {contracts, hasValue, versions, key} = resolver(dir, boundary, cache, selected);
            const version = versions['@taiga-ui/core'];
            if (
                !/^[45]\./.test(version) ||
                deps.some(([pkg]) => selected.get(canonical(pkg)) !== pkg || versions[canonical(pkg)] !== version) ||
                (!inline && resolver(dirname(target), boundary, cache, selected).key !== key)
            ) {
                reject('ambiguous_version');
                continue;
            }
            const groups = deps.map(([pkg, name]) => contracts(canonical(pkg), name));
            const scope = groups.flat();
            let unresolved = false;
            for (const [i, [specifier, symbol, start, end]] of deps.entries()) {
                if (groups[i].length) continue;
                const knownFamily = /^Tui(Input|ComboBox|MultiSelect|Tree|Table|Select|Textfield|Dialog|DataList)/.test(
                    symbol,
                );
                if (!knownFamily && hasValue(canonical(specifier), symbol)) continue;
                unresolved = true;
                skip(descriptor.file, 'missing_exports', {
                    specifier,
                    symbol,
                    start,
                    end,
                    verification: 'unconfirmed',
                });
            }
            if (unresolved) continue;
            if (!scope.length) {
                reject('missing_exports');
                continue;
            }
            const report = (id, span, message, contract, change) => {
                if (findings.length >= limit) {
                    reject('finding_limit');
                    return;
                }
                const start = offset + span.start.offset,
                    end = offset + span.end.offset;
                const edit = change
                    ? {
                          offset: offset + change.offset,
                          insert: change.insert,
                          hash: createHash('sha256').update(source).digest('hex'),
                      }
                    : undefined;
                findings.push({file: local(target), start, end, id, message, contract, edit});
            };
            inspect(text, inline, scope, report, reject);
            analyzed++;
        } catch (error) {
            reject(error instanceof UnverifiedStandaloneError ? 'unverified_standalone' : 'unresolved_contract');
        }
    }
    if (boundary && !analyzed) skip(root, 'no_supported_templates');
    if (partial) for (const finding of findings) delete finding.edit;
    const status = partial ? 'incomplete' : findings.length ? 'findings' : 'clean';
    return {
        schemaVersion: 1,
        status,
        analyzed,
        partial,
        findings,
        skipped,
        coverage: {
            scope: 'standalone_template_composition',
            excluded: ['strict_compilation', 'general_binding_types', 'accessibility', 'icons', 'runtime', 'psi'],
        },
        ...(boundary ? integrationReport(root) : {integrations: {playwright: null, webmcp: null}}),
    };
}
if (process.argv[1] && pathToFileURL(process.argv[1]).href === import.meta.url) {
    const result = scan(process.argv[2], Number(process.argv[3] ?? 50));
    process.stdout.write(JSON.stringify(result));
}
