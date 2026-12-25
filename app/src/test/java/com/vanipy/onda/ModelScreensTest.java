package com.vanipy.onda;

import static org.junit.Assert.*;
import android.Manifest;
import android.graphics.Bitmap;
import android.graphics.Color;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import ai.onnxruntime.OrtEnvironment;

/**
 * The two camera screens end to end, with the model call replaced by a synthetic output: the frame
 * is prepared, the numbers are parsed, boxes are mapped back to the original frame, and the status
 * line is the one the screen would show. The native call itself is not exercised here.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ModelScreensTest {

    private static Bitmap frame() {
        Bitmap b = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.GRAY);
        return b;
    }

    private static void denyCamera() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.CAMERA);
    }

    public static class TestDetect extends DetectActivity {
        static float[][][] output;
        static long[] shape;
        static int tensorLength;
        static String askedName;

        @Override protected OrtEnvironment environment() { return null; }

        @Override protected Object runModelOutput(String inputName, float[] nchw, long[] sh) {
            askedName = inputName;
            shape = sh;
            tensorLength = nchw.length;
            return output;
        }

        void run(Bitmap b) throws Exception { runModel(b); }
    }

    public static class TestPose extends PoseActivity {
        static float[][][] output;
        static long[] shape;

        @Override protected OrtEnvironment environment() { return null; }

        @Override protected Object runModelOutput(String inputName, float[] nchw, long[] sh) {
            shape = sh;
            return output;
        }

        void run(Bitmap b) throws Exception { runModel(b); }
    }

    @Test public void aDetectionFrameIsPackedRunParsedAndReported() throws Exception {
        denyCamera();
        TestDetect.output = new float[1][84][8400];
        TestDetect.output[0][0][0] = 320;
        TestDetect.output[0][1][0] = 320;
        TestDetect.output[0][2][0] = 100;
        TestDetect.output[0][3][0] = 100;
        TestDetect.output[0][4][0] = 0.9f;
        TestDetect a = Robolectric.buildActivity(TestDetect.class).setup().get();
        a.run(frame());
        assertEquals("images", TestDetect.askedName);
        assertArrayEquals(new long[]{1, 3, 640, 640}, TestDetect.shape);
        assertEquals(3 * 640 * 640, TestDetect.tensorLength);
        String status = a.status.getText().toString();
        assertTrue("one object was found: " + status, status.startsWith("1 objects"));
        assertTrue("the timing is reported: " + status, status.endsWith("ms/frame"));
    }

    @Test public void aFrameWithNoObjectSaysZero() throws Exception {
        denyCamera();
        TestDetect.output = new float[1][84][8400];
        TestDetect a = Robolectric.buildActivity(TestDetect.class).setup().get();
        a.run(frame());
        assertTrue(a.status.getText().toString().startsWith("0 objects"));
    }

    @Test public void aPoseFrameIsFlattenedParsedAndReported() throws Exception {
        denyCamera();
        TestPose.output = new float[1][56][8400];
        TestPose.output[0][4][0] = 0.9f;
        TestPose.output[0][0][0] = 320;
        TestPose.output[0][1][0] = 320;
        TestPose.output[0][2][0] = 100;
        TestPose.output[0][3][0] = 100;
        TestPose a = Robolectric.buildActivity(TestPose.class).setup().get();
        a.run(frame());
        assertArrayEquals(new long[]{1, 3, 640, 640}, TestPose.shape);
        String status = a.status.getText().toString();
        assertTrue("one person was found: " + status, status.startsWith("1 person(s)"));
    }

    @Test public void aFrameWithNoPersonSaysZero() throws Exception {
        denyCamera();
        TestPose.output = new float[1][56][8400];
        TestPose a = Robolectric.buildActivity(TestPose.class).setup().get();
        a.run(frame());
        assertTrue(a.status.getText().toString().startsWith("0 person(s)"));
    }
}
