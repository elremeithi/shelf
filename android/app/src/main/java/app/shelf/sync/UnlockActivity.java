package app.shelf.sync;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.security.Signature;
import java.text.DateFormat;
import java.util.Date;

/** Sets this phone up to unlock the server after the hub's panic button, and unlocks it. */
public class UnlockActivity extends Activity {
    private LinearLayout page;
    private TextView err;
    private Button go;
    private Unlocker.State state;
    private Runnable afterConfirm; // Android 8 and 9: run once the phone's PIN was confirmed

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Unlock the server");
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        draw();
    }

    @Override
    public boolean onNavigateUp() { finish(); return true; }

    private void draw() {
        page = Ui.page(this);
        if (!Unlocker.setUp(this)) drawSetup();
        else drawCheck();
    }

    // ---------- set up ----------

    private void drawSetup() {
        Ui.add(page, Ui.text(this, "If you press the hub's panic button while you're away, this phone can unlock the server from anywhere. It takes a fingerprint, face or this phone's PIN, and your hub code, so a stolen password isn't enough.", 15, R.color.dim, false), 8);
        if (!ClipClient.signedIn(this)) {
            Ui.add(page, Ui.text(this, "Sign this phone in to the hub first (Clipboard sync), then come back here.", 15, R.color.text, true), 18);
            Button open = Ui.button(this, "Open Clipboard sync", true);
            open.setOnClickListener(v -> { startActivity(new Intent(this, ClipActivity.class)); finish(); });
            Ui.add(page, open, 14);
            return;
        }
        EditText code = Ui.input(this, "Hub code (or password, without two-step sign-in)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        EditText alt = Ui.input(this, "http://192.168.1.10:8080", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        alt.setText(Unlocker.alt(this));
        Ui.add(page, Ui.text(this, "Your hub code", 13, R.color.dim, true), 20);
        Ui.add(page, code, 6);
        Ui.add(page, Ui.text(this, "The hub's address at home or over your VPN (optional)", 13, R.color.dim, true), 18);
        Ui.add(page, alt, 6);
        Ui.add(page, Ui.text(this, "The panic button can cut your usual address off. This one is tried next: the hub's local address, which works at home or over a VPN like Tailscale or WireGuard.", 13, R.color.dim, false), 6);
        err = Ui.text(this, "", 14, R.color.danger, false);
        Ui.add(page, err, 12);
        go = Ui.button(this, "Set up this phone", true);
        Ui.add(page, go, 12);
        go.setOnClickListener(v -> {
            String co = code.getText().toString().trim(), al = alt.getText().toString().trim();
            String altUrl;
            try { altUrl = al.isEmpty() ? "" : ClipClient.normalize(al.contains("://") ? al : "http://" + al); }
            catch (Exception e) { err.setText(e.getMessage()); return; }
            busy("Setting up…");
            Ui.IO.execute(() -> {
                String fail = null;
                try {
                    String pub = Unlocker.newKey();
                    Unlocker.register(this, pub, co);
                    Unlocker.sp(this).edit().putString("unlockAlt", altUrl).apply();
                } catch (Exception e) {
                    Unlocker.forget(this);
                    fail = e.getMessage();
                }
                String f = fail;
                runOnUiThread(() -> {
                    if (f != null) { done("Set up this phone", f); return; }
                    draw();
                });
            });
        });
    }

    // ---------- unlock ----------

    private void drawCheck() {
        TextView st = Ui.text(this, "Checking the server…", 18, R.color.text, true);
        Ui.add(page, st, 8);
        Ui.IO.execute(() -> {
            String fail = null;
            Unlocker.State s = null;
            try { s = Unlocker.check(this); } catch (Exception e) { fail = e.getMessage(); }
            Unlocker.State fs = s;
            String f = fail;
            runOnUiThread(() -> {
                state = fs;
                if (f != null) { st.setText("Can't reach the server"); drawUnreachable(f); }
                else if (!fs.active) { st.setText("The server isn't locked"); drawReady(); }
                else drawLocked(st);
            });
        });
    }

    private void drawUnreachable(String why) {
        Ui.add(page, Ui.text(this, why + ". If the panic button cut the internet off, connect this phone to your VPN or your home Wi-Fi, then try again.", 15, R.color.dim, false), 8);
        Button again = Ui.button(this, "Try again", true);
        again.setOnClickListener(v -> draw());
        Ui.add(page, again, 16);
        drawForget();
    }

    private void drawReady() {
        Ui.add(page, Ui.text(this, "This phone can unlock the server after the panic button. If it locks, you'll see it here, and Shelf tells you when it notices.", 15, R.color.dim, false), 8);
        String alt = Unlocker.alt(this);
        if (!alt.isEmpty()) Ui.add(page, Ui.text(this, "Also tries " + alt, 13, R.color.dim, false), 10);
        drawForget();
    }

    private void drawLocked(TextView st) {
        st.setText("The server is locked");
        if (state.since > 0) Ui.add(page, Ui.text(this, "Since " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(state.since)) + ", through " + state.base, 14, R.color.dim, false), 6);
        EditText code = Ui.input(this, "Hub code", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        Ui.add(page, Ui.text(this, "Your hub code (or password)", 13, R.color.dim, true), 20);
        Ui.add(page, code, 6);
        Switch restore = new Switch(this);
        restore.setText("Start again what was running");
        restore.setTextColor(getColor(R.color.text));
        restore.setTextSize(15);
        restore.setChecked(false);
        Ui.add(page, restore, 16);
        Ui.add(page, Ui.text(this, "Off: the hub opens again, but containers, VMs and file sharing stay stopped until you've had a look.", 13, R.color.dim, false), 4);
        err = Ui.text(this, "", 14, R.color.danger, false);
        Ui.add(page, err, 12);
        go = Ui.button(this, "Unlock", true);
        Ui.add(page, go, 12);
        go.setOnClickListener(v -> {
            String co = code.getText().toString().trim();
            if (co.isEmpty()) { err.setText("Enter your hub code"); return; }
            boolean rs = restore.isChecked();
            busy("Unlocking…");
            // a fresh challenge each try: they're good for one try and two minutes
            Ui.IO.execute(() -> {
                try {
                    Unlocker.State s = Unlocker.check(this);
                    if (!s.active) { runOnUiThread(() -> { done("Unlock", null); draw(); }); return; }
                    state = s;
                    runOnUiThread(() -> confirmAndSign(Unlocker.message(s.nonce, Unlocker.keyId(this), rs), co, rs));
                } catch (Exception e) {
                    runOnUiThread(() -> done("Unlock", e.getMessage()));
                }
            });
        });
    }

    private void drawForget() {
        Button forget = Ui.button(this, "Stop using this phone to unlock", false);
        forget.setOnClickListener(v -> {
            Unlocker.forget(this);
            draw();
        });
        Ui.add(page, forget, 24);
        Ui.add(page, Ui.text(this, "Also remove it on the hub's Server page.", 13, R.color.dim, false), 6);
    }

    /** Asks for the fingerprint, face or PIN, then signs the challenge and sends it. */
    private void confirmAndSign(byte[] msg, String code, boolean restore) {
        Signature sig;
        try {
            sig = Unlocker.signer();
        } catch (Exception e) {
            done("Unlock", e.getMessage());
            return;
        }
        if (Build.VERSION.SDK_INT >= 30) {
            BiometricPrompt p = new BiometricPrompt.Builder(this).setTitle("Unlock the server")
                    .setSubtitle("Confirm it's you").setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG | BiometricManager.Authenticators.DEVICE_CREDENTIAL).build();
            p.authenticate(new BiometricPrompt.CryptoObject(sig), new CancellationSignal(), getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
                    send(r.getCryptoObject().getSignature(), msg, code, restore);
                }
                @Override public void onAuthenticationError(int errCode, CharSequence s) { done("Unlock", String.valueOf(s)); }
            });
            return;
        }
        // Android 8 and 9: the key works for 30 seconds after the phone's PIN or fingerprint
        KeyguardManager km = getSystemService(KeyguardManager.class);
        Intent i = km.createConfirmDeviceCredentialIntent("Unlock the server", "Confirm it's you");
        if (i == null) { done("Unlock", "Set a screen lock on this phone first"); return; }
        afterConfirm = () -> {
            try { send(Unlocker.signer(), msg, code, restore); } catch (Exception e) { done("Unlock", e.getMessage()); }
        };
        startActivityForResult(i, 7);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != 7) return;
        Runnable r = afterConfirm;
        afterConfirm = null;
        if (res == RESULT_OK && r != null) r.run();
        else done("Unlock", "Not confirmed");
    }

    private void send(Signature s, byte[] msg, String code, boolean restore) {
        byte[] signed;
        try {
            s.update(msg);
            signed = s.sign();
        } catch (Exception e) {
            done("Unlock", "This phone couldn't sign: " + e.getMessage());
            return;
        }
        Unlocker.State st = state;
        Ui.IO.execute(() -> {
            String fail = null;
            try { Unlocker.unlock(this, st, signed, code, restore); } catch (Exception e) { fail = e.getMessage(); }
            String f = fail;
            runOnUiThread(() -> {
                if (f != null) { done("Unlock", f); return; }
                page = Ui.page(this);
                Ui.add(page, Ui.text(this, "Unlocked", 22, R.color.text, true), 8);
                Ui.add(page, Ui.text(this, restore ? "The server is starting what was running. Sign this phone in to the hub again to use clipboard sync." : "The hub is open again; everything else is still stopped. Sign this phone in to the hub again to use clipboard sync.", 15, R.color.dim, false), 8);
                Button sign = Ui.button(this, "Sign in again", true);
                sign.setOnClickListener(v -> { startActivity(new Intent(this, ClipActivity.class)); finish(); });
                Ui.add(page, sign, 16);
            });
        });
    }

    private void busy(String label) {
        go.setEnabled(false);
        go.setText(label);
        err.setText("");
    }

    private void done(String label, String error) {
        if (go != null) { go.setEnabled(true); go.setText(label); }
        if (err != null && error != null) err.setText(error);
    }
}
