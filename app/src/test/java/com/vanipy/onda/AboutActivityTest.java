package com.vanipy.onda;

import static org.junit.Assert.*;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** The about screen is the app's honesty page; the words have to be there. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AboutActivityTest {

    private static String allText(View v) {
        StringBuilder sb = new StringBuilder();
        if (v instanceof TextView) sb.append(((TextView) v).getText()).append('\n');
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) sb.append(allText(g.getChildAt(i)));
        }
        return sb.toString();
    }

    @Test public void theAboutScreenNamesTheModelsThePrivacyAndTheLimits() {
        AboutActivity a = Robolectric.buildActivity(AboutActivity.class).setup().get();
        String text = allText(a.getWindow().getDecorView());
        assertTrue(text.contains("onda - on-device sensor and model playground"));
        assertTrue(text.contains("All inference runs on this phone"));
        assertTrue(text.contains("No analytics, no accounts, no background recording, no uploads"));
        assertTrue(text.contains("Whisper tiny makes transcription mistakes"));
        assertTrue(text.contains("AGPL-3.0"));
    }
}
