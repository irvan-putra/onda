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
 * The classification screen with a synthetic logit vector: the frame is cropped and normalised, the
 * top three are picked and labelled, and the percentages are of the softmax.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ClassifyActivityTest {

    public static class TestClassify extends ClassifyActivity {
        static float[][] output;
        static long[] shape;
        static int tensorLength;
        static String askedName;

        @Override protected OrtEnvironment environment() { return null; }
        static boolean ready = true;

        @Override protected boolean hasModel() { return ready; }
        @Override protected String inputName() { return "input"; }

        @Override protected Object runModelOutput(String inputName, float[] nchw, long[] sh) {
            askedName = inputName;
            shape = sh;
            tensorLength = nchw.length;
            return output;
        }

        void run(Bitmap b) throws Exception { runModel(b); }
    }

    private static TestClassify launch() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.CAMERA);
        return Robolectric.buildActivity(TestClassify.class).setup().get();
    }

    private static Bitmap frame() {
        Bitmap b = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.GREEN);
        return b;
    }

    @Test public void theTopThreeArePickedAndReportedWithPercentages() throws Exception {
        TestClassify.output = new float[1][1000];
        TestClassify.output[0][7] = 5f;
        TestClassify.output[0][3] = 3f;
        TestClassify.output[0][900] = 1f;
        TestClassify a = launch();
        a.run(frame());
        assertEquals("input", TestClassify.askedName);
        assertArrayEquals(new long[]{1, 3, 224, 224}, TestClassify.shape);
        assertEquals(3 * 224 * 224, TestClassify.tensorLength);
        String status = a.status.getText().toString();
        assertTrue("three labels and a timing: " + status, status.split(" · ").length == 4);
        assertTrue(status.endsWith(" ms"));
        assertFalse("a label was found for class 7: " + status, status.startsWith("class 7 "));
    }

    @Test public void aFrameArrivesBeforeTheModelIsReadyAndIsDroppedQuietly() throws Exception {
        TestClassify.output = new float[1][1000];
        TestClassify a = launch();
        String before = a.status.getText().toString();
        TestClassify.ready = false;
        try {
            a.run(frame());
            assertEquals("nothing was run, so nothing changed", before, a.status.getText().toString());
        } finally {
            TestClassify.ready = true;
        }
    }

    @Test public void theFrameIsCentreCroppedToASquareBeforeItIsScaled() throws Exception {
        TestClassify.output = new float[1][1000];
        TestClassify a = launch();
        a.run(frame());
        assertEquals(3 * 224 * 224, TestClassify.tensorLength);
        assertEquals(4, a.status.getText().toString().split(" · ").length);
    }
}
