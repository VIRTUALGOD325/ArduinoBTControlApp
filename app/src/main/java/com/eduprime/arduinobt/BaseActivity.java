package com.eduprime.arduinobt;

import android.os.Bundle;
import android.view.View;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;

public abstract class BaseActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        hideSystemUI();
    }

    /**
     * Immersive flags + forced edge-to-edge (targetSdk 35+) mean adjustResize no longer
     * shrinks the window, so the keyboard covered text inputs (e.g. the terminal's send
     * box). Pad the content by the keyboard height instead.
     */
    @Override
    protected void onPostCreate(Bundle savedInstanceState) {
        super.onPostCreate(savedInstanceState);
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return;
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content), (v, insets) -> {
            v.setPadding(0, 0, 0,
                    insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom);
            return insets;
        });
    }

    /**
     * Called after every setContentView(). Overrides Material3's NavigationBarView
     * inset listener which otherwise adds system-nav-bar height as bottom padding,
     * causing the floating pill to appear taller than it should.
     */
    @Override
    public void onContentChanged() {
        super.onContentChanged();
        View nav = findViewById(R.id.bottomNav);
        if (nav != null) {
            ViewCompat.setOnApplyWindowInsetsListener(nav, (v, insets) -> {
                v.setPadding(0, 0, 0, 0);
                return insets;
            });
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUI();
    }

    @SuppressWarnings("deprecation")
    private void hideSystemUI() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN
        );
    }

    /** Wired up with android:onClick in the layouts that show a privacy policy link. */
    public void openPrivacyPolicy(View v) {
        try {
            startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse(getString(R.string.privacy_policy_url))));
        } catch (android.content.ActivityNotFoundException e) {
            android.widget.Toast.makeText(this, R.string.privacy_policy_url,
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }

    protected void navigateTo(Class<?> targetActivity) {
        android.content.Intent intent = new android.content.Intent(this, targetActivity);
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        startActivity(intent);
    }
}
