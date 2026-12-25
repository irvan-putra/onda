package com.vanipy.onda;

import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.RandomAccessFile;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

import com.vanipy.onda.ort.ModelStore;
import com.vanipy.onda.whisper.WhisperEngine;

/**
 * What the speech screen does about the microphone permission: asks once, records when it is
 * granted, and says plainly when it is not.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class WhisperActivityPermissionTest {

    /** The screen with a stub engine and a capture that only says it was called. */
    public static class Screen extends WhisperActivity {
        boolean captured;

        @Override protected WhisperEngine makeEngine() throws Exception {
            return new WhisperActivityEngineTest.StubEngine(
                    java.nio.file.Files.createTempDirectory("whisper-perm").toFile());
        }

        @Override protected void captureAudio(ByteArrayOutputStream sink) {
            captured = true;
        }
    }

    private Screen open() throws Exception {
        putTheModelOnThePhone();
        Screen a = Robolectric.buildActivity(Screen.class).setup().get();
        awaitText(a, "Ready.");
        return a;
    }

    @Test
    public void withNoPermissionItAsksAndDoesNotRecord() throws Exception {
        Screen a = open();

        button(a, "Record").performClick();

        org.robolectric.shadows.ShadowActivity.PermissionsRequest asked =
                Shadows.shadowOf(a).getLastRequestedPermission();
        assertNotNull("it asks for the microphone", asked);
        assertEquals(Manifest.permission.RECORD_AUDIO, asked.requestedPermissions[0]);
        assertFalse("and it does not record before the answer", a.captured);
    }

    @Test
    public void aRefusalIsSaidInWordsRatherThanSilentlyIgnored() throws Exception {
        Screen a = open();

        a.onRequestPermissionsResult(7, new String[]{Manifest.permission.RECORD_AUDIO},
                new int[]{PackageManager.PERMISSION_DENIED});

        String shown = text(a);
        assertTrue("the refusal is named: " + shown,
                shown.contains("Microphone permission denied; this demo needs the mic."));
        assertFalse("and nothing was recorded", a.captured);
    }

    @Test
    public void aGrantStartsRecordingWithoutAskingAgain() throws Exception {
        Screen a = open();

        a.onRequestPermissionsResult(7, new String[]{Manifest.permission.RECORD_AUDIO},
                new int[]{PackageManager.PERMISSION_GRANTED});
        awaitText(a, "Too short");

        assertTrue("the capture ran on the grant", a.captured);
        assertFalse("and an empty take is refused, not transcribed: " + text(a),
                text(a).contains("audio ·"));
    }

    // --- helpers -----------------------------------------------------------------------------

    private static Button button(WhisperActivity a, String labelStart) {
        for (Button b : all(a, Button.class)) {
            if (b.getText().toString().startsWith(labelStart)) return b;
        }
        fail("no button starting with " + labelStart + " in: " + text(a));
        return null;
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

    private static void awaitText(WhisperActivity a, String needle) {
        for (int i = 0; i < 300 && !text(a).contains(needle); i++) {
            try { Thread.sleep(10); } catch (InterruptedException e) { throw new RuntimeException(e); }
            Shadows.shadowOf(Looper.getMainLooper()).idle();
        }
    }

    private static void putTheModelOnThePhone() throws Exception {
        File dir = ModelStore.dir(org.robolectric.RuntimeEnvironment.getApplication());
        assertTrue(dir.isDirectory() || dir.mkdirs());
        for (ModelStore.RemoteFile f : ModelStore.WHISPER) {
            File local = new File(dir, f.name);
            try (RandomAccessFile raf = new RandomAccessFile(local, "rw")) {
                raf.setLength(Math.max(0, f.expectedBytes));
            }
        }
    }
}
