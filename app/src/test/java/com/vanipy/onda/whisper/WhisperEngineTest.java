package com.vanipy.onda.whisper;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxValue;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

/**
 * The engine's own logic, without a native runtime and without a model file: the constructor's
 * token tables, the greedy loop that carries the KV cache forward, the end-of-text stop, the
 * fallback when every token is filtered out, and closing what it opened.
 *
 * <p>The ONNX runtime's tensors are the one thing a JVM cannot make: {@code OnnxTensor} is a
 * handle to native memory. So its factory is stubbed for the length of each test, and the session
 * calls the engine makes are the seam it already has. Everything else - the tokenizer, the
 * generation config, the model paths - is a real file in a temp directory.
 */
public class WhisperEngineTest {

    private MockedStatic<OnnxTensor> tensors;

    @Before public void stubTheNativeTensorFactory() {
        OnnxTensor floatTensor = mock(OnnxTensor.class);
        OnnxTensor longTensor = mock(OnnxTensor.class);
        tensors = mockStatic(OnnxTensor.class);
        tensors.when(() -> OnnxTensor.createTensor(any(), any(FloatBuffer.class), any(long[].class)))
                .thenReturn(floatTensor);
        tensors.when(() -> OnnxTensor.createTensor(any(), any(LongBuffer.class), any(long[].class)))
                .thenReturn(longTensor);
    }

    @After public void closeTheStub() {
        tensors.close();
    }

    // ---- the engine under test, with every native boundary answered by the test ----------------

    private static class Engine extends WhisperEngine {
        static List<String> opened = new ArrayList<>();
        static List<OrtSession.Result> script = new ArrayList<>();
        static OrtSession.Result repeat;
        static Map<String, OnnxTensor> lastInputs;
        static int calls;
        static int melCalls;
        static int failAt = -1;
        static WhisperTokenizer tokenizer;
        static OrtSession encoder = mock(OrtSession.class);
        static OrtSession init = mock(OrtSession.class);
        static OrtSession past = mock(OrtSession.class);
        static boolean sessionsAreReal = true;

        Engine(File dir) throws Exception {
            super(dir, filters());
        }

        @Override protected OrtEnvironment environment() {
            return null;
        }

        @Override protected OrtSession openSession(OrtEnvironment env, String path,
                OrtSession.SessionOptions opts) {
            opened.add(new File(path).getName());
            if (!sessionsAreReal) return null;
            if (path.endsWith("whisper_encoder.onnx")) return encoder;
            if (path.endsWith("whisper_decoder_init.onnx")) return init;
            return past;
        }

        @Override protected WhisperTokenizer openTokenizer(File file) {
            return tokenizer;
        }

        @Override protected float[][] mel(float[] pcm) {
            melCalls++;
            return new float[80][3000];
        }

        @Override protected OrtSession.Result runSession(OrtSession session, Map<String, OnnxTensor> inputs)
                throws Exception {
            lastInputs = inputs;
            int i = calls++;
            if (i == failAt) throw new ai.onnxruntime.OrtException("the runtime gave up");
            return i < script.size() ? script.get(i) : repeat;
        }
    }

    private static InputStream filters() throws Exception {
        File f = new File("src/main/assets/mel_filters.txt");
        if (!f.isFile()) f = new File("app/src/main/assets/mel_filters.txt");
        return new java.io.FileInputStream(f);
    }

    private static void reset() {
        Engine.opened = new ArrayList<>();
        Engine.script = new ArrayList<>();
        Engine.repeat = null;
        Engine.lastInputs = null;
        Engine.calls = 0;
        Engine.melCalls = 0;
        Engine.failAt = -1;
        Engine.tokenizer = null;
        Engine.sessionsAreReal = true;
    }

    @Before public void freshEngineState() {
        reset();
    }

    // ---- the files the constructor reads ------------------------------------------------------

    private static String tokenizerJson() {
        return "{\"model\":{\"vocab\":{\"he\":1,\"llo\":2,\"\u0120world\":3}},"
                + "\"added_tokens\":["
                + "{\"id\":50258,\"content\":\"<|startoftranscript|>\",\"special\":true},"
                + "{\"id\":50257,\"content\":\"<|endoftext|>\",\"special\":true},"
                + "{\"id\":50359,\"content\":\"<|transcribe|>\",\"special\":true},"
                + "{\"id\":50363,\"content\":\"<|notimestamps|>\",\"special\":true}]}";
    }

