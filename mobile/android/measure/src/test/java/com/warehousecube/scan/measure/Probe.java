package com.warehousecube.scan.measure;

/** Prints what the detector makes of scenes; for looking into a failing case by hand. */
final class Probe {
    public static void main(String[] args) {
        BoxDetector detector = new BoxDetector();
        for (int turn = 0; turn < 90; turn += 15) {
            for (int az = 10; az < 360; az += 50) {
                Scene scene = new Scene().box(0, 0, turn, 0.61, 0.46, 0, 0.41);
                double[] eye = Scene.eye(0, 0, az, 1.1, 1.25), target = {0, 0.41, 0};
                PointCloud c = scene.cloud(eye, target, 240, 180, 65);
                double[] seed = BoxDetector.seedOnRay(c, eye, new double[] {target[0] - eye[0], target[1] - eye[1], target[2] - eye[2]}, 0.03);
                BoxDetector.Result r = detector.detect(c, seed, null);
                System.out.printf("turn %2d az %3d  %s%n", turn, az, r.failure != null ? r.failure + " " + detector.note
                        : String.format("%.3f %.3f %.3f sides %d", r.estimate.a, r.estimate.b, r.estimate.height(), r.estimate.sidesSeen));
            }
        }
    }
}
