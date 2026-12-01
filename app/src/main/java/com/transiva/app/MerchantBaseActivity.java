package com.transiva.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Animatable;
import android.content.res.AssetFileDescriptor;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.provider.OpenableColumns;
import androidx.exifinterface.media.ExifInterface;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.widget.TextViewCompat;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.URL;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLException;
import java.net.URLEncoder;
import java.text.NumberFormat;
import java.util.Locale;

public class MerchantBaseActivity extends Activity {
    protected static final String BASE = "https://transiva.my.id/server/";
    protected SessionManager sessionManager;
    static final String EXTRA_BRANCH = "transiva_selected_branch";
    private String branchId;
    private String screenToken = "";

    final String screenToken() { return screenToken; }

    protected final boolean staffRole(String role) {
        return isStaff() && role.equals(sessionManager.merchantStaffRole());
    }

    protected final void showAccountActions() {
        new AlertDialog.Builder(this).setTitle(username())
                .setItems(new String[]{"Ganti atau tambah akun", "Keluar akun"}, (d, i) -> {
                    if (i == 0) MerchantAccounts.show(this, sessionManager);
                    else new AlertDialog.Builder(this).setTitle("Keluar dari akun?")
                            .setNegativeButton("Batal", null).setPositiveButton("Keluar", (a, b) -> logout()).show();
                }).setNegativeButton("Tutup", null).show();
    }

    final String branchId() { return branchId == null ? "" : branchId; }

    @Override public void startActivity(Intent intent) {
        if (intent.getComponent() != null && getPackageName().equals(intent.getComponent().getPackageName())
                && !intent.hasExtra(EXTRA_BRANCH)) {
            intent.putExtra(EXTRA_BRANCH, branchId());
        }
        super.startActivity(intent);
    }

    protected final int BLUE = Color.parseColor("#0B78FF");
    protected final int CYAN = Color.parseColor("#14C8FF");
    protected final int SOFT_BLUE = Color.parseColor("#EAF4FF");
    protected int NAVY = Color.parseColor("#0A1A2E");
    protected int TEXT = Color.parseColor("#172033");
    protected int MUTED = Color.parseColor("#667085");
    protected int BG = Color.parseColor("#F4F8FE");

    @Override protected void onCreate(Bundle b){
        setTheme(MerchantAppSettings.isDarkMode(this) ? android.R.style.Theme_Material_NoActionBar
                : android.R.style.Theme_Material_Light_NoActionBar);
        super.onCreate(b);
        if (MerchantAppSettings.isDarkMode(this)) {
            NAVY = MerchantAppSettings.DARK_TEXT; TEXT = MerchantAppSettings.DARK_TEXT;
            MUTED = MerchantAppSettings.DARK_MUTED; BG = MerchantAppSettings.DARK_PAGE;
        }
        MerchantWindowInsets.enable(getWindow(), !MerchantAppSettings.isDarkMode(this));
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        sessionManager = new SessionManager(this);
        screenToken = sessionManager.getToken();
        branchId = getIntent().getStringExtra(EXTRA_BRANCH);
        if (branchId == null) branchId = sessionManager.get("selected_merchant_branch");
        if (isStaff()) branchId = sessionManager.getRestaurantId();
        if (!branchId.matches("[1-9][0-9]{0,9}")) branchId = "";

    }

    protected final boolean isStaff() { return sessionManager.isMerchantStaff(); }

    final boolean isBranchChange(Intent intent) {
        String requested = intent == null ? null : intent.getStringExtra(EXTRA_BRANCH);
        return !isStaff() && requested != null && !requested.equals(branchId());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (isBranchChange(intent)) {
            setIntent(intent);
            recreate();
        }
    }

    @Override protected void onResume(){
        super.onResume();
        if (!screenToken.equals(sessionManager.getToken())) { finish(); return; }
        MerchantAppSettings.apply(this);
        RootSecurityGuard.protect(this);
        SessionValidationClient.validate(this);
    }

