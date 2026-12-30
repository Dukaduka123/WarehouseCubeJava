package com.warehousecube.scan.link;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The address the desktop program shows for phones: {@code http://<address>:<port>/l/<token>/}.
 * Only such an address is accepted, and only on a local network (10.x, 172.16–31.x, 192.168.x):
 * a code from anywhere else, or a link someone made up, is not an address the app talks to.
 */
public final class DeskAddress {
    private static final Pattern FORM = Pattern.compile("^http://(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3}):(\\d{1,5})/l/([A-Za-z0-9_-]{16,64})/?(?:[?#].*)?$");

    public String host;
    public final int port;
    public final String token;

    private DeskAddress(String host, int port, String token) {
        this.host = host;
        this.port = port;
        this.token = token;
    }

    /** The address in a text (what a QR code or a link holds); null when it is none. */
    public static DeskAddress parse(String text) {
        if (text == null) {
            return null;
        }
        Matcher m = FORM.matcher(text.trim());
        if (!m.matches()) {
            return null;
        }
        int[] part = new int[4];
        for (int i = 0; i < 4; i++) {
            part[i] = Integer.parseInt(m.group(i + 1));
            if (part[i] > 255) {
                return null;
            }
        }
        boolean local = part[0] == 10 || part[0] == 192 && part[1] == 168 || part[0] == 172 && part[1] >= 16 && part[1] <= 31;
        int port = Integer.parseInt(m.group(5));
        if (!local || port < 1 || port > 65535) {
            return null;
        }
        return new DeskAddress(part[0] + "." + part[1] + "." + part[2] + "." + part[3], port, m.group(6));
    }

    /** The address with the stroke at its end: requests are named after it. */
    public String base() {
        return "http://" + host + ":" + port + "/l/" + token + "/";
    }

    /** For showing: the computer without the token. */
    public String shown() {
        return host + ":" + port;
    }

    @Override
    public String toString() {
        return base();
    }
}
