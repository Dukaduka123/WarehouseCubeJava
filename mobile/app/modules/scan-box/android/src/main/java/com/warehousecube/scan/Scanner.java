package com.warehousecube.scan;

import android.media.Image;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;
import com.google.ar.core.Camera;
import com.google.ar.core.CameraIntrinsics;
import com.google.ar.core.Config;
import com.google.ar.core.Coordinates2d;
import com.google.ar.core.DepthPoint;
import com.google.ar.core.Frame;
import com.google.ar.core.HitResult;
import com.google.ar.core.LightEstimate;
import com.google.ar.core.Plane;
import com.google.ar.core.Point;
import com.google.ar.core.Session;
import com.google.ar.core.Trackable;
import com.google.ar.core.TrackingFailureReason;
import com.google.ar.core.TrackingState;
import com.google.ar.core.exceptions.NotYetAvailableException;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.warehousecube.scan.measure.BoxEstimate;
import com.warehousecube.scan.measure.DepthFrame;
import com.warehousecube.scan.measure.FrameInfo;
import com.warehousecube.scan.measure.Intrinsics;
import com.warehousecube.scan.measure.ManualBox;
import com.warehousecube.scan.measure.PointCloud;
import com.warehousecube.scan.measure.Pose;
import com.warehousecube.scan.measure.ScanEngine;
import com.warehousecube.scan.measure.ScanTracker;
import com.warehousecube.scan.measure.SparseMap;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * The camera's thread: every frame of the AR session is drawn, and about ten times a second one
 * is measured. Depth comes from the session (a depth sensor where the phone has one, otherwise
 * worked out by ARCore from the phone's motion); a phone without a depth image at all is served
 * from the session's feature points. Nothing here assumes a size or a distance.
 */
public final class Scanner implements GLSurfaceView.Renderer {
    public enum Mode { SCAN, MANUAL, PAIR, HOLD }

    public interface Listener {
        /** On the camera's thread. */
        void shown(Shown s);

        void failed(String why);

        /** A frame could not be drawn or measured: the fault in words, for the line at the bottom. */
        void trouble(String what);
    }

    /** The most points of one depth image that are measured from. */
    private static final int MAX_POINTS = 20000;
    /** Depth the session is less sure of than this (0..1) is left out. */
    private static final double MIN_CONFIDENCE = 0.3;
    /** Depth beyond this is too coarse to measure a box from, metres. */
    private static final double MAX_RANGE = 4.0;
    /** The least time between two frames that are measured, nanoseconds: ten a second spare the battery. */
    private static final long EVERY_NS = 95_000_000L;

    final ScanEngine engine = new ScanEngine();
    final Background background = new Background();
    private final Listener listener;
    private volatile Session session;
    private boolean textureSet;
    volatile Mode mode = Mode.SCAN;
    volatile boolean depthSupported;
    private volatile Boolean torchWanted;
    private volatile int rotation;
    private int width, height;
    private boolean geometry;

    private final ConcurrentLinkedQueue<float[]> taps = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<Integer> cornerAsks = new ConcurrentLinkedQueue<>();

    // ---- where the camera was, by time: a depth image may be older than the frame it comes with
    private static final int HISTORY = 48;
    private final long[] poseTime = new long[HISTORY];
    private final float[][] poseMatrix = new float[HISTORY][16];
    private int poseAt;

    private long lastMeasured, lastDepthTime = -1, lastCodeLook;
    private final PointCloud cloud = new PointCloud(MAX_POINTS + 1024);
    private float[] depthMeters = new float[0];
    private byte[] depthConfidence = new byte[0];
    private final SparseMap sparse = new SparseMap(30000);
    private final QRCodeReader qr = new QRCodeReader();

    // ---- corners set by hand
    private final List<double[]> corners = new ArrayList<>();
    private BoxEstimate manualBase, manualBox;
    private String manualRefusal;

    Scanner(Listener listener) {
        this.listener = listener;
    }

    void session(Session s, int displayRotation) {
        session = s;
        rotation = displayRotation;
        textureSet = false;
        geometry = true;
    }

    /** Start again with nothing known of any box. */
    void reset() {
        engine.reset();
        cornerAsks.add(-2);
    }

    /** The user tapped the view at (x, y) pixels. */
    void tap(float x, float y) {
        taps.add(new float[] {x, y});
    }

    /** Set a corner where the middle of the view points (1), or take the last one back (-1). */
    void corner(int what) {
        cornerAsks.add(what);
    }

    void torch(boolean on) {
        torchWanted = on;
    }

    BoxEstimate manualBox() {
        return manualBox;
    }

    /** Counted for the diagnostic build: frames asked of a paused session, and frames drawn at all. */
    volatile int pausedFrames, askedFrames;

    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        GLES20.glClearColor(0.07f, 0.075f, 0.08f, 1);
        background.create();
        textureSet = false;
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int w, int h) {
        GLES20.glViewport(0, 0, w, h);
        width = w;
        height = h;
        geometry = true;
    }

    @Override
    public void onDrawFrame(GL10 gl) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
        Session s = session;
        askedFrames++;
        if (s == null || width == 0) {
            return;
        }
        try {
            if (!textureSet) {
                s.setCameraTextureName(background.texture());
                textureSet = true;
            }
            if (geometry) {
                s.setDisplayGeometry(rotation, width, height);
                geometry = false;
            }
            Boolean torch = torchWanted;
            if (torch != null) {
                torchWanted = null;
                Config c = s.getConfig();
                c.setFlashMode(torch ? Config.FlashMode.TORCH : Config.FlashMode.OFF);
                s.configure(c);
            }
            Frame frame = s.update();
            GLES20.glViewport(0, 0, width, height);
            background.draw(frame);
            Shown shown = look(s, frame);
            if (shown != null) {
                shown.drawing = background.report();
                listener.shown(shown);
            }
        } catch (com.google.ar.core.exceptions.SessionPausedException e) {
            // between a pause and the surface's own pause: nothing to draw
            pausedFrames++;
        } catch (com.google.ar.core.exceptions.CameraNotAvailableException e) {
            listener.failed("The camera is not available. Another app may be using it.");
        } catch (RuntimeException e) {
            // one frame went wrong; the next one is tried, and the screen says what it was
            StackTraceElement[] at = e.getStackTrace();
            listener.trouble(e + (at.length > 0 ? " at " + at[0].getFileName() + ":" + at[0].getLineNumber() : ""));
        }
    }

    private Shown look(Session s, Frame frame) {
        Camera camera = frame.getCamera();
        long now = frame.getTimestamp();
        Shown shown = new Shown();
        shown.tracking = camera.getTrackingState() == TrackingState.TRACKING;
        shown.view = new float[16];
        shown.projection = new float[16];
        camera.getViewMatrix(shown.view, 0);
        camera.getProjectionMatrix(shown.projection, 0, 0.05f, 60f);
        shown.depth = depthSupported;
        float[] m = poseMatrix[poseAt];
        camera.getPose().toMatrix(m, 0);
        poseTime[poseAt] = now;
        poseAt = (poseAt + 1) % HISTORY;

        Mode mode = this.mode;
        for (Integer ask; (ask = cornerAsks.poll()) != null; ) {
            if (ask == -2) {
                corners.clear();
                manualBase = manualBox = null;
                manualRefusal = null;
                sparse.clear();
            } else if (mode == Mode.MANUAL) {
                corner(frame, shown, ask);
            }
        }
        if (mode == Mode.SCAN) {
            for (float[] tap; (tap = taps.poll()) != null; ) {
                float[] out = new float[2];
                frame.transformCoordinates2d(Coordinates2d.VIEW, tap, Coordinates2d.TEXTURE_NORMALIZED, out);
                engine.select(out[0], out[1]);
            }
            if (now - lastMeasured >= EVERY_NS) {
                lastMeasured = now;
                measure(s, frame, camera, now);
            }
            ScanTracker t = engine.tracker;
            synchronized (engine) {
                shown.state = t.state();
                shown.hint = t.hint();
                shown.progress = t.progress();
                shown.measurement = t.measurement();
                box(shown, t.box());
            }
        } else {
            taps.clear();
            if (mode == Mode.MANUAL) {
                shown.manualPoints = new double[3 * corners.size()];
                for (int i = 0; i < corners.size(); i++) {
                    System.arraycopy(corners.get(i), 0, shown.manualPoints, 3 * i, 3);
                }
                shown.manualRefusal = manualRefusal;
                shown.manualDone = manualBox != null;
                box(shown, manualBox != null ? manualBox : manualBase);
                shown.state = manualBox != null ? ScanTracker.State.STABLE : ScanTracker.State.SCANNING;
            } else if (mode == Mode.PAIR && now - lastCodeLook >= 300_000_000L) {
                lastCodeLook = now;
                shown.code = code(frame);
            }
        }
        return shown;
    }

    private static void box(Shown shown, BoxEstimate e) {
        if (e != null) {
            shown.corners = e.corners();
            shown.a = e.a;
            shown.b = e.b;
            shown.h = e.height();
        }
    }

    // ------------------------------------------------------------------ measuring one frame

    private FrameInfo info(Frame frame, Camera camera) {
        FrameInfo info = new FrameInfo();
        info.tracking = camera.getTrackingState() == TrackingState.TRACKING;
        if (!info.tracking) {
            TrackingFailureReason why = camera.getTrackingFailureReason();
            info.trouble = why == TrackingFailureReason.INSUFFICIENT_LIGHT ? FrameInfo.Trouble.DARK
                    : why == TrackingFailureReason.EXCESSIVE_MOTION ? FrameInfo.Trouble.FAST
                    : why == TrackingFailureReason.INSUFFICIENT_FEATURES ? FrameInfo.Trouble.FEATURELESS : FrameInfo.Trouble.OTHER;
        }
        LightEstimate light = frame.getLightEstimate();
        if (light != null && light.getState() == LightEstimate.State.VALID) {
            info.light = light.getPixelIntensity();
        }
        return info;
    }

    private void measure(Session s, Frame frame, Camera camera, long now) {
        FrameInfo info = info(frame, camera);
        Pose pose = new Pose().setColumnMajor(poseMatrix[(poseAt + HISTORY - 1) % HISTORY]);
        Intrinsics texture = intrinsics(camera.getTextureIntrinsics());
        double seconds = now / 1e9;
        if (!info.tracking) {
            engine.frame(null, texture, pose, seconds, info, null);
            return;
        }
        double[] levels = levels(s);
        if (!depthSupported) {
            // no depth image on this phone: the feature points the session has gathered
            try (com.google.ar.core.PointCloud pc = frame.acquirePointCloud()) {
                FloatBuffer points = pc.getPoints();
                IntBuffer ids = pc.getIds();
                int n = Math.min(points.remaining() / 4, ids.remaining());
                float[] xyzc = new float[4 * n];
                int[] id = new int[n];
                points.get(xyzc, 0, 4 * n);
                ids.get(id, 0, n);
                sparse.update(id, xyzc, n);
            }
            sparse.fill(cloud, pose.t, 0.2);
            info.waiting = cloud.size < 60;
            engine.frame(cloud, texture, pose, seconds, info, levels);
            return;
        }
        DepthFrame depth = depth(frame, texture);
        if (depth == null) {
            if (lastDepthTime < 0) {
                info.waiting = true;                   // depth from motion: nothing before the phone has moved
                engine.frame(null, texture, pose, seconds, info, levels);
            }
            return;                                    // the same depth image as last time: nothing new to measure
        }
        cloud.fromDepth(depth, MAX_POINTS, MIN_CONFIDENCE, MAX_RANGE);
        engine.frame(cloud, depth.intrinsics, depth.pose, lastDepthTime / 1e9, info, levels);
    }

    private static Intrinsics intrinsics(CameraIntrinsics in) {
        float[] f = in.getFocalLength(), c = in.getPrincipalPoint();
        int[] d = in.getImageDimensions();
        return new Intrinsics(f[0], f[1], c[0], c[1], d[0], d[1]);
    }

    /** The heights of the level surfaces the session has found. */
    private static double[] levels(Session s) {
        List<Double> ys = new ArrayList<>();
        for (Plane p : s.getAllTrackables(Plane.class)) {
            if (p.getTrackingState() == TrackingState.TRACKING && p.getSubsumedBy() == null && p.getType() == Plane.Type.HORIZONTAL_UPWARD_FACING) {
                ys.add((double) p.getCenterPose().ty());
            }
        }
        double[] out = new double[ys.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = ys.get(i);
        }
        return out;
    }

    /** The newest raw depth image with the pose of the camera at its time; null when there is none or it is the one seen last. */
    private DepthFrame depth(Frame frame, Intrinsics texture) {
        try (Image image = frame.acquireRawDepthImage16Bits(); Image sure = frame.acquireRawDepthConfidenceImage()) {
            long time = image.getTimestamp();
            if (time == lastDepthTime) {
                return null;
            }
            float[] at = poseAt(time);
            if (at == null) {
                return null;                           // older than every pose that is kept
            }
            lastDepthTime = time;
            int w = image.getWidth(), h = image.getHeight();
            if (depthMeters.length != w * h) {
                depthMeters = new float[w * h];
                depthConfidence = new byte[w * h];
            }
            Image.Plane plane = image.getPlanes()[0];
            ByteBuffer buffer = plane.getBuffer().order(ByteOrder.LITTLE_ENDIAN);
            int row = plane.getRowStride(), step = plane.getPixelStride();
            Image.Plane surePlane = sure.getPlanes()[0];
            ByteBuffer sureBuffer = surePlane.getBuffer();
            int sureRow = surePlane.getRowStride(), sureStep = surePlane.getPixelStride();
            boolean sameSize = sure.getWidth() == w && sure.getHeight() == h;
            for (int v = 0; v < h; v++) {
                for (int u = 0; u < w; u++) {
                    int mm = buffer.getShort(v * row + u * step) & 0xffff;
                    depthMeters[v * w + u] = mm / 1000f;
                    depthConfidence[v * w + u] = sameSize ? sureBuffer.get(v * sureRow + u * sureStep) : (byte) 255;
                }
            }
            return new DepthFrame(w, h, depthMeters, depthConfidence, texture.scaledTo(w, h), new Pose().setColumnMajor(at));
        } catch (NotYetAvailableException e) {
            return null;
        }
    }

    /** The pose kept for the frame nearest to a time, when that is within a quarter of a second. */
    private float[] poseAt(long time) {
        int best = -1;
        long least = 250_000_000L;
        for (int i = 0; i < HISTORY; i++) {
            long d = Math.abs(poseTime[i] - time);
            if (poseTime[i] != 0 && d < least) {
                least = d;
                best = i;
            }
        }
        return best < 0 ? null : poseMatrix[best];
    }

    // ------------------------------------------------------------------ corners by hand

    private void corner(Frame frame, Shown shown, int ask) {
        manualRefusal = null;
        if (ask < 0) {
            if (manualBox != null) {
                manualBox = null;
            } else if (!corners.isEmpty()) {
                corners.remove(corners.size() - 1);
                manualBase = null;
            }
            return;
        }
        if (manualBox != null) {
            return;
        }
        if (frame.getCamera().getTrackingState() != TrackingState.TRACKING) {
            manualRefusal = "The phone has lost its position. Move it slowly until the picture is steady";
            return;
        }
        if (corners.size() < 3) {
            double[] hit = hit(frame, width / 2f, height / 2f);
            if (hit == null) {
                manualRefusal = "No surface is known there yet. Move the phone a little and try again";
                return;
            }
            corners.add(hit);
            if (corners.size() == 3) {
                ManualBox.Result r = ManualBox.base(corners.get(0), corners.get(1), corners.get(2));
                if (r.refusal != null) {
                    manualRefusal = r.refusal.text;
                    corners.remove(2);
                } else {
                    manualBase = r.estimate;
                }
            }
            return;
        }
        // the ray through the middle of the view
        float[] vp = new float[16], inverse = new float[16];
        Matrix.multiplyMM(vp, 0, shown.projection, 0, shown.view, 0);
        if (!Matrix.invertM(inverse, 0, vp, 0)) {
            return;
        }
        float[] near = new float[4], far = new float[4];
        Matrix.multiplyMV(near, 0, inverse, 0, new float[] {0, 0, -1, 1}, 0);
        Matrix.multiplyMV(far, 0, inverse, 0, new float[] {0, 0, 1, 1}, 0);
        double[] origin = {near[0] / near[3], near[1] / near[3], near[2] / near[3]};
        double[] dir = {far[0] / far[3] - origin[0], far[1] / far[3] - origin[1], far[2] / far[3] - origin[2]};
        ManualBox.Result r = ManualBox.height(manualBase, origin, dir);
        if (r.refusal != null) {
            manualRefusal = r.refusal.text;
        } else {
            manualBox = r.estimate;
        }
    }

    /** The point of the world the session finds under a place of the view: on a surface it knows, or from depth. */
    private static double[] hit(Frame frame, float x, float y) {
        for (HitResult hit : frame.hitTest(x, y)) {
            Trackable t = hit.getTrackable();
            boolean good = t instanceof Plane && ((Plane) t).isPoseInPolygon(hit.getHitPose()) || t instanceof DepthPoint
                    || t instanceof Point && ((Point) t).getOrientationMode() == Point.OrientationMode.ESTIMATED_SURFACE_NORMAL;
            if (good) {
                com.google.ar.core.Pose p = hit.getHitPose();
                return new double[] {p.tx(), p.ty(), p.tz()};
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ the code of the computer's address

    private String code(Frame frame) {
        try (Image image = frame.acquireCameraImage()) {
            Image.Plane plane = image.getPlanes()[0];
            ByteBuffer buffer = plane.getBuffer();
            int w = image.getWidth(), h = image.getHeight(), row = plane.getRowStride();
            byte[] luma = new byte[w * h];
            for (int v = 0; v < h; v++) {
                buffer.position(v * row);
                buffer.get(luma, v * w, Math.min(w, buffer.remaining()));
            }
            Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
            hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
            return qr.decode(new BinaryBitmap(new HybridBinarizer(new PlanarYUVLuminanceSource(luma, w, h, 0, 0, w, h, false))), hints).getText();
        } catch (NotYetAvailableException | ReaderException e) {
            return null;
        } finally {
            qr.reset();
        }
    }
}
