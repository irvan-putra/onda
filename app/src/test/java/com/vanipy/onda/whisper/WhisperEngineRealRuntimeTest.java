package com.vanipy.onda.whisper;

import static org.junit.Assert.*;
import static org.mockito.Mockito.mock;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.Map;

import org.junit.Test;

/**
 * The engine's two default calls, made for real: a session opened from the model this app already
 * ships, and one frame run through it.
 *
 * <p>These are the lines a mock cannot reach. JaCoCo does not credit a line whose call throws
 * before its probe, so `return env.createSession(...)` and `return session.run(...)` only count
 * when the call succeeds - which means a real model, not a stub. The model is the YOLO detector in
 * app/src/main/assets/models; the engine does not care which graph it opens, only that a session
 * comes back and a tensor goes in.
 */
public class WhisperEngineRealRuntimeTest {

    private static class Engine extends WhisperEngine {
        Engine(File dir) throws Exception {
            super(dir, filters());
        }

        @Override protected OrtSession openSession(OrtEnvironment env, String path,
                OrtSession.SessionOptions opts) {
            return mock(OrtSession.class);
        }

        OrtSession openForReal(String path, OrtSession.SessionOptions opts) throws Exception {
            return super.openSession(environment(), path, opts);
        }

        OrtSession.Result runForReal(OrtSession session, Map<String, OnnxTensor> inputs) throws Exception {
            return super.runSession(session, inputs);
        }
    }

    private static InputStream filters() throws Exception {
        File f = new File("src/main/assets/mel_filters.txt");
        if (!f.isFile()) f = new File("app/src/main/assets/mel_filters.txt");
        return new FileInputStream(f);
    }

    private static File model(String name) {
        File f = new File("src/main/assets/models/" + name);
        return f.isFile() ? f : new File("app/src/main/assets/models/" + name);
    }

    private static File dir() throws Exception {
        File dir = Files.createTempDirectory("whisper-real").toFile();
        String tokenizer = "{\"model\":{\"vocab\":{\"he\":1}},\"added_tokens\":[]}";
        Files.write(new File(dir, "whisper_tokenizer.json").toPath(),
                tokenizer.getBytes(StandardCharsets.UTF_8));
        return dir;
    }

    @Test public void theDefaultSessionOpenAndRunWorkOnARealModel() throws Exception {
        File modelFile = model("yolov8n.onnx");
        assertTrue("the app ships this model: " + modelFile, modelFile.isFile());

        Engine e = new Engine(dir());
        OrtSession session = e.openForReal(modelFile.getAbsolutePath(), new OrtSession.SessionOptions());
        try {
            String input = session.getInputNames().iterator().next();
            long[] shape = {1, 3, 640, 640};
            try (OnnxTensor frame = OnnxTensor.createTensor(e.environment(),
                    FloatBuffer.wrap(new float[3 * 640 * 640]), shape);
                 OrtSession.Result result = e.runForReal(session,
                         Collections.singletonMap(input, frame))) {
                assertNotNull("one frame comes back as a tensor", result.get(0).getValue());
            }
        } finally {
            session.close();
        }
    }
}
