import ts from 'typescript';
import { dirname, join, relative, resolve } from 'node:path';
import { existsSync, realpathSync } from 'node:fs';
import { entry, installed, read, within } from './packages.mjs';

export class UnverifiedStandaloneError extends Error {}

export const packages = ['@taiga-ui/core', '@taiga-ui/kit', '@taiga-ui/addon-table'];
const field = (type, key) => type?.members?.find((m) => m.name?.text === key)?.type?.literal;
function bindings(type) {
    if (type?.kind === ts.SyntaxKind.NeverKeyword) return [];
    if (!type || !ts.isTypeLiteralNode(type)) return null;
    return type.members.map((m) => ({ name: m.name?.text, alias: m.type?.literal?.text ?? null }));
}

function hosts(type) {
    if (type?.kind === ts.SyntaxKind.NeverKeyword) return [];
    if (!type || !ts.isTupleTypeNode(type)) return null;
    return type.elements.map((host) => {
        const get = (key) => host.members?.find((m) => m.name?.text === key)?.type;
        return {
            directive: get('directive')?.exprName?.getText() ?? null,
            inputs: bindings(get('inputs')),
            outputs: bindings(get('outputs')),
        };
    });
}

function declaration(node, pack, importName) {
    const args = node.members.find((m) => ['ɵdir', 'ɵcmp'].includes(m.name?.text))?.type?.typeArguments;
    if (typeof args?.[1]?.literal?.text !== 'string' || args[1].literal.text.length > 2048) return;
    // Angular's ɵɵDirectiveDeclaration / ɵɵComponentDeclaration generic at
    // position 7 defaults to false. Only a literal true establishes standalone
    // membership. Reject the entire imported tuple when any directive is unverified.
    if (args[7]?.literal?.kind !== ts.SyntaxKind.TrueKeyword) throw new UnverifiedStandaloneError();
    return {
        importName,
        package: pack.pkg.name,
        version: pack.pkg.version,
        selector: args[1].literal.text,
        evidence: relative(pack.path, node.getSourceFile().fileName).replaceAll('\\', '/'),
        symbol: node.name.text,
        metadata: {
            outputs: bindings(args[4]),
            projection: args[6]?.elements?.map((e) => e.literal?.text ?? null) ?? null,
            hostDirectives: hosts(args[8]),
            typeParameters: node.typeParameters?.map((t) => t.name.text) ?? [],
            deprecated: ts.getJSDocDeprecatedTag(node) != null,
        },
        inputs: (args[3]?.members ?? []).map((m) => ({
            name: m.name.text,
            alias: field(m.type, 'alias')?.text ?? m.type.literal?.text ?? m.name.text,
            required: field(m.type, 'required')?.kind === ts.SyntaxKind.TrueKeyword,
        })),
    };
}

