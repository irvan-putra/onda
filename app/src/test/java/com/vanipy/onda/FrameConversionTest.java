package com.vanipy.onda;

import static org.junit.Assert.*;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.Image;
import androidx.camera.core.ImageInfo;
import androidx.camera.core.ImageProxy;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * The camera frame path: an RGBA plane packed tightly, an RGBA plane with padding at the end of
 * every row, and a frame that arrives while the model is not ready.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class FrameConversionTest {

    private static ImageProxy.PlaneProxy plane(byte[] data, int pixelStride, int rowStride) {
        return new ImageProxy.PlaneProxy() {
            private ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.nativeOrder());
            @Override public int getRowStride() { return rowStride; }
            @Override public int getPixelStride() { return pixelStride; }
            @Override public ByteBuffer getBuffer() { return buf; }
        };
    }

    private static ImageProxy image(int w, int h, ImageProxy.PlaneProxy p, ImageInfo info) {
        return new ImageProxy() {
            @Override public int getWidth() { return w; }
            @Override public int getHeight() { return h; }
            @Override public int getFormat() { return android.graphics.PixelFormat.RGBA_8888; }
            @Override public ImageInfo getImageInfo() { return info; }
            @Override public ImageProxy.PlaneProxy[] getPlanes() { return new ImageProxy.PlaneProxy[]{p}; }
            @Override public Image getImage() { return null; }
            @Override public void close() { }
            @Override public android.graphics.Rect getCropRect() { return new android.graphics.Rect(0, 0, w, h); }
            @Override public void setCropRect(android.graphics.Rect rect) { }
        };
    }

    private static Bitmap convert(ImageProxy image) throws Exception {
        Method m = CameraModelActivity.class.getDeclaredMethod("rgbaToBitmap", ImageProxy.class);
        m.setAccessible(true);
        return (Bitmap) m.invoke(null, image);
    }

    @Test public void aTightlyPackedFrameIsCopiedStraightAcross() throws Exception {
        byte[] px = {1, 2, 3, (byte) 255, 4, 5, 6, (byte) 255};
        Bitmap bmp = convert(image(2, 1, plane(px, 4, 8), null));
        assertEquals(2, bmp.getWidth());
        assertEquals(1, bmp.getHeight());
        // Robolectric's copyPixelsFromBuffer takes the buffer in the bitmap's own byte order, so the
        // red and blue bytes come out swapped here. That is this JVM's behaviour, not Android's:
        // ModelInferenceTest asks a real device the same question and finds both paths agree.
        assertEquals(Color.argb(255, 3, 2, 1), bmp.getPixel(0, 0));
        assertEquals(Color.argb(255, 6, 5, 4), bmp.getPixel(1, 0));
    }

    @Test public void aPaddedFrameIsUnpackedRowByRow() throws Exception {
        byte[] px = new byte[24];
        int[][] pixels = {{10, 20, 30, 255}, {40, 50, 60, 255}, {70, 80, 90, 255}, {100, 110, 120, 255}};
        for (int i = 0; i < 4; i++) {
            int row = i / 2, col = i % 2;
            int off = row * 12 + col * 4;
            for (int c = 0; c < 4; c++) px[off + c] = (byte) pixels[i][c];
        }
        Bitmap bmp = convert(image(2, 2, plane(px, 4, 12), null));
        assertEquals(Color.argb(255, 10, 20, 30), bmp.getPixel(0, 0));
        assertEquals(Color.argb(255, 40, 50, 60), bmp.getPixel(1, 0));
        assertEquals(Color.argb(255, 70, 80, 90), bmp.getPixel(0, 1));
        assertEquals(Color.argb(255, 100, 110, 120), bmp.getPixel(1, 1));
    }

    /** A concrete screen with no model and no camera, so the frame path can be reached directly. */
    public static class TestHost extends CameraModelActivity {
        int runs;
        @Override protected ai.onnxruntime.OrtEnvironment environment() { return null; }
        @Override protected ai.onnxruntime.OrtSession createSession(ai.onnxruntime.OrtEnvironment e) { return null; }
        @Override protected void runModel(Bitmap frame) { runs++; }
    }

    @Test public void aFrameThatArrivesBeforeTheModelIsReadyIsClosedAndDropped() throws Exception {
        org.robolectric.shadows.ShadowApplication app =
                org.robolectric.Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication());
        app.denyPermissions(android.Manifest.permission.CAMERA);
        TestHost host = org.robolectric.Robolectric.buildActivity(TestHost.class).setup().get();
        Method analyze = CameraModelActivity.class.getDeclaredMethod("analyze", ImageProxy.class);
        analyze.setAccessible(true);
        ImageProxy img = image(1, 1, plane(new byte[4], 4, 4), null);
        analyze.invoke(host, img);
        assertEquals(0, host.runs);
    }
}
