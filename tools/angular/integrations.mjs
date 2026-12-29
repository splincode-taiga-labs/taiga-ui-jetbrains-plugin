import {createHash} from 'node:crypto';
import {realpathSync} from 'node:fs';
import {dirname} from 'node:path';
import {pathToFileURL} from 'node:url';
import ts from 'typescript';
import {entry, installed, read, workspace} from './packages.mjs';

// The supported FESM packages expose local functions either directly or via named exports.
function exportedFunctions(file, text, runtime = false) {
    const source = ts.createSourceFile(file, text, ts.ScriptTarget.Latest);
    if (source.parseDiagnostics.length) return new Set();
    const functions = new Set();
    const names = new Map();
    for (const node of source.statements) {
        if (ts.isFunctionDeclaration(node) && node.name && (!runtime || node.body)) {
            const name = node.name.text;
            functions.add(name);
            const flags = ts.getCombinedModifierFlags(node);
            if (flags & ts.ModifierFlags.Export && !(flags & ts.ModifierFlags.Default)) {
                if (runtime && names.has(name)) return new Set();
                names.set(name, name);
            }
        }
        if (ts.isExportDeclaration(node) && !node.moduleSpecifier && !node.isTypeOnly) {
            for (const spec of node.exportClause?.elements ?? []) {
                if (!spec.isTypeOnly) {
                    // Duplicate exported names are ESM early errors, not parser diagnostics.
                    if (runtime && names.has(spec.name.text)) return new Set();
                    names.set(spec.name.text, (spec.propertyName ?? spec.name).text);
                }
            }
        }
    }
    return new Set([...names.keys()].filter((name) => functions.has(names.get(name))));
}

// Flat public ESM exports must respect condition order. Declarations and
// require do not select an ESM runtime; unfamiliar earlier conditions cannot
// establish the same public entry.
function esmEntry(pack) {
    const condition = Object.keys(pack?.pkg.exports?.['.'] ?? {}).find((key) => key !== 'types' && key !== 'require');
    if (condition === 'import' || condition === 'default') return entry(pack, condition);
}

function capability(app, name, versions, required, withFingerprint = false) {
    try {
        const pack = installed(app, '@taiga-ui-labs/' + name);
        const file = esmEntry(pack);
        if (!file || !versions.test(pack.pkg.version)) return;
        const typesFile = entry(pack, 'types');
        const typesText = read(typesFile);
        const types = exportedFunctions(typesFile, typesText);
        if (!required.every((symbol) => types.has(symbol))) return;
        const runtimeText = read(file);
        const runtime = exportedFunctions(file, runtimeText, true);
        if (!required.every((symbol) => runtime.has(symbol))) return;
        const result = {file, version: pack.pkg.version, exports: types.intersection(runtime)};
        if (withFingerprint) {
            // Hash the exact public entries inspected, not a second potentially different read.
            result.fingerprint = createHash('sha256')
                .update(JSON.stringify([pack.pkg.version, file, runtimeText, typesFile, typesText]))
                .digest('hex');
        }
        return result;
    } catch {
        return;
    }
}
function playwright(app, withFingerprint = false) {
    const helper = capability(app, 'playwright', /^1\./, ['tuiSelect', 'tuiComboBox'], withFingerprint);
    if (!helper) return;
    try {
        const peer = installed(dirname(helper.file), '@playwright/test', workspace(app));
        const peerFile = esmEntry(peer);
        if (peer?.pkg.version.startsWith('1.') && Number(peer.pkg.version.split('.')[1]) >= 51 && peerFile)
            return {...helper, peerFile, peerVersion: peer.pkg.version};
    } catch {
        return;
    }
}
const webmcp = (app, withFingerprint = false) =>
    capability(app, 'webmcp', /^0\.[1-7]\./, ['tuiWebMcpReadTool'], withFingerprint);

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
        integrations: {playwright: playwright(app)?.version ?? null, webmcp: web?.version ?? null},
        ...(web && {webmcpExports: publicHelpers.filter((name) => web.exports.has(name))}),
    };
}

export function capabilities(app) {
    return integrationReport(app).integrations;
}

// Node caches imported modules by URL for the lifetime of the process.
const loadedPlaywright = new Map();
const loadedPlaywrightPeers = new Map();
function playwrightSnapshot(app) {
    try {
        const helper = playwright(app, true);
        if (!helper) return;
        const peerFingerprint = createHash('sha256')
            .update(JSON.stringify([helper.peerVersion, helper.peerFile, read(helper.peerFile)]))
            .digest('hex');
        const fingerprint = createHash('sha256')
            .update(JSON.stringify([helper.fingerprint, peerFingerprint]))
            .digest('hex');
        return {...helper, fingerprint, peerFingerprint};
    } catch {
        return;
    }
}

