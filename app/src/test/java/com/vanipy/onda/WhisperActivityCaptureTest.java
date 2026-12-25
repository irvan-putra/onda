package com.vanipy.onda;

import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.RandomAccessFile;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import android.Manifest;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.RadioButton;
import android.widget.TextView;

import com.vanipy.onda.ort.ModelStore;
import com.vanipy.onda.whisper.WhisperEngine;

/**
 * What the speech screen does with captured audio: transcribe it, refuse it as too short, and say so
 * when the engine throws.
 *
 * <p>The microphone is a seam ({@code captureAudio}), so these tests hand the screen audio instead of
 * asking a device for it. Everything downstream of the capture - the sample conversion, the too-short
 * guard, the language token, the result line - is the real code.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class WhisperActivityCaptureTest {

    /** 16 kHz mono: one second of PCM is 16000 frames. */
    private static final int ONE_SECOND = 16000;

    /** Records what it was asked, and answers without touching the runtime. */
    public static class SpyEngine extends WhisperActivityEngineTest.StubEngine {
        float[] pcm;
        int frames;
        int token = -1;
        String langContent;
        int langFallback = -1;
        boolean boom;

        SpyEngine(File dir) throws Exception {
            super(dir);
        }

        @Override public int languageToken(String content, int fallback) {
            langContent = content;
            langFallback = fallback;
            return 50259;
        }

        @Override public WhisperEngine.Result transcribe(float[] pcm, int langToken) throws Exception {
            if (boom) throw new IllegalStateException("the decoder ran out of memory");
            this.pcm = pcm;
            this.frames = pcm.length;
            this.token = langToken;
            WhisperEngine.Result r = new WhisperEngine.Result();
            r.text = "selamat pagi";
            r.tokens = 3;
            r.melMs = 10;
            r.encodeMs = 20;
            r.decodeMs = 30;
            return r;
        }
    }

    /** The screen with a stub engine and a stub microphone. */
    public static class Screen extends WhisperActivity {
        SpyEngine engine;
        int capturedFrames = ONE_SECOND;

        @Override protected WhisperEngine makeEngine() throws Exception {
            engine = new SpyEngine(java.nio.file.Files.createTempDirectory("whisper-capture").toFile());
            return engine;
        }

        @Override protected void captureAudio(ByteArrayOutputStream sink) {
            byte[] pcm = new byte[capturedFrames * 2];
            for (int i = 0; i < capturedFrames; i++) {
                short s = (short) (Math.sin(i / 10.0) * 8000);
                pcm[2 * i] = (byte) (s & 0xFF);
                pcm[2 * i + 1] = (byte) ((s >> 8) & 0xFF);
            }
            sink.write(pcm, 0, pcm.length);
        }
    }

    @Before
    public void micIsAllowed() {
        Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication())
                .grantPermissions(Manifest.permission.RECORD_AUDIO);
    }

    private Screen open() throws Exception {
        putTheModelOnThePhone();
        Screen a = Robolectric.buildActivity(Screen.class).setup().get();
        awaitText(a, "Ready.");
        return a;
    }

    @Test
    public void aSecondOfSpeechIsTranscribedAndTheResultLineSaysHowLongItTook() throws Exception {
        Screen a = open();
        a.capturedFrames = ONE_SECOND; // exactly one second

        click(a, "Record");
        awaitText(a, "audio ·");

        assertEquals("the whole second reached the engine", ONE_SECOND,
                a.engine.frames);
        assertEquals("English is the default language token", 50259, a.engine.token);
        assertTrue("the transcript is shown: " + text(a), text(a).contains("selamat pagi"));
        assertTrue("the timings are shown: " + text(a),
                text(a).contains("1.0 s audio · mel 10 ms · encode 20 ms · decode 30 ms · 3 tokens"));
        assertTrue("the button is ready for another take: " + text(a),
                text(a).contains("Record (up to 30 s)"));
    }

    @Test
    public void aQuarterSecondIsRefusedAsTooShortRatherThanTranscribed() throws Exception {
        Screen a = open();
        a.capturedFrames = ONE_SECOND / 8;

        click(a, "Record");
        awaitText(a, "Too short");

        assertNull("the engine was never asked", a.engine.pcm);
        String shown = text(a);
        assertTrue("the guard names the length: " + shown, shown.contains("Too short ("));
        assertTrue("and offers another take: " + shown, shown.contains("s). Try again."));
    }

    @Test
    public void pickingIndonesianSendsItsTokenAndItsContentMarker() throws Exception {
        Screen a = open();
        a.capturedFrames = ONE_SECOND;

        for (RadioButton b : all(a, RadioButton.class)) {
            if (b.getText().toString().equals("Indonesian")) b.setChecked(true);
        }
        click(a, "Record");
        awaitText(a, "audio ·");

        assertEquals("<|id|>", a.engine.langContent);
        assertEquals(50275, a.engine.langFallback);
    }

    @Test
    public void anEngineFailureIsNamedOnTheResultLineNotSwallowed() throws Exception {
        Screen a = open();
        a.capturedFrames = ONE_SECOND;
        a.engine.boom = true;

        click(a, "Record");
        awaitText(a, "Transcription error");

        assertTrue("the failure is named: " + text(a),
                text(a).contains("Transcription error: the decoder ran out of memory"));
        assertTrue("the button comes back: " + text(a), text(a).contains("Record (up to 30 s)"));
    }

    // --- helpers -----------------------------------------------------------------------------

    private static void click(WhisperActivity a, String labelStart) {
        for (Button b : all(a, Button.class)) {
            if (b.getText().toString().startsWith(labelStart)) {
                b.performClick();
                return;
            }
        }
        fail("no button starting with " + labelStart + " in: " + text(a));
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
