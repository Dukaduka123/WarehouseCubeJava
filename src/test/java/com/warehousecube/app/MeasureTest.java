package com.warehousecube.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.util.Py;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Measuring a face from a photo with the measuring card on it, on photos that are drawn
 * ({@link MeasureScene}): the size of the box in them is known exactly. A drawn photo has no lens
 * distortion and no real cardboard; what these tests show is that the geometry is right.
 */
class MeasureTest {
    private Function<BufferedImage, BoxText.Read> before;

    @BeforeEach
    void noTextReading() {
        before = PhotoMeasure.reader;
        PhotoMeasure.reader = image -> new BoxText.Read(true, "", List.of("GROSS WT: 35.5 LB", "QTY 12"));
    }

    @AfterEach
    void asBefore() {
        PhotoMeasure.reader = before;
    }

    private static MeasureScene scene(double l, double w, double h, MeasureScene.On on, double yaw, double pitch) {
        MeasureScene s = new MeasureScene();
        s.length = l;
        s.width = w;
        s.height = h;
        s.on = on;
        s.yaw = yaw;
        s.pitch = pitch;
        double[] face = s.faceSize();
        s.distance = Math.max(face[0], face[1]) * 1.45 + 250;
        return s;
    }

    /** The scenes of the first test: boxes of several sizes from several sides, in good and in poor photos. */
    private static List<MeasureScene> scenes() {
        List<MeasureScene> all = new ArrayList<>();
        all.add(scene(600, 400, 400, MeasureScene.On.FRONT, 0, 5));
        MeasureScene s = scene(600, 400, 400, MeasureScene.On.TOP, 30, 35);
        s.noise = 5;                                      // a grainy photo
        s.roll = 4;
        all.add(s);
        s = scene(300, 200, 250, MeasureScene.On.SIDE, -25, 15);
        s.blur = 1.6;                                     // not sharp
        s.cardTurn = 7;
        all.add(s);
        s = scene(800, 600, 500, MeasureScene.On.FRONT, 40, 20);
        s.light = 0.45;                                   // one side of the photo much darker than the other
        s.tape = true;
        s.print = true;
        all.add(s);
        s = scene(800, 600, 500, MeasureScene.On.TOP, -15, 30);
        s.clutter = true;                                 // other boxes around it
        s.floor = new Color(62, 64, 68);
        s.sheet = true;                                   // the card as it is printed: on its sheet of paper
        all.add(s);
        s = scene(1200, 1000, 1500, MeasureScene.On.FRONT, 20, 8);
        s.w = 2400;                                       // a pallet: the card is small in the photo
        s.h = 1800;
        s.jpeg = 0.6f;
        s.clutter = true;
        all.add(s);
        return all;
    }

    @Test
    void aFaceIsMeasuredByTheCardOnIt() {
        double worst = 0;
        for (MeasureScene s : scenes()) {
            String name = s.length + "x" + s.width + "x" + s.height + " " + s.on + " yaw " + s.yaw;
            Measure.Gray g = Measure.gray(Measure.read(s.photo()));
            Measure.Card card = Measure.card(g);
            assertEquals(150.0, card.sideMm(), name);
            // the card is found where it is: to a fraction of a pixel
            double[][] truth = s.cardCorners();
            for (double[] found : card.corners()) {
                double near = Double.MAX_VALUE;
                for (double[] t : truth) {
                    near = Math.min(near, Math.hypot(found[0] - t[0], found[1] - t[1]));
                }
                assertTrue(near < 0.5, name + ": a corner of the card is " + near + " px off");
            }
            // and with the corners of the face where they are, the face has its size: within 2 mm or 0.5 %, and within what is said
            Measure.Size size = Measure.size(card, s.faceCorners());
            double[] face = s.faceSize();
            double[] found = {size.aMm(), size.bMm()};
            double[] said = {size.aOffMm(), size.bOffMm()};
            for (int i = 0; i < 2; i++) {
                double off = Math.abs(found[i] - face[i]);
                worst = Math.max(worst, off / face[i]);
                assertTrue(off <= Math.max(2.0, 0.005 * face[i]), name + ": side " + i + " is " + found[i] + " mm, not " + face[i]);
                assertTrue(off <= said[i], name + ": off by " + off + " mm, said ± " + said[i]);
                assertTrue(said[i] <= Math.max(15, 0.04 * face[i]), name + ": ± " + said[i] + " mm says nothing");
            }
            assertFalse(size.rough(), name);
        }
        assertTrue(worst < 0.005, "worst " + worst);
    }

    @Test
    void theOutlineOfAPlainBoxIsProposed() {
        // a plain box on a floor of another shade, photographed nearly straight on: the outline is found, and is not called doubtful
        for (MeasureScene s : List.of(scene(600, 400, 400, MeasureScene.On.FRONT, 0, 5), scene(800, 600, 500, MeasureScene.On.FRONT, 15, 10))) {
            Measure.Gray g = Measure.gray(Measure.read(s.photo()));
            Measure.Card card = Measure.card(g);
            Measure.Face face = Measure.face(g, card);
            Measure.Size size = Measure.size(card, face.corners());
            double[] truth = s.faceSize();
            assertEquals(truth[0], size.aMm(), 10, "the first side");
            assertEquals(truth[1], size.bMm(), 10, "the second side");
            assertTrue(face.sure(), face.why());
        }
    }

