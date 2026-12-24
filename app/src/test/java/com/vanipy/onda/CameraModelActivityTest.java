package com.vanipy.onda;

import static org.junit.Assert.*;
import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.os.Looper;
import java.io.File;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowApplication;

import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

/**
 * The shared camera screen: what it says while the model loads, when the model fails, when the
 * camera is refused, and what tapping the preview does.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CameraModelActivityTest {

    /** A concrete screen: the session is whatever the test asks for, the model run does nothing. */
    public static class TestScreen extends CameraModelActivity {
        static boolean failSession = false;
        static int runs = 0;

        @Override protected OrtEnvironment environment() { return null; }

        @Override protected OrtSession createSession(OrtEnvironment env) throws Exception {
            if (failSession) throw new IllegalStateException("no model here");
            return null;
        }

        @Override protected void runModel(Bitmap frame) { runs++; }

        File exposeAssetToFile(String name) throws Exception { return assetToFile(name); }
        String[] exposeLoadLabels(String name) { return loadLabels(name); }
    }

    private void settle() throws Exception {
        for (int i = 0; i < 200; i++) {
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(5);
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private static android.view.View findPreview(android.view.View v) {
        if (v instanceof androidx.camera.view.PreviewView) return v;
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                android.view.View found = findPreview(g.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static String statusOf(CameraModelActivity a) {
        return a.status.getText().toString();
    }

    @Test public void aMissingCameraPermissionIsSaidPlainly() throws Exception {
        ShadowApplication app = Shadows.shadowOf(RuntimeEnvironment.getApplication());
        app.denyPermissions(Manifest.permission.CAMERA);
        TestScreen.failSession = false;
        TestScreen a = Robolectric.buildActivity(TestScreen.class).setup().get();
        a.onRequestPermissionsResult(42, new String[]{Manifest.permission.CAMERA},
                new int[]{PackageManager.PERMISSION_DENIED});
        assertTrue(statusOf(a).contains("Camera permission denied"));
    }

    @Test public void aGrantedPermissionGoesOnToStartTheCamera() throws Exception {
        ShadowApplication app = Shadows.shadowOf(RuntimeEnvironment.getApplication());
        app.grantPermissions(Manifest.permission.CAMERA);
        TestScreen.failSession = false;
        TestScreen a = Robolectric.buildActivity(TestScreen.class).setup().get();
        settle();
        String s = statusOf(a);
        assertTrue("the model thread reported something: " + s,
                s.contains("Model ready") || s.contains("Camera failed"));
    }

    @Test public void aModelThatFailsToLoadSaysSoInsteadOfCrashing() throws Exception {
        ShadowApplication app = Shadows.shadowOf(RuntimeEnvironment.getApplication());
        app.denyPermissions(Manifest.permission.CAMERA);
        TestScreen.failSession = true;
        try {
            TestScreen a = Robolectric.buildActivity(TestScreen.class).setup().get();
            settle();
            assertTrue(statusOf(a).contains("Model failed to load: no model here"));
        } finally {
            TestScreen.failSession = false;
        }
    }

    @Test public void tappingThePreviewPausesAndResumesAnalysis() throws Exception {
        ShadowApplication app = Shadows.shadowOf(RuntimeEnvironment.getApplication());
        app.denyPermissions(Manifest.permission.CAMERA);
        TestScreen a = Robolectric.buildActivity(TestScreen.class).setup().get();
        android.view.View preview = findPreview(a.getWindow().getDecorView());
        assertNotNull("the preview is on screen", preview);
        preview.performClick();
        assertEquals("Paused. Tap to resume.", statusOf(a));
        preview.performClick();
        assertEquals("Resumed.", statusOf(a));
    }

    @Test public void theAssetHelpersCopyOnceAndSurviveAMissingAsset() throws Exception {
        ShadowApplication app = Shadows.shadowOf(RuntimeEnvironment.getApplication());
        app.denyPermissions(Manifest.permission.CAMERA);
        TestScreen a = Robolectric.buildActivity(TestScreen.class).setup().get();
        File copied = a.exposeAssetToFile("coco.txt");
        assertTrue(copied.exists());
        assertTrue(copied.length() > 0);
        long first = copied.lastModified();
        File again = a.exposeAssetToFile("coco.txt");
        assertEquals(first, again.lastModified());
        String[] labels = a.exposeLoadLabels("coco.txt");
        assertTrue("the label list is read", labels.length > 0);
        assertEquals(0, a.exposeLoadLabels("nope.txt").length);
    }
}