// The caller owns a dedicated test page and explicitly supplies its expected state.
export async function checkSelection(app, {host, kind = 'select', label, selected, signal}) {
    const root = realpathSync(app);
    const helper = playwrightSnapshot(root);
    if (!helper || !host || !['select', 'comboBox'].includes(kind) || typeof selected !== 'function')
        return {status: 'skipped'};
    signal?.throwIfAborted();
    const stale = {status: 'skipped', reason: 'helper_changed'};
    const previous = loadedPlaywright.get(helper.file);
    const previousPeer = loadedPlaywrightPeers.get(helper.peerFile);
    // Different consumer helpers can share the same already-cached peer URL.
    if ((previous && previous !== helper.fingerprint) || (previousPeer && previousPeer !== helper.peerFingerprint))
        return stale;
    const current = () => {
        const installed = playwrightSnapshot(root);
        return installed?.file === helper.file && installed.fingerprint === helper.fingerprint;
    };
    const page = host.page?.();
    const stopped = Promise.withResolvers();
    let navigated = false;
    const invalidatePage = () => {
        navigated = true;
        stopped.resolve();
    };
    const onNavigation = (frame) => {
        if (frame === page.mainFrame()) invalidatePage();
    };
    const onRequest = (request) => {
        if (!request.isNavigationRequest()) return;
        try {
            if (request.frame() === page.mainFrame()) invalidatePage();
        } catch {
            // A new frame may not exist yet; framenavigated still tracks the main frame.
        }
    };
    const stalePage = {status: 'skipped', reason: 'page_changed'};
    const pageChanged = () => navigated || page?.isClosed?.();
    if (pageChanged()) return stalePage;
    const cancel = () => {
        stopped.reject(signal.reason);
        void host
            .page()
            .close()
            .catch(() => {});
    };
    signal?.addEventListener('abort', cancel, {once: true});
    try {
        page?.on?.('framenavigated', onNavigation);
        page?.on?.('request', onRequest);
        page?.on?.('close', invalidatePage);
        page?.on?.('crash', invalidatePage);
        loadedPlaywright.set(helper.file, helper.fingerprint);
        loadedPlaywrightPeers.set(helper.peerFile, helper.peerFingerprint);
        const api = await Promise.race([import(pathToFileURL(helper.file)), stopped.promise]);
        signal?.throwIfAborted();
        if (pageChanged()) return stalePage;
        if (!current()) return stale;
        const field = kind === 'select' ? api.tuiSelect(host) : api.tuiComboBox(host);
        await Promise.race([field.selectOption(label), stopped.promise]);
        signal?.throwIfAborted();
        if (pageChanged()) return stalePage;
        if (!current()) return stale;
        const ok = await Promise.race([selected(), stopped.promise]);
        signal?.throwIfAborted();
        if (pageChanged()) return stalePage;
        if (!current()) return stale;
        return {scenario: kind, status: ok === true ? 'passed' : 'failed'};
    } catch {
        signal?.throwIfAborted();
        if (pageChanged()) return stalePage;
        if (!current()) return stale;
        return {scenario: kind, status: 'failed'};
    } finally {
        signal?.removeEventListener('abort', cancel);
        page?.off?.('framenavigated', onNavigation);
        page?.off?.('request', onRequest);
        page?.off?.('close', invalidatePage);
        page?.off?.('crash', invalidatePage);
    }
}

