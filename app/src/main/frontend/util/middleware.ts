import {Middleware, MiddlewareContext, MiddlewareNext} from '@vaadin/hilla-frontend';
import {toast} from "@heroui/react";
import {isSsoErrorPage, redirectToLogin} from "Frontend/util/login";

export const ErrorHandlingMiddleware: Middleware = async function (
    context: MiddlewareContext,
    next: MiddlewareNext
) {
    const {endpoint, method} = context;

    let originalResponse = (await next(context));

    if (!originalResponse.ok) {
        // .clone() is necessary because response.json() is one-time only and Hilla accesses it in its internal error handler
        // @see https://developer.mozilla.org/en-US/docs/Web/API/Response/clone
        let response: Response = originalResponse.clone();

        // Session expired: redirect to the login page (or the SSO provider if SSO is enabled)
        if (originalResponse.status == 401 || (originalResponse.status == 403 && !(await isJson(response)))) {
            const {pathname} = window.location;
            // A late response after a rejected link must not start a fresh provider login.
            if (!isSsoErrorPage(pathname) && !["/login", "/login/", "/setup", "/setup/", "/loginredirect"].includes(pathname)) {
                redirectToLogin();
            }
            return originalResponse;
        }

        //Ignore calls to UserEndpoint.getUserInfo since they are managed by Hilla and called on initial load
        if (endpoint == "UserEndpoint" && method == "getUserInfo") return originalResponse;

        let json: any = await response.json();

        if (json.type == "dev.hilla.exception.EndpointException" || json.type == "com.vaadin.hilla.exception.EndpointException") {
            toast.danger("Error", {
                description: json.message
            })
        } else {
            toast.danger("Error", {
                description: `${endpoint}.${method}`
            })
        }
    }

    return originalResponse;
}

async function isJson(response: Response): Promise<boolean> {
    try {
        await response.clone().json();
        return true;
    } catch {
        return false;
    }
}
