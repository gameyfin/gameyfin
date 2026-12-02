import assert from "node:assert/strict";
import {readFileSync} from "node:fs";
import {test} from "node:test";
import {runInNewContext} from "node:vm";
import ts from "typescript";
import * as yup from "yup";

function fixture({user, error = false, from, token, emailRequired = false} = {}) {
    const window = {location: {href: "/login", pathname: "/login", search: "", hash: ""}};
    const effects = [];
    const elements = [];
    const fields = [];
    const invitationLookups = [];
    let invitation;
    const authState = {user, initializing: false, loading: false};
    const noop = () => {};
    const jsx = (type, props) => { const element = {type, props}; elements.push(element); return element; };
    const dependencies = {
        "react": {useEffect: effect => effects.push(effect),
            useState: initial => token ? [invitation, value => { invitation = value; }] : [initial, noop],
            useRef: initial => ({current: initial}), useId: () => "password-hint"},
        "react/jsx-runtime": {jsx, jsxs: jsx},
        "react-router": {
            useLocation: () => ({state: {from}}), useNavigate: () => noop,
            useSearchParams: () => [new URLSearchParams({token})]
        },
        "Frontend/util/auth": {useAuth: () => ({
            state: authState,
            login: async (username, password, options) => {
                assert.equal(username, "alice");
                assert.equal(password, "secret");
                options.navigate("/stale-saved-request");
                assert.equal(window.location.href, "/login");
                return {error, redirectUrl: "/stale-saved-request"};
            }
        })},
        "@heroui/react": {Card: {Header: noop, Content: noop}, useOverlayState: () => ({})},
        "formik": {Formik: "Formik"},
        "Frontend/generated/endpoints": {RegistrationEndpoint: {
            isSelfRegistrationAllowed: async () => false,
            isEmailRequired: async () => emailRequired,
            getInvitationRecipientEmail: async token => {
                invitationLookups.push(token);
                return "invitee@example.test";
            }
        }},
        "yup": yup,
        "@phosphor-icons/react": {},
        "Frontend/generated/org/gameyfin/app/users/enums/UserInvitationAcceptanceResult": {},
        "Frontend/components/general/input/Input": {},
        "Frontend/components/theming/GameyfinLogo": {},
        "Frontend/components/general/modals/PasswordResetModal": {},
        "Frontend/components/general/modals/SignUpModal": {}
    };
    function load(path) {
        const source = readFileSync(new URL(`../../main/frontend/${path}`, import.meta.url), "utf8");
        const compiled = ts.transpileModule(source, {
            compilerOptions: {module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022, jsx: ts.JsxEmit.ReactJSX}
        }).outputText;
        const exports = {};
        runInNewContext(`(function(require, exports) {${compiled}\n})`, {window})(specifier => {
            assert.ok(specifier in dependencies, `Unexpected dependency: ${specifier}`);
            return dependencies[specifier];
        }, exports);
        return exports;
    }
    dependencies["Frontend/util/login"] = load("util/login.ts");
    const registrationForm = load("components/general/RegistrationForm.tsx");
    dependencies["Frontend/components/general/RegistrationForm"] = registrationForm;
    return {
        window, effects, fields, authState, elements, invitationLookups, registrationForm: registrationForm.default,
        render: path => load(path).default(),
        submit: () => elements.find(e => e.type === "Formik").props.onSubmit(
            {username: "alice", password: "secret"}, {setFieldError: (...args) => fields.push(args)})
    };
}

test("successful local login consumes server session destination instead of Hilla's saved URL", async () => {
    const f = fixture();
    f.render("views/LoginView.tsx");
    await f.submit();
    assert.equal(f.window.location.href, "/login/success");
});

test("failed local login stays on form and displays credential errors", async () => {
    const f = fixture({error: true});
    f.render("views/LoginView.tsx");
    await f.submit();
    assert.equal(f.window.location.href, "/login");
    assert.equal(f.fields.length, 2);
});

test("authenticated local login view also consumes server session destination", () => {
    const f = fixture({user: {id: 1}});
    f.render("views/LoginView.tsx");
    f.effects.forEach(effect => effect());
    assert.equal(f.window.location.href, "/login/success");
});

test("form success and auth effect trigger only one consuming navigation", async () => {
    const f = fixture();
    const navigations = [];
    let href = "/login";
    Object.defineProperty(f.window.location, "href", {
        get: () => href, set: value => { href = value; navigations.push(value); }
    });
    f.render("views/LoginView.tsx");
    await f.submit();
    f.authState.user = {id: 1};
    f.effects.forEach(effect => effect());
    assert.deepEqual(navigations, ["/login/success"]);
});

test("protected client routes reach server gateway with original location", () => {
    const f = fixture({from: {pathname: "/settings/profile", search: "?tab=account", hash: "#name"}});
    f.render("views/LoginRedirectView.tsx");
    f.effects.forEach(effect => effect());
    assert.equal(f.window.location.href, "/loginredirect?continue=" +
        encodeURIComponent("/settings/profile?tab=account#name"));
});

test("missing roles do not send authenticated users into another login loop", () => {
    const f = fixture({user: {id: 1}});
    f.render("views/LoginRedirectView.tsx");
    f.effects.forEach(effect => effect());
    assert.equal(f.window.location.href, "/");
});

test("invitation waits for auth and shows registration to an anonymous invitee", async () => {
    const f = fixture({token: "invitation", emailRequired: false});
    f.authState.initializing = true;
    f.render("views/InvitationRegistrationView.tsx");
    f.effects.shift()();
    assert.deepEqual(f.invitationLookups, []);
    assert.ok(f.elements.some(e => e.props["aria-label"] === "Checking session"));

    f.authState.initializing = false;
    f.render("views/InvitationRegistrationView.tsx");
    f.effects.shift()();
    await new Promise(resolve => setImmediate(resolve));
    f.render("views/InvitationRegistrationView.tsx");
    assert.deepEqual(f.invitationLookups, ["invitation"]);
    f.registrationForm(f.elements.find(e => e.type === f.registrationForm).props);
    const formik = f.elements.find(e => e.type === "Formik");
    assert.equal(formik.props.initialValues.email, "invitee@example.test");
    formik.props.children({isSubmitting: false, isValid: true});
    const email = f.elements.find(e => e.props.name === "email");
    assert.equal(email.props.isDisabled, true);
    assert.equal(email.props.isRequired, false);
});

test("registration marks username and both passwords as required and follows the email setting", () => {
    for (const emailRequired of [false, true]) {
        const f = fixture();
        f.registrationForm({emailRequired, children: () => null});
        f.elements.find(e => e.type === "Formik").props.children({isSubmitting: false, isValid: true});

        for (const name of ["username", "password", "passwordRepeat"]) {
            assert.equal(f.elements.find(e => e.props.name === name).props.isRequired, true);
        }
        assert.equal(f.elements.find(e => e.props.name === "email").props.isRequired, emailRequired);
    }
});

test("invitation leaves the existing session in place and hides registration", () => {
    const f = fixture({user: {id: 1}, token: "invitation"});
    f.render("views/InvitationRegistrationView.tsx");
    f.effects.shift()();
    assert.deepEqual(f.invitationLookups, []);
    assert.ok(!f.elements.some(e => e.type === f.registrationForm));
    assert.ok(f.elements.some(e => e.props.children === "Back to home"));
});
