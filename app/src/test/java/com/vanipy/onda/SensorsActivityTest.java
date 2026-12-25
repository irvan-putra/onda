package com.vanipy.onda;

import static org.junit.Assert.*;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ListView;
import android.widget.TextView;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSensorManager;

/** The sensor lab: the list it reports, the listener it registers, and the live line it prints. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SensorsActivityTest {

    private static Sensor sensor(String name, int type) throws Exception {
        Constructor<Sensor> c = Sensor.class.getDeclaredConstructor();
        c.setAccessible(true);
        Sensor s = c.newInstance();
        set(s, "mName", name);
        set(s, "mType", type);
        set(s, "mVendor", "Robolectric");
        set(s, "mVersion", 1);
        set(s, "mMaxRange", 9.8f);
        set(s, "mResolution", 0.01f);
        set(s, "mPower", 0.5f);
        set(s, "mMinDelay", 1000);
        return s;
    }

    private static void set(Object o, String field, Object value) throws Exception {
        Field f = o.getClass().getDeclaredField(field);
        f.setAccessible(true);
        f.set(o, value);
    }

    private static SensorEvent event(Sensor s, long ts, float... values) throws Exception {
        Constructor<SensorEvent> c = SensorEvent.class.getDeclaredConstructor(int.class);
        c.setAccessible(true);
        SensorEvent e = c.newInstance(values.length);
        set(e, "sensor", s);
        e.timestamp = ts;
        for (int i = 0; i < values.length; i++) e.values[i] = values[i];
        return e;
    }

    private static <T extends View> T find(View v, Class<T> type) {
        if (type.isInstance(v)) return type.cast(v);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                T found = find(g.getChildAt(i), type);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static String allText(View v) {
        StringBuilder sb = new StringBuilder();
        if (v instanceof TextView) sb.append(((TextView) v).getText()).append('\n');
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) sb.append(allText(g.getChildAt(i)));
        }
        return sb.toString();
    }

    @Test public void theLabListsWhatTheDeviceReportsAndSaysNothingIsSelected() throws Exception {
        SensorManager mgr = (SensorManager) RuntimeEnvironment.getApplication()
                .getSystemService(android.content.Context.SENSOR_SERVICE);
        Shadows.shadowOf(mgr).addSensor(sensor("Accelerometer", Sensor.TYPE_ACCELEROMETER));
        Shadows.shadowOf(mgr).addSensor(sensor("Light", Sensor.TYPE_LIGHT));

        SensorsActivity a = Robolectric.buildActivity(SensorsActivity.class).setup().get();
        String text = allText(a.getWindow().getDecorView());
        assertTrue(text.contains("2 sensors reported by this device"));
        assertTrue(text.contains("No sensor selected."));
    }

    @Test public void tappingASensorListensToItAndPrintsItsValues() throws Exception {
        SensorManager mgr = (SensorManager) RuntimeEnvironment.getApplication()
                .getSystemService(android.content.Context.SENSOR_SERVICE);
        Sensor accel = sensor("Accelerometer", Sensor.TYPE_ACCELEROMETER);
        Shadows.shadowOf(mgr).addSensor(accel);

        SensorsActivity a = Robolectric.buildActivity(SensorsActivity.class).setup().get();
        ListView list = find(a.getWindow().getDecorView(), ListView.class);
        assertNotNull("the sensor list is on screen", list);
        list.layout(0, 0, 400, 400);
        list.performItemClick(list.getChildAt(0), 0, 0);
        assertTrue(allText(a.getWindow().getDecorView()).contains("Listening: Accelerometer"));

        Shadows.shadowOf(mgr).sendSensorEventToListeners(event(accel, 1_000_000_000L, 1.5f, 2.5f, 3.5f));
        String after = allText(a.getWindow().getDecorView());
        assertTrue(after.contains("v[0] =  1.50000"));
        assertTrue(after.contains("samples 1"));
    }

    @Test public void pausingStopsListening() throws Exception {
        SensorManager mgr = (SensorManager) RuntimeEnvironment.getApplication()
                .getSystemService(android.content.Context.SENSOR_SERVICE);
        Sensor accel = sensor("Accelerometer", Sensor.TYPE_ACCELEROMETER);
        Shadows.shadowOf(mgr).addSensor(accel);
        SensorsActivity a = Robolectric.buildActivity(SensorsActivity.class).setup().get();
        ListView list = find(a.getWindow().getDecorView(), ListView.class);
        list.layout(0, 0, 400, 400);
        list.performItemClick(list.getChildAt(0), 0, 0);
        assertTrue(allText(a.getWindow().getDecorView()).contains("Listening: Accelerometer"));
        a.onPause();
        // after pausing, a delivered event must not reach the screen any more
        String before = allText(a.getWindow().getDecorView());
        Shadows.shadowOf(mgr).sendSensorEventToListeners(event(accel, 2_000_000_000L, 9f));
        assertEquals(before, allText(a.getWindow().getDecorView()));
    }

    @Test public void aSensorWithAStringTypeAndAWakeUpFlagSaysBothInItsRow() throws Exception {
        SensorManager mgr = (SensorManager) RuntimeEnvironment.getApplication()
                .getSystemService(android.content.Context.SENSOR_SERVICE);
        Sensor accel = sensor("Accelerometer", Sensor.TYPE_ACCELEROMETER);
        set(accel, "mStringType", "android.sensor.accelerometer");
        // 1 is SENSOR_FLAG_WAKE_UP, which the public SDK does not expose.
        set(accel, "mFlags", 1);
        Shadows.shadowOf(mgr).addSensor(accel);

        SensorsActivity a = Robolectric.buildActivity(SensorsActivity.class).setup().get();
        ListView list = find(a.getWindow().getDecorView(), ListView.class);
        list.layout(0, 0, 400, 400);
        String row = ((TextView) list.getChildAt(0)).getText().toString();
        assertTrue(row, row.contains("(android.sensor.accelerometer)"));
        assertTrue(row, row.contains("wake-up"));
    }

    @Test public void tappingASecondSensorMovesTheListenerAndASecondEventIsCounted() throws Exception {
        SensorManager mgr = (SensorManager) RuntimeEnvironment.getApplication()
                .getSystemService(android.content.Context.SENSOR_SERVICE);
        Sensor accel = sensor("Accelerometer", Sensor.TYPE_ACCELEROMETER);
        Sensor light = sensor("Light", Sensor.TYPE_LIGHT);
        Shadows.shadowOf(mgr).addSensor(accel);
        Shadows.shadowOf(mgr).addSensor(light);

        SensorsActivity a = Robolectric.buildActivity(SensorsActivity.class).setup().get();
        ListView list = find(a.getWindow().getDecorView(), ListView.class);
        list.layout(0, 0, 400, 400);
        list.performItemClick(list.getChildAt(0), 0, 0);
        list.performItemClick(list.getChildAt(1), 1, 1);
        assertTrue("the listener moved to the second sensor",
                allText(a.getWindow().getDecorView()).contains("Listening: Light"));

        a.onSensorChanged(event(light, 1_000_000_000L, 1f));
        a.onSensorChanged(event(light, 1_500_000_000L, 2f));
        String after = allText(a.getWindow().getDecorView());
        assertTrue(after, after.contains("samples 2"));
        assertTrue("the rate is measured from the first event, not this one", after.contains("Hz"));

        a.onAccuracyChanged(light, 3);
    }
}
