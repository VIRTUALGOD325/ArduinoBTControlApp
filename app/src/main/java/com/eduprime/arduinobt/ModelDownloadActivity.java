package com.eduprime.arduinobt;

import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.google.android.gms.common.api.OptionalModuleApi;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.gms.common.moduleinstall.InstallStatusListener;
import com.google.android.gms.common.moduleinstall.ModuleInstall;
import com.google.android.gms.common.moduleinstall.ModuleInstallClient;
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest;
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate;
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate.InstallState;
import com.google.mlkit.vision.label.ImageLabeler;
import com.google.mlkit.vision.label.ImageLabeling;
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions;

/**
 * First-run screen: downloads the ML Kit image-labeling model through Google Play services.
 * Play services stores the model on-device and shares it across apps; we only remember
 * that it finished so later launches skip this screen.
 */
public class ModelDownloadActivity extends BaseActivity {

    public static final String PREFS = "settings";
    public static final String KEY_READY = "models_ready";
    public static final String KEY_SKIPPED = "models_skipped";
    /** Tells SplashActivity the model check already ran, so it doesn't bounce back here. */
    public static final String EXTRA_CHECKED = "models_checked";

    public static boolean isDebugBuild(android.content.Context c) {
        return (c.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    // Debug only: the user chose "remove and re-download"; stay on screen afterwards.
    private boolean forced = false;

    private ProgressBar progressBar;
    private TextView tvStatus, tvPercent, btnRetry;
    private ModuleInstallClient client;
    private ImageLabeler labeler;
    private InstallStatusListener listener;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_model_download);
        progressBar = findViewById(R.id.progressBar);
        tvStatus    = findViewById(R.id.tvStatus);
        tvPercent   = findViewById(R.id.tvPercent);
        btnRetry    = findViewById(R.id.btnRetry);
        findViewById(R.id.btnSkip).setOnClickListener(v -> finishAndContinue(KEY_SKIPPED));
        btnRetry.setOnClickListener(v -> start());

        client  = ModuleInstall.getClient(this);
        labeler = ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS);
        start();
    }

    private void start() {
        btnRetry.setVisibility(View.GONE);
        progressBar.setIndeterminate(true);
        tvPercent.setText("");
        tvStatus.setText("Downloading AI models (one-time, needs internet)…");

        OptionalModuleApi api = labeler;
        client.areModulesAvailable(api)
                .addOnSuccessListener(r -> {
                    if (!r.areModulesAvailable()) install(api);
                    else if (isDebugBuild(this)) askRemove(api);
                    else finishAndContinue(KEY_READY);
                })
                .addOnFailureListener(e -> fail("Google Play services isn't available."));
    }

    /** Debug only: model already on the phone — offer to remove it and run the download flow. */
    private void askRemove(OptionalModuleApi api) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Model found")
                .setMessage("The AI model is already on this phone.\n\nRemove it and download again to test the download screen?")
                .setCancelable(false)
                .setPositiveButton("Remove & reinstall", (d, w) -> {
                    forced = true;
                    tvStatus.setText("Removing model…");
                    client.releaseModules(api)
                            .addOnCompleteListener(t -> install(api));
                })
                .setNegativeButton("Keep & continue", (d, w) -> finishAndContinue(KEY_READY))
                .show();
    }

    private void install(OptionalModuleApi api) {
        tvStatus.setText("Downloading AI models (one-time, needs internet)…");
        listener = update -> {
            int state = update.getInstallState();
            if (state == InstallState.STATE_COMPLETED) {
                done();
            } else if (state == InstallState.STATE_FAILED || state == InstallState.STATE_CANCELED) {
                fail("Download failed. Check your connection and try again.");
            } else {
                ModuleInstallStatusUpdate.ProgressInfo p = update.getProgressInfo();
                if (p != null && p.getTotalBytesToDownload() > 0) {
                    int pct = (int) (100L * p.getBytesDownloaded() / p.getTotalBytesToDownload());
                    progressBar.setIndeterminate(false);
                    progressBar.setProgress(pct);
                    tvPercent.setText(pct + "%");
                }
            }
        };
        client.installModules(ModuleInstallRequest.newBuilder()
                        .addApi(api).setListener(listener).build())
                .addOnSuccessListener(r -> {
                    if (r.areModulesAlreadyInstalled()) done();
                })
                .addOnFailureListener(e -> fail("Couldn't start the download."));
    }

    private void done() {
        if (!forced) { finishAndContinue(KEY_READY); return; }
        // Debug: show the finished state until the tester taps Continue.
        progressBar.setIndeterminate(false);
        progressBar.setProgress(100);
        tvPercent.setText("100%");
        tvStatus.setText("Model installed ✓");
        findViewById(R.id.btnSkip).setVisibility(View.GONE);
        btnRetry.setText("Continue");
        btnRetry.setOnClickListener(v -> finishAndContinue(KEY_READY));
        btnRetry.setVisibility(View.VISIBLE);
    }

    private void fail(String msg) {
        progressBar.setIndeterminate(false);
        progressBar.setProgress(0);
        tvStatus.setText(msg);
        btnRetry.setVisibility(View.VISIBLE);
    }

    private void finishAndContinue(String flag) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(flag, true).apply();
        startActivity(new Intent(this, SplashActivity.class).putExtra(EXTRA_CHECKED, true));
        finish();
    }

    @Override
    protected void onDestroy() {
        if (listener != null) client.unregisterListener(listener);
        labeler.close();
        super.onDestroy();
    }
}