// Follow public exports and readonly standalone tuples. Never evaluate package JS or a workspace tsconfig.
export function resolver(app, root, cache, selected = new Map()) {
    const packs = packages.map((name) => installed(app, selected.get(name) ?? name, root, name)).filter(Boolean);
    const key = JSON.stringify(packs.map((p) => [p.path, p.pkg.version]));
    if (cache.has(key)) return cache.get(key);
    if (cache.size >= 6) throw Error('scope limit');
    const owner = (file) => packs.find((p) => within(p.path, file));
    const roots = packs.map((p) => entry(p, 'types')).filter(Boolean);
    const options = { noLib: true, types: [], noEmit: true, skipLibCheck: true };
    const host = ts.createCompilerHost(options);
    let bytes = 0,
        count = 0;
    host.getSourceFile = (file, lang) => {
        if (!owner(file) || !file.endsWith('.d.ts') || !existsSync(file) || realpathSync(file) !== file) return;
        const source = read(file, 4194304);
        bytes += source.length;
        if (++count > 3500 || bytes > 16000000) throw Error('declaration limit');
        const parsed = ts.createSourceFile(file, source, lang, true);
        // The checker flattens export type * into the same symbol table as runtime exports.
        const typeStar = (node) => ts.isExportDeclaration(node) && node.isTypeOnly && !node.exportClause;
        if (parsed.parseDiagnostics.length || !parsed.statements.some(typeStar)) return parsed;
        return ts.factory.updateSourceFile(
            parsed,
            parsed.statements.filter((node) => !typeStar(node)),
        );
    };
    host.resolveModuleNames = (names, file) =>
        names.map((name) => {
            let path;
            if (name.startsWith('.')) {
                const base = resolve(dirname(file), name.replace(/\.js$/, ''));
                if (!within(owner(file).path, base)) return;
                path = [base + '.d.ts', join(base, 'index.d.ts')].find((f) => existsSync(f));
            } else {
                const pack = packs.find((p) => name === p.pkg.name || name.startsWith(p.pkg.name + '/'));
                if (pack) path = entry(pack, 'types', '.' + name.slice(pack.pkg.name.length));
            }
            return path ? { resolvedFileName: path, extension: ts.Extension.Dts } : undefined;
        });
    const program = ts.createProgram(roots, options, host);
    const checker = program.getTypeChecker();
    function deref(symbol) {
        const seen = new Set();
        while (symbol?.flags & ts.SymbolFlags.Alias) {
            if (seen.has(symbol) || symbol.declarations?.some(ts.isTypeOnlyImportOrExportDeclaration)) return;
            seen.add(symbol);
            symbol = checker.getImmediateAliasedSymbol(symbol);
        }
        return symbol;
    }
    const indexes = new Map();
    function lookup(pkg, name) {
        if (!indexes.has(pkg)) {
            const file = roots.find((path) => owner(path).pkg.name === pkg);
            const source = file && program.getSourceFile(file);
            if (!source?.symbol || source.parseDiagnostics.length) return;
            indexes.set(pkg, new Map(checker.getExportsOfModule(source.symbol).map((s) => [s.name, s])));
        }
        return deref(indexes.get(pkg).get(name));
    }
    const memo = new Map();
    function contracts(pkg, name) {
        const key = pkg + '/' + name;
        if (memo.has(key)) return memo.get(key);
        const result = [],
            seen = new Set();
        function visit(symbol) {
            if (!symbol || seen.has(symbol)) return;
            seen.add(symbol);
            for (const node of symbol.declarations ?? []) {
                if (node.getSourceFile().parseDiagnostics.length) throw Error('invalid declaration');
                if (ts.isClassDeclaration(node)) {
                    const contract = declaration(node, owner(node.getSourceFile().fileName), name);
                    if (contract) result.push(contract);
                } else if (ts.isVariableDeclaration(node) && node.type) {
                    const unwrap = (type) => {
                        while (
                            ts.isParenthesizedTypeNode(type) ||
                            (ts.isTypeOperatorNode(type) && type.operator === ts.SyntaxKind.ReadonlyKeyword)
                        )
                            type = type.type;
                        return type;
                    };
                    const tuple = (type) => {
                        const n = unwrap(type);
                        if (!ts.isTupleTypeNode(n)) return;
                        for (const element of n.elements) {
                            if (ts.isNamedTupleMember(element) && element.questionToken) continue;
                            const item = unwrap(ts.isNamedTupleMember(element) ? element.type : element);
                            if (ts.isTypeQueryNode(item)) visit(deref(checker.getSymbolAtLocation(item.exprName)));
                            else tuple(item);
                        }
                    };
                    // A config object or function can mention a directive in its type
                    // without putting that directive in the standalone scope.
                    tuple(node.type);
                }
            }
        }
        visit(lookup(pkg, name));
        memo.set(key, result);
        return result;
    }
    const hasValue = (pkg, name) => Boolean(lookup(pkg, name)?.flags & ts.SymbolFlags.Value);
    const result = {
        contracts,
        hasValue,
        key,
        versions: Object.fromEntries(packs.map((p) => [p.pkg.name, p.pkg.version])),
    };
    cache.set(key, result);
    return result;
}
