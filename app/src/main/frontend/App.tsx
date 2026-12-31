import {Outlet, useHref, useLocation, useNavigate} from 'react-router';
import "./main.css";
import {RouterProvider, Toast} from "@heroui/react";
import {ThemeProvider as NextThemesProvider} from "next-themes";
import {applyAccentTheme, getStoredAccentTheme, injectThemeStyles} from "Frontend/theming/themes";
import {AuthProvider, useAuth} from "Frontend/util/auth";
import {IconContext} from "@phosphor-icons/react";
import client from "Frontend/generated/connect-client.default";
import {ErrorHandlingMiddleware} from "Frontend/util/middleware";
import {isSsoErrorPage} from "Frontend/util/login";
import {initializeLibraryState} from "Frontend/state/LibraryState";
import {initializeGameState} from "Frontend/state/GameState";
import {initializeTaskState, resetTaskState} from "Frontend/state/TaskState";
import {initializePluginState} from "Frontend/state/PluginState";
import {isAdmin} from "Frontend/util/utils";
import {useRouteMetadata} from "Frontend/util/routing";
import {useCallback, useEffect, useLayoutEffect} from "react";
import {initializeGameRequestState} from "Frontend/state/GameRequestState";
import {initializePlatformState} from "Frontend/state/PlatformState";
import {initializeDownloadSessionState, resetDownloadSessionState} from "Frontend/state/DownloadSessionState";
import {initializeUserState, resetUserState} from "Frontend/state/UserState";
import {initializeNotificationState, resetNotificationState} from "Frontend/state/NotificationState";
import {initializeCollectionState, resetCollectionState} from "Frontend/state/CollectionState";
import {initializeConfigState, resetConfigState} from "Frontend/state/ConfigState";

// Generate & inject the per-theme CSS custom property overrides once, before first render
injectThemeStyles();
// Apply the last used accent theme (or the default) immediately to avoid an unstyled flash and to
// keep the theme on logged-out views; MainLayout will override this with the user's persisted
// preference once loaded.
applyAccentTheme(getStoredAccentTheme("gameyfin-violet"));

export default function App() {
    client.middlewares = [ErrorHandlingMiddleware];

    const navigate = useNavigate();
    const reactRouterUseHref = useHref;
    // Fixes an issue where external links would be treated as internal links
    const safeUseHref = useCallback(
        (href: string) => /^https?:\/\//i.test(href) ? href : reactRouterUseHref(href),
        [reactRouterUseHref]
    );
    const routeMetadata = useRouteMetadata();

    useEffect(() => {
        document.title = routeMetadata?.title ?? "Gameyfin";
    }, [routeMetadata, window.location.href]);

    return (
        <RouterProvider navigate={navigate} useHref={safeUseHref}>
            <div className="size-full">
                <NextThemesProvider attribute="class" defaultTheme="dark">
                    <AuthProvider>
                        <ViewWithAuth/>
                    </AuthProvider>
                </NextThemesProvider>
            </div>
        </RouterProvider>
    );
}

function ViewWithAuth() {
    const auth = useAuth();
    const navigate = useNavigate();
    const {pathname} = useLocation();
    const isSetupRoute = pathname === "/setup" || pathname === "/setup/";
    const isInvitationRoute = pathname === "/accept-invitation" || pathname === "/accept-invitation/";
    const canSynchronize = !isSetupRoute && !isInvitationRoute && !isSsoErrorPage(pathname);
    const canLoadCollections = canSynchronize && !pathname.startsWith("/login");
    const identity = `${auth.state.user?.id ?? "anonymous"}:${[...(auth.state.user?.roles ?? [])].sort().join(",")}`;

    useLayoutEffect(() => {
        if (!canLoadCollections || auth.state.initializing || auth.state.loading) return;
        initializeCollectionState(Boolean(auth.state.user));
        return resetCollectionState;
    }, [identity, auth.state.initializing, auth.state.loading, canLoadCollections]);

    useEffect(() => {
        // Public account flows must work without protected application data.
        if (!canSynchronize || auth.state.initializing || auth.state.loading) return;

        // The persistent cache is bound to the user and its roles, so cached data never leaks between users
        const user = auth.state.user;
        const cacheIdentity = `${user?.id ?? "anonymous"}:${[...(user?.roles ?? [])].sort().join(",")}`;

        initializeLibraryState(cacheIdentity);
        initializePlatformState();
        initializeGameRequestState();
        initializePluginState();
        initializeGameState(cacheIdentity);
        if (user) initializeNotificationState(cacheIdentity);
        else resetNotificationState();

        if (isAdmin(auth)) {
            initializeConfigState();
            initializeTaskState();
            initializeDownloadSessionState();
            initializeUserState(cacheIdentity);
        } else {
            resetUserState();
            resetTaskState();
            resetDownloadSessionState();
            if (window.location.pathname.startsWith("/administration")) navigate("/", {replace: true});
        }
        return () => {
            resetNotificationState();
            resetConfigState();
            resetUserState();
            resetTaskState();
            resetDownloadSessionState();
        };
    }, [identity, auth.state.initializing, auth.state.loading, canSynchronize]);

    return <>
        <IconContext.Provider value={{size: 20}}>
            <Outlet/>
            <Toast.Provider placement="bottom end"/>
        </IconContext.Provider>
    </>;
}
