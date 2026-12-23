import { realpathSync } from 'node:fs';
import { dirname } from 'node:path';
import { pathToFileURL } from 'node:url';
import ts from 'typescript';
import { entry, installed, read, workspace } from './packages.mjs';

// The supported FESM packages expose local functions either directly or via named exports.
function exportedFunctions(file) {
    const source = ts.createSourceFile(file, read(file), ts.ScriptTarget.Latest);
    if (source.parseDiagnostics.length) return new Set();
    const functions = new Set();
    const names = new Map();
    for (const node of source.statements) {
        if (ts.isFunctionDeclaration(node) && node.name) {
            const name = node.name.text;
            functions.add(name);
            const flags = ts.getCombinedModifierFlags(node);
            if (flags & ts.ModifierFlags.Export && !(flags & ts.ModifierFlags.Default)) names.set(name, name);
        }
        if (ts.isExportDeclaration(node) && !node.moduleSpecifier && !node.isTypeOnly) {
            for (const spec of node.exportClause?.elements ?? []) {
                if (!spec.isTypeOnly) names.set(spec.name.text, (spec.propertyName ?? spec.name).text);
            }
        }
    }
    return new Set([...names.keys()].filter((name) => functions.has(names.get(name))));
}

function capability(app, name, versions, required) {
    try {
        const pack = installed(app, '@taiga-ui-labs/' + name);
        const file = entry(pack, 'default');
        if (!file || !versions.test(pack.pkg.version)) return;
        const types = exportedFunctions(entry(pack, 'types'));
        if (!required.every((symbol) => types.has(symbol))) return;
        const runtime = exportedFunctions(file);
        if (!required.every((symbol) => runtime.has(symbol))) return;
        return { file, version: pack.pkg.version, exports: types.intersection(runtime) };
    } catch {
        return;
    }
}
function playwright(app) {
    const helper = capability(app, 'playwright', /^1\./, ['tuiSelect', 'tuiComboBox']);
    if (!helper) return;
    try {
        const peer = installed(dirname(helper.file), '@playwright/test', workspace(app));
        if (peer?.pkg.version.startsWith('1.') && Number(peer.pkg.version.split('.')[1]) >= 51 && entry(peer, 'import'))
            return helper;
    } catch {
        return;
    }
}
const webmcp = (app) => capability(app, 'webmcp', /^0\.1\./, ['tuiWebMcpReadTool']);

const publicHelpers = [
    'tuiWebMcpFilterTool',
    'tuiWebMcpMultiSelectionTool',
    'tuiWebMcpPaginationTool',
    'tuiWebMcpReadTool',
    'tuiWebMcpSelectionTool',
    'tuiWebMcpSortTool',
    'tuiWebMcpTextResult',
];

export function integrationReport(app) {
    const web = webmcp(app);
    return {
        integrations: { playwright: playwright(app)?.version ?? null, webmcp: web?.version ?? null },
        ...(web && { webmcpExports: publicHelpers.filter((name) => web.exports.has(name)) }),
    };
}

export function capabilities(app) {
    return integrationReport(app).integrations;
}

// The caller owns a dedicated test page and explicitly supplies its expected state.
export async function checkSelection(app, { host, kind = 'select', label, selected, signal }) {
    const helper = playwright(realpathSync(app));
    if (!helper || !host || !['select', 'comboBox'].includes(kind) || typeof selected !== 'function')
        return { status: 'skipped' };
    signal?.throwIfAborted();
    const stopped = Promise.withResolvers();
    const cancel = () => {
        stopped.reject(signal.reason);
        void host
            .page()
            .close()
            .catch(() => {});
    };
    signal?.addEventListener('abort', cancel, { once: true });
    try {
        const api = await Promise.race([import(pathToFileURL(helper.file)), stopped.promise]);
        signal?.throwIfAborted();
        const field = kind === 'select' ? api.tuiSelect(host) : api.tuiComboBox(host);
        await Promise.race([field.selectOption(label), stopped.promise]);
        signal?.throwIfAborted();
        const ok = await Promise.race([selected(), stopped.promise]);
        signal?.throwIfAborted();
        return { scenario: kind, status: ok === true ? 'passed' : 'failed' };
    } catch {
        signal?.throwIfAborted();
        return { scenario: kind, status: 'failed' };
    } finally {
        signal?.removeEventListener('abort', cancel);
    }
}

// Only an explicitly connected host can supply a read tool. Do not retain it across calls.
export async function readControl(app, bridge, signal) {
    const root = realpathSync(app);
    const connected = () =>
        bridge?.project === root && bridge.connected === true && bridge.tool?.annotations?.readOnlyHint === true;
    const helper = webmcp(root);
    if (!helper || !connected()) return { status: 'skipped' };
    signal?.throwIfAborted();
    try {
        const tool = bridge.tool;
        const result = await boundedRead(tool, signal);
        signal?.throwIfAborted();
        if (!connected() || bridge.tool !== tool) return { status: 'skipped' };
        const current = webmcp(root);
        if (current?.file !== helper.file || current.version !== helper.version) return { status: 'skipped' };
        const text = result.content[0]?.text;
        if (result.isError || typeof text !== 'string' || Buffer.byteLength(text) > 4096) return { status: 'failed' };
        const state = JSON.parse(text);
        const data = Object.fromEntries(
            ['expanded', 'disabled', 'selected'].filter((k) => typeof state[k] === 'boolean').map((k) => [k, state[k]]),
        );
        return Object.keys(data).length ? { status: 'passed', data } : { status: 'failed' };
    } catch {
        signal?.throwIfAborted();
        return { status: 'failed' };
    }
}

async function boundedRead(tool, signal) {
    let cancel;
    const stop = new Promise((_, reject) => {
        cancel = () => reject(Error('Read cancelled'));
    });
    const timer = setTimeout(cancel, 5000);
    signal?.addEventListener('abort', cancel, { once: true });
    try {
        return await Promise.race([stop, tool.execute()]);
    } finally {
        clearTimeout(timer);
        signal?.removeEventListener('abort', cancel);
    }
}

// Report only outcomes. Compiler execution and the connected test page belong to the caller.
export async function verifyApplication(app, { report, compiler = 'skipped', selection, bridge, signal }) {
    if (
        report?.schemaVersion !== 1 ||
        typeof report.partial !== 'boolean' ||
        !Array.isArray(report.findings) ||
        !Number.isSafeInteger(report.analyzed) ||
        report.analyzed < (report.partial ? 0 : 1) ||
        !Array.isArray(report.skipped) ||
        report.partial !== Boolean(report.skipped.length) ||
        report.status !== (report.partial ? 'incomplete' : report.findings.length ? 'findings' : 'clean') ||
        !['passed', 'failed', 'skipped'].includes(compiler)
    ) {
        throw Error('Expected a template report and compiler outcome');
    }
    const root = realpathSync(app);
    signal?.throwIfAborted();
    const templates = {
        status: report.findings.length ? 'failed' : report.partial ? 'incomplete' : 'passed',
        partial: report.partial,
        count: report.findings.length,
    };
    const interaction = selection ? await checkSelection(root, { ...selection, signal }) : { status: 'skipped' };
    const state = await readControl(root, bridge, signal);
    return { templates, compiler, playwright: interaction, webmcp: state };
}