    private static File modelDir(boolean withConfig) throws Exception {
        File dir = Files.createTempDirectory("whisper").toFile();
        for (String name : new String[]{"whisper_encoder.onnx", "whisper_decoder_init.onnx",
                "whisper_decoder_past.onnx"}) {
            Files.write(new File(dir, name).toPath(), new byte[]{0});
        }
        Files.write(new File(dir, "whisper_tokenizer.json").toPath(),
                tokenizerJson().getBytes(StandardCharsets.UTF_8));
        if (withConfig) {
            Files.write(new File(dir, "whisper_generation_config.json").toPath(),
                    "{\"suppress_tokens\":[5,7],\"begin_suppress_tokens\":[6]}"
                            .getBytes(StandardCharsets.UTF_8));
        }
        return dir;
    }

    private static Engine engine(boolean withConfig) throws Exception {
        File dir = modelDir(withConfig);
        Engine.tokenizer = new WhisperTokenizer(new File(dir, "whisper_tokenizer.json").getAbsolutePath());
        return new Engine(dir);
    }

    @SuppressWarnings("unchecked")
    private static Set<Integer> set(WhisperEngine e, String field) throws Exception {
        Field f = WhisperEngine.class.getDeclaredField(field);
        f.setAccessible(true);
        return (Set<Integer>) f.get(e);
    }

    // ---- synthetic results -------------------------------------------------------------------

    /** A tensor standing in for the one the native call would return; the code casts to it. */
    private static OnnxTensor value(Object v) throws Exception {
        OnnxTensor value = mock(OnnxTensor.class);
        when(value.getValue()).thenReturn(v);
        return value;
    }

    private static OrtSession.Result encoderResult() throws Exception {
        float[][][] hidden = new float[1][1500][384];
        OrtSession.Result r = mock(OrtSession.Result.class);
        OnnxTensor hiddenValue = value(hidden);
        when(r.get(0)).thenReturn(hiddenValue);
        when(r.iterator()).thenReturn(Collections.<Map.Entry<String, OnnxValue>>emptyList().iterator());
        return r;
    }

    /** A decoder result whose best token is {@code best}, carrying the KV tensors it names. */
    private static OrtSession.Result decoderResult(int best, float[][][] logits, String... present)
            throws Exception {
        OrtSession.Result r = mock(OrtSession.Result.class);
        OnnxTensor logitsValue = value(logits);
        when(r.get("logits")).thenReturn(Optional.of(logitsValue));
        List<Map.Entry<String, OnnxValue>> entries = new ArrayList<>();
        for (String name : present) {
            entries.add(new AbstractMap.SimpleEntry<String, OnnxValue>(name, mock(OnnxTensor.class)));
        }
        when(r.iterator()).thenReturn(entries.iterator());
        return r;
    }

    private static float[][][] logitsWith(int best) {
        float[][][] logits = new float[1][1][51865];
        logits[0][0][best] = 1.0f;
        return logits;
    }

    // ---- the constructor ---------------------------------------------------------------------

    @Test public void theConstructorOpensTheThreeModelsInOrderAndTheTokenizer() throws Exception {
        Engine e = engine(true);
        assertEquals(java.util.Arrays.asList("whisper_encoder.onnx", "whisper_decoder_init.onnx",
                "whisper_decoder_past.onnx"), Engine.opened);
        assertNotNull(e);
    }

    @Test public void aGenerationConfigNamesTheTokensToSuppress() throws Exception {
        Engine e = engine(true);
        assertEquals(new java.util.HashSet<>(java.util.Arrays.asList(5, 7)), set(e, "suppress"));
        assertEquals(new java.util.HashSet<>(java.util.Arrays.asList(6)), set(e, "suppressBegin"));
    }

    @Test public void withoutAGenerationConfigNothingIsSuppressed() throws Exception {
        Engine e = engine(false);
        assertTrue(set(e, "suppress").isEmpty());
        assertTrue(set(e, "suppressBegin").isEmpty());
    }