    @Override protected void onDestroy(){
        // P2: only GET/read work is lifecycle-cancellable. Submitted writes are never cancelled.
        MerchantNetworkExecutor.cancelReads(this);
        super.onDestroy();
    }

    protected String username(){
        try { String v = sessionManager.getUsername(); if(v != null && !v.trim().isEmpty()) return v.trim(); } catch(Exception ignored){}
        return getSharedPreferences("transiva_fcm", MODE_PRIVATE).getString("username", "");
    }

    protected int userId(){
        try {
            Method m = sessionManager.getClass().getMethod("getUserId");
            Object v = m.invoke(sessionManager);
            if(v instanceof Integer && (Integer)v > 0) return (Integer)v;
            if(v instanceof String && Integer.parseInt((String)v) > 0) return Integer.parseInt((String)v);
        } catch(Exception ignored){}
        try {
            Method m = sessionManager.getClass().getMethod("getId");
            Object v = m.invoke(sessionManager);
            if(v instanceof Integer && (Integer)v > 0) return (Integer)v;
            if(v instanceof String && Integer.parseInt((String)v) > 0) return Integer.parseInt((String)v);
        } catch(Exception ignored){}
        int id = getSharedPreferences("transiva_fcm", MODE_PRIVATE).getInt("user_id", 0);
        if(id > 0) return id;
        return getSharedPreferences("transiva", MODE_PRIVATE).getInt("user_id", 0);
    }

    protected View page(LinearLayout root){
        return page(root, null);
    }

