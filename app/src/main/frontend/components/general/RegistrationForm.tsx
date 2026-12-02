import {Button, Surface} from "@heroui/react";
import {Form, Formik, FormikConfig} from "formik";
import {ReactNode, useId} from "react";
import * as Yup from "yup";
import Input from "Frontend/components/general/input/Input";
import GameyfinLogo from "Frontend/components/theming/GameyfinLogo";

export type RegistrationValues = {
    username: string;
    email: string;
    password: string;
    passwordRepeat: string;
};

interface RegistrationFormProps {
    emailRequired: boolean;
    invitationEmail?: string;
    onSubmit: FormikConfig<RegistrationValues>["onSubmit"];
    children: (fields: ReactNode, submitButton: ReactNode) => ReactNode;
}

export function RegistrationHeader({children}: {children: ReactNode}) {
    return (
        <Surface variant="secondary"
                 className="flex w-full flex-col items-start gap-4 rounded-2xl bg-linear-to-br from-accent-soft to-surface-secondary p-5 sm:p-6">
            <span aria-hidden="true" className="grid size-12 place-items-center rounded-xl bg-surface">
                <GameyfinLogo className="size-7 fill-accent"/>
            </span>
            <div className="flex flex-col gap-1">
                {children}
                <p className="text-sm text-muted">
                    Track what you play and build your own game collections.
                </p>
            </div>
        </Surface>
    );
}

export default function RegistrationForm({
                                             emailRequired,
                                             invitationEmail,
                                             onSubmit,
                                             children
                                         }: RegistrationFormProps) {
    const passwordHintId = useId();
    const isInvitation = invitationEmail !== undefined;
    const emailSchema = Yup.string().trim().email();

    return (
        <Formik
            enableReinitialize={isInvitation}
            initialValues={{username: "", email: invitationEmail ?? "", password: "", passwordRepeat: ""}}
            onSubmit={onSubmit}
            validationSchema={Yup.object({
                username: Yup.string().required("Required"),
                password: Yup.string().min(8, "Password must be at least 8 characters long").required("Required"),
                email: emailRequired ? emailSchema.required("Required") : emailSchema,
                passwordRepeat: Yup.string().equals([Yup.ref("password")], "Passwords do not match").required("Required")
            })}
        >
            {({isSubmitting, isValid}) => (
                <Form noValidate>
                    {children(
                        <div className="flex flex-col gap-1">
                            <Input label="Username" name="username" type="text" autoComplete="username" isRequired/>
                            <Input label="Email" name="email" type="email" autoComplete="email"
                                   isRequired={emailRequired} isDisabled={isInvitation}/>
                            <p id={passwordHintId} className="mb-1 text-sm text-muted">
                                Use at least 8 characters for your password.
                            </p>
                            <div className="grid gap-x-4 gap-y-1 sm:grid-cols-2">
                                <Input label="Password" name="password" type="password" autoComplete="new-password"
                                       aria-describedby={passwordHintId} isRequired/>
                                <Input label="Confirm password" name="passwordRepeat" type="password"
                                       autoComplete="new-password" isRequired/>
                            </div>
                        </div>,
                        <Button variant="primary" type="submit" isPending={isSubmitting}
                                isDisabled={isInvitation && !isValid}>
                            Create account
                        </Button>
                    )}
                </Form>
            )}
        </Formik>
    );
}
