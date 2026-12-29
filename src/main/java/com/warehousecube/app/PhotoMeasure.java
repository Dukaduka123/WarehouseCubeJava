package com.warehousecube.app;

import com.warehousecube.util.Py;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * What the loader's phone asks about a photo of a box, and the answers: where the measuring
 * card and the face are and how large the face is ({@link #photo}), the size for corners the
 * loader moved ({@link #size}), and the three sizes of the box from two faces ({@link #box}).
 *
 * <p>Nothing here knows the project, and nothing is kept: a photo is looked at and forgotten.
 * The answers are proposals. What is done with a size is decided by the loader on the phone
 * and carried out by the window, as every other thing the phone asks for.
 *
 * <p>Places in a photo are pixels of the photo as it was sent; sizes are centimetres.
 */
public final class PhotoMeasure {
    private PhotoMeasure() {
    }

    /** The largest photo that is read, in bytes. */
    public static final int MAX_PHOTO = 6 * 1024 * 1024;

    /** How the text of a photo is read; another one for tests. */
    static volatile Function<BufferedImage, BoxText.Read> reader = BoxText::read;

    private static Map<String, Object> refusal(String why) {
        return Py.dict("ok", false, "error", why);
    }

    /** Look at one photo. Never throws for a photo that cannot be used: the answer says what is wrong with it. */
    public static Map<String, Object> photo(byte[] bytes) {
        BufferedImage image;
        try {
            image = Measure.read(bytes);
        } catch (Measure.Refused e) {
            return refusal(e.getMessage());
        }
        double shrink = 1;
        int longer = Math.max(image.getWidth(), image.getHeight());
        if (longer > Measure.MAX_SIDE + 600) {
            shrink = (double) (Measure.MAX_SIDE + 600) / longer;
            BufferedImage small = new BufferedImage((int) Math.round(image.getWidth() * shrink), (int) Math.round(image.getHeight() * shrink),
                    BufferedImage.TYPE_INT_RGB);
            Graphics2D g = small.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(image, 0, 0, small.getWidth(), small.getHeight(), null);
            g.dispose();
            shrink = (double) small.getWidth() / image.getWidth();
            image = small;
        }
        BufferedImage read = image;
        Function<BufferedImage, BoxText.Read> how = reader;
        CompletableFuture<BoxText.Read> text = CompletableFuture.supplyAsync(() -> how.apply(read));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("width", (long) Math.round(image.getWidth() / shrink));
        out.put("height", (long) Math.round(image.getHeight() / shrink));
        Measure.Gray gray = Measure.gray(image);
        try {
            Measure.Card card = Measure.card(gray);
            out.put("card", Py.dict("side_mm", card.sideMm(), "corners", points(card.corners(), shrink), "px", round(card.smallPx() / shrink, 1),
                    "tilt", round(card.tilt(), 1)));
            Measure.Face face = Measure.face(gray, card);
            out.put("face", Py.dict("corners", points(face.corners(), shrink), "sure", face.sure(), "why", face.why()));
            try {
                out.put("size", sizeOf(Measure.size(card, face.corners()), face.corners()));
            } catch (Measure.Refused e) {
                out.put("size", null);
            }
        } catch (Measure.Refused e) {
            out.put("card", null);
            out.put("refused", Py.dict("code", e.code(), "text", e.getMessage()));
        }
        out.put("codes", new ArrayList<Object>(Measure.codes(gray)));
        BoxText.Read lines;
        try {
            lines = text.get(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            lines = new BoxText.Read(false, BoxText.FAILED, List.of());
        } catch (Exception e) {
            lines = new BoxText.Read(false, BoxText.FAILED, List.of());
        }
        List<Object> weights = new ArrayList<>();
        for (BoxText.Weight w : BoxText.weights(lines.lines())) {
            weights.add(Py.dict("kg", round(w.kg(), 3), "value", w.value(), "unit", w.unit(), "kind", w.kind(), "snippet", w.snippet()));
        }
        out.put("text", Py.dict("available", lines.available(), "why", lines.why(), "weights", weights));
        return out;
    }

    /**
     * The size of a face for a card and four corners the phone sends back:
     * {@code {side_mm, card: [[x, y] × 4], corners: [[x, y] × 4], by_hand}}. {@code by_hand}:
     * the loader marked the card's corners, which is less exact than finding its frame.
     */
    public static Map<String, Object> size(Map<String, Object> request) {
        double[][] cardCorners = points(request.get("card"));
        double[][] corners = points(request.get("corners"));
        Double side = number(request.get("side_mm"));
        if (cardCorners == null || corners == null || side == null || side < 20 || side > 1000) {
            return refusal("The request could not be read.");
        }
        try {
            Measure.Card card = Measure.cardOf(side, cardCorners);
            if (card.smallPx() < Measure.MIN_CARD_PX) {
                return refusal("The measuring card is too small in the photo to measure with.");
            }
            Map<String, Object> out = sizeOf(Measure.size(card, corners, Boolean.TRUE.equals(request.get("by_hand")) ? 2.5 : Measure.CARD_PX), corners);
            out.put("ok", true);
            return out;
        } catch (Measure.Refused e) {
            return refusal(e.getMessage());
        }
    }

    private static Map<String, Object> sizeOf(Measure.Size size, double[][] corners) {
        // which of the two sides runs up and down in the photo: on a side face that one is the height
        double ax = Math.abs(corners[1][0] - corners[0][0]) + Math.abs(corners[2][0] - corners[3][0]);
        double ay = Math.abs(corners[1][1] - corners[0][1]) + Math.abs(corners[2][1] - corners[3][1]);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("a_cm", round(size.aMm() / 10, 2));
        out.put("b_cm", round(size.bMm() / 10, 2));
        out.put("a_off_cm", round(size.aOffMm() / 10, 2));
        out.put("b_off_cm", round(size.bOffMm() / 10, 2));
        out.put("notes", new ArrayList<Object>(size.notes()));
        out.put("rough", size.rough());
        out.put("upright", ay > ax ? "a" : "b");
        return out;
    }

    /**
     * The box from two of its faces that meet in an edge:
     * {@code {faces: [{a_cm, b_cm, a_off_cm, b_off_cm, upright}, {…}]}}. The side both faces have
     * is found (the pair of sides that agree best) and the two others are the rest. The answer:
     * {@code sides}: three of {@code {cm, off_cm, from}}, the shared one first; {@code height}:
     * which of them is taken for the height (the side that runs up and down in the second photo);
     * {@code agree}: whether the shared side measures the same in both photos, and a {@code note} when not.
     */
    public static Map<String, Object> box(Map<String, Object> request) {
        Object faces = request.get("faces");
        if (!(faces instanceof List<?> list) || list.size() != 2 || !(list.get(0) instanceof Map<?, ?>) || !(list.get(1) instanceof Map<?, ?>)) {
            return refusal("The request could not be read.");
        }
        double[][] f = new double[2][];
        String[] upright = new String[2];
        for (int i = 0; i < 2; i++) {
            Map<String, Object> face = Py.map(list.get(i));
            Double a = number(face.get("a_cm")), b = number(face.get("b_cm")), ao = number(face.get("a_off_cm")), bo = number(face.get("b_off_cm"));
            if (a == null || b == null || ao == null || bo == null || a <= 0 || b <= 0 || ao < 0 || bo < 0 || a > 5000 || b > 5000) {
                return refusal("The request could not be read.");
            }
            f[i] = new double[] {a, b, Math.max(0.05, ao), Math.max(0.05, bo)};
            upright[i] = "a".equals(face.get("upright")) ? "a" : "b";
        }
        int bestI = 0;
        int bestJ = 0;
        double best = Double.MAX_VALUE;
        for (int i = 0; i < 2; i++) {
            for (int j = 0; j < 2; j++) {
                double apart = Math.abs(f[0][i] - f[1][j]) / Math.max(f[0][i], f[1][j]);
                if (apart < best - 1e-9) {
                    best = apart;
                    bestI = i;
                    bestJ = j;
                }
            }
        }
        double x = f[0][bestI], y = f[1][bestJ], xo = f[0][2 + bestI], yo = f[1][2 + bestJ];
        double wx = 1 / (xo * xo), wy = 1 / (yo * yo);
        double shared = (x * wx + y * wy) / (wx + wy);
        boolean agree = Math.abs(x - y) <= xo + yo + 0.01 * Math.max(x, y) + 0.3;
        List<Object> sides = new ArrayList<>();
        sides.add(Py.dict("cm", round(shared, 2), "off_cm", round(Math.max(Math.min(xo, yo), Math.abs(x - y) / 2), 2), "from", "both"));
        sides.add(Py.dict("cm", round(f[0][1 - bestI], 2), "off_cm", round(f[0][3 - bestI], 2), "from", "1"));
        sides.add(Py.dict("cm", round(f[1][1 - bestJ], 2), "off_cm", round(f[1][3 - bestJ], 2), "from", "2"));
        boolean sharedUpright = upright[1].equals(bestJ == 0 ? "a" : "b");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("sides", sides);
        out.put("height", sharedUpright ? 0L : 2L);
        out.put("agree", agree);
        if (!agree) {
            out.put("note", "The edge that both photos show measures " + tidy(x) + " cm in the first and " + tidy(y)
                    + " cm in the second. One of them is off: check the corners, or take that photo again.");
        }
        return out;
    }

    // ------------------------------------------------------------------ one photo, no card

    /** The height of the camera a measurement may be made with, centimetres. */
    public static final double MIN_CAMERA_CM = 50;
    public static final double MAX_CAMERA_CM = 250;

    /**
     * Look at one photo of a box standing on the floor, taken from a corner ({@link Cuboid}).
     * {@code body}: the picture, or {@code WCX1}, four bytes with a length, that many bytes of
     * the EXIF data of the photo as the camera stored it, and then the picture (a browser that
     * makes a photo smaller drops its data). {@code query}: {@code h} the height of the camera
     * over the floor and {@code dh} how far that may be off, centimetres.
     */
    public static Map<String, Object> shot(byte[] body, String query) {
        byte[] picture = body;
        Exif.Info exif;
        if (body.length > 8 && body[0] == 'W' && body[1] == 'C' && body[2] == 'X' && body[3] == '1') {
            int n = (body[4] & 255) << 24 | (body[5] & 255) << 16 | (body[6] & 255) << 8 | (body[7] & 255);
            if (n < 0 || n > 70000 || 8 + n > body.length) {
                return refusal("The photo could not be read.");
            }
            exif = Exif.read(java.util.Arrays.copyOfRange(body, 8, 8 + n));
            picture = java.util.Arrays.copyOfRange(body, 8 + n, body.length);
        } else {
            exif = Exif.read(body);
        }
        Double camera = null, cameraOff = null;
        for (String part : (query == null ? "" : query).split("&")) {
            try {
                if (part.startsWith("h=")) {
                    camera = Double.parseDouble(part.substring(2));
                } else if (part.startsWith("dh=")) {
                    cameraOff = Double.parseDouble(part.substring(3));
                }
            } catch (NumberFormatException e) {
                return refusal("The request could not be read.");
            }
        }
        if (camera == null || !(camera >= MIN_CAMERA_CM && camera <= MAX_CAMERA_CM)) {
            return refusal("The height the phone is held at is needed, between " + tidy(MIN_CAMERA_CM) + " and " + tidy(MAX_CAMERA_CM) + " cm.");
        }
        cameraOff = cameraOff == null || !(cameraOff >= 0.5 && cameraOff <= 30) ? 3.0 : cameraOff;
        BufferedImage image;
        try {
            image = Measure.read(picture);
        } catch (Measure.Refused e) {
            return refusal(e.getMessage());
        }
        BufferedImage read = image;
        Function<BufferedImage, BoxText.Read> how = reader;
        CompletableFuture<BoxText.Read> text = CompletableFuture.supplyAsync(() -> how.apply(read));
        int w = image.getWidth(), h = image.getHeight();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("width", (long) w);
        out.put("height", (long) h);
        Double focal = exif.focal35() == null ? null : Cuboid.focalPx(exif.focal35(), w, h);
        out.put("focal_px", focal == null ? null : round(focal, 1));
        out.put("focal_35", exif.focal35());
        String zoomed = Cuboid.notOneX(exif);
        if (zoomed != null) {
            out.put("refused", Py.dict("code", "not_1x", "text", zoomed));
        } else {
            Cuboid.Found found = Cuboid.find(image, focal != null ? focal : Cuboid.focalPx(26, w, h));
            out.put("corners", named(found.given()));
            out.put("sure", found.sure());
            out.put("why", found.why());
            putSize(out, w, h, focal, camera, cameraOff, found.given());
        }
        out.put("codes", new ArrayList<Object>(Measure.codes(Measure.gray(image))));
        BoxText.Read lines;
        try {
            lines = text.get(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            lines = new BoxText.Read(false, BoxText.FAILED, List.of());
        } catch (Exception e) {
            lines = new BoxText.Read(false, BoxText.FAILED, List.of());
        }
        List<Object> weights = new ArrayList<>();
        for (BoxText.Weight wt : BoxText.weights(lines.lines())) {
            weights.add(Py.dict("kg", round(wt.kg(), 3), "value", wt.value(), "unit", wt.unit(), "kind", wt.kind(), "snippet", wt.snippet()));
        }
        out.put("text", Py.dict("available", lines.available(), "why", lines.why(), "weights", weights));
        return out;
    }

    /**
     * The size for corners the loader moved:
     * {@code {width, height, focal_px, h_cm, dh_cm, corners: {b0: [x, y], …}}}; a corner that is not marked is left out.
     */
    public static Map<String, Object> fit(Map<String, Object> request) {
        Double w = number(request.get("width")), h = number(request.get("height")), camera = number(request.get("h_cm")), off = number(request.get("dh_cm"));
        Double focal = number(request.get("focal_px"));
        if (w == null || h == null || w < 100 || h < 100 || w > 20000 || h > 20000 || camera == null || !(camera >= MIN_CAMERA_CM && camera <= MAX_CAMERA_CM)
                || !(request.get("corners") instanceof Map<?, ?> sent) || (focal != null && (focal < 0.2 * Math.max(w, h) || focal > 5 * Math.max(w, h)))) {
            return refusal("The request could not be read.");
        }
        double[][] given = new double[7][];
        for (int i = 0; i < 7; i++) {
            Object point = sent.get(Cuboid.NAMES.get(i));
            if (point == null) {
                continue;
            }
            if (!(point instanceof List<?> pair) || pair.size() != 2 || number(pair.get(0)) == null || number(pair.get(1)) == null
                    || Math.abs(number(pair.get(0))) > 50000 || Math.abs(number(pair.get(1))) > 50000) {
                return refusal("The request could not be read.");
            }
            given[i] = new double[] {number(pair.get(0)), number(pair.get(1))};
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        putSize(out, (int) Math.round(w), (int) Math.round(h), focal, camera, off == null || !(off >= 0.5 && off <= 30) ? 3.0 : off, given);
        return out;
    }

    private static Map<String, Object> named(double[][] corners) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < 7; i++) {
            if (corners[i] != null) {
                out.put(Cuboid.NAMES.get(i), Py.listOf(round(corners[i][0], 2), round(corners[i][1], 2)));
            }
        }
        return out;
    }

    /** Put {@code size}, or {@code problem} with the reason there is none. */
    private static void putSize(Map<String, Object> out, int w, int h, Double focal, double camera, double cameraOff, double[][] given) {
        try {
            double[][] copy = new double[7][];
            for (int i = 0; i < 7; i++) {
                copy[i] = given[i] == null ? null : given[i].clone();
            }
            Cuboid.Result r = Cuboid.solve(w, h, focal, camera, cameraOff, copy, 2.5);
            Map<String, Object> size = new LinkedHashMap<>();
            String[] keys = {"l", "w", "h"};
            for (int k = 0; k < 3; k++) {
                size.put(keys[k] + "_cm", round(r.cm()[k], 2));
                size.put(keys[k] + "_off_cm", round(r.offCm()[k], 2));
            }
            size.put("notes", new ArrayList<Object>(r.notes()));
            size.put("rough", r.rough());
            size.put("distance_cm", round(r.distanceCm(), 0));
            size.put("focal_from", r.focalFrom());
            size.put("model", named(r.model()));
            out.put("size", size);
        } catch (Measure.Refused e) {
            out.put("size", null);
            out.put("problem", Py.dict("code", e.code(), "text", e.getMessage()));
        }
    }

    private static String tidy(double v) {
        return String.valueOf(round(v, 1));
    }

    private static double round(double v, int places) {
        double k = Math.pow(10, places);
        return Math.rint(v * k) / k;
    }

    private static Double number(Object o) {
        if (o instanceof Number n) {
            double d = n.doubleValue();
            return Double.isFinite(d) ? d : null;
        }
        return null;
    }

    private static List<Object> points(double[][] p, double shrink) {
        List<Object> out = new ArrayList<>();
        for (double[] point : p) {
            out.add(Py.listOf(round(point[0] / shrink, 2), round(point[1] / shrink, 2)));
        }
        return out;
    }

    /** Four points as the phone sends them; null when they are not four pairs of sensible numbers. */
    private static double[][] points(Object sent) {
        if (!(sent instanceof List<?> list) || list.size() != 4) {
            return null;
        }
        double[][] out = new double[4][];
        for (int i = 0; i < 4; i++) {
            if (!(list.get(i) instanceof List<?> pair) || pair.size() != 2) {
                return null;
            }
            Double x = number(pair.get(0)), y = number(pair.get(1));
            if (x == null || y == null || Math.abs(x) > 50000 || Math.abs(y) > 50000) {
                return null;
            }
            out[i] = new double[] {x, y};
        }
        return out;
    }
}