    // ---- transcribe --------------------------------------------------------------------------

    @Test public void transcribeStopsWhenTheFirstTokenIsEndOfText() throws Exception {
        Engine e = engine(true);
        Engine.script.add(encoderResult());
        Engine.script.add(decoderResult(50257, logitsWith(50257), "present.encoder.k", "present.decoder.k"));

        WhisperEngine.Result result = e.transcribe(new float[16000]);

        assertEquals("nothing was said", "", result.text);
        assertEquals("no token was generated", 0, result.tokens);
        assertEquals("the recording was turned into a mel spectrogram once", 1, Engine.melCalls);
    }

    @Test public void theDecodeLoopCarriesThePastForwardAndStopsAtEndOfText() throws Exception {
        Engine e = engine(true);
        Engine.script.add(encoderResult());
        // "logits" is not a cache tensor: the split has to leave anything that is not present.* alone.
        Engine.script.add(decoderResult(1, logitsWith(1),
                "logits", "present.encoder.k", "present.decoder.k", "present.decoder.v"));
        // A step carries no cross-attention cache and a "logits" entry beside the tensors: the loop
        // must take only present.*.decoder.* out of it, and leave the rest alone.
        Engine.script.add(decoderResult(2, logitsWith(2),
                "logits", "present.encoder.k", "present.decoder.k", "present.decoder.v"));
        // The last step carries no cache tensors at all: the loop must cope with a step that has none.
        Engine.script.add(decoderResult(50257, logitsWith(50257)));

        WhisperEngine.Result result = e.transcribe(new float[16000]);

        assertEquals("both generated tokens are decoded", "hello", result.text);
        assertEquals(2, result.tokens);
        assertEquals("one encoder pass, one first decoder pass, two steps", 4, Engine.calls);
        assertTrue("the cross-attention cache is carried into the step: " + Engine.lastInputs.keySet(),
                Engine.lastInputs.containsKey("past_key_values.encoder.k"));
        assertTrue("the decoder cache is carried into the step",
                Engine.lastInputs.containsKey("past_key_values.decoder.k"));
    }

    @Test public void eachStepFeedsBackTheTokenItChose() throws Exception {
        Engine e = engine(true);
        Engine.script.add(encoderResult());
        Engine.script.add(decoderResult(1, logitsWith(1), "present.decoder.k"));
        Engine.script.add(decoderResult(50257, logitsWith(50257), "present.decoder.k"));

        e.transcribe(new float[16000]);

        tensors.verify(() -> OnnxTensor.createTensor(any(),
                org.mockito.ArgumentMatchers.argThat((LongBuffer b) -> b.remaining() == 1 && b.get(0) == 1),
                org.mockito.ArgumentMatchers.argThat((long[] s) -> s.length == 2 && s[0] == 1 && s[1] == 1)));
    }

    @Test public void aLanguageTokenIsOneTokenLongerPrefix() throws Exception {
        Engine e = engine(true);
        Engine.script.add(encoderResult());
        Engine.script.add(decoderResult(50257, logitsWith(50257), "present.decoder.k"));

        e.transcribe(new float[16000], 42);

        tensors.verify(() -> OnnxTensor.createTensor(any(),
                any(LongBuffer.class),
                org.mockito.ArgumentMatchers.argThat((long[] s) -> s.length == 2 && s[1] == 4)));
    }

    @Test public void argmaxFallsBackToEndOfTextWhenEveryTokenIsFiltered() throws Exception {
        Engine e = engine(true);
        float[][][] none = new float[1][1][51865];
        for (int i = 0; i < none[0][0].length; i++) none[0][0][i] = Float.NEGATIVE_INFINITY;
        Engine.script.add(encoderResult());
        Engine.script.add(decoderResult(0, none, "present.decoder.k"));

        WhisperEngine.Result result = e.transcribe(new float[16000]);

        assertEquals("a row with no allowed token ends the transcription", 0, result.tokens);
        assertEquals("", result.text);
    }

    @Test public void theTokenLimitStopsALoopThatNeverSaysEndOfText() throws Exception {
        Engine e = engine(true);
        Engine.script.add(encoderResult());
        Engine.script.add(decoderResult(1, logitsWith(1), "present.decoder.k"));
        Engine.repeat = decoderResult(1, logitsWith(1), "present.decoder.k");

        WhisperEngine.Result result = e.transcribe(new float[16000]);

        assertEquals("224 tokens is the cap", 224, result.tokens);
    }

