package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Pill;
import com.warehousecube.ui.kit.Tone;

/** The loading status of a pallet: Not Ready, Ready to Load, Assigned, Loaded or Exception. */
public class LoadingPill extends Pill {
    public LoadingPill(String status) {
        super(Tone.NEUTRAL, "");
        status(status);
    }

    /** Show another status ({@code not_ready}, {@code ready}, {@code assigned}, {@code loaded}, {@code exception}). */
    public LoadingPill status(String status) {
        Tone tone = Labels.LOADING_TONE.get(status);
        tone(tone == null ? Tone.NEUTRAL : tone);
        String words = Labels.LOADING_LABEL.get(status);
        setText(words == null ? "" : words);
        return this;
    }

    @Override
    public LoadingPill tid(String id) {
        super.tid(id);
        return this;
    }
}
