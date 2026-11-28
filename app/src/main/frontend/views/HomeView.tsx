import {CoverRow} from "Frontend/components/general/covers/CoverRow";
import {useSnapshot} from "valtio/react";
import {libraryState} from "Frontend/state/LibraryState";
import {gameState} from "Frontend/state/GameState";
import React, {useMemo} from "react";
import {useGamesByCollectionId} from "Frontend/state/derived";
import {collectionState} from "Frontend/state/CollectionState";
import CollectionDto from "Frontend/generated/org/gameyfin/app/collections/dto/CollectionDto";
import CollectionKind from "Frontend/generated/org/gameyfin/app/collections/entities/CollectionKind";
import {StartPageDisplayCard} from "Frontend/components/general/cards/StartPageDisplayCard";
import {Link, Spinner} from "@heroui/react";
import {CaretRightIcon, FolderOpenIcon} from "@phosphor-icons/react";
import {useAuth} from "Frontend/util/auth";
import {isAdmin} from "Frontend/util/utils";
import {useMyPlayStatuses} from "Frontend/state/useMyPlayStatuses";

export default function HomeView() {
    const auth = useAuth();
    const memberId = auth.state.user?.id;
    const librariesState = useSnapshot(libraryState);
    const collectionsState = useSnapshot(collectionState);
    const gamesState = useSnapshot(gameState);
    const gamesByLibrary = gamesState.gamesByLibraryId;
    const gamesByCollection = useGamesByCollectionId();
    const playStatuses = useMyPlayStatuses()?.statuses;

    const filteredAndSortedLibraries = useMemo(() =>
            librariesState.sorted
                .filter(library => library.metadata!.displayOnHomepage)
                .filter(library =>
                    gamesByLibrary[library.id] && gamesByLibrary[library.id].length > 0
                ),
        [librariesState.sorted, gamesByLibrary]
    );

    const filteredAndSortedCollections = useMemo(() =>
            collectionsState.sorted
                .filter(collection => collection.metadata!.displayOnHomepage)
                .filter(collection =>
                    gamesByCollection[collection.id] && gamesByCollection[collection.id].length > 0
                ),
        [collectionsState.sorted, gamesByCollection]
    );

    const favourites = filteredAndSortedCollections
        .filter(collection => collection.kind === CollectionKind.FAVOURITES)
        .sort((a, b) => Number(b.ownerId === memberId) - Number(a.ownerId === memberId));
    const otherCollections = filteredAndSortedCollections.filter(collection => collection.kind !== CollectionKind.FAVOURITES);
    const homepageItems = [...favourites, ...filteredAndSortedLibraries, ...otherCollections].map(item => ({
        item,
        link: `/${"kind" in item ? "collection" : "library"}/${item.id}`
    }));

    const getSortedLibraryGames = (libraryId: number) => {
        const games = gamesByLibrary[libraryId] || [];
        return [...games].sort((a, b) => {
            const dateA = new Date(a.createdAt).getTime();
            const dateB = new Date(b.createdAt).getTime();
            return dateB - dateA;
        });
    };

    const getSortedCollectionGames = (collection: CollectionDto) => {
        const games = gamesByCollection[collection.id] || [];
        const gamesAddedAt = collection.metadata?.gamesAddedAt || {};

        return [...games].sort((a, b) => {
            const dateA = gamesAddedAt[a.id.toString()]
                ? new Date(gamesAddedAt[a.id.toString()]).getTime()
                : 0;
            const dateB = gamesAddedAt[b.id.toString()]
                ? new Date(gamesAddedAt[b.id.toString()]).getTime()
                : 0;
            return dateB - dateA;
        });
    };

    const allStatesLoaded = librariesState.isLoaded && collectionsState.isLoaded && gamesState.isLoaded;

    if (!allStatesLoaded) {
        return (
            <div className="flex flex-col items-center justify-center h-[70vh] text-center gap-4">
                <Spinner size="lg"/>
                <p className="text-xl font-semibold text-muted">Loading...</p>
            </div>
        );
    }

    if (homepageItems.length === 0) {
        return (
            <div className="flex flex-col items-center justify-center h-[70vh] text-center gap-4">
                <FolderOpenIcon size={64} className="text-muted"/>
                <p className="text-xl font-semibold text-muted">Nothing here yet</p>
                {isAdmin(auth) ? (
                    <>
                        <p className="text-muted max-w-lg">
                            Get started by adding libraries and games in the{" "}
                            <Link href="/administration/games" className="underline">
                                administration panel
                            </Link>.
                        </p>
                    </>
                ) : (
                    <>
                        <p className="text-muted max-w-md">
                            There is currently no content available. Check back later!
                        </p>
                    </>
                )}
            </div>
        );
    }

    return (
        <div className="w-full">
            <div className="flex flex-col gap-4">
                <div className="flex flex-col gap-2">
                    <Link href="/search"
                          className="flex flex-row gap-1 w-fit items-baseline text-foreground hover:underline">
                        <p className="text-2xl font-bold mb-4">All games</p>
                        <CaretRightIcon weight="bold" size={16}/>
                    </Link>
                    <div className="grid gap-4 grid-cols-[repeat(auto-fill,minmax(min(100%,353px),1fr))]">
                        {homepageItems.map(({item, link}) => (
                            <StartPageDisplayCard key={link} item={item}/>
                        ))}
                    </div>
                </div>
                {homepageItems.map(({item, link}) => (
                    <CoverRow key={link} title={item.name}
                              games={"kind" in item ? getSortedCollectionGames(item) : getSortedLibraryGames(item.id)}
                              playStatuses={playStatuses}
                              link={link}
                    />
                ))}
            </div>
        </div>
    );
}
