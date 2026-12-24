package com.vanipy.onda;

import static org.junit.Assert.*;
import android.Manifest;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

/** The speech screen without a model and without a microphone: what it offers, and what it refuses. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class WhisperActivityTest {

    private static String allText(View v) {
        StringBuilder sb = new StringBuilder();
        if (v instanceof TextView) sb.append(((TextView) v).getText()).append('\n');
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) sb.append(allText(g.getChildAt(i)));
        }
        return sb.toString();
    }

    private static Button button(View v, String prefix) {
        if (v instanceof Button && ((Button) v).getText().toString().startsWith(prefix)) return (Button) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                Button b = button(g.getChildAt(i), prefix);
                if (b != null) return b;
            }
        }
        return null;
    }

    @Test public void withoutTheModelItOffersTheDownloadAndNothingElse() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.RECORD_AUDIO);
        WhisperActivity a = Robolectric.buildActivity(WhisperActivity.class).setup().get();
        String text = allText(a.getWindow().getDecorView());
        assertTrue("the state is named: " + text, text.contains("Whisper tiny is not on the phone yet."));
        assertTrue("the size is named before anything is fetched: " + text, text.contains(" MB"));
        Button record = button(a.getWindow().getDecorView(), "Record (up to 30 s)");
        assertNotNull(record);
        assertFalse("recording is off until the model is there", record.isEnabled());
        assertNotNull("the download button is offered", button(a.getWindow().getDecorView(), "Download (~"));
    }

    @Test public void recordingWithoutTheMicrophoneAsksForItRatherThanFailing() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.RECORD_AUDIO);
        WhisperActivity a = Robolectric.buildActivity(WhisperActivity.class).setup().get();
        Button record = button(a.getWindow().getDecorView(), "Record (up to 30 s)");
        record.setEnabled(true);
        record.performClick();
        org.robolectric.shadows.ShadowActivity.PermissionsRequest asked =
                Shadows.shadowOf(a).getLastRequestedPermission();
        assertNotNull("the app asks for the microphone", asked);
        assertEquals(Manifest.permission.RECORD_AUDIO, asked.requestedPermissions[0]);
    }

    @Test public void aRefusedMicrophoneIsSaidPlainly() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.RECORD_AUDIO);
        WhisperActivity a = Robolectric.buildActivity(WhisperActivity.class).setup().get();
        a.onRequestPermissionsResult(7, new String[]{Manifest.permission.RECORD_AUDIO},
                new int[]{android.content.pm.PackageManager.PERMISSION_DENIED});
        assertTrue(allText(a.getWindow().getDecorView()).contains("Microphone permission denied"));
    }

    @Test public void aClipTooShortToTranscribeSaysSoAndOffersRecordingAgain() throws Exception {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.RECORD_AUDIO);
        WhisperActivity a = Robolectric.buildActivity(WhisperActivity.class).setup().get();
        Field f = WhisperActivity.class.getDeclaredField("pcmBytes");
        f.setAccessible(true);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.write(new byte[200]);
        f.set(a, bytes);
        Method m = WhisperActivity.class.getDeclaredMethod("transcribeCaptured");
        m.setAccessible(true);
        m.invoke(a);
        String text = allText(a.getWindow().getDecorView());
        assertTrue("the length is reported: " + text, text.contains("Too short"));
        assertNotNull(button(a.getWindow().getDecorView(), "Record (up to 30 s)"));
    }
}
