import {Card, Spinner, toast} from "@heroui/react";
import {Link, useNavigate, useSearchParams} from "react-router";
import {FormikHelpers} from "formik";
import RegistrationForm, {RegistrationHeader, RegistrationValues} from "Frontend/components/general/RegistrationForm";
import {RegistrationEndpoint} from "Frontend/generated/endpoints";
import {useAuth} from "Frontend/util/auth";
import React, {useEffect, useState} from "react";
import {WarningIcon} from "@phosphor-icons/react";
import UserInvitationAcceptanceResult
    from "Frontend/generated/org/gameyfin/app/users/enums/UserInvitationAcceptanceResult";

export default function InvitationRegistrationView() {
    const {login, state} = useAuth();
    const isSignedIn = Boolean(state.user);
    const isCheckingSession = state.initializing || state.loading;
    const [searchParams] = useSearchParams();
    const token = searchParams.get("token");
    const [invitation, setInvitation] = useState<{ token: string; email?: string; emailRequired?: boolean; error?: string }>();
    const email = invitation?.token === token ? invitation.email : undefined;
    const error = !token ? "Invalid invitation token" : invitation?.token === token ? invitation.error : undefined;
    const navigate = useNavigate();

    useEffect(() => {
        if (!token || isCheckingSession || isSignedIn) return;

        let active = true;
        setInvitation(undefined);
        Promise.all([
            RegistrationEndpoint.getInvitationRecipientEmail(token),
            RegistrationEndpoint.isEmailRequired().catch(() => false)
        ])
            .then(([email, emailRequired]) => {
                if (active) setInvitation(email
                    ? {token, email, emailRequired}
                    : {token, error: "Invalid invitation token"});
            })
            .catch(error => {
                if (active) setInvitation({
                    token,
                    error: error instanceof Error ? error.message : "Unable to validate invitation"
                });
            });

        return () => {
            active = false;
        };
    }, [token, isCheckingSession, isSignedIn]);

    async function register(values: RegistrationValues, {setFieldError}: FormikHelpers<RegistrationValues>) {
        if (!token || !email || isCheckingSession || isSignedIn) return;

        let result = await RegistrationEndpoint.acceptInvitation(token, {
            email: email,
            username: values.username,
            password: values.password
        });

        switch (result) {
            case UserInvitationAcceptanceResult.SUCCESS: {
                toast.success("Registration successful", {
                    description: "Your account has been created",
                });
                const loginResult = await login(values.username, values.password).catch(() => undefined);
                if (!loginResult || loginResult.error) {
                    toast.warning("Automatic login failed", {
                        description: "Your account has been created. Please log in with your new credentials.",
                    });
                    navigate("/login", {replace: true});
                } else {
                    window.location.replace("/");
                }
                break;
            }
            case UserInvitationAcceptanceResult.USERNAME_TAKEN:
                setFieldError("username", "Username is already taken");
                break;
            case UserInvitationAcceptanceResult.TOKEN_EXPIRED:
                setInvitation({token, error: "Invitation token has expired"});
                break;
            case UserInvitationAcceptanceResult.TOKEN_INVALID:
            default:
                setInvitation({token, error: "Invalid invitation token"});
                break;
        }
    }

    return (
        <div className="flex flex-row grow items-center justify-center min-h-dvh w-full p-4 gradient-primary">
            <Card className="w-full max-w-lg p-4 sm:p-6">
                <Card.Header className="mb-4">
                    <RegistrationHeader>
                        <h1 className="text-2xl font-semibold">Create your Gameyfin account</h1>
                    </RegistrationHeader>
                </Card.Header>
                <Card.Content>
                    {isCheckingSession ?
                        <div role="status" aria-label="Checking session" className="flex justify-center">
                            <Spinner/>
                        </div>
                        : isSignedIn ?
                        <div className="space-y-4 text-center">
                            <p>You are already signed in. To accept this invitation, open the link in a private window or sign out and reopen it.</p>
                            <Link to="/" className="text-accent underline">Back to home</Link>
                        </div>
                        : error ?
                        <p role="alert"
                           className="flex flex-row grow justify-center items-center gap-2 text-danger text-2xl font-bold">
                            <WarningIcon weight="fill"/>
                            {error}
                        </p>
                        : email ?
                            <RegistrationForm invitationEmail={email} emailRequired={invitation?.emailRequired === true}
                                              onSubmit={register}>
                                {(fields, submitButton) => <>
                                    {fields}
                                    <div className="mt-5 flex justify-end">{submitButton}</div>
                                </>}
                            </RegistrationForm>
                            :
                            <div role="status" aria-label="Validating invitation" className="flex justify-center">
                                <Spinner/>
                            </div>
                    }
                </Card.Content>
            </Card>
        </div>
    );
}
