import assert from 'node:assert/strict';
import {EventEmitter} from 'node:events';
import {realpathSync} from 'node:fs';
import {fileURLToPath} from 'node:url';
import test from 'node:test';
import {readControl} from './integrations.mjs';

const fixture = new URL('../../test-fixtures/angular-ui-validation/', import.meta.url);
const project = realpathSync(fileURLToPath(fixture));
const text = (value) => ({type: 'text', text: JSON.stringify(value)});
const passed = {status: 'passed', data: {disabled: false, selected: true}};
const failed = {status: 'failed'};
const valid = {content: [text({disabled: false, selected: true, internal: 'not returned'})]};
const malformed = [
    null,
    undefined,
    {content: [text({selected: true}), text({selected: false})]},
    {content: [{type: 'image', data: 'AA==', mimeType: 'image/png', text: '{"selected":true}'}]},
    {content: [{text: '{"selected":true}'}]},
    {content: {0: text({selected: true})}},
    {...valid, isError: 'false'},
    {...valid, isError: null},
    {...valid, isError: true},
    {content: [text(null)]},
    {content: [text([{selected: true}])]},
    {content: [text({selected: 'true'})]},
    {content: [text({selected: true, extra: '😀'.repeat(1024)})]},
];

test('direct WebMCP reads require the single text snapshot emitted by published helpers', async (t) => {
    for (const name of ['webmcp-legacy', 'webmcp-v05', 'webmcp-v06', '@taiga-ui-labs/webmcp']) {
        await t.test(name, async () => {
            const {tuiWebMcpReadTool} = await import(
                new URL('node_modules/' + name + '/fesm2022/taiga-ui-labs-webmcp.mjs', fixture)
            );
            const tool = tuiWebMcpReadTool({
                name: 'readSelection',
                description: 'Read the selected state',
                read: () => ({disabled: false, selected: true, internal: 'not returned'}),
            });
            assert.deepEqual(await tool.execute(), valid);
            const bridge = {project, connected: true, tool};
            assert.deepEqual(await readControl(project, bridge), passed);
            for (const response of malformed) {
                bridge.tool = {...tool, execute: () => response};
                assert.deepEqual(await readControl(project, bridge), failed, JSON.stringify(response));
            }
            bridge.tool = {...tool, execute: () => ({...valid, isError: false})};
            assert.deepEqual(await readControl(project, bridge), passed);
        });
    }
});

test('native read results reject conflicting or non-text content and preserve booleans', async () => {
    const url = 'https://taiga-ui.test/';
    const name = 'readSelection';
    const page = Object.assign(new EventEmitter(), {
        url: () => url,
        isClosed: () => false,
        mainFrame: () => null,
        webmcp: {
            tools: async () => [
                {
                    name,
                    annotations: {readOnly: true},
                    inputSchema: {type: 'object', properties: {}, additionalProperties: false},
                },
            ],
            callTool: async () => valid,
        },
    });
    const bridge = {project, connected: true, page, url, name};
    assert.deepEqual(await readControl(project, bridge), passed);
    for (const response of malformed) {
        page.webmcp.callTool = async () => response;
        assert.deepEqual(await readControl(project, bridge), failed, JSON.stringify(response));
        assert.equal(page.listenerCount('framenavigated'), 0);
    }
    page.webmcp.callTool = async () => ({content: [text({expanded: false, selected: false})]});
    assert.deepEqual(await readControl(project, bridge), {
        status: 'passed',
        data: {expanded: false, selected: false},
    });
});

