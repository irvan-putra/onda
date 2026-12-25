package com.vanipy.onda;

import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import com.vanipy.onda.whisper.MelSpectrogram;

/**
 * The read loop under the recorder: the 30 s cap, Stop, and reads that return nothing.
 *
 * <p>The samples come in through the {@code SampleSource} seam, so this is the loop's own logic
 * with a microphone the test controls.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class WhisperActivityPumpTest {

    private static WhisperActivity screen() {
        return Robolectric.buildActivity(WhisperActivity.class).setup().get();
    }

    @Test
    public void theLoopStopsAtTheThirtySecondCapEvenIfNobodyTapsStop() throws Exception {
        WhisperActivity a = screen();
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        AtomicInteger reads = new AtomicInteger();

        a.pump(sink, () -> true, buf -> {
            reads.incrementAndGet();
            java.util.Arrays.fill(buf, (byte) 1);
            return buf.length;
        });

        assertEquals("exactly 30 s of 16 kHz mono", MelSpectrogram.N_SAMPLES * 2, sink.size());
        assertEquals("and it took the smallest number of reads that gets there",
                (MelSpectrogram.N_SAMPLES * 2 + 6399) / 6400, reads.get());
    }

    @Test
    public void stopEndsTheLoopBeforeTheCap() throws Exception {
        WhisperActivity a = screen();
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        AtomicInteger reads = new AtomicInteger();

        a.pump(sink, () -> reads.get() < 3, buf -> {
            reads.incrementAndGet();
            return 6400;
        });

        assertEquals("three reads, then Stop", 3, reads.get());
        assertEquals(3 * 6400, sink.size());
    }

    @Test
    public void readsThatReturnNothingAreIgnoredRatherThanCountedAsEndOfInput() throws Exception {
        WhisperActivity a = screen();
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        AtomicInteger reads = new AtomicInteger();

        a.pump(sink, () -> reads.get() < 4, buf -> {
            int i = reads.incrementAndGet();
            if (i == 1) return 0;    // a read that got nothing
            if (i == 2) return -1;   // a read that reported an error
            return 1000;
        });

        assertEquals("nothing from the empty reads reached the buffer", 2000, sink.size());
    }
}
