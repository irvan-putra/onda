package com.vanipy.onda;

import static org.junit.Assert.*;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

/** The front door: what it says about the phone, and where each card goes. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MainActivityTest {

    private static void collect(View v, List<View> out) {
        out.add(v);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), out);
        }
    }

    private static List<View> clickableCards(View root) {
        List<View> all = new ArrayList<>();
        collect(root, all);
        List<View> cards = new ArrayList<>();
        for (View v : all) {
            if (v instanceof ViewGroup && ((ViewGroup) v).getChildCount() == 2
                    && ((ViewGroup) v).getChildAt(0) instanceof TextView
                    && ((ViewGroup) v).getChildAt(1) instanceof TextView) {
                cards.add(v);
            }
        }
        return cards;
    }

    private static String titleOf(View card) {
        return ((TextView) ((ViewGroup) card).getChildAt(0)).getText().toString();
    }

    @Test public void theFrontDoorNamesThePhoneAndEveryDemo() {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        List<View> all = new ArrayList<>();
        collect(a.getWindow().getDecorView(), all);
        StringBuilder sb = new StringBuilder();
        for (View v : all) if (v instanceof TextView) sb.append(((TextView) v).getText()).append('\n');
        String text = sb.toString();
        assertTrue(text.contains("onda"));
        assertTrue(text.contains("RAM "));
        assertTrue(text.contains("Sensor Lab"));
        assertTrue(text.contains("Object Detection"));
        assertTrue(text.contains("Pose Estimation"));
        assertTrue(text.contains("Image Classification"));
        assertTrue(text.contains("Speech to Text"));
        assertTrue(text.contains("About & Privacy"));
    }

    @Test public void everyCardOpensItsOwnScreen() {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        List<View> cards = clickableCards(a.getWindow().getDecorView());
        assertEquals(6, cards.size());
        Class<?>[] expected = {SensorsActivity.class, DetectActivity.class, PoseActivity.class,
                ClassifyActivity.class, WhisperActivity.class, AboutActivity.class};
        for (int i = 0; i < cards.size(); i++) {
            cards.get(i).performClick();
            Intent started = Shadows.shadowOf(a).getNextStartedActivity();
            assertNotNull(titleOf(cards.get(i)) + " starts something", started);
            assertEquals(titleOf(cards.get(i)), expected[i].getName(),
                    started.getComponent().getClassName());
        }
    }
}
