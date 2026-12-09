package com.mist.launcher.recents;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** Names Mist's recents component. The switcher itself is drawn by SystemUI, so this passes on. */
public final class RecentsActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
    }
}
