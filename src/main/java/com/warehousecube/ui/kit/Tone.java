package com.warehousecube.ui.kit;

/** The mood of a pill or a callout. Status is never colour alone: a tone brings its icon. */
public enum Tone {
    NEUTRAL("tone-neutral", null),
    INFO("tone-info", Lucide.INFO),
    SUCCESS("tone-success", Lucide.CIRCLE_CHECK),
    WARNING("tone-warning", Lucide.TRIANGLE_ALERT),
    DANGER("tone-danger", Lucide.CIRCLE_ALERT);

    final String cls;
    final Lucide icon;

    Tone(String cls, Lucide icon) {
        this.cls = cls;
        this.icon = icon;
    }

    /** The icon that goes with the tone, or null for neutral. */
    public Lucide icon() {
        return icon;
    }

    /** The tone for a name ("warning"); neutral for anything unknown. */
    public static Tone of(String name) {
        if (name != null) {
            for (Tone t : values()) {
                if (t.name().equalsIgnoreCase(name)) {
                    return t;
                }
            }
        }
        return NEUTRAL;
    }
}
