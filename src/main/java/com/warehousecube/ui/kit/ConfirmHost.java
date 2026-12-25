package com.warehousecube.ui.kit;

import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.ConfirmRequest;
import com.warehousecube.ui.state.Store;

/**
 * The one confirmation dialog of the application: see {@code ask()} in the store. It shows
 * whatever question the state holds and gives the answer back.
 */
public final class ConfirmHost {
    private final Store store;
    private final AppRoot root;
    private AlertModal showing;
    private ConfirmRequest shown;

    private ConfirmHost(Store store, AppRoot root) {
        this.store = store;
        this.root = root;
    }

    /** Start showing the store's questions in a window. Done once, by the window. */
    public static ConfirmHost install(Store store, AppRoot root) {
        ConfirmHost host = new ConfirmHost(store, root);
        Ui.watch(root, store.select(AppState::confirm), host::show);
        return host;
    }

    private void show(ConfirmRequest request) {
        if (request == shown) {
            return;
        }
        shown = request;
        if (showing != null) {
            AlertModal old = showing;
            showing = null;
            old.close();
        }
        if (request == null) {
            return;
        }
        AlertModal modal = new AlertModal(request.title(), request.description()).tid("confirm-dialog");
        modal.cancelButton().tid("confirm-cancel");
        modal.actionButton().tid("confirm-ok");
        modal.actionButton().text(request.confirm() == null ? "Confirm" : request.confirm());
        modal.actionButton().variant(request.destructive() ? Btn.Variant.DANGER : Btn.Variant.DEFAULT);
        modal.actionButton().setOnAction(e -> store.answer(true));
        modal.onDismiss(() -> store.answer(false));
        showing = modal;
        modal.open(root);
    }
}
