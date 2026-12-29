package com.warehousecube.app;

import java.nio.charset.StandardCharsets;

/**
 * The few things of a photo's EXIF data that measuring needs: how the picture is turned, the
 * focal length, and whether it was zoomed. Reads a whole JPEG file or its EXIF segment alone
 * (the bytes that begin with {@code Exif\0\0}). Whatever is missing or cannot be read is null:
 * nothing is assumed.
 */
public final class Exif {
    private Exif() {
    }

    /**
     * @param orientation tag 0x0112, 1 to 8 (6 and 8: the picture is stored lying on its side)
     * @param focalMm the true focal length in millimetres (0x920A)
     * @param focal35 the focal length a 35 mm camera would need for the same view (0xA405)
     * @param zoom the digital zoom (0xA404); 1 or 0 means none
     * @param width the stored width in pixels (0xA002)
     * @param height the stored height in pixels (0xA003)
     */
    public record Info(Integer orientation, Double focalMm, Double focal35, Double zoom, Integer width, Integer height) {
        public static final Info NONE = new Info(null, null, null, null, null, null);

        /** Whether the stored picture lies on its side: its width is the height of what is shown. */
        public boolean turned() {
            return orientation != null && orientation >= 5 && orientation <= 8;
        }
    }

    /** What a JPEG file, or an EXIF segment by itself, says. Never throws: bytes that cannot be read say nothing. */
    public static Info read(byte[] bytes) {
        try {
            if (bytes == null || bytes.length < 14) {
                return Info.NONE;
            }
            if ((bytes[0] & 255) == 0xFF && (bytes[1] & 255) == 0xD8) {
                int at = 2;
                while (at + 4 <= bytes.length && (bytes[at] & 255) == 0xFF) {
                    int marker = bytes[at + 1] & 255;
                    if (marker == 0xDA || marker == 0xD9) {
                        break;                            // the picture itself begins: no EXIF before it
                    }
                    int size = (bytes[at + 2] & 255) << 8 | (bytes[at + 3] & 255);
                    if (size < 2 || at + 2 + size > bytes.length) {
                        break;
                    }
                    if (marker == 0xE1 && size >= 8 && isExif(bytes, at + 4)) {
                        return tiff(bytes, at + 10, at + 2 + size);
                    }
                    at += 2 + size;
                }
                return Info.NONE;
            }
            return isExif(bytes, 0) ? tiff(bytes, 6, bytes.length) : Info.NONE;
        } catch (RuntimeException e) {
            return Info.NONE;
        }
    }

    private static boolean isExif(byte[] b, int at) {
        return at + 6 <= b.length && new String(b, at, 4, StandardCharsets.US_ASCII).equals("Exif") && b[at + 4] == 0 && b[at + 5] == 0;
    }

    /** The data between {@code start} and {@code end}: a TIFF header, the first directory, and the EXIF directory it points to. */
    private static Info tiff(byte[] b, int start, int end) {
        if (start + 8 > end) {
            return Info.NONE;
        }
        boolean little;
        if (b[start] == 'I' && b[start + 1] == 'I') {
            little = true;
        } else if (b[start] == 'M' && b[start + 1] == 'M') {
            little = false;
        } else {
            return Info.NONE;
        }
        if (u16(b, start + 2, little) != 42) {
            return Info.NONE;
        }
        Object[] found = new Object[6];
        long exif = directory(b, start, end, start + u32(b, start + 4, little), little, found, true);
        if (exif > 0) {
            directory(b, start, end, start + exif, little, found, false);
        }
        return new Info((Integer) found[0], (Double) found[1], (Double) found[2], (Double) found[3], (Integer) found[4], (Integer) found[5]);
    }

    /** Read one directory into {@code found}; the offset of the EXIF directory when this one names it, else 0. */
    private static long directory(byte[] b, int start, int end, long at, boolean little, Object[] found, boolean first) {
        if (at < start || at + 2 > end) {
            return 0;
        }
        int count = u16(b, (int) at, little);
        long exif = 0;
        for (int i = 0; i < count; i++) {
            int e = (int) at + 2 + 12 * i;
            if (e + 12 > end) {
                break;
            }
            int tag = u16(b, e, little);
            int type = u16(b, e + 2, little);
            long n = u32(b, e + 4, little);
            if (n < 1) {
                continue;
            }
            Double value = null;
            if (type == 3) {                              // SHORT, in the entry itself
                value = (double) u16(b, e + 8, little);
            } else if (type == 4) {                       // LONG
                value = (double) u32(b, e + 8, little);
            } else if (type == 5) {                       // RATIONAL: two LONGs elsewhere
                long where = start + u32(b, e + 8, little);
                if (where >= start && where + 8 <= end) {
                    long top = u32(b, (int) where, little);
                    long bottom = u32(b, (int) where + 4, little);
                    value = bottom == 0 ? null : (double) top / bottom;
                }
            }
            if (value == null) {
                continue;
            }
            if (first && tag == 0x0112 && value >= 1 && value <= 8) {
                found[0] = (int) Math.round(value);
            } else if (first && tag == 0x8769) {
                exif = Math.round(value);
            } else if (!first && tag == 0x920A && value > 0) {
                found[1] = value;
            } else if (!first && tag == 0xA405 && value > 0) {
                found[2] = value;
            } else if (!first && tag == 0xA404) {
                found[3] = value;
            } else if (!first && tag == 0xA002 && value > 0) {
                found[4] = (int) Math.round(value);
            } else if (!first && tag == 0xA003 && value > 0) {
                found[5] = (int) Math.round(value);
            }
        }
        return exif;
    }

    private static int u16(byte[] b, int at, boolean little) {
        return little ? (b[at] & 255) | (b[at + 1] & 255) << 8 : (b[at] & 255) << 8 | (b[at + 1] & 255);
    }

    private static long u32(byte[] b, int at, boolean little) {
        return little ? (long) u16(b, at, true) | (long) u16(b, at + 2, true) << 16 : (long) u16(b, at, false) << 16 | u16(b, at + 2, false);
    }
}
