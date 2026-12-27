package com.mist.launcher.sidepanel;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;

/**
 * The launcher's look for the panel, which runs inside SystemUI and so cannot use Compose.
 * Keep in step with ui/Theme.kt (Palette), ui/Design.kt (Dimens) and ui/Components.kt (focus).
 */
public final class Style {
    public static int BG = 0xFF000000;
    public static int BG_TOP = 0xFF000000;
    public static int PANEL = 0xFF000000;
    public static int CARD = 0xFF101317;
    public static int ACCENT = 0xFF66C0F4;
    public static int ACCENT_DEEP = 0xFF1A9FFF;
    public static int TEXT = 0xFFE8EEF3;
    public static int TEXT_SOFT = 0xFFC4CDD6;
    public static int DIM = 0xFF8F98A0;
    public static final int TRACK = 0xFF4A5868;
    /** The floating chip/pill behind a status strip or hint text, over the panel's own backdrop:
     * dark in dark mode, light in light mode — the native-view twin of ui/Theme.kt's Palette.pill. */
    public static int PILL_BG = 0x99000000;
    /** The same, fainter: a whole bar tinted rather than one small chip. Palette.pillFaint's twin. */
    public static int PILL_BG_FAINT = 0x59000000;
    /** A thin edge on a card or pill that needs one to read against its own backdrop (a notification
     * banner, the volume HUD): light in dark mode, dark in light mode, so it is never invisible. */
    public static int STROKE = 0x33FFFFFF;

    public static final int MARGIN = 18;
    public static final int RADIUS = 8;
    public static final int PILL = 15;

    /** Dark mode: pure black panels with light text (the launcher's old "OLED" look, now just dark
     * mode) vs light mode: white panels, a light gray card, dark text. Follows the launcher's theme setting. */
    public static void oled(boolean dark) {
        BG = dark ? 0xFF000000 : 0xFFFFFFFF;
        BG_TOP = dark ? 0xFF000000 : 0xFFFFFFFF;
        PANEL = dark ? 0xFF000000 : 0xFFFFFFFF;
        CARD = dark ? 0xFF101317 : 0xFFE4E7EB;
        TEXT = dark ? 0xFFE8EEF3 : 0xFF14181D;
        TEXT_SOFT = dark ? 0xFFC4CDD6 : 0xFF3A4450;
        DIM = dark ? 0xFF8F98A0 : 0xFF5B6570;
        PILL_BG = dark ? 0x99000000 : 0xD1FFFFFF;
        PILL_BG_FAINT = dark ? 0x59000000 : 0x8CFFFFFF;
        STROKE = dark ? 0x33FFFFFF : 0x33000000;
    }

    /** The highlight and glow color chosen in the launcher. */
    public static void accent(int light, int deep) {
        ACCENT = light;
        ACCENT_DEEP = deep;
    }

    public static Drawable backdrop() {
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{BG_TOP, BG});
    }

    /** A bright border with a soft blue glow, the way a focused tile looks in the launcher. */
    public static Drawable focused(Context context, int fill, int radiusDp) {
        final float d = context.getResources().getDisplayMetrics().density;
        return new Drawable() {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final RectF box = new RectF();

            @Override
            public void draw(Canvas canvas) {
                float r = radiusDp * d;
                paint.setStyle(Paint.Style.FILL);
                paint.setColor((ACCENT_DEEP & 0x00FFFFFF) | 0x10000000);
                for (int i = 6; i >= 1; i--) {
                    float grow = i * d;
                    box.set(getBounds());
                    box.inset(-grow, -grow);
                    canvas.drawRoundRect(box, r + grow, r + grow, paint);
                }
                box.set(getBounds());
                paint.setColor(fill);
                canvas.drawRoundRect(box, r, r, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(2 * d);
                paint.setColor(ACCENT);
                box.inset(d, d);
                canvas.drawRoundRect(box, r - d, r - d, paint);
            }

            @Override
            public void setAlpha(int alpha) {
            }

            @Override
            public void setColorFilter(ColorFilter filter) {
            }

            @Override
            public int getOpacity() {
                return PixelFormat.TRANSLUCENT;
            }
        };
    }
}
