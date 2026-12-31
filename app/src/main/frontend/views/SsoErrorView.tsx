import {Button, Card} from "@heroui/react";
import {LinkBreakIcon, SignInIcon} from "@phosphor-icons/react";
import {useSearchParams} from "react-router";

function failureMessage(reason: string | null) {
    switch (reason) {
        case "already-linked":
            return {
                title: "SSO account already linked",
                detail: "This SSO account belongs to another Gameyfin account. Each SSO account can only be linked once. Neither account was changed.",
                action: "Sign in with your local password, then choose Link SSO account in My Profile → Security and use a different SSO account. If the existing link is unexpected, contact your Gameyfin administrator."
            };
        case "invalid-request":
        case "link-failed":
            return {
                title: "Couldn’t link your SSO account",
                detail: reason === "invalid-request"
                    ? "The link request expired or didn’t match this sign-in."
                    : "Gameyfin couldn’t complete the link. Your account may have changed, or the provider’s username or email may already be in use.",
                action: "Sign in locally and restart linking from My Profile → Security. Complete sign-in within five minutes."
            };
        case "account-conflict":
            return {
                title: "Account details already in use",
                detail: "The username or email from your SSO provider matches an existing Gameyfin account.",
                action: "If it’s yours, sign in locally and select Link SSO account in My Profile → Security. Otherwise, contact your Gameyfin administrator."
            };
        default:
            return {
                title: "SSO sign-in failed",
                detail: reason === "missing-email" || reason === "invalid-email"
                    ? "Your SSO provider didn’t supply a valid email address."
                    : "Gameyfin couldn’t verify your SSO identity.",
                action: "Contact your Gameyfin administrator to check the identity provider settings."
            };
    }
}

export default function SsoErrorView() {
    const [params] = useSearchParams();
    const {title, detail, action} = failureMessage(params.get("reason"));
    return (
        <main className="flex min-h-dvh w-full p-4 gradient-primary">
            <Card className="m-auto w-full max-w-lg p-5 sm:p-10">
                <Card.Header className="flex flex-col items-center gap-5">
                    <img className="h-20" src="/images/Logo.svg" alt="Gameyfin"/>
                    <LinkBreakIcon className="text-warning" size={36} aria-hidden="true"/>
                    <h1 className="text-center text-2xl font-bold">{title}</h1>
                </Card.Header>
                <Card.Content className="flex flex-col gap-4 py-4">
                    <p>{detail}</p>
                    <p className="text-muted">{action}</p>
                </Card.Content>
                <Card.Footer>
                    <Button className="w-full" onPress={() => window.location.replace("/login?direct=1")}>
                        <SignInIcon aria-hidden="true"/>
                        Return to local sign-in
                    </Button>
                </Card.Footer>
            </Card>
        </main>
    );
}