    @Test
    void aFaceThatIsCutOffIsDoubtful() {
        MeasureScene s = scene(1200, 1000, 1500, MeasureScene.On.FRONT, 10, 8);
        s.distance = 900;                                 // too near: the face does not fit into the photo
        Measure.Gray g = Measure.gray(Measure.read(s.photo()));
        Measure.Face face = Measure.face(g, Measure.card(g));
        assertFalse(face.sure());
        assertFalse(face.why().isEmpty());
        assertEquals(4, face.corners().length, "corners are proposed all the same, for the loader to move");
    }

    private static String refused(MeasureScene s) {
        byte[] photo = s.photo();
        Measure.Refused e = assertThrows(Measure.Refused.class, () -> Measure.card(Measure.gray(Measure.read(photo))));
        assertFalse(e.getMessage().isEmpty());
        return e.code();
    }

    @Test
    void withoutAUsableCardNothingIsMeasured() {
        MeasureScene none = scene(600, 400, 400, MeasureScene.On.FRONT, 10, 10);
        none.card = false;
        assertEquals("no_card", refused(none));

        MeasureScene far = scene(600, 400, 400, MeasureScene.On.FRONT, 10, 10);
        far.w = 800;
        far.h = 600;
        far.distance = 5200;                              // the card is some 40 px in the photo
        assertTrue(List.of("card_small", "no_card").contains(refused(far)));

        MeasureScene steep = scene(600, 400, 400, MeasureScene.On.FRONT, 72, 10);
        assertTrue(List.of("card_steep", "no_card", "card_unclear").contains(refused(steep)));

        MeasureScene covered = scene(600, 400, 400, MeasureScene.On.FRONT, 10, 10);
        covered.covered = true;                           // something lies over the frame of the card
        assertTrue(List.of("card_unclear", "no_card").contains(refused(covered)));

        assertThrows(Measure.Refused.class, () -> Measure.read(new byte[] {1, 2, 3, 4}));
        assertThrows(Measure.Refused.class, () -> Measure.read(new byte[0]));
    }

    @Test
    void aCardSeenSmallOrAtASlantIsRefusedByItsOwnNumbers() {
        // the same rule on corners alone, as for a card the page sends back
        double[][] small = {{100, 100}, {150, 100}, {150, 150}, {100, 150}};
        assertTrue(Measure.cardOf(150, small).smallPx() < Measure.MIN_CARD_PX);
        Map<String, Object> answer = PhotoMeasure.size(Py.dict("side_mm", 150.0, "card", points(small), "corners", points(new double[][] {{0, 0}, {300, 0}, {300, 300}, {0, 300}})));
        assertEquals(false, answer.get("ok"));
        assertEquals(false, PhotoMeasure.size(Py.dict("side_mm", 150.0, "card", "x", "corners", null)).get("ok"));
        assertEquals(false, PhotoMeasure.size(Py.dict()).get("ok"));
    }

    private static List<Object> points(double[][] p) {
        List<Object> out = new ArrayList<>();
        for (double[] q : p) {
            out.add(new ArrayList<Object>(List.of(q[0], q[1])));
        }
        return out;
    }

