package com.vanipy.onda.ort;

import static org.junit.Assert.*;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import com.vanipy.onda.vision.Yolo;

/** What the overlay actually puts on the canvas: boxes with labels, keypoints, and bones. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class OverlayViewTest {

    private OverlayView view(int w, int h) {
        OverlayView v = new OverlayView(RuntimeEnvironment.getApplication());
        v.layout(0, 0, w, h);
        return v;
    }

    private static Bitmap render(OverlayView v, int w, int h) {
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        v.draw(c);
        return bmp;
    }

    private static int count(Bitmap bmp, int color) {
        int n = 0;
        for (int x = 0; x < bmp.getWidth(); x++) {
            for (int y = 0; y < bmp.getHeight(); y++) if (bmp.getPixel(x, y) == color) n++;
        }
        return n;
    }

    private static Yolo.Det det(float x1, float y1, float x2, float y2, int cls, float score) {
        Yolo.Det d = new Yolo.Det();
        d.x1 = x1; d.y1 = y1; d.x2 = x2; d.y2 = y2; d.cls = cls; d.score = score;
        return d;
    }

    @Test public void nothingSetDrawsNothing() {
        OverlayView v = view(100, 100);
        v.setResults(null, null, null, 0, 0);
        Bitmap bmp = render(v, 100, 100);
        assertEquals(0, count(bmp, Color.GREEN));
    }

    @Test public void aDetectionIsDrawnWithItsLabelWhenTheCatalogKnowsIt() {
        OverlayView v = view(200, 200);
        List<Yolo.Det> dets = new ArrayList<>();
        dets.add(det(10, 10, 50, 50, 0, 0.91f));
        v.setResults(dets, null, new String[]{"cat"}, 100, 100);
        Bitmap bmp = render(v, 200, 200);
        assertTrue("the box is on the canvas", count(bmp, Color.GREEN) > 0);
        assertTrue("the label has text", count(bmp, Color.WHITE) > 0);
    }

    @Test public void aClassWithNoLabelIsNamedByItsNumber() {
        OverlayView v = view(200, 200);
        List<Yolo.Det> dets = new ArrayList<>();
        dets.add(det(10, 10, 50, 50, 5, 0.5f));
        v.setResults(dets, null, new String[]{"cat"}, 100, 100);
        Bitmap bmp = render(v, 200, 200);
        assertTrue("the box is on the canvas", count(bmp, Color.GREEN) > 0);
        assertTrue("the fallback label has text", count(bmp, Color.WHITE) > 0);
    }

    @Test public void aNegativeClassIsNamedByItsNumberToo() {
        OverlayView v = view(200, 200);
        List<Yolo.Det> dets = new ArrayList<>();
        dets.add(det(10, 10, 50, 50, -1, 0.5f));
        v.setResults(dets, null, new String[]{"cat"}, 100, 100);
        Bitmap bmp = render(v, 200, 200);
        assertTrue("the box is on the canvas", count(bmp, Color.GREEN) > 0);
        assertTrue("a class below the catalog is named by its number", count(bmp, Color.WHITE) > 0);
    }

    @Test public void confidentKeypointsAndTheirBonesAreDrawn() {
        OverlayView v = view(200, 200);
        Yolo.Pose p = new Yolo.Pose();
        p.x1 = 10; p.y1 = 10; p.x2 = 60; p.y2 = 60; p.score = 0.8f;
        p.kpts[0] = 20; p.kpts[1] = 20; p.kpts[2] = 0.9f;
        p.kpts[3] = 40; p.kpts[4] = 40; p.kpts[5] = 0.9f;
        p.kpts[6] = 60; p.kpts[7] = 60; p.kpts[8] = 0.1f;
        List<Yolo.Pose> poses = new ArrayList<>();
        poses.add(p);
        v.setResults(null, poses, null, 100, 100);
        Bitmap bmp = render(v, 200, 200);
        assertTrue("keypoints are on the canvas", count(bmp, Color.CYAN) > 0);
        assertTrue("the confident bone is drawn", count(bmp, Color.YELLOW) > 0);
        assertTrue("the pose box is drawn", count(bmp, Color.GREEN) > 0);
    }
}
