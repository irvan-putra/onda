package com.vanipy.onda;

import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAudioRecord;

import com.vanipy.onda.whisper.WhisperEngine;

/**
 * The real microphone path, driven by the platform's own shadow instead of a device.
 *
 * <p>The other capture tests replace {@code captureAudio} with a seam. This one keeps the real
 * method - the buffer size, the record, the start, the read loop, the stop and the release - and
 * gives the microphone something to have heard through {@code ShadowAudioRecord}.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class WhisperActivityMicTest {

    /** The screen with the engine stubbed and the microphone left real. */
    public static class RealMic extends WhisperActivity {
        @Override protected WhisperEngine makeEngine() throws Exception {
            return new WhisperActivityEngineTest.StubEngine(
                    java.nio.file.Files.createTempDirectory("whisper-mic").toFile());
        }
    }

    @Test public void theRealCapturePathReadsWhatTheMicrophoneGivesAndReleasesIt() throws Exception {
        RealMic a = Robolectric.buildActivity(RealMic.class).setup().get();
        final Field recording = WhisperActivity.class.getDeclaredField("recording");
        recording.setAccessible(true);
        recording.setBoolean(a, true);

        final int[] reads = {0};
        ShadowAudioRecord.setSource(new ShadowAudioRecord.AudioRecordSource() {
            @Override
            public int readInByteArray(byte[] buffer, int offset, int size, boolean isArray) {
                if (reads[0]++ >= 2) {
                    try {
                        recording.setBoolean(a, false);
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                    return 0;
                }
                int n = Math.min(size, 3200);
                java.util.Arrays.fill(buffer, offset, offset + n, (byte) 7);
                return n;
            }
        });

        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        a.captureAudio(sink);
        ShadowAudioRecord.clearSource();

        assertTrue("the microphone's bytes reached the sink", sink.size() > 0);
    }
}
