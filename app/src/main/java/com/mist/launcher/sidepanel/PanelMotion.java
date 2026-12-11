package com.mist.launcher.sidepanel;

/**
 * How Mist's side panels come out. The quick panel's notifications start stacked under its menu
 * and spread apart. The numbers were chosen in animation-options/index.html.
 */
public final class PanelMotion {
    /** How far a finger comes to bring the panel all the way out. */
    public static final int TRAVEL_DP = 460;
    public static final int OPEN_MS = 360;
    public static final int CLOSE_MS = 280;

    private static final float CURVE = 1.6f;
    private static final float DIM = 0.4f;
    /** The notifications are fainter, and so darker, while they are still under the menu. */
    private static final float TUCKED_ALPHA = 0.7f;
    /** The share of the pull in which the stack comes on screen. */
    private static final float EMERGING = 1 / 6f;

    private PanelMotion() {
    }

    /** Where a panel is for how far it has been pulled: slow at both ends. */
    public static float ease(float x) {
        return x < 0.5f
                ? (float) Math.pow(2 * x, CURVE) / 2
                : 1 - (float) Math.pow(2 - 2 * x, CURVE) / 2;
    }

    private static float menuLeft(float shown, int screen, int menuWidth) {
        return screen - menuWidth * ease(shown);
    }

    static int menuX(float shown, int screen, int menuWidth) {
        return Math.round(menuLeft(shown, screen, menuWidth));
    }

    /** Where the notifications' window goes. Their column sits {@code columnLeft} into it. */
    static int notesX(float shown, int screen, int menuWidth, int columnLeft) {
        float waiting = screen
                + (menuLeft(shown, screen, menuWidth) - screen) * Math.min(1, shown / EMERGING);
        float column = waiting + (columnLeft - waiting) * ease(shown);
        return Math.round(column - columnLeft);
    }

    /** A panel that lets go glides to rest, quickly at first. */
    public static float settle(float time) {
        return 1 - (float) Math.pow(1 - time, 3.6);
    }

    static float notesAlpha(float shown) {
        return TUCKED_ALPHA + (1 - TUCKED_ALPHA) * ease(shown);
    }

    public static float dim(float shown) {
        return DIM * shown;
    }
}
