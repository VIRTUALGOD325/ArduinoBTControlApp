package com.eduprime.arduinobt;

import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.cardview.widget.CardView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.firebase.auth.EmailAuthProvider;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

import java.util.HashMap;
import java.util.Map;

public class IoTDashboardActivity extends BaseActivity {

    private String userGeneratedUID;
    private TextView deleteAccountBtn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_iot_dashboard);

        userGeneratedUID = getIntent().getStringExtra("userGeneratedUID");
        if (userGeneratedUID == null || userGeneratedUID.isEmpty()) {
            redirectToConnectionType();
            return;
        }

        FirebaseAuth iotAuth = IoTFirebaseManager.getAuth(this);
        FirebaseUser user    = iotAuth.getCurrentUser();

        TextView userEmailText = findViewById(R.id.userEmailText);
        if (user != null) {
            userEmailText.setText(user.getEmail());
        }

        TextView signOutBtn = findViewById(R.id.signOutBtn);
        signOutBtn.setOnClickListener(v -> {
            iotAuth.signOut();
            redirectToConnectionType();
        });

        deleteAccountBtn = findViewById(R.id.deleteAccountBtn);
        deleteAccountBtn.setOnClickListener(v -> confirmDeleteAccount());

        CardView buttonsCard  = findViewById(R.id.buttonsCard);
        CardView joystickCard = findViewById(R.id.joystickCard);
        CardView sliderCard   = findViewById(R.id.sliderCard);
        CardView terminalCard = findViewById(R.id.terminalCard);
        CardView speechToTextCard = findViewById(R.id.speechToTextCard);
        CardView textToSpeechCard = findViewById(R.id.textToSpeechCard);
        CardView cameraCard   = findViewById(R.id.cameraCard);
        CardView aiCard       = findViewById(R.id.aiCard);

        buttonsCard.setOnClickListener(v -> launch(IoTButtonControlActivity.class));
        joystickCard.setOnClickListener(v -> launch(IoTJoystickActivity.class));
        sliderCard.setOnClickListener(v -> launch(IoTSliderActivity.class));
        terminalCard.setOnClickListener(v -> launch(IoTTerminalActivity.class));
        speechToTextCard.setOnClickListener(v -> launch(IoTSpeechToTextActivity.class));
        textToSpeechCard.setOnClickListener(v -> launch(IoTTextToSpeechActivity.class));
        cameraCard.setOnClickListener(v -> launch(IoTCameraActivity.class));
        aiCard.setOnClickListener(v -> launch(IoTAIControlActivity.class));
    }

    private void confirmDeleteAccount() {
        EditText passwordInput = new EditText(this);
        passwordInput.setHint("Password");
        passwordInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        FrameLayout container = new FrameLayout(this);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        container.setPadding(pad, 0, pad, 0);
        container.addView(passwordInput);

        new MaterialAlertDialogBuilder(this)
                .setTitle("Delete account?")
                .setMessage("This permanently deletes your IoT account, email, User ID and stored "
                        + "commands. It can't be undone. Enter your password to confirm.")
                .setView(container)
                .setPositiveButton("DELETE", (d, w) -> deleteAccount(passwordInput.getText().toString()))
                .setNegativeButton("CANCEL", null)
                .show();
    }

    /**
     * Order matters: the password check comes first (Firebase needs a recent login to delete
     * a user, and a wrong password must not touch data), and the login goes last because the
     * database rules need it to remove the data.
     */
    private void deleteAccount(String password) {
        FirebaseUser user = IoTFirebaseManager.getAuth(this).getCurrentUser();
        if (user == null || user.getEmail() == null) {
            toast("Please sign in again to delete your account.");
            return;
        }
        if (password.isEmpty()) {
            toast("Enter your password to delete your account.");
            return;
        }
        setDeleting(true);

        Map<String, Object> removals = new HashMap<>();
        removals.put("users/" + user.getUid(), null);
        removals.put("commands/" + userGeneratedUID, null);

        user.reauthenticate(EmailAuthProvider.getCredential(user.getEmail(), password))
                .onSuccessTask(x -> IoTFirebaseManager.getDatabase(this).getReference().updateChildren(removals))
                .onSuccessTask(x -> user.delete())
                .addOnSuccessListener(x -> {
                    toast("Your account has been deleted.");
                    if (!isFinishing() && !isDestroyed()) redirectToConnectionType();
                })
                .addOnFailureListener(e -> {
                    setDeleting(false);
                    toast("Account not fully deleted, please try again: " + e.getMessage());
                });
    }

    private void setDeleting(boolean deleting) {
        deleteAccountBtn.setEnabled(!deleting);
        deleteAccountBtn.setText(deleting ? "Deleting…" : "Delete Account");
    }

    private void toast(String msg) {
        Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_LONG).show();
    }

    private void launch(Class<?> cls) {
        Intent intent = new Intent(this, cls);
        intent.putExtra("userGeneratedUID", userGeneratedUID);
        startActivity(intent);
    }

    private void redirectToConnectionType() {
        getSharedPreferences("connection", MODE_PRIVATE).edit().remove("type").apply();
        startActivity(new Intent(this, ConnectionTypeActivity.class));
        finish();
    }
}
