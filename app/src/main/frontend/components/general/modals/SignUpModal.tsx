import ResponsiveDialog from "Frontend/components/layout/ResponsiveDialog";
import React, {useEffect, useState} from "react";
import {Button, Modal, toast} from "@heroui/react";
import {MessageEndpoint, RegistrationEndpoint} from "Frontend/generated/endpoints";
import UserRegistrationDto from "Frontend/generated/org/gameyfin/app/users/dto/UserRegistrationDto";
import RegistrationForm, {RegistrationHeader} from "Frontend/components/general/RegistrationForm";

interface SignUpModalProps {
    isOpen: boolean;
    onOpenChange: (isOpen: boolean) => void;
}

export default function SignUpModal({
                                        isOpen,
                                        onOpenChange
                                    }: SignUpModalProps) {

    const [emailRequired, setEmailRequired] = useState(false);
    const [messagesEnabled, setMessagesEnabled] = useState(false);

    useEffect(() => {
        if (!isOpen) return;
        let active = true;
        RegistrationEndpoint.isEmailRequired().then(
            required => {
                if (active) setEmailRequired(required);
            },
            () => {
                if (active) setEmailRequired(false);
            }
        );
        MessageEndpoint.isEnabled().then(
            enabled => {
                if (active) setMessagesEnabled(enabled);
            },
            () => {
                if (active) setMessagesEnabled(false);
            }
        );
        return () => {
            active = false;
        };
    }, [isOpen]);

    async function signUp(registration: UserRegistrationDto, onClose: () => void) {
        try {
            await RegistrationEndpoint.registerUser({
                username: registration.username,
                password: registration.password,
                email: registration.email
            });

            onClose();

            toast.success("Registration submitted", {
                description: registration.email?.trim() && messagesEnabled
                    ? "Check your inbox for further instructions."
                    : "If approval is required, your administrator must activate your account."
            });
        } catch (_) {
            toast.danger("Registration failed", {
                description: "An error occurred while registering your account."
            });
            return;
        }
    }

    return (
        <Modal>
            <Modal.Backdrop isOpen={isOpen} onOpenChange={onOpenChange}>
                <ResponsiveDialog size="md" placement="center">
                    <Modal.Dialog>
                        {({close}) => (
                            <RegistrationForm
                                emailRequired={emailRequired}
                                onSubmit={async (values, {setFieldError}) => {
                                    const usernameAvailable = await RegistrationEndpoint.isUsernameAvailable(values.username);
                                    if (!usernameAvailable) {
                                        setFieldError("username", "Username already taken");
                                        return;
                                    }
                                    await signUp(values, close);
                                }}
                            >
                                {(fields, submitButton) => <>
                                    <Modal.Body>
                                        <Modal.Header className="mb-4">
                                            <RegistrationHeader>
                                                <Modal.Heading className="text-2xl font-semibold">
                                                    Create your Gameyfin account
                                                </Modal.Heading>
                                            </RegistrationHeader>
                                        </Modal.Header>
                                        {fields}
                                    </Modal.Body>
                                    <Modal.Footer>
                                        <Button variant="tertiary" onPress={close}>
                                            Cancel
                                        </Button>
                                        {submitButton}
                                    </Modal.Footer>
                                </>}
                            </RegistrationForm>
                        )}
                    </Modal.Dialog>
                </ResponsiveDialog>
            </Modal.Backdrop>
        </Modal>
    );
}
