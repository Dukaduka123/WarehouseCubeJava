package com.warehousecube.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** Reading the EXIF data of a photo: JPEG files made here byte by byte as a camera writes them. */
class ExifTest {

    /**
     * An EXIF segment ({@code Exif\0\0} and a TIFF structure): the first directory with the orientation and the
     * pointer to the EXIF directory, which has the focal length, its 35 mm equivalent, the zoom and the size.
     */
    static byte[] segment(boolean little, int orientation, int focal35, int zoomTop, int zoomBottom) {
        ByteBuffer b = ByteBuffer.allocate(200).order(little ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
        b.put(little ? new byte[] {'I', 'I'} : new byte[] {'M', 'M'}).putShort((short) 42).putInt(8);
        // the first directory at 8: two entries, then no further directory
        b.putShort((short) 2);
        b.putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) orientation).putShort((short) 0);
        b.putShort((short) 0x8769).putShort((short) 4).putInt(1).putInt(38);
        b.putInt(0);
        // the EXIF directory at 38: five entries (2 + 5 * 12 + 4 = 66 bytes), its two fractions behind it at 104 and 112
        b.putShort((short) 5);
        b.putShort((short) 0x920A).putShort((short) 5).putInt(1).putInt(104);
        b.putShort((short) 0xA002).putShort((short) 4).putInt(1).putInt(4032);
        b.putShort((short) 0xA003).putShort((short) 4).putInt(1).putInt(3024);
        b.putShort((short) 0xA404).putShort((short) 5).putInt(1).putInt(112);
        b.putShort((short) 0xA405).putShort((short) 3).putInt(1).putShort((short) focal35).putShort((short) 0);
        b.putInt(0);
        b.putInt(6765).putInt(1000);                      // 6.765 mm
        b.putInt(zoomTop).putInt(zoomBottom);
        byte[] tiff = Arrays.copyOf(b.array(), b.position());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {'E', 'x', 'i', 'f', 0, 0});
        out.writeBytes(tiff);
        return out.toByteArray();
    }

    /** A JPEG file with that segment in it, where a camera puts it: right after the start of the file. */
    static byte[] jpeg(byte[] segment) {
        return with(MeasureScene.jpeg(new BufferedImage(640, 480, BufferedImage.TYPE_INT_RGB), 0.8f), segment);
    }

    /** A JPEG file with the segment put into it. */
    static byte[] with(byte[] plain, byte[] segment) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0xFF);
        out.write(0xD8);
        if (segment != null) {
            out.write(0xFF);
            out.write(0xE1);
            out.write((segment.length + 2) >> 8);
            out.write((segment.length + 2) & 255);
            out.writeBytes(segment);
        }
        out.write(plain, 2, plain.length - 2);
        return out.toByteArray();
    }

    @Test
    void aPhotoSaysItsFocalLengthAndHowItIsTurned() {
        for (boolean little : new boolean[] {true, false}) {
            for (int orientation : new int[] {1, 3, 6, 8}) {
                byte[] file = jpeg(segment(little, orientation, 26, 1, 1));
                assertNotNull(Measure.read(file), "still a picture that can be read");
                Exif.Info info = Exif.read(file);
                assertEquals(orientation, info.orientation());
                assertEquals(orientation == 6 || orientation == 8, info.turned(), "6 and 8: stored lying on its side");
                assertEquals(26.0, info.focal35());
                assertEquals(6.765, info.focalMm(), 1e-9);
                assertEquals(1.0, info.zoom());
                assertEquals(4032, info.width());
                assertEquals(3024, info.height());
                // the segment by itself, as the page sends it, says the same
                assertEquals(info, Exif.read(segment(little, orientation, 26, 1, 1)));
            }
        }
    }

    @Test
    void whatIsNotThereIsNotMadeUp() {
        assertEquals(Exif.Info.NONE, Exif.read(jpeg(null)), "a picture without the data");
        assertEquals(Exif.Info.NONE, Exif.read(new byte[0]));
        assertEquals(Exif.Info.NONE, Exif.read(null));
        assertEquals(Exif.Info.NONE, Exif.read("not a photo at all, only text".getBytes()));
        // cut off anywhere, or with numbers that point outside: no fault, and nothing that is not there
        byte[] whole = segment(true, 6, 26, 1, 1);
        for (int n = 0; n < whole.length; n++) {
            Exif.Info part = Exif.read(Arrays.copyOf(whole, n));
            assertTrue(part.focal35() == null || part.focal35() == 26.0, "cut at " + n);
        }
        byte[] wild = whole.clone();
        wild[6 + 4] = (byte) 0xF0;                         // the first directory far outside
        wild[6 + 7] = (byte) 0x7F;
        assertEquals(Exif.Info.NONE, Exif.read(wild));
        assertNull(Exif.read(segment(true, 1, 26, 1, 0)).zoom(), "a fraction over nothing is no number");
        assertFalse(Exif.Info.NONE.turned());
    }

    @Test
    void aPhotoThatWasNotTakenAtOneTimesIsSentBack() {
        assertNull(Cuboid.notOneX(Exif.read(segment(true, 1, 26, 1, 1))));
        assertNull(Cuboid.notOneX(Exif.read(segment(true, 1, 24, 0, 1))), "a zoom of 0 means none");
        assertNull(Cuboid.notOneX(Exif.Info.NONE), "data that says nothing is not held against the photo here");
        assertTrue(Cuboid.notOneX(Exif.read(segment(true, 1, 52, 2, 1))).contains("zoomed (2x)"));
        assertTrue(Cuboid.notOneX(Exif.read(segment(true, 1, 13, 1, 1))).contains("wide-angle camera (13 mm)"));
        assertTrue(Cuboid.notOneX(Exif.read(segment(true, 1, 77, 1, 1))).contains("tele camera (77 mm)"));
        // 26 mm on a photo of 4:3: the focal length in pixels is three quarters of the diagonal's 43.3 mm share
        assertEquals(26 / 43.267 * 3000, Cuboid.focalPx(26, 2400, 1800), 1e-9);
    }
}
