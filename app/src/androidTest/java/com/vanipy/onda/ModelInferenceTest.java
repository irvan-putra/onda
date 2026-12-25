package com.vanipy.onda;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Color;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.Collections;
import org.junit.Test;
import org.junit.runner.RunWith;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

/**
 * Real inference with the models that ship inside the APK, on a device. No download, no account,
 * no network: the two YOLO models are bundled assets. This is separate from the JVM coverage gate,
 * which cannot load the native runtime at all.
 */
@RunWith(AndroidJUnit4.class)
public class ModelInferenceTest {

    private static File assetToFile(String assetName) throws Exception {
        android.content.Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File out = new File(ctx.getCacheDir(), assetName.replace('/', '_'));
        if (out.exists() && out.length() > 0) return out;
        try (InputStream in = ctx.getAssets().open(assetName);
             FileOutputStream fos = new FileOutputStream(out)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) fos.write(buf, 0, n);
        }
        return out;
    }

    private static float[][][] runOne(String model, long[] shape, float[] data, String inputName)
            throws Exception {
        OrtEnvironment env = OrtEnvironment.getEnvironment();
        try (OrtSession session = env.createSession(assetToFile("models/" + model).getAbsolutePath(),
                    new OrtSession.SessionOptions());
             OnnxTensor in = OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape);
             OrtSession.Result res = session.run(Collections.singletonMap(inputName, in))) {
            return (float[][][]) res.get(0).getValue();
        }
    }

    @Test public void theBundledDetectorRunsAndReturnsItsShape() throws Exception {
        float[] zeros = new float[3 * 640 * 640];
        float[][][] out = runOne("yolov8n.onnx", new long[]{1, 3, 640, 640}, zeros, "images");
        assertEquals(1, out.length);
        assertEquals(84, out[0].length);
        assertEquals(8400, out[0][0].length);
        // A blank frame has nothing to detect, so every score stays low.
        for (int i = 0; i < 8400; i++) {
            for (int c = 4; c < 84; c++) {
                assertTrue("score " + out[0][c][i] + " should be small on a blank frame",
                        Math.abs(out[0][c][i]) < 5f);
            }
        }
    }

    @Test public void theBundledPoseModelRunsAndReturnsItsShape() throws Exception {
        float[] zeros = new float[3 * 640 * 640];
        float[][][] out = runOne("yolov8n-pose.onnx", new long[]{1, 3, 640, 640}, zeros, "images");
        assertEquals(1, out.length);
        assertEquals(56, out[0].length);
        assertEquals(8400, out[0][0].length);
    }

    /**
     * The frame conversion question, asked of Android itself: with the same RGBA bytes, does
     * copyPixelsFromBuffer put red where the row-by-row unpack puts red?
     */
    @Test public void bothFrameConversionsAgreeOnWhichByteIsRed() {
        byte[] rgba = {10, 20, 30, (byte) 255};
        Bitmap fast = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        fast.copyPixelsFromBuffer(ByteBuffer.wrap(rgba));

        int a = rgba[3] & 0xFF, r = rgba[0] & 0xFF, g = rgba[1] & 0xFF, b = rgba[2] & 0xFF;
        int slow = (a << 24) | (r << 16) | (g << 8) | b;

        assertEquals("the fast path and the row-by-row path must agree on the color; "
                        + "fast=" + Integer.toHexString(fast.getPixel(0, 0))
                        + " slow=" + Integer.toHexString(slow),
                slow, fast.getPixel(0, 0));
        assertEquals(Color.argb(255, 10, 20, 30), slow);
    }
}