    @Test public void languageTokenAsksTheTokenizerAndKeepsTheFallback() throws Exception {
        Engine e = engine(true);
        assertEquals(50258, e.languageToken("<|startoftranscript|>", 7));
        assertEquals(9, e.languageToken("<|nothingspecial|>", 9));
    }


    // ---- the seam's own defaults ------------------------------------------------------------

    /** The engine with only the session factory replaced, so the other four defaults are the real ones. */
    private static class Defaults extends WhisperEngine {
        static boolean realSessions;

        Defaults(File dir) throws Exception {
            super(dir, filters());
        }

        @Override protected OrtSession openSession(OrtEnvironment env, String path,
                OrtSession.SessionOptions opts) throws Exception {
            if (realSessions) return super.openSession(env, path, opts);
            return mock(OrtSession.class);
        }
    }

    @Test public void theSeamDefaultsAreTheRealRuntimeCalls() throws Exception {
        File dir = modelDir(true);
        Defaults.realSessions = false;
        Defaults e = new Defaults(dir);

        assertNotNull("the real environment is what the app gets", e.environment());
        assertEquals("he", e.openTokenizer(new File(dir, "whisper_tokenizer.json")).decode(
                java.util.Arrays.asList(1)));
        float[][] mel = e.mel(new float[16000]);
        assertEquals("the real front end fills every mel row", 80, mel.length);
        assertEquals(3000, mel[0].length);

        Defaults.realSessions = true;
        OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
        try {
            e.openSession(e.environment(), new File(dir, "whisper_encoder.onnx").getAbsolutePath(), opts);
            fail("a file that is not a model must not open as one");
        } catch (ai.onnxruntime.OrtException expected) {
            assertNotNull(expected.getMessage());
        }

        Defaults.realSessions = false;
        OrtSession session = mock(OrtSession.class);
        doThrow(new ai.onnxruntime.OrtException("no session behind this mock"))
                .when(session).run(any(java.util.Map.class));
        try {
            e.runSession(session, Collections.<String, OnnxTensor>emptyMap());
            fail("the default is the session's own call, and it failed");
        } catch (ai.onnxruntime.OrtException expected) {
            assertEquals("no session behind this mock", expected.getMessage());
        }
    }

    @Test public void aResultThatRefusesToCloseDoesNotHideTheTranscription() throws Exception {
        Engine e = engine(true);
        OrtSession.Result init = decoderResult(1, logitsWith(1), "present.decoder.k");
        OrtSession.Result first = decoderResult(2, logitsWith(2), "present.decoder.k");
        OrtSession.Result last = decoderResult(50257, logitsWith(50257), "present.decoder.k");
        for (OrtSession.Result r : java.util.Arrays.asList(init, first, last)) {
            doThrow(new ai.onnxruntime.OrtException("already closed")).when(r).close();
        }
        Engine.script.add(encoderResult());
        Engine.script.add(init);
        Engine.script.add(first);
        Engine.script.add(last);

        WhisperEngine.Result result = e.transcribe(new float[16000]);

        assertEquals("hello", result.text);
        assertEquals(2, result.tokens);
    }

    @Test public void aFailureBeforeTheFirstPassLeavesNothingToClose() throws Exception {
        Engine e = engine(true);
        Engine.failAt = 0;

        try {
            e.transcribe(new float[16000]);
            fail("the encoder's failure has to reach the caller");
        } catch (ai.onnxruntime.OrtException expected) {
            assertEquals("the runtime gave up", expected.getMessage());
        }
    }

    // ---- close ------------------------------------------------------------------------------

    @Test public void closeClosesEverySessionItOpened() throws Exception {
        Engine e = engine(true);
        e.close();
        verify(Engine.encoder).close();
        verify(Engine.init).close();
        verify(Engine.past).close();
    }

    @Test public void closeSurvivesASessionThatWasNeverOpened() throws Exception {
        Engine.sessionsAreReal = false;
        Engine e = engine(true);
        e.close();
    }
}
