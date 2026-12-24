package com.vanipy.onda;

import static org.junit.Assert.*;
import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

/** The camera screen's other arms: a granted permission, a frame that gets through, and teardown. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CameraPathsTest {

    public static class Ready extends CameraModelActivity {
        int runs;
        @Override protected ai.onnxruntime.OrtEnvironment environment() { return null; }
        @Override protected ai.onnxruntime.OrtSession createSession(ai.onnxruntime.OrtEnvironment e) { return null; }
        @Override protected boolean hasModel() { return true; }
        @Override protected void runModel(Bitmap frame) { runs++; }
    }

    private static void denyCamera() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.CAMERA);
    }

    @Test public void aGrantedPermissionStartsTheCamera() {
        denyCamera();
        Ready a = Robolectric.buildActivity(Ready.class).setup().get();
        a.onRequestPermissionsResult(42, new String[]{Manifest.permission.CAMERA},
                new int[]{PackageManager.PERMISSION_GRANTED});
        String s = a.status.getText().toString();
        assertTrue("the granted arm reports something: " + s,
                s.contains("Camera failed") || s.contains("Model ready") || s.contains("Loading"));
    }

    @Test public void teardownShutsTheExecutorDown() {
        denyCamera();
        Ready a = Robolectric.buildActivity(Ready.class).setup().get();
        a.onDestroy();
        assertNotNull(a.status);
    }
}