    @Test
    @SuppressWarnings("unchecked")
    void aPhotoIsAnsweredWithCardFaceSizeAndWhatIsPrinted() {
        MeasureScene s = scene(600, 400, 400, MeasureScene.On.FRONT, 0, 5);
        Map<String, Object> a = PhotoMeasure.photo(s.photo());
        assertEquals(true, a.get("ok"));
        Map<String, Object> card = (Map<String, Object>) a.get("card");
        assertEquals(150.0, card.get("side_mm"));
        Map<String, Object> size = (Map<String, Object>) a.get("size");
        double[] truth = s.faceSize();
        assertEquals(truth[0] / 10, (Double) size.get("a_cm"), 1.0);
        assertEquals(truth[1] / 10, (Double) size.get("b_cm"), 1.0);
        // the weight the text has, as it stands there; nothing is chosen for the loader
        Map<String, Object> text = (Map<String, Object>) a.get("text");
        assertEquals(true, text.get("available"));
        List<Map<String, Object>> weights = (List<Map<String, Object>>) text.get("weights");
        assertEquals(1, weights.size());
        assertEquals("GROSS WT: 35.5 LB", weights.get(0).get("snippet"));
        assertEquals(16.103, (Double) weights.get(0).get("kg"), 0.001);

        // the loader moves a corner: the size follows, with the same card
        List<Object> corners = new ArrayList<>((List<Object>) ((Map<String, Object>) a.get("face")).get("corners"));
        Map<String, Object> again = PhotoMeasure.size(Py.dict("side_mm", 150.0, "card", card.get("corners"), "corners", points(s.faceCorners())));
        assertEquals(true, again.get("ok"));
        assertEquals(truth[0] / 10, (Double) again.get("a_cm"), 0.2);
        assertEquals(truth[1] / 10, (Double) again.get("b_cm"), 0.2);
        assertEquals(4, corners.size());
        // a card marked by hand is known less exactly, and the answer says so
        Map<String, Object> byHand = PhotoMeasure.size(Py.dict("side_mm", 150.0, "card", card.get("corners"), "corners", points(s.faceCorners()), "by_hand", true));
        assertTrue((Double) byHand.get("a_off_cm") > (Double) again.get("a_off_cm"));

        // a photo without the card: an answer, with the reason, and still what is printed
        MeasureScene none = scene(600, 400, 400, MeasureScene.On.FRONT, 0, 5);
        none.card = false;
        Map<String, Object> no = PhotoMeasure.photo(none.photo());
        assertEquals(true, no.get("ok"));
        assertNull(no.get("card"));
        assertEquals("no_card", ((Map<String, Object>) no.get("refused")).get("code"));
        assertNotNull(no.get("text"));
        // and what is no photo at all
        assertEquals(false, PhotoMeasure.photo("not a photo".getBytes()).get("ok"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void whenTextCannotBeReadThePhotoIsStillMeasured() {
        PhotoMeasure.reader = image -> new BoxText.Read(false, BoxText.NO_LANGUAGE, List.of());
        Map<String, Object> a = PhotoMeasure.photo(scene(600, 400, 400, MeasureScene.On.FRONT, 0, 5).photo());
        assertNotNull(a.get("size"));
        Map<String, Object> text = (Map<String, Object>) a.get("text");
        assertEquals(false, text.get("available"));
        assertEquals(BoxText.NO_LANGUAGE, text.get("why"));
        PhotoMeasure.reader = image -> {
            throw new IllegalStateException("broken");
        };
        a = PhotoMeasure.photo(scene(600, 400, 400, MeasureScene.On.FRONT, 0, 5).photo());
        assertNotNull(a.get("size"));
        assertEquals(false, ((Map<String, Object>) a.get("text")).get("available"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void twoFacesMakeABox() {
        // the front of a box 60 × 40 × 40 cm (60 wide, 40 high), then its side (40 deep, 40.3 high)
        Map<String, Object> front = Py.dict("a_cm", 60.0, "b_cm", 40.0, "a_off_cm", 0.5, "b_off_cm", 0.4, "upright", "b");
        Map<String, Object> side = Py.dict("a_cm", 35.0, "b_cm", 40.3, "a_off_cm", 0.4, "b_off_cm", 0.4, "upright", "b");
        Map<String, Object> box = PhotoMeasure.box(Py.dict("faces", List.of(front, side)));
        assertEquals(true, box.get("ok"));
        assertEquals(true, box.get("agree"));
        List<Map<String, Object>> sides = (List<Map<String, Object>>) box.get("sides");
        assertEquals(40.15, (Double) sides.get(0).get("cm"), 0.01, "the edge both photos show: between the two");
        assertEquals("both", sides.get(0).get("from"));
        assertEquals(60.0, sides.get(1).get("cm"));
        assertEquals(35.0, sides.get(2).get("cm"));
        assertEquals(0L, box.get("height"), "the shared edge runs up and down in the second photo: it is the height");

        // the top first (60 × 40), then the front (60 wide, 25 high): the shared edge lies flat, the other side of the front is the height
        Map<String, Object> top = Py.dict("a_cm", 60.2, "b_cm", 40.0, "a_off_cm", 0.5, "b_off_cm", 0.4, "upright", "b");
        Map<String, Object> low = Py.dict("a_cm", 59.9, "b_cm", 25.0, "a_off_cm", 0.5, "b_off_cm", 0.3, "upright", "b");
        box = PhotoMeasure.box(Py.dict("faces", List.of(top, low)));
        assertEquals(2L, box.get("height"));
        assertEquals(25.0, ((List<Map<String, Object>>) box.get("sides")).get(2).get("cm"));

        // two photos that do not show one edge of the same length: said, not smoothed over
        Map<String, Object> other = Py.dict("a_cm", 80.0, "b_cm", 52.0, "a_off_cm", 0.5, "b_off_cm", 0.4, "upright", "b");
        box = PhotoMeasure.box(Py.dict("faces", List.of(front, other)));
        assertEquals(false, box.get("agree"));
        assertTrue(((String) box.get("note")).contains("60") && ((String) box.get("note")).contains("52"), (String) box.get("note"));

        assertEquals(false, PhotoMeasure.box(Py.dict("faces", List.of(front))).get("ok"));
        assertEquals(false, PhotoMeasure.box(Py.dict("faces", List.of(front, Py.dict("a_cm", -1.0)))).get("ok"));
        assertEquals(false, PhotoMeasure.box(Py.dict()).get("ok"));
    }
}
