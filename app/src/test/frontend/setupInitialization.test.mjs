import assert from "node:assert/strict";
import {readFileSync} from "node:fs";
import {test} from "node:test";
import {runInNewContext} from "node:vm";
import ts from "typescript";

function fixture(initialPath = "/setup") {
    let pathname = initialPath;
    const previousDependencies = [];
    let effectIndex;
    const calls = [];
    const auth = {state: {initializing: false, loading: false}};
    const noop = () => {};
    const runEffect = (effect, deps) => {
        const index = effectIndex++;
        const previous = previousDependencies[index];
        if (!previous || deps.some((dep, i) => dep !== previous[i])) {
            previousDependencies[index] = deps;
            effect();
        }
    };
    const state = new Proxy({}, {get: (_, name) => (...args) => calls.push({name, args})});
    const dependencies = {
        "react": {useEffect: runEffect, useLayoutEffect: runEffect},
        "react/jsx-runtime": {jsx: noop, jsxs: noop},
        "react-router": {useLocation: () => ({pathname}), useNavigate: () => noop},
        "@phosphor-icons/react": {IconContext: {Provider: noop}},
        "@heroui/react": {Toast: {Provider: noop}},
        "next-themes": {},
        "./main.css": {},
        "Frontend/theming/themes": {
            injectThemeStyles: noop, applyAccentTheme: noop, getStoredAccentTheme: noop
        },
        "Frontend/util/auth": {useAuth: () => auth},
        "Frontend/util/utils": {isAdmin: () => false},
        "Frontend/util/routing": {},
        "Frontend/util/middleware": {},
        "Frontend/generated/connect-client.default": {}
    };
    const source = readFileSync(new URL("../../main/frontend/App.tsx", import.meta.url), "utf8");
    const compiled = ts.transpileModule(source, {
        compilerOptions: {
            module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022, jsx: ts.JsxEmit.ReactJSX
        }
    }).outputText;
    const exports = {};
    runInNewContext(`(function(require, exports) {${compiled}\nexports.render = ViewWithAuth;})`, {
        window: {location: {get pathname() { return pathname; }}}
    })(specifier => {
        if (specifier.startsWith("Frontend/state/")) return state;
        assert.ok(specifier in dependencies, `Unexpected dependency: ${specifier}`);
        return dependencies[specifier];
    }, exports);
    return {
        calls,
        render: (path = pathname) => {
            pathname = path;
            effectIndex = 0;
            exports.render();
        }
    };
}

test("setup does not start application synchronization that requires login", () => {
    for (const path of ["/setup", "/setup/"]) {
        const f = fixture(path);
        f.render();
        assert.deepEqual(f.calls, []);
    }
});

test("leaving setup starts synchronization even when the auth state is unchanged", () => {
    const f = fixture();
    f.render();
    f.calls.length = 0;
    f.render("/");
    for (const name of ["initializeGameState", "initializeLibraryState"]) {
        const calls = f.calls.filter(call => call.name === name);
        assert.equal(calls.length, 1, `${name} should start after setup`);
        assert.deepEqual(Array.from(calls[0].args), ["anonymous:"]);
    }
    assert.ok(f.calls.some(call => call.name === "initializeCollectionState" && call.args[0] === false));
});

test("invitation acceptance skips protected synchronization until leaving the invitation page", () => {
    for (const path of ["/accept-invitation", "/accept-invitation/"]) {
        const f = fixture(path);
        f.render();
        assert.deepEqual(f.calls, []);

        f.render("/");
        assert.ok(f.calls.some(call => call.name === "initializeGameState"));
        assert.ok(f.calls.some(call => call.name === "initializeCollectionState"));
    }
});

test("normal route changes do not restart synchronization", () => {
    const f = fixture("/");
    f.render();
    assert.ok(f.calls.some(call => call.name === "initializeGameState"));
    f.calls.length = 0;
    f.render("/library/1");
    assert.deepEqual(f.calls, []);
});
