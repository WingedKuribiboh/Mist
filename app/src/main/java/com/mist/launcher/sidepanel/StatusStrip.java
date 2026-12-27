package com.mist.launcher.sidepanel;

import android.app.AlarmManager;
import android.app.NotificationManager;
import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.view.View;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Stands in for the system status bar: icons for whatever is switched on, a battery meter with
 * its percentage, and the time. Used by the launcher's top bar and by the side panel, which runs
 * inside SystemUI, so it is a plain View.
 */
public final class StatusStrip extends View {
    /** Everything that can be switched off in the launcher's settings. BATTERY is the meter. */
    public enum Icon {
        WIFI("Wi-Fi"), BLUETOOTH("Bluetooth"), AIRPLANE("Airplane mode"), VPN("VPN"), ETHERNET("Ethernet"),
        DND("Do not disturb"), MUTE("Silent"), VIBRATE("Vibrate"), HEADPHONES("Headphones"), ALARM("Alarm"),
        SAVER("Battery saver"), BATTERY("Battery meter");

        public final String label;

        Icon(String label) {
            this.label = label;
        }
    }

    /** The strip in its own pill: the one used on the launcher and over other apps. Follows Mist's own
     * Light/Dark setting the same way every other pill does now (the app switcher's own status strip
     * included), rather than staying a fixed dark chip no matter the theme. */
    public static StatusStrip pill(Context context) {
        StatusStrip strip = new StatusStrip(context);
        float dp = context.getResources().getDisplayMetrics().density;
        GradientDrawable back = new GradientDrawable();
        back.setColor(Style.PILL_BG);
        back.setCornerRadius(12 * dp);
        strip.setBackground(back);
        strip.setPadding(Math.round(10 * dp), Math.round(3 * dp), Math.round(10 * dp), Math.round(3 * dp));
        return strip;
    }

    private static volatile Set<String> hidden = Collections.emptySet();

    /** Names of the icons not to show, applied to every strip in this process. */
    public static void hide(Set<String> names) {
        hidden = new HashSet<>(names);
    }