    /** Edit screens can reserve the bottom area for the current form action. */
    protected View page(LinearLayout root, View actionBar){
        root.setOrientation(LinearLayout.VERTICAL);
        int side = Math.max(12, (screenWidthDp() - 840) / 2);
        root.setPadding(dp(side), dp(10), dp(side), dp(14));
        root.setBackgroundColor(BG);

        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackgroundColor(BG);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.addView(root, new ScrollView.LayoutParams(-1, -2));
        shell.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        MerchantResponsiveUi.onSafeSizeChanged(scroll, (width, height) -> {
            if (width == 0) return;
            int gutter = Math.max(dp(12), (width - dp(840)) / 2);
            if (root.getPaddingLeft() != gutter) {
                root.setPadding(gutter, root.getPaddingTop(), gutter, root.getPaddingBottom());
            }
        });

        View bottom = actionBar == null
                ? MerchantBottomNavigation.build(this, MerchantBottomNavigation.resolve(this)) : actionBar;
        if (actionBar == null) bottom.setMinimumHeight(dp(bottomNavHeightDp()));
        shell.addView(bottom, new LinearLayout.LayoutParams(-1, -2));
        ViewCompat.setOnApplyWindowInsetsListener(shell, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            boolean keyboard = insets.isVisible(WindowInsetsCompat.Type.ime());
            bottom.setVisibility(keyboard && actionBar==null ? View.GONE : View.VISIBLE);
            v.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            return insets;
        });
        MerchantWindowInsets.requestWhenAttached(shell);
        return shell;
    }

    protected TextView title(String text){
        TextView v = tv(text, 21, NAVY, true);
        v.setPadding(dp(2), dp(2), dp(2), dp(4));
        v.setLetterSpacing(-0.015f);
        return v;
    }

    protected TextView sub(String text){
        TextView v = tv(text, 13, MUTED, false);
        v.setPadding(dp(2), 0, dp(2), dp(8));
        return v;
    }

    protected TextView tv(String text, int sp, int color, boolean bold){
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(sp);
        if(MerchantAppSettings.isDarkMode(this) && Color.alpha(color)>180){
            if(Color.red(color)<105 && Color.green(color)<125 && Color.blue(color)<155) color=MerchantAppSettings.DARK_TEXT;
        }
        v.setTextColor(color);
        v.setIncludeFontPadding(true);
        if(bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }

    protected TextView card(String text){
        TextView v = tv(text, 14, TEXT, false);
        v.setPadding(dp(12), dp(10), dp(12), dp(10));
        v.setBackground(stroke(Color.WHITE, Color.parseColor("#E3ECF7"), dp(14)));
        v.setLineSpacing(dp(2), 1f);
        v.setElevation(dp(1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, 0, 0, dp(8));
        v.setLayoutParams(lp);
        return v;
    }

    protected Button btn(String text){
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(14);
        b.setMinHeight(dp(48)); b.setMinimumHeight(dp(48));
        b.setMinWidth(0); b.setMinimumWidth(0);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(Color.WHITE);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{BLUE, Color.parseColor("#279DFF")});
        bg.setCornerRadius(dp(16));
        b.setBackground(bg);
        b.setElevation(0);
        b.setPadding(dp(10), dp(9), dp(10), dp(9));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(3), 0, dp(5));
        b.setLayoutParams(lp);
        return b;
    }

    protected Button outlineBtn(String text){
        Button b = btn(text);
        b.setTextColor(BLUE);
        b.setBackground(stroke(Color.WHITE, Color.parseColor("#B9D7FF"), dp(16)));
        b.setElevation(dp(1));
        return b;
    }

    protected EditText input(String hint, int type){
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(type);
        e.setSingleLine((type & android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE) == 0);
        e.setMinLines(1);
        e.setTextSize(14);
        e.setTextColor(TEXT);
        e.setHintTextColor(Color.parseColor("#98A2B3"));
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        e.setMinHeight(dp(48));
        e.setBackground(stroke(Color.WHITE, Color.parseColor("#D8E4F2"), dp(15)));
        e.setElevation(dp(1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(3), 0, dp(8));
        e.setLayoutParams(lp);
        return e;
    }

    protected TextView label(String s){
        TextView v = tv(s, 13, NAVY, true);
        v.setPadding(dp(4), dp(4), dp(4), 0);
        return v;
    }

    protected LinearLayout row(){
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER);
        r.setPadding(0, 0, 0, dp(4));
        return r;
    }

    protected GradientDrawable round(int color, int radius){
        GradientDrawable g = new GradientDrawable();
        if (MerchantAppSettings.isDarkMode(this) && Color.alpha(color) > 180
                && Color.red(color) >= 218 && Color.green(color) >= 226 && Color.blue(color) >= 232)
            color = MerchantAppSettings.DARK_CARD;
        g.setColor(color);
        g.setCornerRadius(radius);
        return g;
    }
    protected GradientDrawable stroke(int color, int stroke, int radius){
        GradientDrawable g = round(color, radius);
        if (MerchantAppSettings.isDarkMode(this) && Color.red(stroke) >= 175
                && Color.green(stroke) >= 185 && Color.blue(stroke) >= 195)
            stroke = MerchantAppSettings.DARK_BORDER;
        g.setStroke(dp(1), stroke);
        return g;
    }

    protected int screenWidthDp(){ return getResources().getConfiguration().screenWidthDp; }
    protected int screenHeightDp(){ return getResources().getConfiguration().screenHeightDp; }
    protected boolean compactScreen(){ return screenWidthDp() > 0 && screenWidthDp() < 380; }
    protected int bottomNavHeightDp(){
        float fs = getResources().getConfiguration().fontScale;
        // Keep labels readable at large font scales without shrinking their text.
        return 60 + Math.round(16 * Math.max(0f, fs - 1f));
    }
    protected boolean stackControls(){
        return screenWidthDp() < 360 || getResources().getConfiguration().fontScale > 1.2f;
    }
    protected LinearLayout.LayoutParams actionLp(){
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(stackControls() ? -1 : 0, -2, stackControls() ? 0 : 1);
        lp.setMargins(dp(2), dp(2), dp(2), dp(2)); return lp;
    }
    protected LinearLayout actionRow(){
        LinearLayout r = row(); if(stackControls()) r.setOrientation(LinearLayout.VERTICAL); return r;
    }
    protected int dp(int v){ return (int)(v * getResources().getDisplayMetrics().density + .5f); }
    protected String enc(String v){ try{return URLEncoder.encode(v == null ? "" : v, "UTF-8");}catch(Exception e){return "";} }
    protected String rupiah(long v){ return "Rp " + NumberFormat.getNumberInstance(new Locale("id","ID")).format(v); }
    protected String s(JSONObject o, String... keys){
        if(o == null) return "";
        for(String k: keys){ String v = o.optString(k, ""); if(v != null && !v.trim().isEmpty() && !"null".equalsIgnoreCase(v)) return v; }
        return "";
    }

    protected void toast(String msg){ Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); }
    protected void alert(String title, String msg){ PremiumDialogs.builder(this).setTitle(title).setMessage(msg).setPositiveButton("OK", null).show(); }
    protected void open(Class<?> c){ startActivity(new Intent(this, c)); }
    protected void backMerchant(){ finish(); }

    protected String get(String link) throws Exception { return MerchantHttpClient.get(this, link); }
    protected String postJson(String link, JSONObject payload) throws Exception { return MerchantHttpClient.postJson(this, link, payload); }

    protected static class PreparedImage {
        public final Uri uri; public final String mimeType; public final String fileName;
        public final long originalBytes; public final long finalBytes; public final boolean transformed;
        PreparedImage(Uri uri,String mimeType,String fileName,long originalBytes,long finalBytes,boolean transformed){this.uri=uri;this.mimeType=mimeType;this.fileName=fileName;this.originalBytes=originalBytes;this.finalBytes=finalBytes;this.transformed=transformed;}
    }
    protected PreparedImage prepareAiResizeToWebp(Uri source,String prefix,int maxDimension,long optimizeAboveBytes,long targetBytes)throws Exception{return MerchantImageProcessor.prepare(this,source,prefix,maxDimension,optimizeAboveBytes,targetBytes);}
    protected String postFormPrepared(String link,JSONObject fields,PreparedImage image,String fileField)throws Exception{return MerchantHttpClient.postMultipart(this,link,fields,image==null?null:image.uri,fileField,image==null?"":image.fileName,image==null?"application/octet-stream":image.mimeType);}
    protected String postForm(String link,JSONObject fields,Uri fileUri,String fileField,String fileName)throws Exception{return MerchantHttpClient.postMultipart(this,link,fields,fileUri,fileField,fileName,"image/jpeg");}
    protected void setButtonLoading(Button button,boolean loading,String normalText,String loadingText){MerchantUiHelpers.setButtonLoading(this,button,loading,normalText,loadingText);}
    protected String humanBytes(long bytes){return MerchantUiHelpers.humanBytes(bytes);}
    void handleSessionExpired(){if(isFinishing()||isDestroyed()||!screenToken.equals(sessionManager.getToken()))return;toast("Sesi merchant berakhir. Silakan login ulang.");logout();}

    private boolean logoutPending;
    protected void logout(){
        if(logoutPending||!screenToken.equals(sessionManager.getToken()))return;
        if(sessionManager==null || sessionManager.getToken().isEmpty()){completeLogout();return;}
        logoutPending=true;
        String token=sessionManager.getToken();
        toast("Mengakhiri sesi perangkat ini...");
        MerchantLogout.revoke(this,token,(success)->{
            logoutPending=false;
            if(isFinishing()||isDestroyed()||!token.equals(sessionManager.getToken()))return;
            if(success)completeLogout();
            else PremiumDialogs.builder(this).setTitle("Belum dapat keluar")
                .setMessage("Sesi server belum berhasil dicabut. Periksa koneksi lalu coba kembali.")
                .setNegativeButton("Tutup",null).setPositiveButton("Coba lagi",(d,w)->logout()).show();
        });
    }
    private void completeLogout(){
        try { sessionManager.clearSession(); } catch(Exception ignored){}
        Intent i = new Intent(this, LoginActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(i); finish();
    }
}
