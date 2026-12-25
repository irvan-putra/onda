package com.vanipy.onda;

import static org.junit.Assert.*;
import static org.mockito.Mockito.mock;

import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import com.vanipy.onda.ort.ModelStore;
import com.vanipy.onda.whisper.WhisperEngine;
import com.vanipy.onda.whisper.WhisperTokenizer;

/**
 * The speech screen with an engine behind it: what it says while the engine loads, and what it says
 * when the engine cannot load at all.
 *
 * <p>The engine is the seam: the real one needs the ONNX runtime and a 72 MB model, and neither is
 * what these tests are about.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class WhisperActivityEngineTest {

    /** An engine that never reaches the runtime: every native boundary is answered here. */
    public static class StubEngine extends WhisperEngine {
        StubEngine(File dir) throws Exception {
            super(dir, filters());
        }

        @Override protected OrtEnvironment environment() {
            return null;
        }

        @Override protected OrtSession openSession(OrtEnvironment env, String path,
                OrtSession.SessionOptions opts) {
            return mock(OrtSession.class);
        }

        @Override protected WhisperTokenizer openTokenizer(File file) {
            return mock(WhisperTokenizer.class);
        }

        @Override protected float[][] mel(float[] pcm) {
            return new float[80][3000];
        }
    }

    public static class WithEngine extends WhisperActivity {
        @Override protected WhisperEngine makeEngine() throws Exception {
            File dir = Files.createTempDirectory("whisper-activity").toFile();
            Files.write(new File(dir, "whisper_tokenizer.json").toPath(),
                    "{\"model\":{\"vocab\":{\"he\":1}},\"added_tokens\":[]}"
                            .getBytes(StandardCharsets.UTF_8));
            return new StubEngine(dir);
        }
    }

    public static class WithoutEngine extends WhisperActivity {
        @Override protected WhisperEngine makeEngine() throws Exception {
            throw new IllegalStateException("the model files are not what the app expected");
        }
    }

    private static InputStream filters() throws Exception {
        File f = new File("src/main/assets/mel_filters.txt");
        if (!f.isFile()) f = new File("app/src/main/assets/mel_filters.txt");
        return new FileInputStream(f);
    }

    /** The files ModelStore checks for, at the sizes it expects, without downloading 72 MB. */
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

    /** Wait for the loader thread, and the UI message it posts, to land. */
    private static void awaitText(WhisperActivity a, String needle) {
        for (int i = 0; i < 300 && !statusOf(a).contains(needle); i++) {
            try { Thread.sleep(10); } catch (InterruptedException e) { throw new RuntimeException(e); }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        }
    }

    /** Every line of text the screen is showing, in tree order. */
    private static String statusOf(WhisperActivity a) {
        StringBuilder sb = new StringBuilder();
        collect(a.getWindow().getDecorView(), sb);
        return sb.toString();
    }

    private static void collect(android.view.View v, StringBuilder sb) {
        if (v instanceof android.widget.TextView) sb.append(((android.widget.TextView) v).getText()).append('\n');
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), sb);
        }
    }

    @Test public void theScreenSaysItIsReadyOnceTheEngineLoads() throws Exception {
        putTheModelOnThePhone();
        ActivityController<WithEngine> controller = Robolectric.buildActivity(WithEngine.class).setup();
        WhisperActivity a = controller.get();

        awaitText(a, "Ready.");

        assertTrue("the screen reports the engine as ready: " + statusOf(a),
                statusOf(a).contains("Ready. Pick a language"));
        controller.pause().stop().destroy();
    }

    @Test public void theScreenSaysSoWhenTheEngineCannotLoad() throws Exception {
        putTheModelOnThePhone();
        ActivityController<WithoutEngine> controller = Robolectric.buildActivity(WithoutEngine.class).setup();
        WhisperActivity a = controller.get();

        awaitText(a, "Engine failed");

        assertTrue("the failure is named, not swallowed: " + statusOf(a),
                statusOf(a).contains("Engine failed to load: the model files are not what the app expected"));
        controller.pause().stop().destroy();
    }
}
