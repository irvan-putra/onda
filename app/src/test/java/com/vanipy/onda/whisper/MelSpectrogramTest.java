package com.vanipy.onda.whisper;

import static org.junit.Assert.*;
import java.io.InputStream;
import java.lang.reflect.Field;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** The mel front end: the filter guard, the silence floor, and the FFT against a plain DFT. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MelSpectrogramTest {

    private static void resetFilters() throws Exception {
        Field f = MelSpectrogram.class.getDeclaredField("melFilters");
        f.setAccessible(true);
        f.set(null, null);
    }

    private static void loadFilters() throws Exception {
        InputStream in = RuntimeEnvironment.getApplication().getAssets().open("mel_filters.txt");
        MelSpectrogram.loadFilters(in);
        in.close();
    }

    @Test public void logMelRefusesToRunWithoutFilters() throws Exception {
        resetFilters();
        try {
            MelSpectrogram.logMel(new float[16000]);
            fail("a missing filterbank must be reported, not guessed at");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage().contains("mel filters not loaded"));
        }
    }

    @Test public void silenceSitsOnTheFloor() throws Exception {
        loadFilters();
        float[][] mel = MelSpectrogram.logMel(new float[MelSpectrogram.SR]);
        assertEquals(MelSpectrogram.N_MELS, mel.length);
        assertEquals(MelSpectrogram.N_FRAMES, mel[0].length);
        for (float[] row : mel) {
            for (float v : row) assertEquals("silence is the clamped floor", -1.5f, v, 1e-4f);
        }
    }

    @Test public void aToneLiftsItsBandAboveTheFloor() throws Exception {
        loadFilters();
        float[] pcm = new float[MelSpectrogram.SR];
        for (int i = 0; i < pcm.length; i++) {
            pcm[i] = (float) Math.sin(2 * Math.PI * 440 * i / MelSpectrogram.SR);
        }
        float[][] mel = MelSpectrogram.logMel(pcm);
        float loudest = -100f;
        for (float[] row : mel) {
            for (float v : row) loudest = Math.max(loudest, v);
        }
        assertTrue("a tone is above the clamped floor", loudest > -1.5f);
    }

    @Test public void theSpectrogramCanBeInstantiated() {
        assertNotNull(new MelSpectrogram());
    }

    @Test public void theFastFftAgreesWithAPlainDft() {
        for (int n : new int[]{400, 7, 1}) {
            double[] re = new double[n];
            double[] im = new double[n];
            for (int i = 0; i < n; i++) { re[i] = Math.sin(i * 0.3); im[i] = Math.cos(i * 0.7); }
            double[] ere = re.clone();
            double[] eim = im.clone();
            double[] ore = new double[n];
            double[] oim = new double[n];
            for (int k = 0; k < n; k++) {
                for (int t = 0; t < n; t++) {
                    double ang = -2 * Math.PI * k * t / n;
                    ore[k] += ere[t] * Math.cos(ang) - eim[t] * Math.sin(ang);
                    oim[k] += ere[t] * Math.sin(ang) + eim[t] * Math.cos(ang);
                }
            }
            MelSpectrogram.fft(re, im, n);
            for (int k = 0; k < n; k++) {
                assertEquals("re[" + k + "] for n=" + n, ore[k], re[k], 1e-9);
                assertEquals("im[" + k + "] for n=" + n, oim[k], im[k], 1e-9);
            }
        }
    }
}
