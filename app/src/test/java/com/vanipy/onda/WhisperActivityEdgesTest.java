package com.vanipy.onda;

import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.RandomAccessFile;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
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
 * The edges of the speech screen: Stop while recording, a capture that throws, permission answers
 * that do not apply, an empty transcript, and closing the engine with the screen.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class WhisperActivityEdgesTest {

    /** An engine that answers from the test and records that it was closed. */
    public static class SpyEngine extends WhisperActivityEngineTest.StubEngine {
        boolean closed;
        String text = "halo";

        SpyEngine(File dir) throws Exception { super(dir); }

        @Override public WhisperEngine.Result transcribe(float[] pcm, int langToken) {
            WhisperEngine.Result r = new WhisperEngine.Result();
            r.text = text;
            r.tokens = 1;
            return r;
        }

        @Override public void close() { closed = true; }
    }

    /** The screen with a stub engine and a capture the test controls. */
    public static class Screen extends WhisperActivity {
        SpyEngine engine;
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        RuntimeException boom;

        @Override protected WhisperEngine makeEngine() throws Exception {
            engine = new SpyEngine(java.nio.file.Files.createTempDirectory("whisper-edge").toFile());
            return engine;
        }

        @Override protected void captureAudio(ByteArrayOutputStream sink) throws Exception {
            started.countDown();
            release.await(5, TimeUnit.SECONDS);
            if (boom != null) throw boom;
            for (int i = 0; i < 16000; i++) sink.write(0);
        }
    }

    private ActivityController<Screen> controller;
    private Screen a;

    private Screen open() throws Exception {
        Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication())
                .grantPermissions(Manifest.permission.RECORD_AUDIO);
        putTheModelOnThePhone();
        controller = Robolectric.buildActivity(Screen.class).setup();
        a = controller.get();
        awaitText(a, "Ready.");
        return a;
    }

    @Test
    public void pressingStopWhileRecordingSaysItIsTranscribingAndWaits() throws Exception {
        Screen a = open();

        button(a, "Record").performClick();
        assertTrue("the capture started", a.started.await(2, TimeUnit.SECONDS));
        button(a, "Stop").performClick();

        assertTrue("the screen says what it is doing: " + text(a), text(a).contains("Transcribing..."));
        assertFalse("and the button cannot be pressed again", button(a, "Transcribing").isEnabled());

        a.release.countDown();
        awaitText(a, "audio ·");
        assertTrue("the take still transcribes: " + text(a), text(a).contains("halo"));
    }

    @Test
    public void aCaptureThatThrowsSaysRecordingFailedRatherThanCrashing() throws Exception {
        Screen a = open();
        a.boom = new IllegalStateException("the microphone was taken by another app");

        button(a, "Record").performClick();
        a.release.countDown();
        awaitText(a, "Recording failed");

        assertTrue("the failure is named: " + text(a),
                text(a).contains("Recording failed: the microphone was taken by another app"));
    }

    @Test
    public void aPermissionAnswerWithNoGrantsIsTreatedAsARefusal() throws Exception {
        Screen a = open();

        a.onRequestPermissionsResult(7, new String[0], new int[0]);

        assertTrue("an empty answer to the microphone request is a refusal: " + text(a),
                text(a).contains("Microphone permission denied; this demo needs the mic."));
        assertEquals("and nothing recorded", 1, a.started.getCount());
    }

    @Test
    public void anAnswerToSomeOtherRequestIsIgnored() throws Exception {
        Screen a = open();

        a.onRequestPermissionsResult(99, new String[]{Manifest.permission.RECORD_AUDIO},
                new int[]{PackageManager.PERMISSION_GRANTED});

        assertEquals("no capture started", 1, a.started.getCount());
        assertFalse("and the screen says nothing about the microphone: " + text(a),
                text(a).contains("Microphone permission denied"));
    }

    @Test
    public void anEmptyTranscriptIsSaidInWordsNotAsAnEmptyLine() throws Exception {
        Screen a = open();
        a.engine.text = "";

        button(a, "Record").performClick();
        a.release.countDown();
        awaitText(a, "(no speech recognized)");

        assertTrue("the result line says there was no speech: " + text(a),
                text(a).contains("(no speech recognized)"));
    }

    @Test
    public void closingTheScreenClosesTheEngine() throws Exception {
        Screen a = open();
        SpyEngine engine = a.engine;
        assertNotNull(engine);

        controller.destroy();

        assertTrue("the engine is closed with the screen", engine.closed);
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
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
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
