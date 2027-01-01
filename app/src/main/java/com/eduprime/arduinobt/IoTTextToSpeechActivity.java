package com.eduprime.arduinobt;

import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.widget.CheckBox;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;

import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.ValueEventListener;

import java.util.Locale;

/**
 * Speaker page — mirrors the web app's Speaker: listens to commands/{uid}/speaker and
 * speaks each new message aloud on the phone.
 */
public class IoTTextToSpeechActivity extends BaseActivity implements TextToSpeech.OnInitListener {

    private TextView speakerText;
    private CheckBox autoSpeak;
    private TextToSpeech ttsEngine;
    private boolean isTtsReady = false;

    private DatabaseReference speakerRef;
    private ValueEventListener speakerListener;
    private String latest = "";
    private String lastSpoken = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_iot_text_to_speech);

        String uid = getIntent().getStringExtra("userGeneratedUID");
        if (uid == null) { finish(); return; }

        speakerText = findViewById(R.id.speakerText);
        autoSpeak   = findViewById(R.id.autoSpeak);
        findViewById(R.id.backBtn).setOnClickListener(v -> finish());
        findViewById(R.id.replayCard).setOnClickListener(v -> speak(latest));

        ttsEngine = new TextToSpeech(this, this);

        speakerRef = IoTFirebaseManager.getDatabase(this).getReference("commands/" + uid + "/speaker");
        speakerListener = new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot snap) {
                Object v = snap.getValue();
                if (v == null) return;
                latest = String.valueOf(v);
                speakerText.setText(latest);
                maybeAutoSpeak();
            }
            @Override public void onCancelled(@NonNull DatabaseError e) {
                Toast.makeText(IoTTextToSpeechActivity.this,
                        "Couldn't read speaker: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        };
        speakerRef.addValueEventListener(speakerListener);
    }

    @Override
    public void onInit(int status) {
        if (status != TextToSpeech.SUCCESS) {
            Toast.makeText(this, "Text-to-speech isn't available on this phone", Toast.LENGTH_SHORT).show();
            return;
        }
        int r = ttsEngine.setLanguage(Locale.US);
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            Toast.makeText(this, "English voice not installed", Toast.LENGTH_SHORT).show();
            return;
        }
        isTtsReady = true;
        maybeAutoSpeak(); // a message may have arrived before the engine was ready
    }

    private void maybeAutoSpeak() {
        if (autoSpeak.isChecked() && !latest.isEmpty() && !latest.equals(lastSpoken) && isTtsReady) {
            lastSpoken = latest;
            speak(latest);
        }
    }

    private void speak(String msg) {
        if (msg.isEmpty() || !isTtsReady) return;
        ttsEngine.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "speaker");
    }

    @Override
    protected void onDestroy() {
        if (speakerRef != null && speakerListener != null) speakerRef.removeEventListener(speakerListener);
        if (ttsEngine != null) { ttsEngine.stop(); ttsEngine.shutdown(); }
        super.onDestroy();
    }
}