test('native read rejects malformed empty input schemas before dispatch', async (t) => {
    const url = 'https://taiga-ui.test/';
    const name = 'readSelection';
    const schema = {type: 'object', properties: {}, additionalProperties: false};
    let calls = 0;
    const page = Object.assign(new EventEmitter(), {
        url: () => url,
        isClosed: () => false,
        mainFrame: () => null,
        webmcp: {
            tools: async () => [],
            callTool: async () => {
                calls++;
                return valid;
            },
        },
    });
    const bridge = {project, connected: true, page, url, name};
    const discover = (inputSchema) => {
        page.webmcp.tools = async () => [{name, annotations: {readOnly: true}, inputSchema}];
    };
    for (const inputSchema of [schema, {...schema, required: []}]) {
        discover(inputSchema);
        assert.deepEqual(await readControl(project, bridge), passed);
    }
    assert.equal(calls, 2);
    for (const inputSchema of [
        {...schema, properties: []},
        {...schema, properties: 1},
        {...schema, properties: true},
        {...schema, required: ''},
        {...schema, required: {}},
        {...schema, required: null},
        {...schema, required: false},
    ]) {
        await t.test(JSON.stringify(inputSchema), async () => {
            discover(inputSchema);
            const before = calls;
            const result = await readControl(project, bridge);
            assert.equal(calls, before);
            assert.deepEqual(result, failed);
            assert.equal(page.listenerCount('framenavigated'), 0);
        });
    }
});

test('native read invalidates a replaced page WebMCP connection', async (t) => {
    const url = 'https://taiga-ui.test/';
    const name = 'readSelection';
    const descriptor = {
        name,
        annotations: {readOnly: true},
        inputSchema: {type: 'object', properties: {}, additionalProperties: false},
    };

    for (const stage of ['discovery', 'read']) {
        await t.test(stage, async () => {
            const started = Promise.withResolvers();
            const pending = Promise.withResolvers();
            let calls = 0;
            const native = {
                tools: async () => {
                    if (stage === 'discovery') {
                        started.resolve();
                        await pending.promise;
                    }
                    return [descriptor];
                },
                callTool: async () => {
                    calls++;
                    if (stage === 'read') {
                        started.resolve();
                        await pending.promise;
                    }
                    return valid;
                },
            };
            const page = Object.assign(new EventEmitter(), {
                url: () => url,
                isClosed: () => false,
                mainFrame: () => null,
                webmcp: native,
            });
            const bridge = {project, connected: true, page, url, name};
            const read = readControl(project, bridge);
            await started.promise;
            page.webmcp = {
                tools: async () => [descriptor],
                callTool: async () => ({content: [text({selected: false})]}),
            };
            pending.resolve();

            assert.deepEqual(await read, {status: 'skipped'});
            assert.equal(calls, stage === 'read' ? 1 : 0);
            assert.equal(page.listenerCount('framenavigated'), 0);
            assert.deepEqual(await readControl(project, bridge), {
                status: 'passed',
                data: {selected: false},
            });
        });
    }
});

test('native read stops waiting when the owning page is invalidated', async (t) => {
    const url = 'https://taiga-ui.test/';
    const name = 'readSelection';
    const frame = {};
    const descriptor = {
        name,
        annotations: {readOnly: true},
        inputSchema: {type: 'object', properties: {}, additionalProperties: false},
    };

    for (const stage of ['discovery', 'read']) {
        await t.test(stage, async () => {
            const started = Promise.withResolvers();
            const pending = Promise.withResolvers();
            let calls = 0;
            let closed = false;
            const page = Object.assign(new EventEmitter(), {
                url: () => url,
                isClosed: () => closed,
                mainFrame: () => frame,
                webmcp: {
                    tools: async () => {
                        if (stage === 'discovery') {
                            started.resolve();
                            await pending.promise;
                        }
                        return [descriptor];
                    },
                    callTool: async () => {
                        calls++;
                        started.resolve();
                        await pending.promise;
                        return valid;
                    },
                },
            });
            const bridge = {project, connected: true, page, url, name};
            const read = readControl(project, bridge);
            await started.promise;
            page.emit('framenavigated', {});
            const waiting = Symbol('waiting');
            const nextTurn = () => new Promise((resolve) => setImmediate(() => resolve(waiting)));
            assert.equal(await Promise.race([read, nextTurn()]), waiting);
            if (stage === 'discovery') {
                page.emit('framenavigated', frame);
            } else {
                closed = true;
                page.emit('close');
            }
            try {
                assert.deepEqual(await Promise.race([read, nextTurn()]), {status: 'skipped'});
                assert.equal(page.listenerCount('framenavigated'), 0);
                assert.equal(page.listenerCount('close'), 0);
            } finally {
                pending.resolve();
                await read;
                await nextTurn();
            }
            assert.equal(calls, stage === 'read' ? 1 : 0);
        });
    }
});
