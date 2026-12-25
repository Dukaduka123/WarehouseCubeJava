package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Callout;
import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Store;

/** The backend's refusal to work out the pallet figures, as a red notice. It takes no room while there is none. */
public class WhError extends Callout {
    /** The heading of the notice. */
    public static final String TITLE = "The pallet figures could not be worked out";

    public WhError(Store store) {
        super(Tone.DANGER, TITLE);
        tid("wh-error");
        show(null);
        Ui.watch(this, store.select(AppState::whError), this::show);
    }

    private void show(String error) {
        boolean on = error != null && !error.isEmpty();
        setVisible(on);
        setManaged(on);
        body(on ? error : null);
    }
}
