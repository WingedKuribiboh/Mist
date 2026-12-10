package com.mist.launcher.sidepanel;

/**
 * Where the first card of the sideways switcher sits. The switcher lays it out there, and the
 * swipe-up-and-hold animation, which runs in Mist, shrinks the app to the same spot.
 */
public final class SwitcherShape {
    /** A card's share of the screen's width. */
    public static final float ROW_WIDTH = 0.44f;

    private SwitcherShape() {
    }

    /** The top of the card, which is centred: its picture plus the name under it. */
    public static float rowTop(int width, int height, float density) {
        float picture = Math.round(width * ROW_WIDTH) * height / (float) width;
        return (height - picture - 34 * density) / 2f;
    }
}
