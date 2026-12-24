package com.vanipy.onda;

import static org.junit.Assert.*;
import android.Manifest;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;
import java.lang.reflect.Method;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import ai.onnxruntime.OrtEnvironment;

/** The classification screen before the model is on the phone: it says so and offers the download. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ClassifyDownloadTest {

    public static class NoModel extends ClassifyActivity {
        @Override protected OrtEnvironment environment() { return null; }
        @Override protected boolean hasModel() { return false; }
    }

    private static java.util.List<View> children(View v) {
        java.util.List<View> out = new java.util.ArrayList<>();
        out.add(v);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) out.addAll(children(g.getChildAt(i)));
        }
        return out;
    }

    private static String allText(View v) {
        StringBuilder sb = new StringBuilder();
        if (v instanceof TextView) sb.append(((TextView) v).getText()).append('\n');
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) sb.append(allText(g.getChildAt(i)));
        }
        return sb.toString();
    }

    @Test public void withoutTheModelItNamesTheSizeAndOffersOneDownload() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.CAMERA);
        NoModel a = Robolectric.buildActivity(NoModel.class).setup().get();
        for (int i = 0; i < 100; i++) Shadows.shadowOf(Looper.getMainLooper()).idle();
        String text = allText(a.getWindow().getDecorView());
        assertTrue("the missing model is named: " + text, text.contains("MobileNetV2 is not on the phone yet"));
        assertTrue("the size is named before anything is fetched: " + text, text.contains("~14 MB"));
        assertTrue("the source is named: " + text, text.contains("ONNX Model Zoo"));
        boolean download = false;
        for (View v : children(a.getWindow().getDecorView())) {
            if (v instanceof Button && ((Button) v).getText().toString().startsWith("Download")) download = true;
        }
        assertTrue("the download button is offered", download);
    }

    @Test public void aLabelOutsideTheListIsNamedByItsNumber() throws Exception {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.CAMERA);
        NoModel a = Robolectric.buildActivity(NoModel.class).setup().get();
        Method label = ClassifyActivity.class.getDeclaredMethod("label", int.class);
        label.setAccessible(true);
        assertEquals("class -1", label.invoke(a, -1));
        assertEquals("class 10000", label.invoke(a, 10000));
        String known = (String) label.invoke(a, 0);
        assertNotNull(known);
        assertFalse("a label was found for class 0", known.startsWith("class 0"));
        assertFalse("the comma part is trimmed", known.contains(","));
    }
}
