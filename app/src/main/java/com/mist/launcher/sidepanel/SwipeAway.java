package com.mist.launcher.sidepanel;

import android.content.Context;
import android.view.MotionEvent;
import android.widget.FrameLayout;

/**
 * Holds a side panel and watches for a swipe back towards its edge, which takes the panel away
 * under the finger. Children that drag sideways themselves, the sliders and the notification
 * cards, keep their swipes.
 */
@android.annotation.TargetApi(33)
public class SwipeAway extends FrameLayout {
    public interface Listener {
        /** The finger has taken the panel; what follows is measured from here. */
        void start();

        /** The finger is {@code distance} pixels towards the edge from where it took the panel. */
        void move(float distance);

        void end(boolean away);
    }

    private final Listener listener;
    /** How far sideways a finger goes, in pixels, before it takes the panel. */
    private final int claim;
    /** 1 for a panel on the right edge, -1 for one on the left. */
    private final int edge;
    private float downX, downY;
    private float from;
    private float lastX;
    private long lastTime;
    /** The finger's speed towards the edge, in pixels a millisecond, from its last movement. */
    private float speed;
    private boolean swiping;

    public SwipeAway(Context context, Listener listener, int claim, boolean rightEdge) {
        super(context);
        this.listener = listener;
        this.claim = claim;
        this.edge = rightEdge ? 1 : -1;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        track(ev);
        return swiping;
    }

    /** Reached when no child has the touch, or once the swipe has been taken from one. */
    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        boolean was = swiping;
        track(ev);
        if (swiping || was) {
            setPressed(false);
            return true;
        }
        super.onTouchEvent(ev);
        // Held even without a click listener, or the rest of the swipe would never arrive.
        return true;
    }

    /** Screen coordinates throughout, because the window moves under the finger. */
    private void track(MotionEvent ev) {
        float density = getResources().getDisplayMetrics().density;
        // Mirrored for the left edge, so that "away" is always a growing x.
        float x = ev.getRawX() * edge;
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = x;
                downY = ev.getRawY();
                lastTime = ev.getEventTime();
                speed = 0;
                swiping = false;
                break;
            case MotionEvent.ACTION_MOVE:
                if (ev.getEventTime() > lastTime) {
                    speed = (x - lastX) / (ev.getEventTime() - lastTime);
                    lastX = x;
                    lastTime = ev.getEventTime();
                }
                float dx = x - downX;
                if (!swiping && dx > claim && dx > Math.abs(ev.getRawY() - downY) * 2) {
                    swiping = true;
                    from = x;
                    listener.start();
                }
                if (swiping) listener.move(x - from);
                break;
            case MotionEvent.ACTION_UP:
                // A flick closes it, as does taking it well away; a flick back does not.
                if (swiping) {
                    float flick = density * 0.4f;
                    swiping = false;
                    listener.end(speed > flick || speed > -flick && x - downX > 110 * density);
                }
                break;
            case MotionEvent.ACTION_CANCEL:
                if (swiping) {
                    swiping = false;
                    listener.end(false);
                }
                break;
            default:
                break;
        }
    }
}