// Only an explicitly connected host can supply a read tool. Do not retain it across calls.
export async function readControl(app, bridge, signal) {
    const root = realpathSync(app);
    const helper = webmcp(root, true);
    if (!helper || bridge?.project !== root || bridge.connected !== true) return {status: 'skipped'};
    signal?.throwIfAborted();
    const {tool, page, name, url} = bridge;
    const native = !tool && page?.webmcp;
    if (native && (typeof name !== 'string' || !name.trim() || typeof url !== 'string')) return {status: 'skipped'};
    let navigated = false;
    const pageLifetime = new AbortController();
    const invalidatePage = () => {
        navigated = true;
        pageLifetime.abort();
    };
    const onNavigation = (frame) => {
        if (frame === page.mainFrame()) invalidatePage();
    };
    const onRequest = (request) => {
        // A navigation can destroy the tool before framenavigated is emitted.
        if (!request.isNavigationRequest()) return;
        try {
            if (request.frame() === page.mainFrame()) invalidatePage();
        } catch {
            // A new frame may not exist yet; framenavigated still tracks the main frame.
        }
    };
    const connected = () =>
        bridge.project === root &&
        bridge.connected === true &&
        bridge.tool === tool &&
        (native
            ? bridge.page === page &&
              page.webmcp === native &&
              bridge.name === name &&
              bridge.url === url &&
              !navigated &&
              !page.isClosed() &&
              page.url() === url
            : tool?.annotations?.readOnlyHint === true);
    const current = () => {
        const pack = webmcp(root, true);
        return connected() && pack?.fingerprint === helper.fingerprint;
    };
    try {
        if (!connected()) return {status: 'skipped'};
        if (native) {
            page.on('framenavigated', onNavigation);
            page.on('request', onRequest);
            page.on('close', invalidatePage);
            page.on('crash', invalidatePage);
        }
        const invalidated = Symbol('invalidated');
        const readSignal =
            native && signal ? AbortSignal.any([signal, pageLifetime.signal]) : native ? pageLifetime.signal : signal;
        const result = await boundedRead(async (deadline) => {
            if (!native) return tool.execute();
            const tools = await native.tools({timeout: 5000});
            deadline.throwIfAborted();
            if (!current()) return invalidated;
            const matches = tools.filter((item) => item.name === name);
            const [descriptor] = matches;
            const schema = descriptor?.inputSchema;
            if (
                matches.length !== 1 ||
                descriptor.annotations?.readOnly !== true ||
                schema?.type !== 'object' ||
                schema.additionalProperties !== false ||
                !schema.properties ||
                typeof schema.properties !== 'object' ||
                Array.isArray(schema.properties) ||
                Object.keys(schema.properties).length ||
                (schema.required !== undefined && (!Array.isArray(schema.required) || schema.required.length))
            ) {
                throw Error('Expected one read-only snapshot tool');
            }
            return native.callTool(name, {}, {timeout: 5000});
        }, readSignal);
        signal?.throwIfAborted();
        if (result === invalidated || !current()) return {status: 'skipped'};
        // The supported read helpers serialize exactly one JSON text snapshot.
        // Never mistake an opaque or ambiguous content block for state evidence.
        if (
            !Array.isArray(result?.content) ||
            result.content.length !== 1 ||
            (result.isError !== undefined && result.isError !== false)
        )
            return {status: 'failed'};
        const [block] = result.content;
        if (block?.type !== 'text' || typeof block.text !== 'string' || Buffer.byteLength(block.text) > 4096)
            return {status: 'failed'};
        const state = JSON.parse(block.text);
        if (!state || typeof state !== 'object' || Array.isArray(state)) return {status: 'failed'};
        const data = Object.fromEntries(
            ['expanded', 'disabled', 'selected'].filter((k) => typeof state[k] === 'boolean').map((k) => [k, state[k]]),
        );
        return Object.keys(data).length ? {status: 'passed', data} : {status: 'failed'};
    } catch {
        signal?.throwIfAborted();
        // A rejected read from a replaced page is no longer evidence about the current page.
        try {
            if (!current()) return {status: 'skipped'};
        } catch {
            // If the connection itself cannot be checked, retain the failure.
        }
        return {status: 'failed'};
    } finally {
        if (native) {
            page.off('framenavigated', onNavigation);
            page.off('request', onRequest);
            page.off('close', invalidatePage);
            page.off('crash', invalidatePage);
        }
    }
}

async function boundedRead(execute, signal) {
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), 5000);
    const deadline = signal ? AbortSignal.any([signal, controller.signal]) : controller.signal;
    const stop = Promise.withResolvers();
    const cancel = () => stop.reject(deadline.reason);
    deadline.addEventListener('abort', cancel, {once: true});
    try {
        return await Promise.race([stop.promise, execute(deadline)]);
    } finally {
        clearTimeout(timeout);
        deadline.removeEventListener('abort', cancel);
    }
}

// Report only outcomes. Compiler execution and the connected test page belong to the caller.
export async function verifyApplication(app, {report, compiler = 'skipped', selection, bridge, signal}) {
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
    const interaction = selection ? await checkSelection(root, {...selection, signal}) : {status: 'skipped'};
    const state = await readControl(root, bridge, signal);
    return {templates, compiler, playwright: interaction, webmcp: state};
}
