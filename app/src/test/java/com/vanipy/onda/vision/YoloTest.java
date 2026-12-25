package com.vanipy.onda.vision;

import static org.junit.Assert.*;
import android.graphics.Bitmap;
import android.graphics.Color;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** The model front and back ends: letterbox, tensor packing, the two output parsers, and NMS. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class YoloTest {

    private static Bitmap bitmap(int w, int h) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.RED);
        return b;
    }

    @Test public void letterboxPadsTheShortSideAndRecordsTheTransform() {
        float[] tp = new float[3];
        Bitmap out = Yolo.letterbox(bitmap(200, 100), 640, tp);
        assertEquals(640, out.getWidth());
        assertEquals(640, out.getHeight());
        assertEquals(3.2f, tp[0], 1e-5f);
        assertEquals(0f, tp[1], 1e-5f);
        assertEquals(160f, tp[2], 1e-5f);
        assertEquals(100f, Yolo.unletterboxX(320f, tp), 1e-4f);
        assertEquals(50f, Yolo.unletterboxY(320f, tp), 1e-4f);
    }

    @Test public void nchwIsRedGreenBlueOver255() {
        Bitmap b = Bitmap.createBitmap(2, 1, Bitmap.Config.ARGB_8888);
        b.setPixel(0, 0, Color.rgb(255, 0, 0));
        b.setPixel(1, 0, Color.rgb(0, 0, 255));
        float[] t = Yolo.bitmapToNchw(b);
        assertEquals(6, t.length);
        assertEquals(1f, t[0], 1e-6f);
        assertEquals(0f, t[1], 1e-6f);
        assertEquals(1f, t[5], 1e-6f);
    }

    @Test public void detectKeepsWhatClearsTheThresholdAndDropsWhatDoesNot() {
        int anchors = 2, classes = 2;
        float[] out = new float[(4 + classes) * anchors];
        out[0] = 10; out[anchors] = 20; out[2 * anchors] = 4; out[3 * anchors] = 8;
        out[(4 + 1) * anchors] = 0.9f;
        out[1] = 500; out[anchors + 1] = 500; out[2 * anchors + 1] = 10; out[3 * anchors + 1] = 10;
        out[(4 + 0) * anchors + 1] = 0.1f;
        List<Yolo.Det> dets = Yolo.parseDetect(out, anchors, classes, 0.5f);
        assertEquals(1, dets.size());
        Yolo.Det d = dets.get(0);
        assertEquals(1, d.cls);
        assertEquals(8f, d.x1, 1e-5f);
        assertEquals(16f, d.y1, 1e-5f);
        assertEquals(12f, d.x2, 1e-5f);
        assertEquals(24f, d.y2, 1e-5f);
    }

    @Test public void twoBoxesOnTheSameThingBecomeOneAndTwoApartStayTwo() {
        Yolo.Det a = det(0, 0, 100, 100, 0.9f);
        Yolo.Det b = det(2, 2, 98, 98, 0.8f);
        Yolo.Det c = det(500, 500, 600, 600, 0.7f);
        List<Yolo.Det> in = new ArrayList<>();
        in.add(b); in.add(c); in.add(a);
        List<Yolo.Det> kept = Yolo.nms(in, 0.45f);
        assertEquals(2, kept.size());
        assertEquals(0.9f, kept.get(0).score, 1e-6f);
    }

    @Test public void aBoxAlreadySuppressedIsSkippedAgainInTheNextRound() {
        // The first box removes the third; when the second box runs its own round, the
        // third is already gone and must be skipped rather than compared twice.
        Yolo.Det a = det(0, 0, 10, 10, 0.9f);
        Yolo.Det b = det(100, 100, 110, 110, 0.8f);
        Yolo.Det c = det(0, 0, 10, 10, 0.7f);
        List<Yolo.Det> in = new ArrayList<>();
        in.add(a); in.add(b); in.add(c);
        List<Yolo.Det> kept = Yolo.nms(in, 0.45f);
        assertEquals(2, kept.size());
        assertEquals(0.9f, kept.get(0).score, 1e-6f);
        assertEquals(0.8f, kept.get(1).score, 1e-6f);
    }

    @Test public void theUtilityHolderCanBeInstantiated() {
        // Yolo is a holder of static functions, so the only thing to reach is the
        // constructor the compiler writes at the class line.
        assertNotNull(new Yolo());
    }

    private static Yolo.Det det(float x1, float y1, float x2, float y2, float s) {
        Yolo.Det d = new Yolo.Det();
        d.x1 = x1; d.y1 = y1; d.x2 = x2; d.y2 = y2; d.score = s;
        return d;
    }

    @Test public void poseReadsTheKeypointsAndDropsTheWeak() {
        int anchors = 2;
        float[] out = new float[56 * anchors];
        out[4 * anchors] = 0.8f;
        out[0] = 100; out[anchors] = 100; out[2 * anchors] = 50; out[3 * anchors] = 50;
        out[5 * anchors] = 11f; out[6 * anchors] = 12f; out[7 * anchors] = 0.99f;
        out[4 * anchors + 1] = 0.2f;
        List<Yolo.Pose> poses = Yolo.parsePose(out, anchors, 0.5f);
        assertEquals(1, poses.size());
        assertEquals(75f, poses.get(0).x1, 1e-5f);
        assertEquals(11f, poses.get(0).kpts[0], 1e-5f);
        assertEquals(12f, poses.get(0).kpts[1], 1e-5f);
        assertEquals(0.99f, poses.get(0).kpts[2], 1e-5f);
    }

    @Test public void rotateReturnsTheSameBitmapAtZeroAndATurnedOneOtherwise() {
        Bitmap src = bitmap(10, 20);
        assertSame(src, Yolo.rotate(src, 0));
        Bitmap turned = Yolo.rotate(src, 90);
        assertEquals(20, turned.getWidth());
        assertEquals(10, turned.getHeight());
    }
}
