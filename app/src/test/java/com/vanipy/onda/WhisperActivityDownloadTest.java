package com.vanipy.onda;

import static org.junit.Assert.*;

import java.io.File;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.vanipy.onda.ort.ModelStore;

/**
 * The download panel on the speech screen: what it offers, what it shows while the bytes arrive, and
 * what it says when they do not.
 *
 * <p>The download is a seam ({@code startDownload}), so these tests answer the callback instead of
 * fetching 72 MB. Everything around it is the real panel code.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class WhisperActivityDownloadTest {

    /** The screen with the download captured instead of started. */
    public static class Screen extends WhisperActivity {
        ModelStore.Callback callback;

        @Override protected void startDownload(ModelStore.Callback callback) {
            this.callback = callback;
        }
    }

    private Screen open() {
        return Robolectric.buildActivity(Screen.class).setup().get();
    }

    @Test
    public void withNoModelOnThePhoneItOffersTheDownloadAndNamesItsSize() {
        Screen a = open();

        String shown = text(a);
        assertTrue("the screen says the model is missing: " + shown,
                shown.contains("Whisper tiny is not on the phone yet."));
        long mb = ModelStore.totalBytes(ModelStore.WHISPER) / (1024 * 1024);
        assertTrue("the panel names the size: " + shown, shown.contains("One-time download: ~" + mb + " MB"));
        assertTrue("and the button names it too: " + shown, shown.contains("Download (~" + mb + " MB)"));
        assertTrue("and where it comes from: " + shown, shown.contains("from onnx-community on Hugging Face"));
    }

    @Test
    public void progressMovesTheBarAndDoneRemovesThePanel() {
        Screen a = open();
        ProgressBar bar = only(a, ProgressBar.class);
        Button btn = button(a, "Download");

        btn.performClick();
        assertFalse("the button cannot be pressed twice", btn.isEnabled());
        assertEquals("the bar appears", View.VISIBLE, bar.getVisibility());
        assertNotNull("the download started", a.callback);

        a.callback.onProgress(50, 100);
        assertEquals("half the bytes, half the bar", 50, bar.getProgress());
        a.callback.onProgress(1, 0);
        assertEquals("a zero total does not divide by zero", 100, bar.getProgress());

        a.callback.onDone(new File("/tmp/whisper"));
        assertFalse("the finished panel is taken off the screen", inTree(a, bar));
    }

    @Test
    public void aFailedDownloadSaysWhatHappenedAndOffersAnotherTry() {
        Screen a = open();
        Button btn = button(a, "Download");

        btn.performClick();
        a.callback.onError("no route to host");

        assertTrue("the button comes back", btn.isEnabled());
        String shown = text(a);
        assertTrue("the failure is named: " + shown, shown.contains("Download failed: no route to host"));
        assertTrue("and nothing else changed: " + shown, shown.contains("Nothing else changed."));
    }

    // --- helpers -----------------------------------------------------------------------------

    private static Button button(WhisperActivity a, String labelStart) {
        for (Button b : all(a, Button.class)) {
            if (b.getText().toString().startsWith(labelStart)) return b;
        }
        fail("no button starting with " + labelStart + " in: " + text(a));
        return null;
    }

    /** Whether this exact view is still somewhere on the screen. */
    private static boolean inTree(WhisperActivity a, View view) {
        return walk(a.getWindow().getDecorView(), view);
    }

    private static boolean walk(View v, View target) {
        if (v == target) return true;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) if (walk(g.getChildAt(i), target)) return true;
        }
        return false;
    }

    private static <T extends View> T only(WhisperActivity a, Class<T> type) {
        java.util.List<T> found = all(a, type);
        assertEquals("exactly one " + type.getSimpleName(), 1, found.size());
        return found.get(0);
    }

    private static <T extends View> java.util.List<T> all(WhisperActivity a, Class<T> type) {
        java.util.List<T> out = new java.util.ArrayList<>();
        collect(a.getWindow().getDecorView(), type, out);
        return out;
    }

    private static <T extends View> void collect(View v, Class<T> type, java.util.List<T> out) {
        if (type.isInstance(v)) out.add(type.cast(v));
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), type, out);
        }
    }

    private static String text(WhisperActivity a) {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        StringBuilder sb = new StringBuilder();
        for (TextView t : all(a, TextView.class)) sb.append(t.getText()).append('\n');
        return sb.toString();
    }
}
