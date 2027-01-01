package com.vanipy.onda;

import static org.junit.Assert.*;
import android.Manifest;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ProgressBar;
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
import com.vanipy.onda.ort.ModelStore;

/** The classification screen before the model is on the phone: it says so and offers the download. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ClassifyDownloadTest {

    public static class NoModel extends ClassifyActivity {
        @Override protected OrtEnvironment environment() { return null; }
        @Override protected boolean hasModel() { return false; }
    }

    /** The same screen, with the network replaced by whatever the test hands it. */
    public static class WithFakeTransport extends NoModel {
        com.vanipy.onda.ort.ModelStore.Transport transport;
        @Override protected com.vanipy.onda.ort.ModelStore.Transport downloadTransport() {
            return transport;
        }
    }

    private static ModelStore.Transfer sized(final long bytes) {
        java.io.InputStream in = new java.io.InputStream() {
            long left = bytes;
            @Override public int read() { return left-- > 0 ? 0 : -1; }
            @Override public int read(byte[] b, int off, int len) {
                if (left <= 0) return -1;
                int n = (int) Math.min(len, left);
                java.util.Arrays.fill(b, off, off + n, (byte) 0);
                left -= n;
                return n;
            }
        };
        return new ModelStore.Transfer(in, bytes, null);
    }

    private static Button downloadButton(View root) {
        for (View v : children(root)) if (v instanceof Button) return (Button) v;
        return null;
    }

    private static ProgressBar progressBar(View root) {
        for (View v : children(root)) if (v instanceof ProgressBar) return (ProgressBar) v;
        return null;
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

    /**
     * Runs the main looper until the screen says the condition holds, or ten seconds pass.
     *
     * <p>The download runs on a worker thread and reports back through the main looper, so a fixed
     * number of {@code idle()} calls is not a wait: 500 of them return in about seven milliseconds,
     * and the worker's post lands after the last one whenever the machine is busy. That is the
     * AssertionError seen in the coverage run of 2 January 2027, on a screen that was about to
     * re-arm its button. Waiting on the state the assertion is about keeps the assertion honest: a
     * screen that never gets there still fails it, at the deadline.
     */
    private static void until(java.util.function.BooleanSupplier condition) {
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            try { Thread.sleep(10); } catch (InterruptedException e) { throw new RuntimeException(e); }
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void withoutTheModelItNamesTheSizeAndOffersOneDownload() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.CAMERA);
        NoModel a = Robolectric.buildActivity(NoModel.class).setup().get();
        until(() -> allText(a.getWindow().getDecorView()).contains("MobileNetV2 is not on the phone yet"));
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

    @Test public void theDownloadButtonShowsProgressAndInstallsTheModel() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.CAMERA);
        for (java.io.File f : ModelStore.dir(RuntimeEnvironment.getApplication()).listFiles()) f.delete();
        WithFakeTransport a = Robolectric.buildActivity(WithFakeTransport.class).setup().get();
        a.transport = f -> sized(ModelStore.MOBILENET[0].expectedBytes);
        until(() -> downloadButton(a.getWindow().getDecorView()) != null);

        Button btn = downloadButton(a.getWindow().getDecorView());
        assertNotNull("the download button is there", btn);
        btn.performClick();

        java.io.File installed = new java.io.File(ModelStore.dir(RuntimeEnvironment.getApplication()),
                ModelStore.MOBILENET[0].name);
        until(() -> installed.length() == ModelStore.MOBILENET[0].expectedBytes);
        boolean anyProgress = false;
        for (View v : children(a.getWindow().getDecorView())) {
            if (v instanceof ProgressBar && ((ProgressBar) v).getProgress() > 0) anyProgress = true;
        }
        assertTrue("the bytes that arrived are reported on the bar", anyProgress);
        assertEquals("the model lands at the size the manifest pins",
                ModelStore.MOBILENET[0].expectedBytes, installed.length());
    }

    @Test public void aDownloadThatFailsRearmsTheButtonAndSaysWhy() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.CAMERA);
        WithFakeTransport a = Robolectric.buildActivity(WithFakeTransport.class).setup().get();
        a.transport = f -> { throw new java.io.IOException("HTTP 500 for mobilenetv2.onnx"); };
        until(() -> downloadButton(a.getWindow().getDecorView()) != null);

        Button btn = downloadButton(a.getWindow().getDecorView());
        assertNotNull(btn);
        btn.performClick();

        until(btn::isEnabled);
        assertTrue("the button can be pressed again", btn.isEnabled());
        String text = allText(a.getWindow().getDecorView());
        assertTrue("the failure is named: " + text, text.contains("Download failed: HTTP 500 for mobilenetv2.onnx"));
        assertTrue("and the next step is said: " + text, text.contains("Check connection and retry"));
    }

    @Test public void theScreenUsesTheRealTransportUnlessATestHandsItAnother() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.CAMERA);
        NoModel a = Robolectric.buildActivity(NoModel.class).setup().get();
        assertTrue("the default is the network, not a stub",
                a.downloadTransport() instanceof ModelStore.HttpTransport);
    }
}
