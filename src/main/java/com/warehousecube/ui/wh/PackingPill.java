package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Pill;
import com.warehousecube.ui.kit.Tone;

/** The packing status of a line, an order or a pallet: "Packed" in green, "In Packing" in amber. */
public class PackingPill extends Pill {
    public PackingPill(String status) {
        super(Tone.WARNING, "");
        status(status);
    }

    /** Show another status ({@code packed} or {@code in_packing}). */
    public PackingPill status(String status) {
        tone("packed".equals(status) ? Tone.SUCCESS : Tone.WARNING);
        String words = Labels.PACKING_LABEL.get(status);
        setText(words == null ? "" : words);
        return this;
    }

    @Override
    public PackingPill tid(String id) {
        super.tid(id);
        return this;
    }
}
