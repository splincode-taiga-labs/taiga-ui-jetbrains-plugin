import { realpathSync } from 'node:fs';
import { pathToFileURL } from 'node:url';
import { entry, installed, read } from './packages.mjs';

function capability(app, name, versions, required) {
    try {
        const pack = installed(app, '@taiga-ui-labs/' + name);
        const file = entry(pack, 'default');
        if (!file || !versions.test(pack.pkg.version)) return;
        const types = read(entry(pack, 'types'));
        if (
            !required.every((key) =>
                new RegExp('export\\s+(?:declare\\s+function\\s+' + key + '\\b|\\{[^}]*\\b' + key + '\\b)').test(types),
            )
        )
            return;
        return { file, version: pack.pkg.version };
    } catch {
        return;
    }
}
const playwright = (app) => capability(app, 'playwright', /^1\./, ['tuiSelect', 'tuiComboBox']);
const webmcp = (app) => capability(app, 'webmcp', /^0\.1\./, ['tuiWebMcpReadTool']);

export function capabilities(app) {
    return { playwright: playwright(app)?.version ?? null, webmcp: webmcp(app)?.version ?? null };
}

// The caller owns a dedicated test page and explicitly supplies its expected state.
export async function checkSelection(app, { host, kind = 'select', label, selected, signal }) {
    const helper = playwright(realpathSync(app));
    if (!helper || !host || !['select', 'comboBox'].includes(kind) || typeof selected !== 'function')
        return { status: 'skipped' };
    signal?.throwIfAborted();
    const cancel = () =>
        void host
            .page()
            .close()
            .catch(() => {});
    signal?.addEventListener('abort', cancel, { once: true });
    try {
        const api = await import(pathToFileURL(helper.file));
        signal?.throwIfAborted();
        const field = kind === 'select' ? api.tuiSelect(host) : api.tuiComboBox(host);
        await field.selectOption(label);
        signal?.throwIfAborted();
        const ok = await selected();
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
    if (!webmcp(root) || !connected()) return { status: 'skipped' };
    signal?.throwIfAborted();
    try {
        const tool = bridge.tool;
        const result = await tool.execute();
        signal?.throwIfAborted();
        if (!connected() || bridge.tool !== tool || !webmcp(root)) return { status: 'skipped' };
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
