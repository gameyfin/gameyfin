import {Button, Modal, Spinner, useOverlayState} from "@heroui/react";
import {SparkleIcon} from "@phosphor-icons/react";
import {useEffect, useState} from "react";
import ResponsiveDialog from "Frontend/components/layout/ResponsiveDialog";
import CollectionCreationModal from "Frontend/components/general/modals/CollectionCreationModal";
import {CollectionEndpoint} from "Frontend/generated/endpoints";
import type SmartCollectionSuggestion
    from "Frontend/generated/org/gameyfin/app/collections/dto/SmartCollectionSuggestion";
import SmartSuggestionSource from "Frontend/generated/org/gameyfin/app/collections/dto/SmartSuggestionSource";

export default function SmartCollectionSuggestions() {
    const modal = useOverlayState();
    const [suggestions, setSuggestions] = useState<SmartCollectionSuggestion[]>();
    const [selected, setSelected] = useState<SmartCollectionSuggestion>();
    const [error, setError] = useState(false);
    const [attempt, setAttempt] = useState(0);

    useEffect(() => {
        if (!modal.isOpen) return;
        let active = true;
        setSuggestions(undefined);
        setError(false);
        void CollectionEndpoint.getSmartSuggestions().then(result => {
            if (active) setSuggestions(result);
        }).catch(() => {
            if (active) setError(true);
        });
        return () => {
            active = false;
        };
    }, [modal.isOpen, attempt]);

    return <>
        <Button type="button" variant="secondary" className="mb-4" onPress={modal.open}>
            <SparkleIcon aria-hidden="true"/>Smart suggestions
        </Button>
        <Modal>
            <Modal.Backdrop isOpen={modal.isOpen} onOpenChange={modal.setOpen}>
                <ResponsiveDialog size="lg" scroll="inside">
                    <Modal.Dialog>
                        <Modal.CloseTrigger/>
                        <Modal.Header><Modal.Heading>Smart suggestions</Modal.Heading></Modal.Header>
                        <Modal.Body>
                            {!suggestions && !error && <Spinner aria-label="Finding series collections"/>}
                            {error && <div role="alert" className="flex flex-col items-start gap-3">
                                <p>Could not load smart suggestions.</p>
                                <Button type="button" variant="secondary"
                                        onPress={() => setAttempt(value => value + 1)}>
                                    Retry
                                </Button>
                            </div>}
                            {suggestions?.length === 0 && <p className="text-muted">
                                No series suggestions found.
                                Add more games or refresh their metadata to discover series.
                            </p>}
                            <ul className="flex flex-col gap-3">
                                {suggestions?.map(suggestion =>
                                    <li key={suggestion.name}
                                        className="flex flex-wrap items-center justify-between gap-3 rounded-xl bg-surface-secondary p-4">
                                        <div className="min-w-0">
                                            <h3 className="font-semibold">{suggestion.name}</h3>
                                            <p className="text-sm text-muted">
                                                {suggestion.source === SmartSuggestionSource.OFFICIAL
                                                    ? "Official series metadata" : "Shared title and developer or publisher"}
                                            </p>
                                            <p className="text-sm">{`${suggestion.matching.toLocaleString()} games`}</p>
                                        </div>
                                        <Button type="button" variant="secondary"
                                                aria-label={`Review ${suggestion.name}`}
                                                onPress={() => {
                                                    setSelected(suggestion);
                                                    modal.close();
                                                }}>
                                            Review
                                        </Button>
                                    </li>)}
                            </ul>
                        </Modal.Body>
                    </Modal.Dialog>
                </ResponsiveDialog>
            </Modal.Backdrop>
        </Modal>
        <CollectionCreationModal suggestion={selected} isOpen={!!selected}
                                 onOpenChange={open => !open && setSelected(undefined)}/>
    </>;
}