    private static final float HEIGHT = 18, ICON = 14, GAP = 5, BATTERY = 24, TEXT_DP = 13;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    private List<Icon> icons = new ArrayList<>();
    private int level;
    private boolean charging;
    private boolean saver;
    private int wifiBars;
    private String percent = "";
    private String time = "";

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            read();
            requestLayout();
            invalidate();
            postDelayed(this, 2000);
        }
    };

    public StatusStrip(Context context) {
        super(context);
        d = context.getResources().getDisplayMetrics().density;
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        read();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        post(poll);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(poll);
        super.onDetachedFromWindow();
    }

    private interface Check {
        boolean test() throws Exception;
    }

    /** A missing permission or service only costs that one icon. */
    private static void add(List<Icon> list, Icon icon, Check check) {
        try {
            if (check.test()) list.add(icon);
        } catch (Exception ignored) {
        }
    }

    private void read() {
        Context c = getContext();
        List<Icon> now = new ArrayList<>();
        add(now, Icon.AIRPLANE, () -> Settings.Global.getInt(
                c.getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0) != 0);
        add(now, Icon.VPN, () -> network(NetworkCapabilities.TRANSPORT_VPN) != null);
        add(now, Icon.ETHERNET, () -> network(NetworkCapabilities.TRANSPORT_ETHERNET) != null);
        add(now, Icon.WIFI, () -> {
            NetworkCapabilities wifi = network(NetworkCapabilities.TRANSPORT_WIFI);
            if (wifi == null) return false;
            int dbm = wifi.getSignalStrength();
            wifiBars = dbm == NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED || dbm > -62 ? 3
                    : dbm > -74 ? 2 : 1;
            return true;
        });
        add(now, Icon.BLUETOOTH, () -> BluetoothAdapter.getDefaultAdapter().isEnabled());
        add(now, Icon.DND, () -> c.getSystemService(NotificationManager.class)
                .getCurrentInterruptionFilter() > NotificationManager.INTERRUPTION_FILTER_ALL);
        AudioManager audio = c.getSystemService(AudioManager.class);
        add(now, Icon.MUTE, () -> audio.getRingerMode() == AudioManager.RINGER_MODE_SILENT);
        add(now, Icon.VIBRATE, () -> audio.getRingerMode() == AudioManager.RINGER_MODE_VIBRATE);
        add(now, Icon.HEADPHONES, () -> {
            for (AudioDeviceInfo out : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                int type = out.getType();
                if (type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                        || type == AudioDeviceInfo.TYPE_WIRED_HEADSET
                        || type == AudioDeviceInfo.TYPE_USB_HEADSET
                        || type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) return true;
            }
            return false;
        });
        add(now, Icon.ALARM, () -> c.getSystemService(AlarmManager.class).getNextAlarmClock() != null);
        saver = c.getSystemService(PowerManager.class).isPowerSaveMode();
        if (saver) now.add(Icon.SAVER);
        now.removeIf(icon -> hidden.contains(icon.name()));
        icons = now;

        Intent battery = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (battery != null) {
            int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / Math.max(1, scale);
            charging = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        }
        percent = level + "%";
        time = DateFormat.getTimeFormat(c).format(new Date());
    }

    private NetworkCapabilities network(int transport) {
        ConnectivityManager net = getContext().getSystemService(ConnectivityManager.class);
        for (Network n : net.getAllNetworks()) {
            NetworkCapabilities caps = net.getNetworkCapabilities(n);
            if (caps != null && caps.hasTransport(transport)) return caps;
        }
        return null;
    }

    /** The icon/text color: Mist's own text color, light or dark, following its theme. */
    private int iconColor() {
        return Style.TEXT;
    }

    /** The same, at a lower alpha (an inactive Wi-Fi bar). */
    private int iconDimColor() {
        return (Style.TEXT & 0x00FFFFFF) | 0x55000000;
    }

    /** The battery outline/cap: Mist's own dim color, so it still reads against a light pill, not
     * just a dark one. */
    private int shellColor() {
        return Style.DIM;
    }

    private float batteryWidth() {
        return hidden.contains(Icon.BATTERY.name()) ? 0 : BATTERY + GAP;
    }

    private float textWidth(String s) {
        paint.setTextSize(TEXT_DP * d);
        return paint.measureText(s) / d;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        float width = icons.size() * (ICON + GAP) + 3 + batteryWidth() + textWidth(percent)
                + 10 + textWidth(time);
        setMeasuredDimension((int) Math.ceil(width * d) + getPaddingLeft() + getPaddingRight(),
                Math.round(HEIGHT * d) + getPaddingTop() + getPaddingBottom());
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.translate(getPaddingLeft(), getPaddingTop());
        canvas.scale(d, d);
        float x = 0;
        for (Icon icon : icons) {
            canvas.save();
            canvas.translate(x, (HEIGHT - ICON) / 2);
            icon(canvas, icon);
            canvas.restore();
            x += ICON + GAP;
        }
        x += 3;
        if (!hidden.contains(Icon.BATTERY.name())) battery(canvas, x);
        x += batteryWidth();
        fill(iconColor());
        paint.setTextSize(TEXT_DP);
        float baseline = HEIGHT / 2 - (paint.ascent() + paint.descent()) / 2;
        canvas.drawText(percent, x, baseline, paint);
        x += paint.measureText(percent) + 10;
        canvas.drawText(time, x, baseline, paint);
    }

    private void battery(Canvas canvas, float x) {
        float top = HEIGHT / 2 - 5.5f, bottom = HEIGHT / 2 + 5.5f, right = x + BATTERY - 2.5f;
        stroke(shellColor(), 1.2f);
        canvas.drawRoundRect(x + 0.6f, top, right, bottom, 2.5f, 2.5f, paint);
        fill(shellColor());
        canvas.drawRect(right + 0.8f, HEIGHT / 2 - 2.5f, right + 2.5f, HEIGHT / 2 + 2.5f, paint);
        fill(charging ? 0xFF5BD174 : level <= 15 ? 0xFFFF5C5C : saver ? 0xFFFFC245 : iconColor());
        float inner = right - x - 4.4f;
        canvas.drawRoundRect(x + 2.5f, top + 1.9f, x + 2.5f + inner * level / 100f, bottom - 1.9f,
                1, 1, paint);
        if (!charging) return;
        // A bolt, outlined so it shows over both the full and empty parts of the meter.
        float cx = (x + right) / 2, cy = HEIGHT / 2;
        Path bolt = path(cx + 1.5f, cy - 6, cx - 3.5f, cy + 1, cx - 0.3f, cy + 1,
                cx - 1.5f, cy + 6, cx + 3.5f, cy - 1, cx + 0.3f, cy - 1);
        bolt.close();
        stroke(0xFF0E141B, 1.6f);
        canvas.drawPath(bolt, paint);
        fill(0xFFFFFFFF);
        canvas.drawPath(bolt, paint);
    }

    /** Each icon is drawn in a 14 by 14 square. */
    private void icon(Canvas c, Icon icon) {
        stroke(iconColor(), 1.4f);
        switch (icon) {
            case WIFI:
                for (int bar = 1; bar <= 3; bar++) {
                    paint.setColor(bar <= wifiBars ? iconColor() : iconDimColor());
                    float r = bar * 3.4f;
                    c.drawArc(new RectF(7 - r, 12 - r, 7 + r, 12 + r), 225, 90, false, paint);
                }
                fill(iconColor());
                c.drawCircle(7, 11.8f, 1.2f, paint);
                break;
            case BLUETOOTH:
                c.drawPath(path(3.5f, 4, 10.5f, 10, 7, 13, 7, 1, 10.5f, 4, 3.5f, 10), paint);
                break;
            case AIRPLANE: {
                Path plane = path(7, 0.5f, 8.2f, 2, 8.2f, 5, 13.5f, 8.2f, 13.5f, 9.8f, 8.2f, 8,
                        8.2f, 11, 10, 12.4f, 10, 13.5f, 7, 12.6f, 4, 13.5f, 4, 12.4f, 5.8f, 11,
                        5.8f, 8, 0.5f, 9.8f, 0.5f, 8.2f, 5.8f, 5, 5.8f, 2);
                plane.close();
                fill(iconColor());
                c.drawPath(plane, paint);
                break;
            }
            case VPN:
                c.drawCircle(4, 7, 2.8f, paint);
                c.drawPath(path(7, 7, 13.5f, 7, 13.5f, 10), paint);
                c.drawLine(10.5f, 7, 10.5f, 9.5f, paint);
                break;
            case ETHERNET:
                c.drawRect(5, 1.5f, 9, 5, paint);
                c.drawRect(1, 9, 5, 12.5f, paint);
                c.drawRect(9, 9, 13, 12.5f, paint);
                c.drawPath(path(3, 9, 3, 7, 11, 7, 11, 9), paint);
                c.drawLine(7, 5, 7, 7, paint);
                break;
            case DND:
                c.drawCircle(7, 7, 5.8f, paint);
                c.drawLine(4, 7, 10, 7, paint);
                break;
            case MUTE: {
                speaker(c);
                stroke(iconColor(), 1.4f);
                c.drawLine(9, 5, 13, 9, paint);
                c.drawLine(13, 5, 9, 9, paint);
                break;
            }
            case VIBRATE:
                c.drawRoundRect(4.5f, 1.5f, 9.5f, 12.5f, 1, 1, paint);
                c.drawLine(2, 4.5f, 2, 9.5f, paint);
                c.drawLine(12, 4.5f, 12, 9.5f, paint);
                break;
            case HEADPHONES:
                c.drawArc(new RectF(1.7f, 1.7f, 12.3f, 12.3f), 180, 180, false, paint);
                fill(iconColor());
                c.drawRoundRect(1, 7, 4.2f, 12.5f, 1, 1, paint);
                c.drawRoundRect(9.8f, 7, 13, 12.5f, 1, 1, paint);
                break;
            case ALARM:
                c.drawCircle(7, 7.8f, 5, paint);
                c.drawPath(path(7, 5, 7, 8, 9, 9), paint);
                c.drawLine(1, 3.5f, 3.5f, 1.2f, paint);
                c.drawLine(13, 3.5f, 10.5f, 1.2f, paint);
                break;
            case BATTERY:
                break;
            case SAVER:
                stroke(0xFFFFC245, 2.2f);
                c.drawLine(7, 2.5f, 7, 11.5f, paint);
                c.drawLine(2.5f, 7, 11.5f, 7, paint);
                break;
        }
    }

    private void speaker(Canvas c) {
        Path p = path(1, 5, 3.5f, 5, 7, 2, 7, 12, 3.5f, 9, 1, 9);
        p.close();
        fill(iconColor());
        c.drawPath(p, paint);
    }

    private void fill(int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
    }

    private void stroke(int color, float width) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(width);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(color);
    }

    private static Path path(float... xy) {
        Path p = new Path();
        p.moveTo(xy[0], xy[1]);
        for (int i = 2; i < xy.length; i += 2) p.lineTo(xy[i], xy[i + 1]);
        return p;
    }
}
