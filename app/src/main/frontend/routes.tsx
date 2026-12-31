import SsoErrorView from "Frontend/views/SsoErrorView";
import LoginView from "Frontend/views/LoginView";
import LoginRedirectView from "Frontend/views/LoginRedirectView";
import MainLayout from "Frontend/views/MainLayout";
import HomeView from "Frontend/views/HomeView";
import PluginSetupView from "Frontend/views/PluginSetupView";
import SetupView from "Frontend/views/SetupView";
import AppearanceView from "Frontend/components/theming/AppearanceView";
import App from "Frontend/App";
import {GameManagement} from "Frontend/components/administration/GameManagement";
import {UserManagement} from "Frontend/components/administration/UserManagement";
import ProfileManagement from "Frontend/components/administration/ProfileManagement";
import CredentialManagement from "Frontend/components/CredentialManagement";
import AccountManagement from "Frontend/components/AccountManagement";
import {SecurityManagement} from "Frontend/components/administration/SecurityManagement";
import {AdministrationView} from "Frontend/views/AdministrationView";
import {ProfileView} from "Frontend/views/ProfileView";
import {MessageManagement} from "Frontend/components/administration/MessageManagement";
import {LogManagement} from "Frontend/components/administration/LogManagement";
import {TaskManagement} from "Frontend/components/administration/TaskManagement";
import PasswordResetView from "Frontend/views/PasswordResetView";
import EmailConfirmationView from "Frontend/views/EmailConfirmationView";
import InvitationRegistrationView from "Frontend/views/InvitationRegistrationView";
import PluginManagement from "Frontend/components/administration/PluginManagement";
import {SystemManagement} from "Frontend/components/administration/SystemManagement";
import GameView from "Frontend/views/GameView";
import LibraryManagementView from "Frontend/views/LibraryManagementView";
import SearchView from "Frontend/views/SearchView";
import GameBrowseView from "Frontend/views/GameBrowseView";
import {RouterConfigurationBuilder} from "@vaadin/hilla-file-router/runtime.js";
import NotFoundView from "Frontend/views/NotFoundView.tsx";
import ErrorView from "Frontend/views/ErrorView";
import GameRequestView from "Frontend/views/GameRequestView";
import {ReviewManagement} from "Frontend/components/administration/ReviewManagement";
import {GameRequestManagement} from "Frontend/components/administration/GameRequestManagement";
import {DownloadManagement} from "Frontend/components/administration/DownloadManagement";
import CollectionManagementView from "Frontend/views/CollectionManagementView";
import CollectionsView from "Frontend/views/CollectionsView";
import DiscoverView from "Frontend/views/DiscoverView";

