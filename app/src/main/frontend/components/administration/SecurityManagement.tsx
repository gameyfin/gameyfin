import React from "react";
import withConfigPage from "Frontend/components/administration/withConfigPage";
import * as Yup from 'yup';
import ConfigFormField from "Frontend/components/administration/ConfigFormField";
import Section from "Frontend/components/general/Section";
import {Button, toast} from "@heroui/react";
import {MagicWandIcon} from "@phosphor-icons/react";

function SecurityManagementLayout({getConfig, formik}: any) {

    function isAutoPopulateDisabled() {
        return !formik.values.sso.oidc.enabled || !formik.values.sso.oidc["issuer-url"];
    }

    async function autoPopulate() {
        let issuerUrl: string = formik.values.sso.oidc["issuer-url"];
        if (issuerUrl.endsWith("/")) issuerUrl = issuerUrl.slice(0, -1);

        try {
            const response = await fetch(issuerUrl + "/.well-known/openid-configuration");
            const data = await response.json();

            formik.setFieldValue("sso.oidc.authorize-url", data.authorization_endpoint);
            formik.setFieldValue("sso.oidc.token-url", data.token_endpoint);
            formik.setFieldValue("sso.oidc.userinfo-url", data.userinfo_endpoint);
            formik.setFieldValue("sso.oidc.logout-url", data.end_session_endpoint);
            formik.setFieldValue("sso.oidc.jwks-url", data.jwks_uri);
        } catch (e) {
            toast.warning("Failed to auto-populate SSO configuration");
        }
    }

    return (
        <div className="flex flex-col">

            <Section title="Permissions"/>
            <ConfigFormField configElement={getConfig("security.allow-public-access")}/>

            <Section title="API Documentation"/>
            <ConfigFormField configElement={getConfig("security.swagger-ui-enabled")}/>

            <Section title="Single Sign-On"/>
            <div className="grid grid-cols-1 xl:grid-cols-3 items-start gap-8">
                <div className="flex flex-col">
                    <h2 className="text-xl font-bold mb-4">General configuration</h2>
                    <ConfigFormField className="mb-4" configElement={getConfig("sso.oidc.enabled")}/>

                    <ConfigFormField configElement={getConfig("sso.oidc.automatic-linking")}
                                     isDisabled={!formik.values.sso.oidc.enabled}/>
                    {formik.values.sso.oidc["automatic-linking"] &&
                        <p role="alert" className="mb-4 rounded-lg bg-warning/15 p-3 text-warning">
                            <strong>Account takeover risk.</strong><br/>
                            Users can claim someone else's username or email before their first SSO sign-in.<br/>
                            Leave this off unless you trust all users and control both sets of identities.
                        </p>}
                    <ConfigFormField configElement={getConfig("sso.oidc.match-existing-users-by")}
                                     isDisabled={!formik.values.sso.oidc.enabled || !formik.values.sso.oidc["automatic-linking"]}/>
                    <ConfigFormField configElement={getConfig("sso.oidc.username-claim")}
                                     isDisabled={!formik.values.sso.oidc.enabled}/>
                    <ConfigFormField configElement={getConfig("sso.oidc.roles-claim")}
                                     isDisabled={!formik.values.sso.oidc.enabled}/>
                    <ConfigFormField configElement={getConfig("sso.oidc.oauth-scopes")}
                                     isDisabled={!formik.values.sso.oidc.enabled}/>
                </div>
                <div className="flex flex-col xl:col-span-2">
                    <h2 className="text-xl font-bold mb-4">SSO Provider Configuration</h2>
                    <ConfigFormField configElement={getConfig("sso.oidc.client-id")}
                                     isDisabled={!formik.values.sso.oidc.enabled}/>
                    <ConfigFormField configElement={getConfig("sso.oidc.client-secret")}
                                     type="password"
                                     isDisabled={!formik.values.sso.oidc.enabled}/>
                    <div className="flex flex-col sm:flex-row items-start gap-2">
                        <ConfigFormField configElement={getConfig("sso.oidc.issuer-url")}
                                         isDisabled={!formik.values.sso.oidc.enabled}/>
                        <Button
                            variant="ghost"
                            isDisabled={isAutoPopulateDisabled()}
                            onPress={autoPopulate}
                            className="mt-6 shrink-0"><MagicWandIcon className="min-w-5"/>Auto-populate</Button>
                    </div>
                    <ConfigFormField configElement={getConfig("sso.oidc.authorize-url")}
                                     isDisabled={!formik.values.sso.oidc.enabled}/>
                    <ConfigFormField configElement={getConfig("sso.oidc.token-url")}
                                     isDisabled={!formik.values.sso.oidc.enabled}/>
                    <ConfigFormField configElement={getConfig("sso.oidc.userinfo-url")}
                                     isDisabled={!formik.values.sso.oidc.enabled}/>
                    <ConfigFormField configElement={getConfig("sso.oidc.logout-url")}
                                     isDisabled={!formik.values.sso.oidc.enabled}/>
                    <ConfigFormField configElement={getConfig("sso.oidc.jwks-url")}
                                     isDisabled={!formik.values.sso.oidc.enabled}/>
                </div>
            </div>
        </div>
    );
}

const validationSchema = Yup.object({
    sso: Yup.object({
        oidc: Yup.object({
            enabled: Yup.boolean(),
            "match-existing-users-by": Yup.string().required(),
            "client-id": Yup.string().when("enabled", ([enabled], schema) =>
                enabled ? schema.required("Client ID is required") : schema
            ),
            "client-secret": Yup.string().when("enabled", ([enabled], schema) =>
                enabled ? schema.required("Client Secret is required") : schema
            ),
            "issuer-url": Yup.string().when("enabled", ([enabled], schema) =>
                enabled ? schema.required("Issuer URL is required") : schema
            ),
            "authorize-url": Yup.string().when("enabled", ([enabled], schema) =>
                enabled ? schema.required("Authorize URL is required") : schema
            ),
            "token-url": Yup.string().when("enabled", ([enabled], schema) =>
                enabled ? schema.required("Token URL is required") : schema
            ),
            "userinfo-url": Yup.string().when("enabled", ([enabled], schema) =>
                enabled ? schema.required("Userinfo URL is required") : schema
            ),
            "logout-url": Yup.string().when("enabled", ([enabled], schema) =>
                enabled ? schema.required("Logout URL is required") : schema
            ),
            "jwks-url": Yup.string().when("enabled", ([enabled], schema) =>
                enabled ? schema.required("JWKS URL is required") : schema
            )
        })
    })
});

const SecurityConfiguration = withConfigPage(SecurityManagementLayout, "Security", validationSchema);

export function SecurityManagement() {
    return <SecurityConfiguration/>;
}
