package com.transiva.app;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.os.Bundle;

import org.json.JSONObject;

/** Pengaturan lokal dan keamanan akun khusus sisi merchant. */
public class MerchantSettingsActivity extends MerchantBaseActivity {
    private static final String CHANGE_PIN_URL = BASE + "merchant_change_pin.php";
    private static final String CHANGE_CREDENTIALS_URL = BASE + "merchant_change_credentials.php";
    private static final String BARBER_PROFILE_URL = BASE + "merchant_barber_profile.php";
    private static final String DELETE_ACCOUNT_URL = BASE + "merchant_delete_account.php";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        setContentView(page(root));
        build(root);
        MerchantAppSettings.apply(this);
    }

    private MerchantCategory accountCategory;
    private boolean loadingBarberBio, savingBarberBio;

    @Override protected void onResume() {
        super.onResume();
        if (accountCategory != null) accountCategory.read();
    }

    private void build(LinearLayout root) {
        root.addView(title("Pengaturan"));root.addView(sub("Usaha, tampilan, dan keamanan akun"));
        LinearLayout main=settingCard();
        if (!isStaff()) {
            TextView categoryValue = tv("Memeriksa kategori…", 12, MUTED, false);
            LinearLayout bioRow = actionRow("Bio Barbershop", "Deskripsi singkat di peta Customer", this::loadBarberBio);
            bioRow.setVisibility(View.GONE);
            LinearLayout packagesRow = actionRow("Paket & pesanan TransBarber",
                    "Kelola dua paket dan permintaan pelanggan", () -> open(MerchantBarberActivity.class));
            packagesRow.setVisibility(View.GONE);
            accountCategory = new MerchantCategory(this, category -> {
                categoryValue.setText(MerchantCategory.label(category));
                int visibility = "barber".equals(category) ? View.VISIBLE : View.GONE;
                bioRow.setVisibility(visibility);
                packagesRow.setVisibility(visibility);
            });
            LinearLayout categoryRow = actionRow("Kategori akun", "", accountCategory::choose);
            ((LinearLayout) categoryRow.getChildAt(0)).addView(categoryValue);
            main.addView(categoryRow);
            main.addView(bioRow);
            main.addView(packagesRow);
            main.addView(divider());
        }
        main.addView(actionRow("Profil toko","Nama dan banner",()->open(MerchantRestaurantProfileActivity.class)));
        main.addView(divider());main.addView(actionRow("Operasional","Jam buka dan persiapan pesanan",()->open(MerchantOperationsActivity.class)));
        main.addView(divider());main.addView(actionRow("Tema aplikasi",MerchantAppSettings.themeLabel(this),()->MerchantAppSettings.showThemePicker(this)));
        root.addView(main);
        addSection(root,"Keamanan",12);
        LinearLayout security=settingCard();
        if (!isStaff()) security.addView(actionRow("Akses akun","Username, kata sandi, dan PIN",()->PremiumDialogs.builder(this)
            .setTitle("Akses akun").setItems(new String[]{"Ubah username","Ubah kata sandi","Ubah PIN"},(d,w)->{
                if(w==0)showChangeUsername();else if(w==1)showChangePassword();else showChangePin();
            }).setNegativeButton("Batal",null).show()));
        security.addView(divider());security.addView(actionRow("Perangkat & sesi","Kelola perangkat yang masuk",()->open(MerchantDeviceSessionsActivity.class)));
        if (!isStaff()) { security.addView(divider());security.addView(actionRow("Privasi & data","Kebijakan dan penghapusan akun",()->PremiumDialogs.builder(this)
            .setTitle("Privasi & data").setItems(new String[]{"Kebijakan & pengelolaan data","Hapus akun permanen"},(d,w)->{
                if(w==0)open(MerchantPrivacyActivity.class);else showDeleteAccount();
            }).setNegativeButton("Batal",null).show())); }
        root.addView(security);
        addSection(root,"Bantuan & aplikasi",12);
        LinearLayout tools=settingCard();
        tools.addView(actionRow("Notifikasi","Riwayat pemberitahuan",()->open(MerchantNotificationCenterActivity.class)));
        tools.addView(divider());tools.addView(actionRow("Diagnostik","Periksa koneksi dan notifikasi",()->open(MerchantDiagnosticsActivity.class)));
        tools.addView(divider());tools.addView(actionRow("Pembaruan aplikasi","Versi "+AppUpdateClient.installedVersionName(this),()->PremiumDialogs.builder(this)
            .setTitle("Pembaruan").setItems(new String[]{"Cek pembaruan tampilan","Informasi versi"},(d,w)->{
                if(w==0)MerchantResourceUpdater.checkAsync(this,true,(updated,message)->{
                    if(isFinishing()||isDestroyed())return;
                    if(message!=null&&!message.isEmpty())toast(message);if(updated)recreate();
                });else alert("Versi aplikasi", "Aplikasi v"+AppUpdateClient.installedVersionName(this)+" • resource v"+MerchantResourceUpdater.installedVersion(this)+"\nPerbarui aplikasi melalui Google Play atau distribusi resmi Transiva.");
            }).setNegativeButton("Tutup",null).show()));root.addView(tools);
        Button accounts = outlineBtn("Ganti atau tambah akun");
        accounts.setOnClickListener(v -> MerchantAccounts.show(this, sessionManager));
        root.addView(accounts);
        Button logout=outlineBtn("Keluar dari akun");logout.setTextColor(Color.parseColor("#DC2626"));
        logout.setOnClickListener(v->confirmLogout());root.addView(logout);
    }

    private void loadBarberBio() {
        if (loadingBarberBio || savingBarberBio) return;
        loadingBarberBio = true;
        if (MerchantNetworkExecutor.executeRead(this, "barber-bio", () -> {
            try {
                JSONObject result = new JSONObject(get(BARBER_PROFILE_URL));
                runOnUiThread(() -> {
                    loadingBarberBio = false;
                    if (!activeBarberScreen()) return;
                    if (result.optBoolean("success")) editBarberBio(result.optString("bio", ""));
                    else toast(result.optString("message", "Bio belum dapat dimuat."));
                });
            } catch (Exception unavailable) {
                runOnUiThread(() -> {
                    loadingBarberBio = false;
                    if (activeBarberScreen()) toast("Bio belum dapat dimuat. Coba lagi.");
                });
            }
        }) == null) {
            loadingBarberBio = false;
            toast("Sistem sedang sibuk. Coba lagi.");
        }
    }

    private void editBarberBio(String previous) {
        LinearLayout content = new LinearLayout(this);
        content.setPadding(dp(20), dp(4), dp(20), 0);
        EditText bio = input("Contoh: Pangkas pria, hair styling dan perawatan rambut",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                        | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        bio.setSingleLine(false);
        bio.setMinLines(3);
        bio.setMaxLines(5);
        bio.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(240)});
        bio.setText(previous);
        bio.setSelection(bio.length());
        content.addView(bio, new LinearLayout.LayoutParams(-1, -2));
        AlertDialog dialog = PremiumDialogs.builder(this).setTitle("Bio Barbershop")
                .setMessage("Tampil di kartu marka lokasi. Maksimal 240 karakter.")
                .setView(content).setNegativeButton("Batal", null)
                .setPositiveButton("Simpan", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> saveBarberBio(dialog, bio.getText().toString().trim())));
        dialog.show();
    }

    private void saveBarberBio(AlertDialog dialog, String text) {
        if (savingBarberBio) return;
        Button save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        savingBarberBio = true;
        save.setEnabled(false);
        if (!MerchantNetworkExecutor.executeWrite("barber-bio", () -> {
            boolean success = false;
            String message = "Bio belum dapat disimpan. Coba lagi.";
            try {
                JSONObject result = new JSONObject(postJson(BARBER_PROFILE_URL, new JSONObject().put("bio", text)));
                success = result.optBoolean("success");
                if (!success) message = result.optString("message", message);
            } catch (Exception unavailable) { }
            boolean saved = success;
            String feedback = message;
            runOnUiThread(() -> {
                savingBarberBio = false;
                if (!activeBarberScreen()) return;
                save.setEnabled(true);
                if (saved) dialog.dismiss();
                toast(saved ? "Bio Barbershop tersimpan." : feedback);
            });
        })) {
            savingBarberBio = false;
            save.setEnabled(true);
            toast("Sistem sedang sibuk. Coba lagi.");
        }
    }

    private boolean activeBarberScreen() {
        return !isFinishing() && !isDestroyed() && screenToken().equals(sessionManager.getToken());
    }

    private void addSection(LinearLayout root, String text, int topMargin) {
        TextView section = tv(text, 13, NAVY, true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(topMargin), 0, dp(8));
        root.addView(section, lp);
    }

    private View divider() {
        View line = new View(this);
        line.setBackgroundColor(Color.parseColor("#E9EEF5"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(1));
        lp.setMargins(0, dp(5), 0, dp(5));
        line.setLayoutParams(lp);
        return line;
    }

    private LinearLayout actionRow(String title, String subtitle, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(5), 0, dp(5));
        row.setMinimumHeight(dp(48));

        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(tv(title, 14, NAVY, true));
        labels.addView(tv(subtitle, 11, MUTED, false));
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(tv("›", 24, BLUE, true));
        row.setOnClickListener(v -> action.run());
        return row;
    }

    private LinearLayout toggleRow(String title, String subtitle, boolean checked,
                                   CompoundButton.OnCheckedChangeListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(5), 0, dp(5));
        row.setMinimumHeight(dp(48));
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(tv(title, 14, NAVY, true));
        labels.addView(tv(subtitle, 11, MUTED, false));
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));
        Switch toggle = new Switch(this);
        toggle.setChecked(checked);
        toggle.setOnCheckedChangeListener(listener);
        row.addView(toggle);
        return row;
    }

    private LinearLayout settingCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(8), dp(12), dp(8));
        card.setBackground(round(Color.WHITE, dp(16)));
        card.setElevation(0);
        return card;
    }

    private EditText secureInput(String hint, int inputType) {
        EditText e = input(hint, inputType);
        return e;
    }

    private LinearLayout dialogForm(EditText... fields) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(20);
        box.setPadding(p, dp(4), p, 0);
        for (EditText field : fields) box.addView(field);
        return box;
    }

    private void showChangeUsername() {
        EditText username = secureInput("Username baru", InputType.TYPE_CLASS_TEXT);
        username.setText(sessionManager == null ? "" : sessionManager.getUsername());
        username.setSelection(username.getText().length());
        EditText currentPassword = secureInput("Password saat ini",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);

        AlertDialog dialog = PremiumDialogs.builder(this)
                .setTitle("Ubah Username")
                .setMessage("Username 3–32 karakter: huruf kecil, angka, titik, _ atau -.")
                .setView(dialogForm(username, currentPassword))
                .setNegativeButton("Batal", null)
                .setPositiveButton("Simpan", null)
                .create();
        dialog.setOnShowListener(x -> {
            PremiumDialogs.applyPremiumStyle(dialog);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String newUsername = username.getText().toString().trim().toLowerCase();
            String current = currentPassword.getText().toString();
            if (!MerchantSecurityRules.isUsernameValid(newUsername)) { username.setError("Username tidak valid"); return; }
            if (current.isEmpty()) { currentPassword.setError("Wajib diisi"); return; }
            submitCredentials(dialog, newUsername, "", "", current, "");
        });
        });
        dialog.show();
    }

    private void showChangePassword() {
        EditText current = secureInput("Password saat ini",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        EditText next = secureInput("Password baru (min. 8 karakter)",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        EditText confirm = secureInput("Ulangi password baru",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        EditText securityPin = secureInput("PIN keamanan 6 angka",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);

        AlertDialog dialog = PremiumDialogs.builder(this)
                .setTitle("Ubah Password")
                .setMessage("Masukkan password saat ini dan PIN keamanan. Password baru minimal 8 karakter dan harus mengandung huruf serta angka.")
                .setView(dialogForm(current, next, confirm, securityPin))
                .setNegativeButton("Batal", null)
                .setPositiveButton("Simpan", null)
                .create();
        dialog.setOnShowListener(x -> {
            PremiumDialogs.applyPremiumStyle(dialog);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String oldPass = current.getText().toString();
            String newPass = next.getText().toString();
            String conf = confirm.getText().toString();
            if (oldPass.isEmpty()) { current.setError("Wajib diisi"); return; }
            if (newPass.length() < 8 || !newPass.matches(".*[A-Za-z].*") || !newPass.matches(".*\\d.*")) {
                next.setError("Minimal 8 karakter, berisi huruf dan angka"); return;
            }
            if (!newPass.equals(conf)) { confirm.setError("Konfirmasi tidak sama"); return; }
            if (newPass.equals(oldPass)) { next.setError("Harus berbeda dari password lama"); return; }
            String pin = securityPin.getText().toString().trim();
            if (!MerchantSecurityRules.isPinValid(pin)) { securityPin.setError("PIN harus tepat 6 angka"); return; }
            submitCredentials(dialog, "", newPass, conf, oldPass, pin);
        });
        });
        dialog.show();
    }

    private void showDeleteAccount() {
        EditText pass = secureInput("Password akun", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        AlertDialog dialog = PremiumDialogs.builder(this)
                .setTitle("Hapus akun permanen?")
                .setMessage("Akses akun dan data operasional toko akan dihapus. Catatan transaksi yang diperlukan untuk rekonsiliasi dan sengketa tetap disimpan sesuai kebijakan privasi. Selesaikan pesanan aktif dan saldo lebih dahulu. Tindakan ini tidak dapat dibatalkan.")
                .setView(dialogForm(pass))
                .setNegativeButton("Batal", null)
                .setPositiveButton("Hapus Permanen", null)
                .create();
        dialog.setOnShowListener(x -> {
            PremiumDialogs.applyPremiumStyle(dialog);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String password = pass.getText().toString();
            if (password.isEmpty()) { pass.setError("Masukkan password"); return; }
            Button b = dialog.getButton(AlertDialog.BUTTON_POSITIVE); b.setEnabled(false); b.setText("Menghapus...");
            MerchantNetworkExecutor.executeWrite("merchant-delete-account", () -> {
                try {
                    JSONObject body = new JSONObject(); body.put("password", password);
                    JSONObject r = new JSONObject(postJson(DELETE_ACCOUNT_URL, body));
                    runOnUiThread(() -> {
                        b.setEnabled(true); b.setText("Hapus Permanen");
                        if (r.optBoolean("success")) { dialog.dismiss(); PremiumDialogs.builder(this).setTitle("Akun dihapus").setMessage(r.optString("message")).setCancelable(false).setPositiveButton("Selesai", (d,w) -> logout()).show(); }
                        else alert("Gagal menghapus akun", r.optString("message", "Penghapusan akun gagal."));
                    });
                } catch (Exception e) { runOnUiThread(() -> { b.setEnabled(true); b.setText("Hapus Permanen"); alert("Koneksi gagal", "Tidak dapat terhubung ke server."); }); }
            });
        });
        });
        dialog.show();
    }

    private void showChangePin() {
        EditText oldPin = secureInput("PIN lama", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        EditText newPin = secureInput("PIN baru (6 angka)", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        EditText confirmPin = secureInput("Ulangi PIN baru", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);

        AlertDialog dialog = PremiumDialogs.builder(this)
                .setTitle("Ubah PIN")
                .setMessage("Masukkan PIN lama untuk verifikasi. Setelah 5 kali salah, perubahan PIN dikunci sementara.")
                .setView(dialogForm(oldPin, newPin, confirmPin))
                .setNegativeButton("Batal", null)
                .setPositiveButton("Simpan", null)
                .create();
        dialog.setOnShowListener(x -> {
            PremiumDialogs.applyPremiumStyle(dialog);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String oldValue = oldPin.getText().toString().trim();
            String newValue = newPin.getText().toString().trim();
            String confValue = confirmPin.getText().toString().trim();
            if (!oldValue.matches("^\\d{6}$")) { oldPin.setError("PIN harus 6 angka"); return; }
            if (!newValue.matches("^\\d{6}$")) { newPin.setError("PIN harus 6 angka"); return; }
            if (oldValue.equals(newValue)) { newPin.setError("PIN baru harus berbeda"); return; }
            if (!newValue.equals(confValue)) { confirmPin.setError("Konfirmasi tidak sama"); return; }
            submitPin(dialog, oldValue, newValue, confValue);
        });
        });
        dialog.show();
    }

    private void submitPin(AlertDialog dialog, String oldPin, String newPin, String confirmPin) {
        Button save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        save.setEnabled(false);
        save.setText("Menyimpan...");
        MerchantNetworkExecutor.executeWrite("merchant-settings-save", () -> {
            try {
                JSONObject body = new JSONObject();
                body.put("old_pin", oldPin);
                body.put("new_pin", newPin);
                body.put("confirm_pin", confirmPin);
                JSONObject result = new JSONObject(postJson(CHANGE_PIN_URL, body));
                runOnUiThread(() -> {
                    save.setEnabled(true); save.setText("Simpan");
                    if (result.optBoolean("success")) { dialog.dismiss(); alert("Berhasil", result.optString("message", "PIN berhasil diubah.")); }
                    else alert("Tidak dapat mengubah PIN", result.optString("message", "Perubahan PIN gagal."));
                });
            } catch (Exception e) {
                runOnUiThread(() -> { save.setEnabled(true); save.setText("Simpan"); alert("Koneksi gagal", "Tidak dapat terhubung ke server. Coba kembali."); });
            }
        });
    }

    private void submitCredentials(AlertDialog dialog, String username, String newPassword,
                                   String confirmPassword, String currentPassword, String securityPin) {
        Button save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        save.setEnabled(false);
        save.setText("Menyimpan...");
        MerchantNetworkExecutor.executeWrite("merchant-pin-or-security-save", () -> {
            try {
                JSONObject body = new JSONObject();
                body.put("current_password", currentPassword);
                if (!username.isEmpty()) body.put("new_username", username);
                if (!newPassword.isEmpty()) {
                    body.put("new_password", newPassword);
                    body.put("confirm_password", confirmPassword);
                    body.put("security_pin", securityPin);
                }
                JSONObject result = new JSONObject(postJson(CHANGE_CREDENTIALS_URL, body));
                runOnUiThread(() -> {
                    save.setEnabled(true); save.setText("Simpan");
                    if (result.optBoolean("success")) {
                        dialog.dismiss();
                        PremiumDialogs.builder(this)
                                .setTitle("Berhasil")
                                .setMessage(result.optString("message", "Data login berhasil diubah. Silakan login kembali."))
                                .setCancelable(false)
                                .setPositiveButton("Login Ulang", (d, w) -> logout())
                                .show();
                    } else {
                        alert("Perubahan ditolak", result.optString("message", "Data login tidak dapat diubah."));
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> { save.setEnabled(true); save.setText("Simpan"); alert("Koneksi gagal", "Tidak dapat terhubung ke server. Coba kembali."); });
            }
        });
    }

    private void confirmLogout() {
        PremiumDialogs.builder(this)
                .setTitle("Keluar dari akun?")
                .setMessage("Anda perlu login kembali untuk menggunakan Transiva Merchant.")
                .setNegativeButton("Batal", null)
                .setPositiveButton("Keluar", (d, w) -> logout())
                .show();
    }
}