export const {router, routes} = new RouterConfigurationBuilder()
    .withReactRoutes([
        {
            element: <App/>,
            errorElement: <ErrorView/>,
            children: [
                {path: 'loginredirect', element: <LoginRedirectView/>},
                {
                    element: <MainLayout/>,
                    children: [
                        {
                            index: true,
                            element: <HomeView/>
                        },
                        {
                            path: 'search',
                            element: <SearchView/>,
                            handle: {title: 'Search'}
                        },
                        {
                            path: '/requests',
                            element: <GameRequestView/>,
                            handle: {title: 'Game requests'}
                        },
                        {
                            path: 'library/:libraryId',
                            element: <GameBrowseView/>
                        },
                        {path: 'collections', element: <CollectionsView/>, handle: {title: 'Collections'}},
                        {path: 'discover', element: <DiscoverView/>, handle: {title: 'Discover', loginRequired: true}},
                        {
                            path: 'collections/:collectionId/manage', element: <CollectionManagementView owned/>,
                            handle: {title: 'Manage Collection', loginRequired: true}
                        },
                        {
                            path: 'collection/:collectionId',
                            element: <GameBrowseView/>
                        },
                        {
                            path: 'game/:gameId',
                            element: <GameView/>
                        },
                        {
                            path: 'settings',
                            element: <ProfileView/>,
                            handle: {title: 'Profile', loginRequired: true},
                            children: [
                                {
                                    path: 'profile',
                                    element: <ProfileManagement/>,
                                    handle: {title: 'Profile Settings'}
                                },
                                {
                                    path: 'appearance',
                                    element: <AppearanceView/>,
                                    handle: {title: 'Appearance'}
                                },
                                {
                                    path: 'tokens',
                                    element: <CredentialManagement/>,
                                    handle: {title: 'Personal access tokens'}
                                },
                                {
                                    path: 'account-management',
                                    element: <AccountManagement/>,
                                    handle: {title: 'Manage account'}
                                }
                            ]
                        },
                        {
                            path: 'administration',
                            element: <AdministrationView/>,
                            handle: {title: 'Administration', loginRequired: true},
                            children: [
                                {
                                    path: 'games',
                                    element: <GameManagement/>,
                                    handle: {title: 'Administration - Games'}
                                },
                                {
                                    path: 'games/library/:libraryId',
                                    element: <LibraryManagementView/>,
                                    handle: {title: 'Administration - Library'}
                                },
                                {
                                    path: 'games/collection/:collectionId',
                                    element: <CollectionManagementView/>,
                                    handle: {title: 'Administration - Collection'}
                                },
                                {
                                    path: 'requests',
                                    element: <GameRequestManagement/>,
                                    handle: {title: 'Administration - Game Requests'}
                                },
                                {
                                    path: 'social',
                                    element: <ReviewManagement/>,
                                    handle: {title: 'Administration - Social'}
                                },
                                {
                                    path: 'downloads',
                                    element: <DownloadManagement/>,
                                    handle: {title: 'Administration - Downloads'}
                                },
                                {
                                    path: 'users',
                                    element: <UserManagement/>,
                                    handle: {title: 'Administration - Users'}
                                },
                                {
                                    path: 'security',
                                    element: <SecurityManagement/>,
                                    handle: {title: 'Administration - Security'}
                                },
                                {
                                    path: 'api-keys',
                                    element: <CredentialManagement service/>,
                                    handle: {title: 'Administration - API keys'}
                                },
                                {
                                    path: 'messages',
                                    element: <MessageManagement/>,
                                    handle: {title: 'Administration - Messages'}
                                },
                                {
                                    path: 'plugins',
                                    element: <PluginManagement/>,
                                    handle: {title: 'Administration - Plugins'}
                                },
                                {
                                    path: 'tasks',
                                    element: <TaskManagement/>,
                                    handle: {title: 'Administration - Tasks'}
                                },
                                {
                                    path: 'logs',
                                    element: <LogManagement/>,
                                    handle: {title: 'Administration - Logs'}
                                },
                                {
                                    path: 'system',
                                    element: <SystemManagement/>,
                                    handle: {title: 'Administration - System'}
                                }
                            ]
                        }
                    ]
                },
                {
                    path: 'login/sso-error',
                    element: <SsoErrorView/>,
                    handle: {title: 'SSO sign-in failed'}
                },
                {
                    path: 'login',
                    element: <LoginView/>,
                    handle: {title: 'Login'}
                },
                {
                    path: 'setup/plugins',
                    element: <PluginSetupView/>,
                    handle: {title: 'Choose plugins', loginRequired: true, rolesAllowed: ['ROLE_ADMIN']}
                },
                {
                    path: 'setup',
                    element: <SetupView/>,
                    handle: {title: 'Setup'}
                },
                {
                    path: 'accept-invitation',
                    element: <InvitationRegistrationView/>,
                    handle: {title: 'You have been invited to Gameyfin!'}
                },
                {
                    path: 'reset-password',
                    element: <PasswordResetView/>,
                    handle: {title: 'Reset Password'}
                },
                {
                    path: 'confirm-email',
                    element: <EmailConfirmationView/>,
                    handle: {title: 'Confirm Email'}
                },
                {
                    path: '*',
                    element: <NotFoundView/>,
                    handle: {title: 'Error'}
                }
            ]
        }
    ])
    .protect("/loginredirect")
    .build();
