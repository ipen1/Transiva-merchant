package com.transiva.app;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.SoundPool;
import android.media.ToneGenerator;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import com.google.zxing.integration.android.IntentIntegrator;
import com.google.zxing.integration.android.IntentResult;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

public final class MerchantPosActivity extends MerchantBaseActivity implements MerchantPosAccess.Grantee {
    private static final int INK=0xff101d34, ACCENT=0xff1751bb, PAGE=0xffedf2f9, LINE=0xffdce5f0;
    private static final int IMPORT=718, EXPORT=719, QR=720, PRODUCT_EDITOR=721, CHECKOUT=722, LIMIT=300000;
    private static final String[] BOOK_LISTS={"products","sales","people","staff","attendance","materials","expenses","payments","surveys","discounts","types"};
    private static final String[][] SECTIONS={{"Kasir","home","sale","history","cash"},{"Produk","products","materials","discounts","types"},
            {"Tim & Pelanggan","staff","attendance","people","surveys"},{"Outlet","report","outlets","qris","plan"}};
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final MerchantPosBasket cart=new MerchantPosBasket();
    private final NumberFormat numbers=NumberFormat.getIntegerInstance(new Locale("id","ID"));
    private FrameLayout shell, overlay;
    private LinearLayout body, content, dock, checkoutHost;
    private ScrollView scroll;
    private JSONArray branches=new JSONArray(), catalog=new JSONArray();
    private JSONObject book, plan, pending;
    private JSONArray cashierSales;
    private Long cashierBefore;
    private boolean writable;
    private boolean loadingCashierPage;
    private boolean loadingCashierReceipt;
    private String cashierReceiptError="";
    private int retryAttempts;
    private String pendingIssue="";
    private final android.os.Handler recoveryTimer=new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable retrySave=()->{
        if(this.foreground && pending!=null && !this.busy && MerchantConnectivity.isOnline(this)) save();
    };
    private final android.net.ConnectivityManager.NetworkCallback recoveryNetwork=new android.net.ConnectivityManager.NetworkCallback(){
        @Override public void onCapabilitiesChanged(android.net.Network network,android.net.NetworkCapabilities capabilities){
            recoveryTimer.post(()->{
                if(!foreground)return;
                if(capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)){
                    retrySave.run();
                    if(offlineReadyCache&&!hasOfflineQueue())load(true);
                    else syncOffline();
                }else checkOfflineAccess.run();
            });
        }
        @Override public void onLost(android.net.Network network){
            recoveryTimer.postDelayed(checkOfflineAccess,300);
        }
    };
    private boolean recoveryNetworkRegistered;
    private int cashierHistoryLimit=8;
    private Runnable afterSave;
    private MerchantPosPending pendingStore;
    private MerchantPosOfflineJournal offlineJournal;
    private boolean retailAvailable, offlineSyncing, offlineJournalFailed;
    private boolean offlineReadyCache;
    private MerchantPosLease offlineLease;
    private String issuedOfflineLease="";
    private String offlineIssue="";
    private boolean offlineConflict;
    private final Runnable resumeOfflineSync=this::syncOffline;
    private final Runnable checkOfflineAccess=this::checkOfflineAccessNow;
    private void checkOfflineAccessNow(){
        if(!alive()||!foreground||busy||pending!=null||offlineSyncing||MerchantConnectivity.isOnline(this))return;
        if(book!=null&&(!offlineReadyCache||!offlineReady()))load(false);
    }
    private final MerchantSmartScanner.Selection cameraSelection=new MerchantSmartScanner.Selection();
    private String outlet="", screen="home", receipt="", query="", importKind="", exportText="";
    private int revision, historyLimit=50, catalogLimit=50;
    private boolean busy;
    private int lastWorkspaceWidth;
    private View checkoutBar;
    private volatile String grant="";
    private final android.os.Handler grantTimer=new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable expirePin=()->{
        grant="";
        if(book!=null&&!busy&&pending==null&&alive()){
            if(requiresPin(screen))screen="home";
            load(false);
        }
    };
    private String deferredMenu="", deferredSalesKey, deferredSalesName;
    private final Set<String> lockedMenus=new HashSet<>();
    private boolean pinConfigured;
    private JSONObject recentReceipt;
    @Override public String posGrant(){return grant;}
    private MerchantSmartScanner cameraScanner;
    private SoundPool scanSoundPool;
    private int scanBeep;
    private boolean scanBeepReady;
    private ToneGenerator scanTone;
    private String scanMode="";
    private final MerchantPosCamera scanCamera=new MerchantPosCamera();
    private boolean foreground;
    private final StringBuilder externalCode=new StringBuilder();
    private String saleFilter="Semua";
    private boolean csvExpanded;
    private int productCategoryFilter = -1;
    private Intent deferredProduct, deferredCheckout;
    private final MerchantPosPrinters printers=new MerchantPosPrinters(this);
    private String deferredBarcode;
    private EditText scanBarcodeTarget;
    private LinearLayout saleResults;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (sessionManager.getToken().isEmpty()) { finish(); return; }
        if (state!=null) {
            outlet=state.getString("pos_outlet","");
            screen=state.getString("pos_screen","home");receipt=state.getString("pos_receipt","");
            query=state.getString("pos_query","");saleFilter=state.getString("pos_filter","Semua");
            scanMode=state.getString("pos_scan_mode","");
            cameraSelection.front=state.getBoolean("pos_front_camera");
            Bundle savedCart=state.getBundle("pos_cart");
            if (savedCart!=null) for (String id:savedCart.keySet()) cart.change(id,savedCart.getInt(id),qty->true);
            exportText=state.getString("pos_export","");
            importKind=state.getString("pos_import","");
        }
        shell=new FrameLayout(this);
        shell.setBackgroundColor(PAGE);
        setContentView(shell);
        ViewCompat.setOnApplyWindowInsetsListener(shell,(view,insets)->{
            Insets bars=insets.getInsets(WindowInsetsCompat.Type.systemBars()|WindowInsetsCompat.Type.displayCutout());
            Insets ime=insets.getInsets(WindowInsetsCompat.Type.ime());
            view.setPadding(bars.left,bars.top,bars.right,Math.max(bars.bottom,ime.bottom));
            boolean keyboard=insets.isVisible(WindowInsetsCompat.Type.ime());
            if (dock!=null) dock.setVisibility(keyboard?View.GONE:View.VISIBLE);
            if (checkoutBar!=null&&checkoutHost==body) checkoutBar.setVisibility(keyboard?View.GONE:View.VISIBLE);
            return insets;
        });
        MerchantWindowInsets.requestWhenAttached(shell);
        MerchantResponsiveUi.onSafeSizeChanged(shell,(width,height)->{
            if(width>0&&width!=lastWorkspaceWidth){
                lastWorkspaceWidth=width;
                if(alive()&&book!=null)renderKeepingPosition();
            }
        });
        if(state!=null) productCategoryFilter=state.getInt("pos_product_category",-1);
        pendingStore=new MerchantPosPending(this,sessionManager.getUserId(),username(),isStaff());
        offlineJournal=MerchantPosOfflineJournal.open(
                new MerchantPosPending(this,sessionManager.getUserId(),username(),isStaff(),"pos-offline-"));
        try{
            offlineJournal.load();
        }catch(Exception failure){
            offlineJournalFailed=true;
            toast("Antrean offline belum dapat dibaca. Data lokal tetap disimpan.");
        }
        try {
            JSONObject recovery=pendingStore.read();
            if (recovery!=null) {
                outlet=recovery.getString("outlet");
                pending=recovery.getJSONObject("payload");
                cart.restore(recovery.optJSONObject("cart"));
                JSONObject cancellation=pending.optJSONObject("void_sale");
                if(cancellation!=null){receipt=cancellation.optString("id");screen="receipt";}
                else screen="sale";
                save();
                return;
            }
        } catch (Exception error) {
            alert("Kasir","Pemulihan transaksi gagal dibaca. Periksa riwayat penjualan.");
            return;
        }
        load(true);
    }

    private boolean clearPending() {
        try { pendingStore.clear(); }
        catch(IOException failure) {
            alert("Kasir","Penyimpanan perangkat belum bisa diperbarui. Coba lagi.");
            return false;
        }
        pending=null;
        return true;
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("pos_outlet",outlet);
        state.putString("pos_screen",screen);state.putString("pos_receipt",receipt);
        state.putString("pos_query",query);state.putString("pos_filter",saleFilter);
        state.putString("pos_scan_mode",scanMode);
        state.putInt("pos_product_category",productCategoryFilter);
        state.putBoolean("pos_front_camera",cameraSelection.front);
        if (cart.items().size()<=300) {
            Bundle savedCart=new Bundle();
            for (Map.Entry<String,Integer> entry:cart.items().entrySet()) savedCart.putInt(entry.getKey(),entry.getValue());
            state.putBundle("pos_cart",savedCart);
        }
        state.putString("pos_export",exportText);
        state.putString("pos_import",importKind);
        super.onSaveInstanceState(state);
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (shell!=null) shell.post(()->{if (alive()) renderKeepingPosition();});
    }
    @Override protected void onResume(){
        super.onResume();
        if (offlineJournal==null) return;
        foreground=true;
        offlineJournal.screenVisible(true);
        if (offlineJournal.isSyncing()) recoveryTimer.postDelayed(this::refreshAfterBackgroundSync, 300);
        else if (revision != offlineJournal.state().optInt("revision",revision) && !hasOfflineQueue()) load(true);
        if(cameraScanner!=null)cameraScanner.start();
        android.net.ConnectivityManager manager=getSystemService(android.net.ConnectivityManager.class);
        if(manager!=null && !recoveryNetworkRegistered){
            try {manager.registerDefaultNetworkCallback(recoveryNetwork);recoveryNetworkRegistered=true;}
            catch(RuntimeException ignored){}
        }
        recoveryTimer.post(retrySave);
        recoveryTimer.post(resumeOfflineSync);
        scheduleOfflineExpiry();
        recoveryTimer.post(this::checkOfflineAccessNow);
    }
    @Override protected void onPause(){
        foreground=false;
        if (offlineJournal!=null) {
            offlineJournal.screenVisible(false);
            if (hasOfflineQueue()) MerchantPosSyncWorker.schedule(this,sessionManager);
        }
        recoveryTimer.removeCallbacksAndMessages(null);
        if(recoveryNetworkRegistered){
            android.net.ConnectivityManager manager=getSystemService(android.net.ConnectivityManager.class);
            if(manager!=null)manager.unregisterNetworkCallback(recoveryNetwork);
            recoveryNetworkRegistered=false;
        }
        if(cameraScanner!=null)cameraScanner.stop();
        externalCode.setLength(0);
        super.onPause();
    }
    private void refreshAfterBackgroundSync() {
        if (!alive() || !foreground) return;
        if (offlineJournal.isSyncing()) recoveryTimer.postDelayed(this::refreshAfterBackgroundSync, 300);
        else if (hasOfflineQueue()) syncOffline();
        else load(true);
    }

    private void retryAfterFailure(){
        if(!foreground||retryAttempts>=3)return;
        recoveryTimer.removeCallbacks(retrySave);
        recoveryTimer.postDelayed(retrySave,new long[]{3000,10000,30000}[retryAttempts++]);
    }
    @Override protected void onDestroy() {
        if(cameraScanner!=null)cameraScanner.dispose();
        if(scanSoundPool!=null){
            scanSoundPool.release();
            scanSoundPool=null;
        }
        if(scanTone!=null)scanTone.release();
        grantTimer.removeCallbacks(expirePin);printers.close();worker.shutdown();super.onDestroy();
    }
    private boolean alive() { return !isDestroyed() && !isFinishing() && screenToken().equals(sessionManager.getToken()); }

    private void load(boolean refreshOutlets) {
        if (busy || pending!=null || offlineSyncing) return;
        if(!MerchantConnectivity.isOnline(this)&&restoreOffline()){render();return;}
        busy=true;
        render();
        final String chosen=hasOfflineQueue()?offlineJournal.state().optString("outlet"):outlet.isEmpty()?branchId():outlet;
        final JSONArray known=branches;
        worker.execute(()->{
            try {
                JSONArray available=known;
                if (refreshOutlets || available.length()==0)
                    available=checked(get(BASE+"merchant_branches.php")).getJSONArray("branches");
                if (available.length()==0) throw new IOException("Outlet belum tersedia.");
                JSONObject match=find(available,"id",chosen);
                String selected=(match==null?available.getJSONObject(0):match).getString("id");
                JSONObject result=checked(get(endpoint(selected)));
                if (result.optInt("pos_protocol")<4) throw new IOException("Pasang pembaruan server Kasir sebelum melanjutkan.");
                JSONArray updated=available;
                runOnUiThread(()->{
                    if (!alive()) return;
                    branches=updated;
                    lockedMenus.clear();
                    JSONArray menuLocks=result.optJSONArray("locked_menus");
                    if(menuLocks!=null)for(int i=0;i<menuLocks.length();i++)lockedMenus.add(menuLocks.optString(i));
                    pinConfigured=result.optBoolean("pin_configured");
                    if(!result.optBoolean("pin_unlocked",true))grant="";
                    if (!outlet.isEmpty()&&!outlet.equals(selected)) cart.clear();
                    outlet=selected;
                    book=normalize(result.optJSONObject("book"));
                    retailAvailable=result.optInt("pos_protocol")>=3;
                    issuedOfflineLease=result.optString("offline_lease");
                    offlineReadyCache=false;
                    retailView=null;retailError="";
                    setCashierPage(result);
                    writable=result.optBoolean("active");
                    plan=result.optJSONObject("plan");
                    catalog=array(result,"catalog");
                    revision=result.optInt("revision");
                    busy=false;
                    refreshOfflineCache();
                    if(requiresPin(screen)||!writable)screen="home";
                    if(!deferredMenu.isEmpty()){
                        if(!requiresPin(deferredMenu))screen=deferredMenu;
                        deferredMenu="";
                    }
                    render();
                    if(deferredSalesKey!=null){
                        String key=deferredSalesKey,name=deferredSalesName;deferredSalesKey=null;
                        if(!requiresPin("sales"))openSales(key,name);
                    }
                    Intent nextProduct=deferredProduct;deferredProduct=null;
                    if (nextProduct!=null) receiveProduct(nextProduct);
                    Intent nextCheckout=deferredCheckout;deferredCheckout=null;
                    if (nextCheckout!=null) receiveCheckout(nextCheckout);
                    String nextBarcode=deferredBarcode;deferredBarcode=null;
                    if (nextBarcode!=null) scanResult(nextBarcode,true);
                    syncOffline();
                });
            } catch (Exception failure) {
                runOnUiThread(()->{
                    if (!alive()) return;
                    busy=false;
                    if(!(failure instanceof PosPremiumRequired)&&!MerchantConnectivity.isOnline(this)&&restoreOffline()){render();return;}
                    writable=false;
                    book=null;
                    if (failure instanceof PosPremiumRequired) revokeOfflineLease();
                    render();
                    LinearLayout status=card();
                    boolean premiumRequired=failure instanceof PosPremiumRequired;
                    status.addView(text(premiumRequired?"Kasir Premium":"Kasir belum siap",20,INK,true));
                    place(status,text(message(failure,"Kasir belum dapat dimuat."),14,INK,false),8);
                    if(premiumRequired)place(status,text(isStaff()?"Hubungi pemilik outlet untuk mengaktifkan Premium."
                            :"Aktifkan Premium Merchant agar dapat membuka kasir.",13,INK,false),6);
                    if(premiumRequired&&hasOfflineQueue())place(status,text(offlineQueue().length()
                            +" transaksi tunai tersimpan. Sinkronisasi dilanjutkan setelah Premium aktif.",13,INK,false),6);
                    place(status,action("Periksa kembali",R.drawable.ic_merchant_refresh,()->load(true),true),10);
                    place(content,status,4);
                });
            }
        });
    }
    private String endpoint(String id) { return BASE+"merchant_pos.php?outlet="+Uri.encode(id); }
    private static final class PosPremiumRequired extends IOException {
        PosPremiumRequired(String message){super(message);}
    }

    private JSONObject checked(String raw) throws Exception {
        JSONObject result=new JSONObject(raw);
        if (!result.optBoolean("success")) {
            String message=result.optString("message","Permintaan gagal.");
            if("PREMIUM_REQUIRED".equals(result.optString("code")))throw new PosPremiumRequired(message);
            throw new IOException(message);
        }
        return result;
    }
    private interface Edit { void apply(JSONObject target) throws Exception; }
    private void commit(Edit edit,Runnable success) {
        commit(edit,success,null);
    }
    private void commit(Edit edit,Runnable success,JSONObject sale) {
        if (busy || pending!=null || book==null || !writable || offlineSyncing) return;
        if(sale==null&&!MerchantConnectivity.isOnline(this)){toast("Perubahan data kasir memerlukan internet.");return;}
        try {
            JSONObject payload=new JSONObject().put("revision",revision).put("request",UUID.randomUUID().toString());
            if(sale==null){
                JSONObject next=new JSONObject(book.toString());
                edit.apply(next);
                next.remove("sales");
                for (JSONObject product:rows(array(next,"products"))) {
                    JSONObject original=find(array(book,"products"),"id",product.optString("id"));
                    if (original!=null&&!original.optString("photo").isEmpty()
                            &&original.optString("photo").equals(product.optString("photo")))product.remove("photo");
                }
                payload.put("book",next).put("compact",true);
            }else payload.put("sale",sale);
            queueSave(payload,success);
        } catch (Exception error) { alert("Kasir",message(error,"Data belum bisa disimpan.")); }
    }
    private void queueSave(JSONObject payload,Runnable success) throws Exception {
            if (payload.toString().getBytes(StandardCharsets.UTF_8).length>1950000) throw new IllegalArgumentException("Kapasitas data outlet tercapai.");
            JSONObject recovery=new JSONObject().put("outlet",outlet).put("payload",payload)
                    .put("cart",cart.snapshot());
            pendingStore.write(recovery);
            pending=payload;
            afterSave=success;
            retryAttempts=0;
            pendingIssue="";
            save();
    }
    private void save() {
        if (pending==null || busy || !alive()) return;
        recoveryTimer.removeCallbacks(retrySave);
        JSONObject sent=pending;
        String selected=outlet;
        busy=true;
        render();
        worker.execute(()->{
            try {
                JSONObject result=new JSONObject(postJson(endpoint(selected),sent));
                runOnUiThread(()->{
                    if (!alive()) return;
                    busy=false;
                    String code=result.optString("code");
                    if (!result.optBoolean("success")) {
                        String detail=result.optString("message");
                        if ("POS_TEMPORARY".equals(code)||(code.isEmpty()&&detail.contains("belum dapat terhubung"))) {
                            render();retryAfterFailure();return;
                        }
                        if ("SESSION_REVOKED".equals(code)
                                ||"UNAUTHORIZED".equals(code)||"SESSION_EXPIRED".equals(code)
                                ||"INVALID_TOKEN".equals(code)) {
                            render();toast(detail);return;
                        }
                        if("PREMIUM_REQUIRED".equals(code)||code.startsWith("POS_INTEGRITY_")){
                            pendingIssue=detail;
                            if("PREMIUM_REQUIRED".equals(code))revokeOfflineLease();
                            render();
                            return;
                        }
                        if(!clearPending()){render();return;} afterSave=null;
                        toast(result.optString("message","Data ditolak server."));
                        if ("POS_PIN_REQUIRED".equals(code)){grant="";load(true);return;}
                        if ("POS_CONFLICT".equals(code)||"POS_CATALOG_CHANGED".equals(code)||branches.length()==0) {
                            load(true);
                        } else render();
                        return;
                    }
                    recentReceipt=result.optJSONObject("receipt");
                    if(result.has("cashier_sales")) setCashierPage(result);
                    JSONObject authoritative=result.optJSONObject("book");
                    book=authoritative==null?book:normalize(authoritative);
                    revision=result.optInt("revision",revision);
                    if(!clearPending()){render();return;}
                    Runnable done=afterSave;
                    afterSave=null;
                    if (done!=null) done.run();
                    else if(recentReceipt!=null) {
                        cart.clear();
                        receipt=recentReceipt.optString("id");
                        screen="receipt";
                    }
                    if(sent.has("retail")){retailView=null;retailError="";toast(result.optString("message","Data tersimpan."));}
                    if(sent.has("void_sale")||branches.length()==0||result.optBoolean("replayed")||result.optBoolean("reload_catalog")){
                        if(sent.has("void_sale")) toast(result.optString("message","Transaksi dibatalkan."));
                        load(true);return;
                    }
                    refreshOfflineCache();
                    render();
                    toast("Data tersimpan.");
                    syncOffline();
                });
            } catch (Exception failure) {
                runOnUiThread(()->{
                    if (alive()) {
                        busy=false;
                        pendingIssue=message(failure,"Periksa koneksi dan coba lagi.");
                        render();
                        retryAfterFailure();
                    }
                });
            }
        });
    }
    private static JSONObject normalize(JSONObject source) {
        JSONObject result=source==null?new JSONObject():source;
        for (String key:BOOK_LISTS) if (result.optJSONArray(key)==null) put(result,key,new JSONArray());
        if (array(result,"types").length()==0) {
            array(result,"types").put(record("here","Makan di tempat")).put(record("take","Bawa pulang"));
        }
        return result;
    }
    private static void put(JSONObject obj,String key,Object value) {
        try { obj.put(key,value); } catch (org.json.JSONException e) { throw new IllegalArgumentException(e); }
    }
    private static JSONObject record(String id,String name) {
        JSONObject row=new JSONObject(); put(row,"id",id); put(row,"name",name); return row;
    }
    private static JSONArray array(JSONObject obj,String key) {
        JSONArray rows=obj==null?null:obj.optJSONArray(key); return rows==null?new JSONArray():rows;
    }
    private static List<JSONObject> rows(JSONArray list) {
        List<JSONObject> records=new ArrayList<>();
        for (int i=0;i<list.length();i++) if (list.optJSONObject(i)!=null) records.add(list.optJSONObject(i));
        return records;
    }
    private static JSONObject find(JSONArray rows,String key,String value) {
        for (int i=0;i<rows.length();i++) {
            JSONObject row=rows.optJSONObject(i);
            if (row!=null && value.equals(row.optString(key))) return row;
        }
        return null;
    }
    private static String label(JSONObject row,String fallback) { return row==null?fallback:row.optString("name",fallback); }
    private static String message(Exception error,String fallback) {
        return error instanceof IOException || error instanceof IllegalArgumentException
                ? (error.getMessage()==null?fallback:error.getMessage()):fallback;
    }
    private String rup(long value) { return "Rp "+numbers.format(value); }
    private String day(long timestamp) { return format("yyyy-MM-dd",timestamp); }
    private String format(String style,long timestamp) {
        SimpleDateFormat f=new SimpleDateFormat(style,new Locale("id","ID"));
        f.setTimeZone(TimeZone.getTimeZone("Asia/Makassar")); return f.format(new Date(timestamp));
    }
    private String outletName() { return label(find(branches,"id",outlet),"Outlet aktif"); }
    private LinearLayout vertical() { LinearLayout view=new LinearLayout(this);view.setOrientation(LinearLayout.VERTICAL);return view; }
    private LinearLayout horizontal() { LinearLayout view=new LinearLayout(this);view.setGravity(Gravity.CENTER_VERTICAL);return view; }
    private TextView text(String value,int size,int color,boolean bold) {
        TextView t=tv(value,size,color,bold);t.setTextColor(color);t.setIncludeFontPadding(false);return t;
    }
    private void pad(View view,int h,int v) { view.setPadding(dp(h),dp(v),dp(h),dp(v)); }
    private void place(LinearLayout host,View child,int gap) {
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(gap);host.addView(child,lp);
    }
    private void weight(LinearLayout host,View child,int margin) {
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);
        lp.setMarginStart(dp(margin));host.addView(child,lp);
    }
    private LinearLayout card() {
        LinearLayout v=vertical();v.setBackground(stroke(Color.WHITE,LINE,dp(9)));pad(v,11,9);return v;
    }
    private View action(String label,int resource,Runnable click,boolean primary) {
        return action(label,resource,click,primary?ACCENT:Color.WHITE,primary?Color.WHITE:INK,primary?ACCENT:LINE,44);
    }
    private View action(String label,int resource,Runnable click,int bg,int color,int border,int height) {
        LinearLayout row=horizontal();row.setMinimumHeight(dp(height));pad(row,9,4);
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2572a6fc),stroke(bg,border,dp(8)),null));
        if (resource!=0) row.addView(icon(resource,color),new LinearLayout.LayoutParams(dp(19),dp(19)));
        if (!label.isEmpty()) {
            TextView t=text(label,14,color,true);
            if (resource!=0) t.setPadding(dp(8),0,0,0);
            row.addView(t,new LinearLayout.LayoutParams(-1,-2));
        }
        row.setOnClickListener(v->click.run());row.setFocusable(true);
        ViewCompat.setAccessibilityDelegate(row,new androidx.core.view.AccessibilityDelegateCompat(){
            @Override public void onInitializeAccessibilityNodeInfo(View host,androidx.core.view.accessibility.AccessibilityNodeInfoCompat info){
                super.onInitializeAccessibilityNodeInfo(host,info);info.setClassName(Button.class.getName());
            }
        });
        return row;
    }
    private ImageView icon(int resource,int color) {
        ImageView image=new ImageView(this);image.setImageResource(resource);image.setImageTintList(ColorStateList.valueOf(color));
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);return image;
    }
    private int glyph(String key) {
        switch(key) {
            case "home": return R.drawable.ic_merchant_home;
            case "sale": case "plan": return R.drawable.ic_merchant_receipt;
            case "history": case "attendance": return R.drawable.ic_merchant_activity;
            case "cash": case "qris": return R.drawable.ic_merchant_wallet;
            case "products": case "materials": return R.drawable.ic_merchant_package;
            case "discounts": case "types": return R.drawable.ic_merchant_tag;
            case "staff": return R.drawable.ic_merchant_profile;
            case "people": return R.drawable.ic_merchant_followers;
            case "surveys": return R.drawable.ic_merchant_reviews;
            case "report": return R.drawable.ic_merchant_analytics;
            default: return R.drawable.ic_merchant_store;
        }
    }
    private String titleOf(String key) {
        switch(key) {
            case "home":return "Ringkasan"; case "sale":return "Transaksi"; case "history":return "Riwayat transaksi";
            case "cash":return "Rekap kas"; case "products":return "Produk & stok"; case "materials":return "Bahan baku";
            case "discounts":return "Diskon"; case "types":return "Tipe order"; case "staff":return "Pegawai";
            case "attendance":return "Absensi"; case "people":return "Pelanggan"; case "surveys":return "Survei pelanggan";
            case "report":return "Laporan penjualan"; case "outlets":return "Outlet"; case "qris":return "QRIS outlet";
            case "plan":return "Langganan Kasir"; case "supplier":return "Barang masuk";
            case "reorder":return "Daftar belanja ulang"; case "shift":return "Shift kasir"; default:return "Struk";
        }
    }
    private void go(String next) {
        if (busy || pending!=null || book==null || !writable) return;
        if (!MerchantConnectivity.isOnline(this) && !offlineReady()){load(false);return;}
        if (!MerchantConnectivity.isOnline(this) && !("home".equals(next)||"sale".equals(next)||"receipt".equals(next))){
            toast("Menu ini memerlukan internet.");return;
        }
        if (staffRole(MerchantAccounts.CASHIER) && !("home".equals(next)||"sale".equals(next)||"receipt".equals(next)||"shift".equals(next))) return;
        closeDrawer();
        if(retailScreen(next)){retailView=null;retailError="";}
        if(requiresPin(next)){unlock(()->{deferredMenu=next;load(false);});return;}
        screen=next;
        if ("sale".equals(next) && cart.isEmpty()) load(false); else render();
    }
    private int workspaceWidthDp() {
        return lastWorkspaceWidth>0
                ?Math.round(lastWorkspaceWidth/getResources().getDisplayMetrics().density):screenWidthDp();
    }

    private boolean wideWorkspace() {
        return workspaceWidthDp()>=600;
    }

    private void renderKeepingPosition() {
        int position=scroll==null?0:scroll.getScrollY();
        render();
        ScrollView current=scroll;
        current.post(()->{if(current==scroll)current.scrollTo(0,position);});
    }

    private void render() {
        if(cameraScanner!=null){cameraScanner.dispose();cameraScanner=null;}
        shell.removeAllViews();overlay=null;checkoutBar=null;saleResults=null;
        if(!"sale".equals(screen)){scanMode="";cameraSelection.torch=false;}
        body=vertical();
        int available=Math.max(0,shell.getWidth()-shell.getPaddingLeft()-shell.getPaddingRight());
        int max=dp(wideWorkspace()?1280:660);
        FrameLayout.LayoutParams frame=new FrameLayout.LayoutParams(
                Math.min(available>0?available:dp(screenWidthDp()),max),-1,Gravity.CENTER_HORIZONTAL);
        shell.addView(body,frame);
        LinearLayout top=horizontal();
        top.setBackgroundColor(INK);pad(top,12,5);
        int topColor=INK, foreground=Color.WHITE;
        View menu=action("",R.drawable.ic_merchant_menu,this::drawer,topColor,foreground,topColor,44);
        menu.setEnabled(writable && book!=null);menu.setContentDescription("Buka menu");top.addView(menu,new LinearLayout.LayoutParams(dp(44),-2));
        LinearLayout brand=vertical();
        brand.addView(text("Kasir Transiva",18,foreground,true));
        String connection=offlineReadyCache||!MerchantConnectivity.isOnline(this)?"Offline · Tunai":
                hasOfflineQueue()?offlineQueue().length()+" menunggu sinkron":"Merchant Premium";
        place(brand,text(writable?connection:"Merchant Premium",11,0xffc1d6f8,false),2);
        weight(top,brand,9);
        boolean cashier = staffRole(MerchantAccounts.CASHIER);
        top.addView(action(cashier ? "Akun" : "‹  Merchant",0,cashier ? this::posAccountActions : this::exit,
                topColor,Color.WHITE,0xff435779,44));
        body.addView(top);
        scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setClipToPadding(false);
        boolean dual=wideWorkspace()&&"sale".equals(screen)&&book!=null&&!busy&&pending==null;
        boolean shortLandscape=getResources().getConfiguration().screenHeightDp<430 && dual;
        if(dual){
            LinearLayout workspace=horizontal();
            workspace.setGravity(Gravity.TOP);
            workspace.addView(scroll,new LinearLayout.LayoutParams(0,-1,1f));
            checkoutHost=vertical();
            LinearLayout.LayoutParams pane=new LinearLayout.LayoutParams(dp(Math.min(365,Math.max(232,workspaceWidthDp()/3))),-1);
            pane.setMargins(0,dp(10),dp(12),dp(10));
            workspace.addView(checkoutHost,pane);
            body.addView(workspace,new LinearLayout.LayoutParams(-1,0,1));
        }else{
            checkoutHost=body;
            body.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        }
        content=vertical();pad(content,12,10);scroll.addView(content,new ScrollView.LayoutParams(-1,-2));
        if (book!=null && writable) {
            LinearLayout outletCard=horizontal();
            outletCard.setBackground(stroke(Color.WHITE,LINE,dp(9)));pad(outletCard,11,7);
            outletCard.addView(icon(glyph("outlets"),ACCENT),new LinearLayout.LayoutParams(dp(25),dp(25)));
            LinearLayout labels=vertical();
            labels.addView(text(outletName(),16,INK,true));place(labels,text("●  Outlet aktif",12,0xff157155,false),3);
            weight(outletCard,labels,10);
            if (!isStaff()) outletCard.addView(text("⌄",18,INK,true));
            outletCard.setMinimumHeight(dp(52));
            if (!isStaff()) {outletCard.setOnClickListener(v->chooseOutlet());outletCard.setFocusable(true);}
            content.addView(outletCard);
        }
        if (busy || pending!=null) {
            place(content,text(busy?"Memproses data Kasir…":"Status penyimpanan belum pasti",16,INK,true),12);
            if (!busy) {
                if(!pendingIssue.isEmpty())place(content,text(pendingIssue,13,INK,false),6);
                place(content,action("Periksa penyimpanan",0,this::save,true),8);
                place(content,action("Tutup Kasir",0,this::finish,false),6);
            }
        } else if (book!=null && writable) {
            if (!"staff".equals(screen)) place(content,text(titleOf(screen),20,INK,true),10);
            renderScreen();
        }
        if (checkoutBar!=null) checkoutHost.addView(checkoutBar,checkoutLayout());
        dock=horizontal();dock.setBackgroundColor(Color.WHITE);
        String[] tabs=!writable?new String[0]:cashier?new String[]{"home","sale"}:new String[]{"home","sale","history"};
        for (String key:tabs) {
            boolean selected=key.equals(screen);
            LinearLayout tab=vertical();tab.setGravity(Gravity.CENTER_HORIZONTAL);tab.setMinimumHeight(dp(52));
            View marker=new View(this);marker.setBackgroundColor(selected?ACCENT:Color.TRANSPARENT);
            tab.addView(marker,new LinearLayout.LayoutParams(dp(72),dp(2)));
            ImageView glyph=icon(glyph(key),selected?ACCENT:INK);
            LinearLayout.LayoutParams iconLayout=new LinearLayout.LayoutParams(dp(19),dp(19));iconLayout.topMargin=dp(5);tab.addView(glyph,iconLayout);
            place(tab,center(text("history".equals(key)?menuLabelFor(key,"Riwayat"):titleOf(key),12,selected?ACCENT:INK,selected)),3);
            tab.setOnClickListener(v->go(key));tab.setFocusable(true);tab.setSelected(selected);
            weight(dock,tab,0);
        }
        if(tabs.length>0&&!shortLandscape)body.addView(dock);
        ViewCompat.requestApplyInsets(shell);
    }
    private TextView center(TextView text) { text.setGravity(Gravity.CENTER);return text; }
    private void posAccountActions() {
        if (busy || pending!=null) {
            toast("Selesaikan penyimpanan terlebih dahulu.");
        } else if (cart.isEmpty()) {
            showAccountActions();
        } else {
            confirm("Kosongkan keranjang?", "Barang di keranjang akan dihapus sebelum membuka menu akun.",
                    () -> { cart.clear(); render(); showAccountActions(); });
        }
    }

    private void drawer() {
        if(!writable){posAccountActions();return;}
        if (staffRole(MerchantAccounts.CASHIER)) { posAccountActions(); return; }
        if (busy || pending!=null || book==null || overlay!=null) return;
        overlay=new FrameLayout(this);overlay.setBackgroundColor(0xb60c2246);
        overlay.setOnClickListener(v->closeDrawer());shell.addView(overlay,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout panel=vertical();panel.setBackgroundColor(Color.WHITE);panel.setClickable(true);
        int available=shell.getWidth()-shell.getPaddingLeft()-shell.getPaddingRight();
        overlay.addView(panel,new FrameLayout.LayoutParams(Math.min(dp(390),(int)(available*.79f)),-1,Gravity.START));
        LinearLayout heading=horizontal();pad(heading,13,6);
        LinearLayout identity=vertical();identity.addView(text("Kasir Transiva",21,INK,true));place(identity,text(outletName(),14,INK,false),3);
        weight(heading,identity,0);
        View close=action("×",0,this::closeDrawer,Color.WHITE,INK,Color.WHITE,44);
        close.setContentDescription("Tutup menu");heading.addView(close,new LinearLayout.LayoutParams(dp(42),-2));panel.addView(heading);
        ScrollView list=new ScrollView(this);panel.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout links=vertical();pad(links,10,3);list.addView(links);
        for (String[] section:SECTIONS) {
            View separator=new View(this);separator.setBackgroundColor(LINE);links.addView(separator,new LinearLayout.LayoutParams(-1,dp(1)));
            TextView caption=text(section[0].toUpperCase(new Locale("id","ID")),11,0xff52617a,true);pad(caption,6,6);links.addView(caption);
            for (int i=1;i<section.length;i++) {
                String key=section[i];boolean active=screen.equals(key);
                View entry=action(menuLabel(key),glyph(key),()->go(key),active?0xffdceaff:Color.WHITE,active?ACCENT:INK,
                        active?0xffdceaff:Color.WHITE,44);
                entry.setSelected(active);links.addView(entry);
            }
        }
        place(links,action("Akun",glyph("staff"),()->{closeDrawer();posAccountActions();},false),8);
        if(!isStaff()) place(links,action("🔒 Atur kunci menu Kasir",0,()->{closeDrawer();configureLocks();},false),8);
        body.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        close.requestFocus();
    }
    private void closeDrawer() {
        if (overlay==null) return;
        shell.removeView(overlay);overlay=null;body.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    }
    private void chooseOutlet() {
        if (isStaff() || busy || pending!=null || branches.length()==0) return;
        if(hasOfflineQueue()){toast("Selesaikan antrean offline sebelum pindah outlet.");return;}
        List<JSONObject> available=rows(branches);
        String[] names=available.stream().map(item->label(item,"Outlet")).toArray(String[]::new);
        new AlertDialog.Builder(this).setTitle("Pilih outlet").setItems(names,(dialog,index)->{
            String selected=available.get(index).optString("id");
            if (selected.equals(outlet)) return;
            Runnable switchOutlet=()->{cart.clear();grant="";recentReceipt=null;outlet=selected;screen="home";query="";load(false);};
            if (cart.isEmpty()) switchOutlet.run();
            else confirm("Pindah outlet?","Keranjang saat ini akan dikosongkan.",switchOutlet);
        }).show();
    }
    private void confirm(String title,String detail,Runnable run) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(detail).setNegativeButton("Batal",null)
                .setPositiveButton("Lanjut",(d,w)->run.run()).show();
    }
    private void exit() {
        if (busy || pending!=null) { toast("Selesaikan penyimpanan terlebih dahulu.");return; }
        if (cart.isEmpty()) finish(); else confirm("Keluar dari Kasir?","Keranjang saat ini akan dikosongkan.",this::finish);
    }
    @Override public void onBackPressed() {
        if (overlay!=null) closeDrawer();
        else if (busy || pending!=null) toast("Selesaikan penyimpanan terlebih dahulu.");
        else if ("receipt".equals(screen)) go(staffRole(MerchantAccounts.CASHIER)||!MerchantConnectivity.isOnline(this)?"home":"history");
        else if (!"home".equals(screen) && book!=null) go("home");
        else exit();
    }

    private void renderScreen() {
        switch(screen) {
            case "home": home();break;
            case "sale": sale();break;
            case "history": history();break;
            case "receipt": receipt();break;
            case "products": products();break;
            case "cash": cash();break;
            case "supplier": supplierScreen();break;
            case "reorder": reorderScreen();break;
            case "shift": shiftScreen();break;
            case "report": report();break;
            case "attendance": attendance();break;
            case "staff": employees();break;
            case "outlets": outlets();break;
            case "qris": qris();break;
            case "plan": plan();break;
            case "surveys": surveys();break;
            default: entities(screen);
        }
    }
    private List<JSONObject> productsList() {
        List<JSONObject> products=rows(catalog);products.addAll(rows(array(book,"products")));return products;
    }
    private long sum(JSONArray list,String field,String datePrefix) {
        long total=0;
        for (JSONObject item:rows(list))
            if (datePrefix.isEmpty()||day(item.optLong("at")).startsWith(datePrefix)) total+=item.optLong(field);
        return total;
    }
    private JSONArray reportSales() {
        JSONArray sales=new JSONArray();
        for (JSONObject sale:rows(array(book,"sales"))) {
            if(sale.optLong("voidAt")==0) sales.put(sale);
        }
        return sales;
    }
    private long due(JSONObject sale,JSONObject data) {
        if (!"debt".equals(sale.optString("method")) || sale.optLong("voidAt")>0) return 0;
        long amount=sale.optLong("total");
        for (JSONObject payment:rows(array(data,"payments"))) if (sale.optString("id").equals(payment.optString("sale"))) amount-=payment.optLong("amount");
        return Math.max(0,amount);
    }
    private void cashierHome() {
        if(!MerchantConnectivity.isOnline(this)||hasOfflineQueue())offlineActions();
        LinearLayout start=(LinearLayout)action("Mulai Transaksi",glyph("sale"),()->go("sale"),
                ACCENT,Color.WHITE,ACCENT,74);
        GradientDrawable fill=new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xff083688,0xff0963dc,0xff0a6bea});
        fill.setCornerRadius(dp(16));
        start.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33ffffff),fill,null));
        start.setGravity(Gravity.CENTER);
        start.setElevation(dp(2));
        TextView caption=(TextView)start.getChildAt(1);
        caption.setTextSize(19);
        caption.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
        place(content,start,10);
        if(retailAvailable&&MerchantConnectivity.isOnline(this)){
            place(content,action("Shift kasir",glyph("cash"),()->go("shift"),false),6);
            if(!hasOfflineQueue())offlineActions();
        }

        LinearLayout heading=horizontal();
        weight(heading,text("Transaksi saya",17,INK,true),0);
        heading.addView(action("Segarkan",R.drawable.ic_merchant_refresh,()->load(false),
                Color.WHITE,ACCENT,0xffa8c6eb,44),new LinearLayout.LayoutParams(-2,-2));
        place(content,heading,16);

        if(cashierSales==null || cashierSales.length()==0){
            LinearLayout empty=card();
            empty.addView(text(cashierSales==null?"Riwayat transaksi belum tersedia dari server."
                    :"Belum ada transaksi tersimpan.",13,0xff43526a,false));
            place(content,empty,6);
            return;
        }
        for(int i=0;i<Math.min(cashierHistoryLimit,cashierSales.length());i++){
            JSONObject sale=cashierSales.optJSONObject(i);
            if(sale!=null) place(content,cashierSaleRow(sale),6);
        }
        if(cashierSales.length()>cashierHistoryLimit){
            place(content,action("Lihat transaksi lainnya",0,()->{
                cashierHistoryLimit+=8;
                int position=scroll.getScrollY();
                render();
                ScrollView restored=scroll;
                restored.post(()->restored.scrollTo(0,position));
            },false),8);
        }
        if(cashierBefore!=null&&cashierSales.length()<=cashierHistoryLimit)
            place(content,action(loadingCashierPage?"Memuat transaksi…":"Muat transaksi berikutnya",0,
                    this::loadCashierPage,false),8);
    }

    private void setCashierPage(JSONObject response){
        cashierSales=response.optJSONArray("cashier_sales");
        cashierBefore=response.isNull("cashier_before")?null:response.optLong("cashier_before");
        cashierHistoryLimit=8;
    }

    private void loadCashierPage(){
        if(loadingCashierPage||cashierBefore==null)return;
        long before=cashierBefore;
        JSONArray previous=cashierSales;
        int position=scroll.getScrollY();
        String selected=outlet;
        loadingCashierPage=true;
        worker.execute(()->{
            try{
                JSONObject page=checked(get(endpoint(selected)+"&cashier_before="+before));
                runOnUiThread(()->{
                    loadingCashierPage=false;
                    if(!alive()||!outlet.equals(selected)||previous!=cashierSales)return;
                    for(JSONObject sale:rows(array(page,"cashier_sales")))cashierSales.put(sale);
                    cashierBefore=page.isNull("cashier_before")?null:page.optLong("cashier_before");
                    cashierHistoryLimit+=8;
                    if("home".equals(screen)){
                        render();
                        ScrollView restored=scroll;
                        restored.post(()->restored.scrollTo(0,position));
                    }
                });
            }catch(Exception failure){
                runOnUiThread(()->{loadingCashierPage=false;if(alive())toast("Transaksi berikutnya belum bisa dimuat.");});
            }
        });
    }

    private View cashierSaleRow(JSONObject sale) {
        String when=format("dd MMM · HH:mm",sale.optLong("at"));
        String method=paymentName(sale.optString("method"))+(sale.optLong("voidAt")>0?" · Dibatalkan":"");
        String total=rup(sale.optLong("total"));
        LinearLayout row=horizontal();
        pad(row,10,7);
        row.setMinimumHeight(dp(52));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2572a6fc),
                stroke(Color.WHITE,LINE,dp(10)),null));
        ImageView receiptIcon=icon(glyph("sale"),ACCENT);
        receiptIcon.setBackground(round(0xffe7f2ff,dp(8)));
        pad(receiptIcon,7,7);
        row.addView(receiptIcon,new LinearLayout.LayoutParams(dp(34),dp(34)));
        LinearLayout detail=vertical();
        detail.addView(text(method,14,INK,true));
        place(detail,text(when,12,0xff43526a,false),3);
        weight(row,detail,8);
        TextView amount=text(total,14,ACCENT,true);
        amount.setGravity(Gravity.END);
        amount.setMaxWidth(dp(130));
        row.addView(amount);
        row.addView(icon(R.drawable.ic_merchant_chevron,ACCENT),new LinearLayout.LayoutParams(dp(16),dp(16)));
        row.setContentDescription(method+", "+when+", "+total+". Buka struk");
        row.setOnClickListener(v->{cashierReceiptError="";receipt=sale.optString("id");go("receipt");});
        row.setFocusable(true);
        return row;
    }

    private String paymentName(String mode) {
        switch(mode){
            case "cash": return "Tunai";
            case "debt": return "Kasbon";
            case "qris": return "QRIS";
            default: return "Pembayaran";
        }
    }

    private void home() {
        if (staffRole(MerchantAccounts.CASHIER)) {
            cashierHome();
            return;
        }
        offlineActions();
        if(!MerchantConnectivity.isOnline(this)){
            place(content,action("Mulai transaksi tunai",glyph("sale"),()->go("sale"),true),8);
            return;
        }
        String now=day(System.currentTimeMillis());
        JSONArray sales=reportSales();
        boolean hiddenFinance=requiresPin("report");
        LinearLayout hero=vertical();pad(hero,14,11);
        GradientDrawable blue=new GradientDrawable(GradientDrawable.Orientation.BL_TR,new int[]{0xff061d50,0xff063a9d,0xff0873ec});
        blue.setCornerRadius(dp(12));hero.setBackground(blue);
        hero.addView(text("Penjualan hari ini",15,Color.WHITE,true));
        place(hero,text(hiddenFinance?"🔒":rup(sum(sales,"total",now)),32,Color.WHITE,true),4);
        View start=action("Mulai transaksi",glyph("sale"),()->go("sale"),Color.WHITE,ACCENT,Color.WHITE,44);
        ((LinearLayout)start).setGravity(Gravity.CENTER);
        ((LinearLayout)start).getChildAt(1).setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
        place(hero,start,10);
        place(content,hero,12);
        long debt=0, low=0;
        for (JSONObject sale:rows(array(book,"sales"))) debt+=due(sale,book);
        for (JSONObject product:productsList()) if (!product.isNull("stock") && product.optLong("stock")<=5) low++;
        LinearLayout stats=horizontal();
        weight(stats,metric("Penjualan bulan ini",hiddenFinance?"Terkunci":rup(sum(sales,"total",now.substring(0,7))),glyph("cash")),0);
        weight(stats,metric("Kasbon belum lunas",hiddenFinance?"Terkunci":rup(debt),glyph("sale")),7);
        place(content,stats,9);
        LinearLayout stock=(LinearLayout)action("Stok rendah",glyph("products"),()->go("products"),Color.WHITE,INK,LINE,43);
        stock.getChildAt(1).setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        stock.addView(text(low+" produk  ›",13,INK,false));place(content,stock,7);
        place(content,text("Kelola outlet",19,INK,true),13);
        if(retailAvailable&&!isStaff()){
            LinearLayout retail=horizontal();tile(retail,"supplier",0);tile(retail,"reorder",7);place(content,retail,6);
            place(content,action("Buka atau tutup shift",glyph("cash"),()->go("shift"),false),7);
        }
        String[] keys={"products","cash","report","people","staff","outlets"};
        for (int i=0;i<keys.length;i+=2) {
            LinearLayout row=horizontal();
            tile(row,keys[i],0);tile(row,keys[i+1],7);place(content,row,6);
        }
    }
    private void tile(LinearLayout row,String key,int gap) {
        View tile=action(menuLabel(key),glyph(key),()->go(key),Color.WHITE,INK,LINE,44);
        ((ImageView)((LinearLayout)tile).getChildAt(0)).setImageTintList(ColorStateList.valueOf(ACCENT));
        weight(row,tile,gap);
    }
    private View metric(String key,String amount,int glyph) {
        LinearLayout line=horizontal();pad(line,8,8);line.setMinimumHeight(dp(53));
        line.setBackground(stroke(Color.WHITE,LINE,dp(8)));
        if (glyph!=0) line.addView(icon(glyph,ACCENT),new LinearLayout.LayoutParams(dp(19),dp(19)));
        LinearLayout info=vertical();info.addView(text(key,11,INK,false));place(info,text(amount,15,INK,true),3);
        weight(line,info,glyph==0?0:7);return line;
    }
    private void item(LinearLayout target,String title,String subtitle,View control) {
        LinearLayout row=card();row.addView(text(title,15,INK,true));
        if (!subtitle.isEmpty()) place(row,text(subtitle,13,0xff43526a,false),3);
        if (control!=null) place(row,control,7);
        place(target,row,7);
    }
    private JSONObject baseProduct(JSONObject data,String id) {
        JSONObject linked=find(catalog,"id",id);
        return linked!=null?linked:find(array(data,"products"),"id",id);
    }
    private JSONObject product(JSONObject data,String id) {
        JSONObject original=baseProduct(data,MerchantPosUnits.base(id));
        if(original==null)return null;
        String unit=MerchantPosUnits.unit(id);
        if("pcs".equals(unit))return "kg".equals(original.optString("saleMeasure"))?null:original;
        if("kg".equals(unit)&&!"kg".equals(original.optString("saleMeasure")))return null;
        if(!"kg".equals(unit) && (original.optLong("pack".equals(unit)?"packPrice":"casePrice")<=0
                || original.optInt("pack".equals(unit)?"packSize":"caseSize",1)<2))return null;
        try{
            JSONObject copy=new JSONObject();
            for(Iterator<String> fields=original.keys();fields.hasNext();){
                String field=fields.next();
                copy.put(field,original.opt(field));
            }
            copy.put("id",id).put("unit",unit);
            if(!"kg".equals(unit)){
                boolean pack="pack".equals(unit);
                copy.put("name",label(original,"Produk")+" · "+(pack?"Pack":"Dus"));
                copy.put("price",original.optLong(pack?"packPrice":"casePrice"));
                copy.put("factor",original.optInt(pack?"packSize":"caseSize",1));
                copy.put("barcode",original.optString(pack?"packBarcode":"caseBarcode"));
            }
            return copy;
        }catch(org.json.JSONException ignored){return null;}
    }
    private List<JSONObject> saleProducts(){
        List<JSONObject> items=new ArrayList<>();
        for(JSONObject original:productsList()){
            String id=original.optString("id");
            if("kg".equals(original.optString("saleMeasure"))){
                items.add(product(book,MerchantPosUnits.key(id,"kg")));
            }else{
                items.add(original);
                for(String unit:new String[]{"pack","dus"}){
                    JSONObject variant=product(book,MerchantPosUnits.key(id,unit));
                    if(variant!=null)items.add(variant);
                }
            }
        }
        return items;
    }
    private boolean canSell(JSONObject item,int qty) {
        if(item==null||!item.optString("reason").isEmpty()||qty<1||qty>999999)return false;
        if(item.isNull("stock"))return true;
        String key=item.optString("id"), base=MerchantPosUnits.base(key);
        long used=(long)qty*item.optInt("factor",1)+offlineStockUsed(base);
        for(Map.Entry<String,Integer> entry:cart.items().entrySet()){
            if(!key.equals(entry.getKey())&&base.equals(MerchantPosUnits.base(entry.getKey()))){
                JSONObject other=product(book,entry.getKey());
                if(other!=null)used+=(long)entry.getValue()*other.optInt("factor",1);
            }
        }
        return used<=item.optInt("stock");
    }
    private String stock(JSONObject product) {
        if(product.isNull("stock"))return "Stok tidak dilacak";
        long remaining=Math.max(0,product.optLong("stock")-offlineStockUsed(MerchantPosUnits.base(product.optString("id"))));
        if("kg".equals(product.optString("saleMeasure")))return "Stok "+MerchantPosUnits.quantity((int)remaining,"kg");
        return "Stok "+remaining+" pcs";
    }
    private void weigh(String key,boolean scanned){
        JSONObject product=product(book,key);
        if(product==null)return;
        LinearLayout form=formBody();
        EditText amount=field(form,"Berat dalam kg","",InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
        ask(label(product,"Produk timbang"),form,"Tambah",()->{
            int grams=MerchantPosUnits.grams(entered(amount));
            if(!canSell(product,cart.quantity(key)+grams))throw new IllegalArgumentException("Stok timbang tidak mencukupi.");
            add(key,grams,scanned);
        });
    }
    private void add(String id,int delta) {
        add(id,delta,false);
    }
    private void add(String id,int delta,boolean fromScanner) {
        if(offlineSyncing)return;
        if(!writable||(!MerchantConnectivity.isOnline(this)&&!offlineReady())){
            toast("Sambungkan internet untuk memeriksa izin Kasir.");
            return;
        }
        if(!cart.change(id,delta,quantity->canSell(product(book,id),quantity))){
            toast("Stok tidak mencukupi atau menu nonaktif.");
            return;
        }
        if(fromScanner)scanSound();
        if (saleResults==null || checkoutBar==null) {render();return;}
        if(scanMode.isEmpty())fillSale(saleResults);else fillScanned(saleResults);
        int position=checkoutHost.indexOfChild(checkoutBar);
        checkoutHost.removeView(checkoutBar);
        checkoutBar=checkoutPanel();
        checkoutHost.addView(checkoutBar,position,checkoutLayout());
        ViewCompat.requestApplyInsets(shell);
    }
    private void sale() {
        if(!scanMode.isEmpty()){scanSale();return;}
        LinearLayout controls=horizontal();
        EditText search=input("Cari menu atau barcode",InputType.TYPE_CLASS_TEXT);
        search.setSingleLine(true);search.setText(query);weight(controls,search,0);
        View scan=action("Scan",R.drawable.ic_merchant_search,this::scan,Color.WHITE,ACCENT,ACCENT,44);
        LinearLayout.LayoutParams scanParams=new LinearLayout.LayoutParams(-2,-2);scanParams.setMarginStart(dp(7));
        controls.addView(scan,scanParams);place(content,controls,8);
        LinearLayout filters=horizontal();
        LinearLayout results=vertical();saleResults=results;
        place(content,filters,6);content.addView(results);
        showSaleFilters(filters,results);
        search.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence value,int start,int count,int after){}
            public void onTextChanged(CharSequence value,int start,int before,int count){query=value.toString();catalogLimit=50;fillSale(results);}
            public void afterTextChanged(android.text.Editable value){}
        });
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        search.setOnEditorActionListener((view,id,event)->{
            if (id==android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {scanResult(search.getText().toString().trim(),false);return true;}
            return false;
        });
        fillSale(results);
        checkoutBar=checkoutPanel();
    }
    private void showSaleFilters(LinearLayout filters,LinearLayout results) {
        filters.removeAllViews();
        for (String label:new String[]{"Semua","Menu Merchant","Produk Kasir"}) {
            boolean selected=label.equals(saleFilter);
            View button=action(label,0,()->{saleFilter=label;catalogLimit=50;showSaleFilters(filters,results);fillSale(results);},
                    selected?ACCENT:Color.WHITE,selected?Color.WHITE:INK,selected?ACCENT:LINE,44);
            button.setSelected(selected);weight(filters,button,filters.getChildCount()==0?0:5);
        }
    }
    private LinearLayout.LayoutParams checkoutLayout() {
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,checkoutHost==body?-2:-1);
        if(checkoutHost==body)params.setMargins(dp(10),0,dp(10),dp(5));
        return params;
    }

    private View checkoutPanel() {
        LinearLayout panel=card();panel.setElevation(dp(2));
        boolean wide=checkoutHost!=body;
        LinearLayout order=vertical();
        int qty=0;long price=0;
        ArrayList<String> lines=new ArrayList<>();
        for (Map.Entry<String,Integer> entry:cart.items().entrySet()) {
            JSONObject product=product(book,entry.getKey());int amount=entry.getValue();
            if (product==null) continue;
            qty++;
            String unit=MerchantPosUnits.unit(entry.getKey());
            long base=MerchantPosUnits.retailGross(amount,product.optLong("price"),unit,product);
            long net=base-Math.round(base*product.optDouble("posDiscount",0)/100);
            long total=net+Math.round(net*product.optDouble("tax",0)/100);
            price+=total;
            String quantity=MerchantPosUnits.quantity(amount,unit);
            lines.add(label(product,"Produk")+" × "+quantity);
            if(wide){
                LinearLayout row=horizontal();
                weight(row,text(label(product,"Produk")+" · "+quantity,13,INK,true),0);
                row.addView(text(rup(total),13,INK,true));
                place(order,row,10);
            }
        }
        LinearLayout summary=horizontal();pad(summary,3,2);
        summary.setMinimumHeight(dp(36));
        summary.addView(icon(R.drawable.ic_merchant_bag,ACCENT),new LinearLayout.LayoutParams(dp(21),dp(21)));
        weight(summary,text("Keranjang · "+qty+" produk",14,INK,true),7);
        summary.addView(text(rup(price),16,INK,true));
        if(wide){
            panel.addView(text("Keranjang",19,INK,true));
            ScrollView orderScroll=new ScrollView(this);
            orderScroll.addView(order,new ScrollView.LayoutParams(-1,-2));
            panel.addView(orderScroll,new LinearLayout.LayoutParams(-1,0,1));
            if(lines.isEmpty()) place(order,text("Pilih produk atau scan barcode.",13,0xff465a76,false),12);
            divider(panel);
        }
        if (!wide && !lines.isEmpty()) {
            summary.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("Keranjang")
                    .setItems(lines.toArray(new String[0]),null).setPositiveButton("Tutup",null).show());
            summary.setFocusable(true);
        }
        panel.addView(summary);
        View pay=action("Lanjut bayar",0,this::checkout,true);
        LinearLayout button=(LinearLayout)pay;button.setGravity(Gravity.CENTER);
        button.getChildAt(0).setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
        pay.setEnabled(qty>0);pay.setAlpha(qty>0?1f:.48f);place(panel,pay,4);
        return panel;
    }
    private void showMissingProducts(LinearLayout list) {
        for(String id:new ArrayList<>(cart.items().keySet())) {
            if(product(book,id)!=null)continue;
            item(list,"Produk tidak tersedia","ID produk "+id,
                    action("Hapus dari keranjang",0,()->add(id,-cart.quantity(id)),false));
        }
    }
    private void fillSale(LinearLayout results) {
        results.removeAllViews();
        showMissingProducts(results);
        int count=0;
        String filter=query.trim().toLowerCase(Locale.ROOT);
        for (JSONObject row:saleProducts()) {
            String id=row.optString("id");boolean linked=id.startsWith("menu:");
            if (("Menu Merchant".equals(saleFilter)&&!linked)||("Produk Kasir".equals(saleFilter)&&linked)) continue;
            String metadata=(label(row,"")+" "+row.optString("barcode")+" "+row.optString("category")+" "+MerchantPosCategory.label(row)).toLowerCase(Locale.ROOT);
            if (!metadata.contains(filter) || (linked&&(row.optBoolean("requiresTopping")||"Wajib pilih topping".equals(row.optString("reason"))))) continue;
            if (++count>catalogLimit) {
                place(results,action("Tampilkan lebih banyak",0,()->{catalogLimit+=50;fillSale(results);},false),6);break;
            }
            LinearLayout wrapper=card();LinearLayout line=productLine(row,linked,false);
            int qty=cart.quantity(id);
            if (qty>0 || canSell(row,1)) {
                attachQuantity(wrapper,line,row,id,qty);
            } else wrapper.addView(line);
            place(results,wrapper,7);
        }
        if (count==0) place(results,text("Produk belum ditemukan.",13,INK,false),9);
    }
    private void attachQuantity(LinearLayout wrapper,LinearLayout line,JSONObject product,String id,int quantity) {
        LinearLayout controls=horizontal();
        String name=label(product,"produk");
        if("kg".equals(product.optString("unit"))){
            wrapper.addView(line);
            if(quantity>0)place(wrapper,text(MerchantPosUnits.quantity(quantity,"kg")+" di keranjang",13,INK,true),4);
            LinearLayout tools=horizontal();
            if(quantity>0)weight(tools,action("Hapus",0,()->add(id,-quantity),false),0);
            if(canSell(product,quantity+1))weight(tools,action("Tambah berat",0,()->weigh(id,false),true),quantity>0?6:0);
            place(wrapper,tools,4);
            return;
        }
        if(quantity>0){
            controls.addView(quantityButton(false,"Kurangi "+name,()->add(id,-1),true));
            TextView count=text(Integer.toString(quantity),15,INK,true);
            count.setGravity(Gravity.CENTER);
            count.setMinWidth(dp(32));
            pad(count,4,0);
            controls.addView(count,new LinearLayout.LayoutParams(-2,-2));
        }
        controls.addView(quantityButton(true,"Tambah "+name,()->add(id,1),canSell(product,quantity+1)));
        boolean stack=screenWidthDp()<345 || getResources().getConfiguration().fontScale>1.25f || quantity>=10000;
        wrapper.addView(line);
        if(stack){
            LinearLayout.LayoutParams position=new LinearLayout.LayoutParams(-2,-2);
            position.gravity=Gravity.END;
            position.topMargin=dp(4);
            wrapper.addView(controls,position);
        }else line.addView(controls);
    }

    private View quantityButton(boolean increase,String description,Runnable click,boolean enabled) {
        int background=enabled?(increase?0xffe5f1ff:0xfffff0eb):0xfff0f3f7;
        int border=enabled?(increase?0xff4182d0:0xffcc765d):0xffbdc7d4;
        int color=enabled?(increase?0xff064a9d:0xff992f19):0xff637186;
        TextView button=text(increase?"+":"−",23,color,true);
        button.setGravity(Gravity.CENTER);
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(46),dp(46)));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2572a6fc),stroke(background,border,dp(10)),null));
        button.setContentDescription(description);
        button.setOnClickListener(v->click.run());
        button.setFocusable(true);
        button.setEnabled(enabled);
        ViewCompat.setAccessibilityDelegate(button,new androidx.core.view.AccessibilityDelegateCompat(){
            @Override public void onInitializeAccessibilityNodeInfo(View host,androidx.core.view.accessibility.AccessibilityNodeInfoCompat info){
                super.onInitializeAccessibilityNodeInfo(host,info);
                info.setClassName(Button.class.getName());
            }
        });
        return button;
    }
    private Spinner select(LinearLayout form,String title,List<JSONObject> options) {
        TextView caption=text(title,13,INK,true);place(form,caption,8);
        Spinner picker=new Spinner(this);picker.setMinimumHeight(dp(44));picker.setContentDescription(title);
        String[] names=options.stream().map(row->label(row,"")).toArray(String[]::new);
        picker.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,names));form.addView(picker);
        return picker;
    }
    private JSONObject selected(List<JSONObject> options,Spinner picker) {
        return options.get(Math.max(0,picker.getSelectedItemPosition()));
    }
    private LinearLayout formBody() { LinearLayout form=vertical();pad(form,16,8);return form; }
    private ScrollView formScroll(LinearLayout form) { ScrollView wrapper=new ScrollView(this);wrapper.addView(form);return wrapper; }
    private interface Submit { void apply() throws Exception; }
    private void ask(String title,LinearLayout inputs,String submit,Submit handler) {
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(title).setView(formScroll(inputs))
                .setNegativeButton("Batal",null).setPositiveButton(submit,null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try { handler.apply();dialog.dismiss(); }
            catch (Exception error) {toast(message(error,"Data belum valid."));}
        });
    }
    private EditText field(LinearLayout parent,String label,String value,int type) {
        TextView caption=text(label,13,INK,true);place(parent,caption,8);
        EditText entry=input(label,type);entry.setText(value);entry.setSingleLine(true);entry.setSaveEnabled(false);
        if ((type&InputType.TYPE_MASK_CLASS)==InputType.TYPE_CLASS_NUMBER&&label.contains("(Rp)"))MerchantRupiahInput.attach(entry);
        parent.addView(entry);return entry;
    }
    private String entered(EditText field) { return field.getText().toString().trim(); }
    private String required(EditText field) {
        String value=entered(field);
        if (value.isEmpty() || value.length()>120) throw new IllegalArgumentException("Isi teks dengan panjang 1–120 karakter.");
        return value;
    }
    private long integer(EditText field,long minimum,long maximum) {
        try {long value=MerchantRupiahInput.parse(entered(field));if (value>=minimum && value<=maximum) return value;}
        catch(NumberFormatException ignored){}
        throw new IllegalArgumentException("Isi jumlah "+minimum+" sampai "+maximum+".");
    }
    private double decimal(EditText field,double maximum) {
        try {double value=Double.parseDouble(entered(field).replace(',','.'));if (value>=0 && value<=maximum) return value;}
        catch(NumberFormatException ignored){}
        throw new IllegalArgumentException("Isi angka dari 0 sampai "+maximum+".");
    }
    private void checkout() {
        if (cart.isEmpty()||busy||pending!=null||offlineSyncing||!writable) return;
        try {
            JSONArray lines=new JSONArray();
            int photoBudget=96000;
            for (Map.Entry<String,Integer> entry:cart.items().entrySet()) {
                JSONObject product=product(book,entry.getKey());
                if (!canSell(product,entry.getValue())) throw new IllegalArgumentException("Ketersediaan produk berubah.");
                JSONObject line=record(MerchantPosUnits.base(entry.getKey()),label(product,"Produk")).put("qty",entry.getValue())
                        .put("unit",MerchantPosUnits.unit(entry.getKey())).put("stockQty",entry.getValue()*(long)product.optInt("factor",1))
                        .put("price",product.optLong("price"))
                        .put("gross",MerchantPosUnits.retailGross(entry.getValue(),product.optLong("price"),MerchantPosUnits.unit(entry.getKey()),product))
                        .put("tax",product.optDouble("tax",0))
                        .put("productPercent",product.optDouble("posDiscount",0)).put("image",product.optString("image"));
                String photo=product.optString("photo");
                if(photo.length()<=photoBudget){line.put("photo",photo);photoBudget-=photo.length();}
                lines.put(line);
            }
            boolean offline=offlineCheckout();
            if(offline && !offlineReady())throw new IllegalArgumentException("Sambungkan internet dan aktifkan mode offline terlebih dahulu.");
            JSONObject data=new JSONObject().put("items",lines).put("outlet",outlet).put("revision",revision).put("offline",offline)
                    .put("outlet_name",outletName()).put("qr",book.optString("qrImage"));
            for (String key:new String[]{"types","people","discounts","staff"}) {
                JSONArray options=new JSONArray();
                for(JSONObject choice:rows(array(book,key))) if(!offline||"types".equals(key)) options.put(record(choice.optString("id"),label(choice,""))
                        .put("points",choice.optLong("points")).put("member",choice.optDouble("member",0)).put("percent",choice.optDouble("percent",0)));
                data.put(key,options);
            }
            String payload=data.toString();
            if(payload.getBytes(StandardCharsets.UTF_8).length>550000)
                throw new IllegalArgumentException("Data checkout terlalu besar untuk dibuka. Kurangi jumlah produk pada keranjang.");
            startActivityForResult(new Intent(this,MerchantPosCheckoutActivity.class)
                    .putExtra(MerchantPosCheckoutActivity.DATA,payload),CHECKOUT);
        } catch(Exception failure){toast(message(failure,"Checkout belum dapat dibuka."));}
    }
    private void receiveCheckout(Intent result) {
        if (busy||book==null){deferredCheckout=result;return;}
        if (pending!=null||!outlet.equals(result.getStringExtra("outlet"))||revision!=result.getIntExtra("revision",-1)){
            toast("Data outlet berubah. Periksa keranjang sebelum melanjutkan.");return;
        }
        try {
            JSONObject sale=new JSONObject(result.getStringExtra(MerchantPosCheckoutActivity.SALE));
            if(sale.optBoolean("offline")||(!MerchantConnectivity.isOnline(this)&&offlineReady()
                    &&"cash".equals(sale.optString("method"))&&sale.optString("customer").isEmpty()
                    &&sale.optString("promoId").isEmpty()&&sale.optLong("redeem")==0)){
                saveOffline(sale);
                return;
            }
            commit(null,()->{
                for (JSONObject line:rows(array(sale,"items"))) {
                    JSONObject linked=find(catalog,"id",line.optString("id"));
                    if (linked==null || linked.isNull("stock")) continue;
                    int stock=linked.optInt("stock")-line.optInt("qty");put(linked,"stock",stock);
                    if (stock==0) put(linked,"reason","Stok habis");
                }
                cart.clear();receipt=sale.optString("id");screen="receipt";
            },sale);
        }catch(Exception failure){toast(message(failure,"Rincian checkout belum dapat disimpan."));}
    }
    private JSONArray offlineQueue(){return offlineJournal.queue();}
    private boolean hasOfflineQueue(){return offlineQueue().length()>0;}
    private boolean offlineCheckout(){return !MerchantConnectivity.isOnline(this)||hasOfflineQueue();}
    private boolean offlineReady(){
        return !offlineJournalFailed && writable && offlineLease!=null && offlineLease.valid(this)
                && outlet.equals(offlineJournal.state().optString("outlet"));
    }

    private long offlineStockUsed(String base){
        return offlineJournal.stockUsed(outlet,base);
    }

    private void refreshOfflineCache(){
        if(offlineJournalFailed||offlineJournal.isSyncing()||book==null||outlet.isEmpty())return;
        if(hasOfflineQueue()&&!outlet.equals(offlineJournal.state().optString("outlet")))return;
        try{
            if(issuedOfflineLease.isEmpty()){
                offlineLease=null;
                if(outlet.equals(offlineJournal.state().optString("outlet")))
                    offlineJournal.save(withoutOfflineLease());
                return;
            }
            JSONObject license=MerchantPosLease.anchor(this,issuedOfflineLease);
            MerchantPosLease verified=MerchantPosLease.read(this,license,outlet);
            if(verified==null)throw new IOException("Izin offline tidak valid.");
            JSONObject latest=new JSONObject(offlineJournal.state().toString()).put("outlet",outlet)
                    .put("lease",license).put("revision",revision)
                    .put("branch",record(outlet,outletName()))
                    .put("book",new JSONObject().put("products",MerchantPosOfflineJournal.offlineProducts(book))
                            .put("types",array(book,"types")))
                    .put("catalog",MerchantPosOfflineJournal.cleanProducts(catalog));
            offlineJournal.save(latest);
            offlineLease=verified;
        }catch(Exception failure){
            toast("Katalog atau izin offline belum dapat diperbarui.");
        }
    }

    private void revokeOfflineLease() {
        writable=false;
        offlineLease=null;
        book=null;
        try {offlineJournal.save(withoutOfflineLease());}
        catch(Exception ignored) {toast("Izin offline gagal diperbarui.");}
    }

    private JSONObject withoutOfflineLease() throws Exception {
        JSONObject revoked=new JSONObject(offlineJournal.state().toString());
        revoked.remove("lease");
        return revoked;
    }

    private boolean restoreOffline(){
        JSONObject snapshot=offlineJournal.state().optJSONObject("book");
        String cachedOutlet=offlineJournal.state().optString("outlet");
        if(snapshot==null||cachedOutlet.isEmpty()||(!hasOfflineQueue()&&!outlet.isEmpty()&&!cachedOutlet.equals(outlet)))return false;
        offlineLease=MerchantPosLease.read(this,offlineJournal.state().optJSONObject("lease"),cachedOutlet);
        if(offlineLease==null||!offlineLease.valid(this))return false;
        offlineReadyCache=true;
        retailAvailable=true;
        writable=true;
        outlet=cachedOutlet;
        book=normalize(snapshot);
        branches=new JSONArray().put(offlineJournal.state().optJSONObject("branch"));
        catalog=array(offlineJournal.state(),"catalog");
        revision=offlineJournal.state().optInt("revision");
        if(!"sale".equals(screen)&&!"receipt".equals(screen))screen="home";
        scheduleOfflineExpiry();
        return true;
    }

    private void scheduleOfflineExpiry(){
        recoveryTimer.removeCallbacks(checkOfflineAccess);
        if(!foreground||!offlineReadyCache||offlineLease==null)return;
        long delay=offlineLease.until-offlineLease.now(this);
        recoveryTimer.postDelayed(checkOfflineAccess,Math.max(0,delay));
    }

    private void saveOffline(JSONObject sale) throws Exception{
        if(!offlineReady())throw new IllegalArgumentException("Izin tunai offline berakhir atau belum diaktifkan.");
        if(offlineQueue().length()>=1000)throw new IllegalArgumentException("Antrean mencapai 1.000 transaksi. Sambungkan internet.");
        if(!"cash".equals(sale.optString("method"))||!sale.optString("customer").isEmpty()
                ||!sale.optString("promoId").isEmpty()||sale.optLong("redeem")!=0)
            throw new IllegalArgumentException("Offline hanya mendukung tunai untuk pelanggan umum, tanpa poin atau promo pelanggan.");
        if (!offlineJournal.claimSync(false)) throw new IllegalArgumentException("Antrean sedang diproses. Coba lagi.");
        sale.put("offline",true).put("at",offlineLease.now(this));
        final int saleRevision=revision;
        busy=true;
        render();
        worker.execute(()->{
            boolean saved=false;
            try {
                offlineJournal.enqueue(sale,saleRevision);
                saved=true;
            } catch(Exception failure) { }
            finally { offlineJournal.releaseSync(); }
            final boolean committed=saved;
            if (committed && screenToken().equals(sessionManager.getToken()))
                MerchantPosSyncWorker.schedule(this,sessionManager);
            runOnUiThread(()->{
                busy=false;
                if(!alive())return;
                if (!committed) {
                    toast("Transaksi belum tersimpan. Keranjang masih tersedia.");
                } else {
                    cart.clear();
                    receipt=sale.optString("id");
                    recentReceipt=sale;
                    screen="receipt";
                }
                render();
                if (committed) syncOffline();
            });
        });
    }

    private void syncOffline(){
        if(!alive()||!foreground||offlineSyncing||busy||pending!=null||!hasOfflineQueue()||!MerchantConnectivity.isOnline(this))return;
        if (!offlineJournal.claimSync(false)) {
            recoveryTimer.postDelayed(this::refreshAfterBackgroundSync,300);
            return;
        }
        offlineSyncing=true;
        JSONObject job=offlineQueue().optJSONObject(0);
        String location=offlineJournal.state().optString("outlet");
        worker.execute(()->{
            JSONObject response=null;
            String savedId="";
            boolean storageFailure=false;
            try {
                if (job!=null && screenToken().equals(sessionManager.getToken())) {
                    response=new JSONObject(postJson(endpoint(location),job));
                    if (screenToken().equals(sessionManager.getToken())) {
                        try { savedId=offlineJournal.applyReply(job,response,revision); }
                        catch(Exception failure) { storageFailure=true; }
                    }
                }
            }catch(Exception failure){ }
            finally { offlineJournal.releaseSync(); }
            final JSONObject reply=response;
            final String acknowledged=savedId;
            final boolean localError=storageFailure;
            runOnUiThread(()->finishOfflineSync(reply,acknowledged,localError));
        });
    }

    private void finishOfflineSync(JSONObject reply,String savedId,boolean localError) {
        offlineSyncing=false;
        if(!alive())return;
        if (localError) {
            toast("Antrean lokal belum bisa diperbarui. Coba sinkronkan ulang.");
            return;
        }
        if (!savedId.isEmpty()) {
            offlineIssue="";offlineConflict=false;
            JSONObject confirmed=reply.optJSONObject("receipt");
            if (confirmed!=null&&savedId.equals(receipt))recentReceipt=confirmed;
            if(!hasOfflineQueue()) load(true);
            else {
                JSONObject authoritative=reply.optJSONObject("book");
                if(offlineReadyCache)restoreOffline();
                else if(authoritative!=null)book=normalize(authoritative);
                syncOffline();
            }
            return;
        }
        String code=reply==null?"POS_TEMPORARY":reply.optString("code");
        offlineIssue=reply==null?"Menunggu koneksi ke server.":reply.optString("message","Transaksi perlu diperiksa.");
        offlineConflict="POS_INVALID_SALE".equals(code)||"POS_CATALOG_CHANGED".equals(code);
        if ("POS_TEMPORARY".equals(code) && foreground) {
            recoveryTimer.removeCallbacks(resumeOfflineSync);
            recoveryTimer.postDelayed(resumeOfflineSync,15000);
        }
        toast(offlineIssue);
        if ("PREMIUM_REQUIRED".equals(code)) {
            revokeOfflineLease();screen="home";load(true);
        } else if ("home".equals(screen)) render();
    }

    private void offlineActions(){
        if(!retailAvailable&&!offlineReadyCache&&!hasOfflineQueue())return;
        if(hasOfflineQueue()){
            place(content,action("Sinkronkan "+offlineQueue().length()+" transaksi tunai",0,this::syncOffline,true),6);
            if(!offlineIssue.isEmpty())place(content,text(offlineIssue,13,0xff992f19,true),5);
            place(content,action("Lihat antrean offline",0,this::showOfflineQueue,false),6);
            if(offlineConflict&&!offlineSyncing)
                place(content,action("Catat penyelesaian transaksi gagal",0,this::reconcileOffline,false),6);
        }else if(writable&&MerchantConnectivity.isOnline(this)){
            place(content,action(offlineReady()?"Perpanjang izin tunai offline":"Aktifkan tunai offline",0,()->
                    confirm("Izin tunai offline","Izin berlaku maksimal tujuh hari hingga akhir masa Premium. Tanggal dan jam berakhir ditampilkan setelah aktivasi.",
                            ()->retailCommand("offline_enable",new JSONObject())),false),6);
        }else if(offlineReady()){
            place(content,text("Tunai offline · Berlaku sampai "+format("dd MMM HH:mm",offlineLease.until),13,ACCENT,true),6);
        }else if(!MerchantConnectivity.isOnline(this)){
            place(content,text("Mode tunai offline tidak aktif. Sambungkan internet.",13,INK,false),6);
        }
        if(array(offlineJournal.state(),"reconciled").length()>0)
            place(content,action("Salin catatan rekonsiliasi",0,()->copyRetailText("Rekonsiliasi kasir",
                    array(offlineJournal.state(),"reconciled").toString()),false),6);
    }

    private void reconcileOffline(){
        if(!offlineConflict||offlineSyncing||!hasOfflineQueue())return;
        JSONObject job=offlineQueue().optJSONObject(0);
        JSONObject sale=job.optJSONObject("sale");
        if (sale == null) return;
        LinearLayout form=formBody();
        place(form,text("Catat pengembalian uang atau masukkan ID struk tunai pengganti.",13,INK,false),4);
        place(form,text(rup(sale.optLong("total"))+" · "+sale.optString("id"),13,INK,true),6);
        EditText replacement=field(form,"ID struk pengganti (kosong jika uang dikembalikan)","",InputType.TYPE_CLASS_TEXT);
        EditText note=field(form,"Tindakan yang sudah dilakukan","",InputType.TYPE_CLASS_TEXT);
        ask("Selesaikan transaksi offline",form,"Simpan ke server",()->{
            JSONObject record=MerchantPosOfflineJournal.resolutionPayload(job, entered(replacement), required(note));
            if (offlineSyncing||offlineQueue().optJSONObject(0)!=job||!offlineJournal.claimSync(false))
                throw new IllegalArgumentException("Antrean berubah atau sedang disinkronkan.");
            offlineSyncing=true;
            final String location=offlineJournal.state().optString("outlet");
            worker.execute(()->{
                String failure="";
                try {
                    if (!screenToken().equals(sessionManager.getToken())) return;
                    JSONObject result=new JSONObject(postJson(BASE+"merchant_pos_resolution.php?outlet="+Uri.encode(location),record));
                    if (!result.optBoolean("success")) throw new IOException(result.optString("message"));
                    offlineJournal.discardResolved(job,result.optString("resolution_id"),record.optString("note"));
                }catch(Exception error){
                    failure=error.getMessage()==null?"Penyelesaian belum dapat disimpan.":error.getMessage();
                }
                finally { offlineJournal.releaseSync(); }
                final String message=failure;
                runOnUiThread(()->{
                    offlineSyncing=false;
                    if(!alive())return;
                    if(!message.isEmpty()) { toast(message);return; }
                    offlineIssue="";offlineConflict=false;
                    render();
                    syncOffline();
                });
            });
        });
    }

    private void showOfflineQueue(){
        List<JSONObject> jobs=rows(offlineQueue());
        String[] labels=new String[jobs.size()];
        for(int i=0;i<jobs.size();i++){
            JSONObject sale=jobs.get(i).optJSONObject("sale");
            labels[i]=format("dd MMM HH:mm",sale.optLong("at"))+" · "+rup(sale.optLong("total"));
        }
        new AlertDialog.Builder(this).setTitle("Menunggu sinkronisasi")
                .setItems(labels,(dialog,index)->{
                    recentReceipt=jobs.get(index).optJSONObject("sale");
                    receipt=recentReceipt.optString("id");
                    go("receipt");
                }).setNeutralButton("Salin data",(dialog,which)->copyRetailText("Antrean kasir",offlineQueue().toString()))
                .setPositiveButton("Tutup",null).show();
    }

    private void history() {
        List<JSONObject> list=rows(array(book,"sales"));Collections.reverse(list);
        if (list.isEmpty()) place(content,text("Belum ada transaksi.",14,INK,false),8);
        for (int i=0;i<Math.min(historyLimit,list.size());i++) {
            JSONObject sale=list.get(i);long outstanding=due(sale,book);
            item(content,rup(sale.optLong("total"))+(sale.optLong("voidAt")>0?" · Dibatalkan":""),format("dd MMM yyyy HH:mm",sale.optLong("at"))+" · "+sale.optString("customerName")
                    +" · "+sale.optString("method").toUpperCase(Locale.ROOT)+(outstanding>0?" · Sisa "+rup(outstanding):""),
                    action("Struk",glyph("sale"),()->{receipt=sale.optString("id");go("receipt");},false));
        }
        if (list.size()>historyLimit) place(content,action("Lihat transaksi sebelumnya",0,()->{historyLimit+=50;render();},false),8);
    }
    private List<String> receiptLines(JSONObject sale) {
        List<String> lines=new ArrayList<>();
        if(sale.optLong("voidAt")>0) lines.add("TRANSAKSI DIBATALKAN");
        if(sale.optBoolean("offline")) lines.add("MENUNGGU SINKRONISASI");
        lines.add("TRANSIVA · "+sale.optString("outlet"));lines.add("No. "+sale.optString("id"));
        lines.add(format("dd MMM yyyy HH:mm",sale.optLong("at")));lines.add(sale.optString("customerName")+" · "+sale.optString("type"));
        lines.add("Petugas "+sale.optString("staff"));lines.add(" ");
        for (JSONObject line:rows(array(sale,"items"))) {
            lines.add(MerchantPosUnits.quantity(line)+" × "+label(line,"Produk")+"   "+rup(MerchantPosUnits.gross(line)));
            if (line.optLong("productDiscount")>0) lines.add("  Diskon produk -"+rup(line.optLong("productDiscount")));
        }
        lines.add("Subtotal "+rup(sale.optLong("subtotal")));lines.add("Diskon "+rup(sale.optLong("discount")));
        lines.add("Pajak "+rup(sale.optLong("tax")));lines.add("Tukar poin "+rup(sale.optLong("redeem")));lines.add("Total "+rup(sale.optLong("total")));
        lines.add("Metode "+sale.optString("method").toUpperCase(Locale.ROOT));
        if ("cash".equals(sale.optString("method"))) {
            lines.add("Uang diterima "+rup(sale.optLong("cash")));lines.add("Kembalian "+rup(sale.optLong("cash")-sale.optLong("total")));
        }
        if ("debt".equals(sale.optString("method")) && !staffRole(MerchantAccounts.CASHIER))
            lines.add("Sisa kasbon "+rup(due(sale,book)));
        if (!sale.optString("reference").isEmpty()) lines.add("Ref. QRIS "+sale.optString("reference"));
        return lines;
    }
    private void receipt() {
        boolean cashier=staffRole(MerchantAccounts.CASHIER);
        JSONObject saved=cashier
                ? find(cashierSales==null?new JSONArray():cashierSales,"id",receipt)
                : find(array(book,"sales"),"id",receipt);
        if(saved==null&&receipt.equals(offlineJournal.state().optString("lastReceiptId"))){
            JSONObject local=offlineJournal.state().optJSONObject("lastReceipt");
            if(local!=null)saved=local;
        }
        if(saved==null&&recentReceipt!=null&&receipt.equals(recentReceipt.optString("id")))saved=recentReceipt;
        if(saved==null){
            if(cashier){
                place(content,text(cashierReceiptError.isEmpty()?"Memuat struk…":cashierReceiptError,13,INK,false),8);
                if(cashierReceiptError.isEmpty()) loadCashierReceipt();
                else place(content,action("Coba lagi",0,()->{cashierReceiptError="";render();},false),8);
            }else place(content,text("Buka riwayat setelah memasukkan PIN.",13,INK,false),8);
            return;
        }
        final JSONObject sale=saved;
        LinearLayout paper=card(), hero=horizontal(), summary=vertical();
        hero.setBackground(round(0xffe7f1ff,dp(10)));pad(hero,12,10);
        summary.addView(text("Total pembayaran",13,0xff43526a,false));
        place(summary,text(rup(sale.optLong("total")),28,INK,true),4);
        weight(hero,summary,0);
        String mode=sale.optString("method");
        TextView method=text(paymentName(mode),13,Color.WHITE,true);
        pad(method,9,5);method.setBackground(round(ACCENT,dp(20)));hero.addView(method);
        paper.addView(hero);
        place(paper,text(sale.optString("outlet"),18,INK,true),10);
        place(paper,text(format("dd MMM yyyy · HH:mm",sale.optLong("at")),13,INK,false),4);
        String id=sale.optString("id");
        String shortId=id.length()>15?id.substring(0,8)+"…"+id.substring(id.length()-5):id;
        LinearLayout identity=horizontal();
        weight(identity,text("No. "+shortId.toUpperCase(Locale.ROOT),12,0xff43526a,false),0);
        identity.addView(action("Salin",0,()->{
            android.content.ClipboardManager clipboard=getSystemService(android.content.ClipboardManager.class);
            if(clipboard!=null){clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Nomor struk",id));toast("Nomor struk disalin.");}
        },Color.WHITE,ACCENT,LINE,44));
        place(paper,identity,1);
        place(paper,text(sale.optString("customerName")+" · "+sale.optString("type"),13,INK,false),3);
        place(paper,text("Petugas: "+sale.optString("staff"),13,INK,false),3);
        divider(paper);
        for (JSONObject line:rows(array(sale,"items"))) {
            long gross=MerchantPosUnits.gross(line), off=line.optLong("productDiscount");
            receiptRow(paper,label(line,"Produk"),rup(gross),true);
            long normal=MerchantPosUnits.gross(line.optInt("qty"),line.optLong("price"),line.optString("unit","pcs"));
            String rate=gross<normal?" · Harga beli banyak":" × "+rup(line.optLong("price"));
            place(paper,text(MerchantPosUnits.quantity(line)+rate,12,0xff43526a,false),2);
            if(off>0)receiptRow(paper,"Diskon produk","−"+rup(off),false);
        }
        divider(paper);
        receiptRow(paper,"Subtotal",rup(sale.optLong("subtotal")),false);
        long discount=sale.optLong("discount"), tax=sale.optLong("tax"), points=sale.optLong("redeem");
        if(discount==0&&tax==0&&points==0) receiptRow(paper,"Diskon, pajak & poin",rup(0),false);
        else {
            if(discount>0)receiptRow(paper,"Total diskon","−"+rup(discount),false);
            if(tax>0)receiptRow(paper,"Pajak",rup(tax),false);
            if(points>0)receiptRow(paper,"Tukar poin","−"+rup(points),false);
        }
        divider(paper);
        if("cash".equals(mode)){
            receiptRow(paper,"Uang diterima",rup(sale.optLong("cash")),false);
            receiptRow(paper,"Kembalian",rup(sale.optLong("cash")-sale.optLong("total")),true);
        } else if("debt".equals(mode)&&!cashier) receiptRow(paper,"Sisa kasbon",rup(due(sale,book)),true);
        else if(!sale.optString("reference").isEmpty()) receiptRow(paper,"Ref. QRIS",sale.optString("reference"),false);
        if(sale.optLong("voidAt")>0){
            place(paper,text("Dibatalkan · "+format("dd MMM yyyy · HH:mm",sale.optLong("voidAt")),14,0xff992f19,true),8);
            place(paper,text(sale.optString("voidReason"),13,INK,false),4);
            if(sale.optLong("voidRefund")>0)
                receiptRow(paper,"Dana dikembalikan",rup(sale.optLong("voidRefund")),true);
        }
        if(sale.optBoolean("offline"))place(paper,text("Menunggu sinkronisasi",14,0xff992f19,true),7);
        place(content,paper,8);
        place(content,action("Cetak struk",glyph("sale"),()->printers.choose(receiptLines(sale)),true),8);
        if(cashier) place(content,action("Kembali ke Ringkasan",glyph("home"),()->go("home"),false),8);
        if(!isStaff()&&writable&&!sale.optBoolean("offline")&&sale.optLong("voidAt")==0)
            place(content,action("Batalkan transaksi",0,()->voidSale(sale),false),8);
        if (writable && !cashier && due(sale,book)>0) place(content,action(menuLabelFor("cash","Catat pembayaran kasbon"),0,()->{
            if(requiresPin("cash"))go("cash");else payDebt(sale);
        },false),7);
    }
    private void loadCashierReceipt(){
        if(loadingCashierReceipt)return;
        loadingCashierReceipt=true;
        String id=receipt, selected=outlet;
        worker.execute(()->{
            JSONObject loaded=null;
            String error="";
            try{
                JSONObject result=checked(get(endpoint(selected)+"&cashier_receipt="+Uri.encode(id)));
                loaded=result.optJSONObject("receipt");
                if(loaded==null)error="Struk tidak ditemukan.";
            }catch(Exception failure){error=message(failure,"Struk belum dapat dimuat.");}
            JSONObject response=loaded;
            String detail=error;
            runOnUiThread(()->{
                loadingCashierReceipt=false;
                if(!alive()||!outlet.equals(selected)||!"receipt".equals(screen)||!receipt.equals(id))return;
                recentReceipt=response;
                cashierReceiptError=detail;
                render();
            });
        });
    }

    private void voidSale(JSONObject sale){
        if(requiresPin("cash")){
            unlock(()->{deferredMenu="receipt";load(false);});
            return;
        }
        LinearLayout form=formBody();
        EditText reason=field(form,"Alasan pembatalan","",InputType.TYPE_CLASS_TEXT);
        long refund=sale.optLong("total");
        if("debt".equals(sale.optString("method"))){
            refund=0;
            for(JSONObject payment:rows(array(book,"payments")))
                if(sale.optString("id").equals(payment.optString("sale")))refund+=payment.optLong("amount");
        }
        final long refundAmount=refund;
        android.widget.CheckBox confirmed=new android.widget.CheckBox(this);
        if(refundAmount>0){
            confirmed.setText(rup(refundAmount)+" sudah dikembalikan kepada pelanggan.");
            form.addView(confirmed);
        }
        android.widget.CheckBox manualStock=new android.widget.CheckBox(this);
        if(sale.has("stockRecipeMilli")){
            manualStock.setText("Saya akan menyesuaikan stok secara manual");
            form.addView(manualStock);
        }else form.addView(text("Struk lama. Stok perlu diperiksa secara manual setelah pembatalan.",13,INK,false));
        ask("Batalkan transaksi",form,"Catat pembatalan",()->{
            String note=required(reason);
            if(note.length()<4||note.length()>240)throw new IllegalArgumentException("Isi alasan 4–240 karakter.");
            if(refundAmount>0&&!confirmed.isChecked())throw new IllegalArgumentException("Konfirmasi pengembalian uang terlebih dahulu.");
            JSONObject cancellation=new JSONObject().put("id",sale.optString("id")).put("reason",note)
                    .put("refunded",confirmed.isChecked()).put("refund_amount",refundAmount)
                    .put("manual_stock",manualStock.isChecked());
            queueSave(new JSONObject().put("void_sale",cancellation),null);
        });
    }

    private void receiptRow(LinearLayout target,String label,String value,boolean bold){
        LinearLayout row=horizontal();
        weight(row,text(label,13,INK,bold),0);
        TextView amount=text(value,13,INK,bold);amount.setGravity(Gravity.END);
        amount.setMaxWidth(dp(140));row.addView(amount);
        place(target,row,5);
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] result){
        super.onRequestPermissionsResult(request,permissions,result);
        if(request==731){
            if(result.length>0&&result[0]==android.content.pm.PackageManager.PERMISSION_GRANTED&&"sale".equals(screen)){
                scanMode="camera";scanCamera.reset();render();
            }else toast("Izinkan kamera atau gunakan scanner eksternal.");
        }
        if(request==MerchantPosPrinters.BLUETOOTH_PERMISSION)
            printers.permission(result.length>0&&result[0]==android.content.pm.PackageManager.PERMISSION_GRANTED);
    }
    private void payDebt(JSONObject sale) {
        long outstanding=due(sale,book);
        LinearLayout form=formBody();
        EditText amount=field(form,"Jumlah pembayaran tunai (Rp)",Long.toString(outstanding),InputType.TYPE_CLASS_NUMBER);
        ask("Pelunasan kasbon",form,"Simpan",()->{
            long payment=integer(amount,1,outstanding);
            commit(next->{
                long balance=due(sale,next);
                if (payment>balance) throw new IllegalArgumentException("Pembayaran melebihi sisa kasbon.");
                array(next,"payments").put(new JSONObject().put("id",UUID.randomUUID().toString())
                        .put("at",System.currentTimeMillis()).put("sale",sale.optString("id")).put("amount",payment));
                JSONObject customer=find(array(next,"people"),"id",sale.optString("customer"));
                if (customer!=null && payment==balance) put(customer,"points",customer.optLong("points")+sale.optLong("total")/10000);
            },null);
        });
    }
    private JSONObject retailView;
    private boolean retailLoading;
    private String retailError="";
    private boolean retailScreen(String key) {
        return "supplier".equals(key)||"shift".equals(key);
    }

    private void loadRetail(){
        if(retailLoading || !MerchantConnectivity.isOnline(this))return;
        retailLoading=true;
        final String selected=outlet, viewed=screen;
        worker.execute(()->{
            try{
                JSONObject raw=new JSONObject(get(endpoint(selected)+"&retail_view=1"));
                runOnUiThread(()->{
                    retailLoading=false;
                    if(!alive()||!outlet.equals(selected)||!screen.equals(viewed))return;
                    if(!raw.optBoolean("success")){
                        retailError=raw.optString("message","Data belum dapat dimuat.");
                    }else retailView=raw.optJSONObject("retail");
                    render();
                });
            }catch(Exception failure){
                runOnUiThread(()->{
                    retailLoading=false;
                    if(!alive()||!outlet.equals(selected)||!screen.equals(viewed))return;
                    retailError="Data belum dapat dimuat.";
                    render();
                });
            }
        });
    }

    private boolean showRetailLoading(){
        if(retailView!=null)return false;
        if(!retailError.isEmpty()){
            place(content,text(retailError,13,INK,false),6);
            place(content,action("Coba lagi",0,()->{retailError="";render();},false),6);
        }else{
            place(content,text("Memuat data…",13,INK,false),6);
            loadRetail();
        }
        return true;
    }

    private EditText rupiahField(LinearLayout form,String name){
        EditText input=field(form,name,"",InputType.TYPE_CLASS_NUMBER);
        MerchantRupiahInput.attach(input);
        return input;
    }

    private long amountRp(EditText input,long minimum,long maximum){
        String value=entered(input);
        long amount=value.isEmpty()?0:MerchantRupiahInput.parse(value);
        if(amount<minimum||amount>maximum)throw new IllegalArgumentException("Periksa nominal rupiah.");
        return amount;
    }

    private void retailCommand(String key,JSONObject args){
        if("offline_enable".equals(key)&&BuildConfig.POS_LEASE_PUBLIC_KEY.isEmpty()){
            toast("Kunci publik Kasir offline belum tersedia di aplikasi.");
            return;
        }
        if(!retailAvailable||!writable||pending!=null||busy||offlineSyncing)return;
        if(!MerchantConnectivity.isOnline(this)){toast("Menu ini memerlukan internet.");return;}
        if(("shift_close".equals(key)||"shift_open".equals(key))&&hasOfflineQueue()){
            toast("Sinkronkan transaksi tunai sebelum mengubah shift.");return;
        }
        try{
            args.put("type",key);
            queueSave(new JSONObject().put("revision",revision).put("request",UUID.randomUUID().toString())
                    .put("retail",args),()->{retailView=null;retailError="";});
        }catch(Exception failure){toast(message(failure,"Perubahan belum tersimpan."));}
    }

    private EditText packagingBarcode(LinearLayout parent,String label,String current){
        place(parent,text(label,13,INK,true),6);
        LinearLayout row=horizontal();
        EditText field=input(label,InputType.TYPE_CLASS_TEXT);
        field.setSingleLine();
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(80)});
        field.setText(current);
        weight(row,field,0);
        row.addView(action("Scan",R.drawable.ic_merchant_search,()->{
            scanBarcodeTarget=field;
            MerchantPosScanActivity.launch(this);
        },false));
        place(parent,row,3);
        return field;
    }

    private void retailProductSettings(JSONObject product){
        LinearLayout form=formBody();
        Spinner measure=select(form,"Satuan dasar",Arrays.asList(record("pcs","Ecer, pack dan dus"),record("kg","Timbang per kg")));
        measure.setSelection("kg".equals(product.optString("saleMeasure"))?1:0);
        LinearLayout packaging=vertical();
        EditText pack=field(packaging,"Isi pack (pcs)",product.optString("packSize","1"),InputType.TYPE_CLASS_NUMBER);
        EditText packPrice=field(packaging,"Harga jual per pack (Rp, 0 nonaktif)",product.optString("packPrice","0"),InputType.TYPE_CLASS_NUMBER);
        EditText box=field(packaging,"Isi dus (pcs)",product.optString("caseSize","1"),InputType.TYPE_CLASS_NUMBER);
        EditText boxPrice=field(packaging,"Harga jual per dus (Rp, 0 nonaktif)",product.optString("casePrice","0"),InputType.TYPE_CLASS_NUMBER);
        EditText packBarcode=packagingBarcode(packaging,"Barcode pack",product.optString("packBarcode"));
        EditText boxBarcode=packagingBarcode(packaging,"Barcode dus",product.optString("caseBarcode"));
        MerchantRupiahInput.attach(packPrice);MerchantRupiahInput.attach(boxPrice);
        place(packaging,text("Harga paket ecer",15,INK,true),10);
        place(packaging,text("Contoh: 3 pcs Rp10.000. Kasir memilih satu jenis paket paling hemat per produk. Sisa pcs dihitung ecer.",12,INK,false),4);
        EditText[] quantities=new EditText[5], totals=new EditText[5];
        JSONArray tiers=MerchantPosUnits.bulkTiers(product);
        for(int i=0;i<quantities.length;i++){
            JSONObject tier=tiers.optJSONObject(i);
            LinearLayout pair=horizontal();
            quantities[i]=input("Jumlah pcs",InputType.TYPE_CLASS_NUMBER);
            totals[i]=input("Total Rp",InputType.TYPE_CLASS_NUMBER);
            MerchantRupiahInput.attach(totals[i]);
            if(tier!=null){quantities[i].setText(tier.optString("qty"));totals[i].setText(tier.optString("total"));}
            weight(pair,quantities[i],0);weight(pair,totals[i],8);
            place(packaging,pair,4);
        }
        form.addView(packaging);
        EditText minimum=field(form,"Stok minimum",product.optString("reorderMin","5"),InputType.TYPE_CLASS_NUMBER);
        EditText target=field(form,"Target stok",product.optString("reorderTarget","30"),InputType.TYPE_CLASS_NUMBER);
        EditText supplier=field(form,"Supplier pilihan",product.optString("preferredSupplier"),InputType.TYPE_CLASS_TEXT);
        measure.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent){}
            @Override public void onItemSelected(android.widget.AdapterView<?> parent,View view,int position,long id){
                packaging.setVisibility(position==1?View.GONE:View.VISIBLE);
                minimum.setHint(position==1?"Stok minimum (gram)":"Stok minimum (pcs)");
                target.setHint(position==1?"Target stok (gram)":"Target stok (pcs)");
            }
        });
        place(form,text("Untuk produk timbang, isi harga jual per kg di Edit Produk. Stok dasar dicatat dalam gram.",12,INK,false),7);
        ask("Satuan, barcode & harga beli banyak",form,"Simpan",()->{
            boolean kg=measure.getSelectedItemPosition()==1;
            JSONArray configured=new JSONArray();
            if(!kg)for(int i=0;i<quantities.length;i++){
                long qty=amountRp(quantities[i],0,999999),total=amountRp(totals[i],0,1000000000);
                if(qty==0&&total==0)continue;
                if(qty<2||total==0)throw new IllegalArgumentException("Isi jumlah minimal 2 pcs dan total harga paket.");
                configured.put(new JSONObject().put("qty",qty).put("total",total));
            }
            retailCommand("product_settings",new JSONObject().put("product",product.optString("id"))
                    .put("measure",kg?"kg":"pcs").put("packSize",kg?1:integer(pack,1,999999))
                    .put("packPrice",kg?0:amountRp(packPrice,0,1000000000))
                    .put("caseSize",kg?1:integer(box,1,999999)).put("casePrice",kg?0:amountRp(boxPrice,0,1000000000))
                    .put("packBarcode",kg?"":entered(packBarcode)).put("caseBarcode",kg?"":entered(boxBarcode))
                    .put("bulkTiers",configured)
                    .put("minimum",integer(minimum,0,999999)).put("target",integer(target,0,999999))
                    .put("supplier",entered(supplier)));
        });
    }

    private void supplierScreen(){
        if(showRetailLoading())return;
        place(content,action("Catat nota barang masuk",R.drawable.ic_merchant_plus,this::purchaseForm,true),7);
        for(JSONObject note:rows(array(retailView,"purchases"))){
            String method=note.optString("method");
            String status="debt".equals(method)&&!note.has("paidAt")?"Utang supplier":"Lunas";
            item(content,note.optString("supplier")+" · "+rup(note.optLong("total")),
                    format("dd MMM yyyy HH:mm",note.optLong("at"))+" · "+status+
                            (note.optString("number").isEmpty()?"":" · Nota "+note.optString("number")),
                    action("Lihat nota",0,()->showPurchase(note),false));
        }
    }

    private void showPurchase(JSONObject note){
        StringBuilder details=new StringBuilder();
        for(JSONObject line:rows(array(note,"items"))){
            details.append(line.optString("name")).append(" · ")
                    .append(MerchantPosUnits.quantity(line.optInt("qty"),line.optString("unit")))
                    .append(" · ").append(rup(line.optLong("total"))).append('\n');
        }
        details.append("Total ").append(rup(note.optLong("total")));
        AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle(note.optString("supplier"))
                .setMessage(details.toString()).setNegativeButton("Tutup",null);
        if("debt".equals(note.optString("method"))&&!note.has("paidAt")) dialog.setPositiveButton("Catat lunas",(d,w)->{
            new AlertDialog.Builder(this).setTitle("Metode pelunasan supplier")
                    .setItems(new String[]{"Tunai","Transfer"},(choice,index)->retailCommand("supplier_paid",
                            supplierPayment(note.optString("id"),index==0?"cash":"transfer")))
                    .setNegativeButton("Batal",null).show();
        });
        dialog.show();
    }

    private JSONObject supplierPayment(String id,String mode){
        JSONObject payment=new JSONObject();
        put(payment,"purchase",id); put(payment,"method",mode); return payment;
    }

    private void purchaseForm(){
        List<JSONObject> products=rows(array(book,"products"));
        if(products.isEmpty()){toast("Tambah produk Kasir sebelum mencatat nota supplier.");return;}
        LinearLayout form=formBody();
        EditText supplier=field(form,"Nama supplier","",InputType.TYPE_CLASS_TEXT);
        EditText number=field(form,"Nomor nota (opsional)","",InputType.TYPE_CLASS_TEXT);
        List<JSONObject> methods=Arrays.asList(record("cash","Lunas · Tunai"),record("transfer","Lunas · Transfer"),record("debt","Utang supplier"));
        Spinner method=select(form,"Cara bayar",methods);
        LinearLayout lines=vertical();form.addView(lines);
        List<PurchaseInput> input=new ArrayList<>();
        Runnable addLine=()->{
            if(input.size()>=80){toast("Maksimal 80 produk per nota.");return;}
            PurchaseInput row=new PurchaseInput(lines,products,input);
            input.add(row);
        };
        addLine.run();
        place(form,action("Tambah barang",0,addLine,false),6);
        ask("Nota barang masuk",form,"Simpan nota",()->{
            if(input.isEmpty())throw new IllegalArgumentException("Tambahkan barang.");
            JSONArray values=new JSONArray();
            for(PurchaseInput row:input)values.put(row.value());
            retailCommand("purchase",new JSONObject().put("supplier",required(supplier)).put("number",entered(number))
                    .put("method",selected(methods,method).optString("id")).put("lines",values));
        });
    }

    private final class PurchaseInput {
        private final List<JSONObject> products;
        private final List<JSONObject> units=new ArrayList<>();
        private final Spinner product, unit;
        private final EditText quantity, cost;

        PurchaseInput(LinearLayout host,List<JSONObject> products,List<PurchaseInput> inputs){
            this.products=products;
            LinearLayout group=card();
            product=select(group,"Produk",products);
            unit=new Spinner(MerchantPosActivity.this);
            group.addView(unit);
            quantity=field(group,"Jumlah","",InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
            cost=rupiahField(group,"Harga beli per satuan (Rp)");
            place(group,action("Hapus baris",0,()->{inputs.remove(this);host.removeView(group);},false),4);
            place(host,group,7);
            updateUnits();
            product.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
                @Override public void onNothingSelected(android.widget.AdapterView<?> parent){}
                @Override public void onItemSelected(android.widget.AdapterView<?> parent,View view,int position,long id){updateUnits();}
            });
        }

        private void updateUnits(){
            JSONObject row=selected(products,product);
            units.clear();
            boolean kg="kg".equals(row.optString("saleMeasure"));
            units.add(record(kg?"kg":"pcs",kg?"Kg":"Pcs"));
            if(!kg){
                if(row.optInt("packSize",1)>1)units.add(record("pack","Pack · "+row.optInt("packSize")+" pcs"));
                if(row.optInt("caseSize",1)>1)units.add(record("dus","Dus · "+row.optInt("caseSize")+" pcs"));
            }
            String[] names=units.stream().map(item->label(item,"")).toArray(String[]::new);
            unit.setAdapter(new ArrayAdapter<>(MerchantPosActivity.this,android.R.layout.simple_spinner_dropdown_item,names));
            quantity.setHint(kg?"Berat dalam kg":"Jumlah");
        }

        JSONObject value() throws Exception {
            String mode=selected(units,unit).optString("id");
            return new JSONObject().put("id",selected(products,product).optString("id")).put("unit",mode)
                    .put("qty","kg".equals(mode)?MerchantPosUnits.grams(entered(quantity)):integer(quantity,1,999999))
                    .put("cost",amountRp(cost,1,1000000000));
        }
    }

    private void reorderScreen(){
        List<JSONObject> products=rows(array(book,"products"));
        products.sort(Comparator.comparing(row->row.optString("preferredSupplier"),String.CASE_INSENSITIVE_ORDER));
        StringBuilder list=new StringBuilder();
        for(JSONObject product:products){
            boolean kg="kg".equals(product.optString("saleMeasure"));
            int onHand=product.optInt("stock"), minimum=product.optInt("reorderMin",kg?500:5);
            int target=product.optInt("reorderTarget",kg?3000:30);
            if(onHand>minimum||onHand>=target)continue;
            int need=target-onHand;
            int box=product.optInt("caseSize",1), pack=product.optInt("packSize",1);
            String suggestion;
            if(!kg&&box>1&&need>=box) suggestion=packageSuggestion(need,box,"dus");
            else if(!kg&&pack>1&&need>=pack) suggestion=packageSuggestion(need,pack,"pack");
            else suggestion=MerchantPosUnits.quantity(need,kg?"kg":"pcs");
            String name=label(product,"Produk"), supplier=product.optString("preferredSupplier");
            String subtitle=stock(product)+" · Target "+MerchantPosUnits.quantity(target,kg?"kg":"pcs")
                    +"\nBeli "+suggestion+(supplier.isEmpty()?"":" · "+supplier);
            item(content,name,subtitle,action("Atur target",0,()->retailProductSettings(product),false));
            list.append(name).append(" — ").append(suggestion);
            if(!supplier.isEmpty())list.append(" · ").append(supplier);
            list.append('\n');
        }
        if(list.length()==0)place(content,text("Belum ada barang di bawah target belanja.",13,INK,false),7);
        else place(content,action("Salin daftar belanja",0,()->copyRetailText("Belanja ulang",list.toString()),true),8);
    }

    private String packageSuggestion(int need,int size,String unit){
        int count=need/size, rest=need%size;
        return count+" "+unit+(rest==0?"":" + "+rest+" pcs");
    }

    private void copyRetailText(String title,String value){
        android.content.ClipboardManager clipboard=getSystemService(android.content.ClipboardManager.class);
        if(clipboard!=null){clipboard.setPrimaryClip(android.content.ClipData.newPlainText(title,value));toast("Daftar disalin.");}
    }

    private void shiftScreen(){
        if(showRetailLoading())return;
        JSONObject shift=retailView.optJSONObject("shift");
        if(shift==null){
            place(content,action("Buka kasir",0,()->{
                LinearLayout form=formBody();EditText opening=rupiahField(form,"Modal awal tunai (Rp)");
                ask("Buka shift",form,"Buka kasir",()->retailCommand("shift_open",
                        new JSONObject().put("opening",amountRp(opening,0,100000000000L))));
            },true),7);
        }else if(shift.optBoolean("other")){
            place(content,text("Shift aktif milik petugas lain.",14,INK,false),7);
        }else{
            JSONObject cash=retailView.optJSONObject("cash");
            if(cash==null)cash=new JSONObject();
            long opening=shift.optLong("opening");
            long expected=opening+cash.optLong("cash")+cash.optLong("payments")
                    -cash.optLong("refunds")-cash.optLong("expenses")-cash.optLong("purchases");
            item(content,shift.optString("operator"),"Dibuka "+format("dd MMM HH:mm",shift.optLong("openedAt")),null);
            place(content,metric("Modal awal",rup(opening),glyph("cash")),7);
            place(content,metric("Saldo yang seharusnya",rup(expected),glyph("cash")),7);
            place(content,metric("Pembayaran supplier tunai",rup(cash.optLong("purchases")),0),7);
            place(content,action("Segarkan saldo",0,()->{retailView=null;retailError="";render();},false),6);
            place(content,action("Hitung dan tutup kasir",0,()->{
                LinearLayout form=formBody();
                EditText counted=rupiahField(form,"Jumlah uang fisik (Rp)");
                TextView difference=text("Masukkan jumlah uang fisik.",13,INK,true);
                place(form,difference,6);
                counted.addTextChangedListener(new android.text.TextWatcher(){
                    public void beforeTextChanged(CharSequence value,int start,int count,int after){}
                    public void onTextChanged(CharSequence value,int start,int before,int count){
                        try{difference.setText("Selisih "+rup(amountRp(counted,0,100000000000L)-expected));}
                        catch(Exception invalid){difference.setText("Periksa nominal.");}
                    }
                    public void afterTextChanged(android.text.Editable value){}
                });
                ask("Tutup shift",form,"Catat hasil",()->{
                    if(entered(counted).isEmpty())throw new IllegalArgumentException("Isi uang fisik, termasuk jika Rp 0.");
                    retailCommand("shift_close",new JSONObject().put("shift",shift.optString("id"))
                            .put("actual",amountRp(counted,0,100000000000L)).put("expected",expected));
                });
            },true),7);
        }
        for(JSONObject closure:rows(array(retailView,"closures"))){
            item(content,"Selisih "+rup(closure.optLong("difference"))+" · "+closure.optString("operator"),
                    format("dd MMM HH:mm",closure.optLong("closedAt"))+" · Ditutup "+closure.optString("closedBy")
                            +"\nSistem "+rup(closure.optLong("expected"))+" · Fisik "+rup(closure.optLong("actual")),null);
        }
    }

    private void products() {
        if(retailAvailable&&!isStaff()){
            LinearLayout shortcuts=horizontal();tile(shortcuts,"supplier",0);tile(shortcuts,"reorder",7);
            place(content,shortcuts,6);
        }
        place(content,action("Scan barcode produk",R.drawable.ic_merchant_search,this::scan,true),8);
        String activeCategory=productCategoryFilter<0?"Semua kategori":MerchantPosCategory.LABELS[productCategoryFilter];
        place(content,action(activeCategory+"  ▾",0,this::chooseProductCategory,false),6);
        LinearLayout merchant=card(), header=horizontal(), info=vertical();
        info.addView(text("Menu Merchant",17,INK,true));place(info,text("Sinkron dari Merchant",12,0xff43526a,false),3);
        weight(header,info,0);
        header.addView(action("Segarkan",R.drawable.ic_merchant_refresh,()->load(false),Color.WHITE,ACCENT,ACCENT,44));
        merchant.addView(header);
        addProductRows(merchant,rows(catalog),true);
        if(productCategoryFilter<0||productCategoryFilter==1) place(content,merchant,8);
        LinearLayout local=card(), localHeader=horizontal();
        weight(localHeader,text("Produk Kasir & TransShop",17,INK,true),0);
        localHeader.addView(action("Tambah",R.drawable.ic_merchant_plus,()->openProduct(null),true));
        local.addView(localHeader);
        place(local,action(csvExpanded?"Kelola CSV  ⌃":"Kelola CSV  ⌄",glyph("sale"),()->{csvExpanded=!csvExpanded;render();},
                0xffeaf3ff,INK,0xffeaf3ff,44),7);
        if (csvExpanded) {
            place(local,action("Unduh template CSV",0,()->export("template-produk.csv",headings("products"),Collections.emptyList()),false),5);
            place(local,action("Impor CSV",0,()->{importKind="products";pickFile(IMPORT,"*/*");},false),5);
            place(local,action("Ekspor produk CSV",0,this::exportProducts,false),5);
        }
        long stockCost=0;int costCount=0;
        for(JSONObject row:rows(array(book,"products"))){
            java.math.BigDecimal unit=MerchantPosCost.unit(row);
            if(unit!=null){stockCost+=MerchantPosCost.valuation(unit,row.optLong("stock"));costCount++;}
        }
        if(costCount>0)place(local,text("Total modal stok tercatat · "+rup(stockCost),13,INK,true),6);
        List<JSONObject> filtered=new ArrayList<>();
        for(JSONObject row:rows(array(book,"products"))){
            if(productCategoryFilter<0||MerchantPosCategory.CODES[productCategoryFilter].equals(MerchantPosCategory.code(row)))
                filtered.add(row);
        }
        addProductRows(local,filtered,false);place(content,local,9);
    }
    private void chooseProductCategory() {
        String[] choices=new String[MerchantPosCategory.LABELS.length+1];
        choices[0]="Semua kategori";
        System.arraycopy(MerchantPosCategory.LABELS,0,choices,1,MerchantPosCategory.LABELS.length);
        new AlertDialog.Builder(this).setTitle("Kategori produk")
                .setSingleChoiceItems(choices,productCategoryFilter+1,(dialog,index)->{
                    productCategoryFilter=index-1;
                    catalogLimit=50;
                    dialog.dismiss();
                    render();
                }).setNegativeButton("Tutup",null).show();
    }
    private void exportProducts() {
        List<String[]> data=new ArrayList<>();
        for (JSONObject product:rows(array(book,"products"))) {
            java.math.BigDecimal cost=MerchantPosCost.unit(product);
            data.add(new String[]{label(product,""),product.optString("barcode"),product.optString("price"),
                    Long.toString(product.optLong("stock")),product.optString("tax"),cost==null?"":cost.toPlainString(),
                    Integer.toString(product.optInt("packSize",1)),cost==null?"":Long.toString(MerchantPosCost.valuation(cost,product.optLong("stock")))});
        }
        export("produk-kasir.csv",headings("products"),data);
    }
    private void divider(LinearLayout parent) {
        View line=new View(this);line.setBackgroundColor(LINE);
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,dp(1));params.topMargin=dp(7);
        parent.addView(line,params);
    }
    private void addProductRows(LinearLayout group,List<JSONObject> records,boolean linked) {
        if (records.isEmpty()) place(group,text(linked?"Belum ada menu Merchant.":"Belum ada produk di kategori ini.",13,INK,false),8);
        int count=0;
        for (JSONObject product:records) {
            if (++count>catalogLimit) {
                place(group,action("Tampilkan lebih banyak",0,()->{catalogLimit+=50;render();},false),7);break;
            }
            divider(group);place(group,productLine(product,linked,true),8);
        }
    }
    private LinearLayout productLine(JSONObject product,boolean linked,boolean manage) {
        LinearLayout line=horizontal();line.setGravity(Gravity.CENTER_VERTICAL);
        ImageView image=icon(linked?R.drawable.ic_merchant_bag:R.drawable.ic_merchant_package,ACCENT);
        image.setBackground(round(0xffe8f3ff,dp(8)));image.setClipToOutline(true);image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int size=manage?52:44;
        line.addView(image,new LinearLayout.LayoutParams(dp(size),dp(size)));
        byte[] imageBytes=MerchantPosProductActivity.photoBytes(product.optString("photo"));
        String remote=product.optString("image");
        Object source=imageBytes;
        if (linked && remote.startsWith("https://transiva.my.id/")) source=remote;
        if (source!=null) {
            image.setImageTintList(null);
            com.bumptech.glide.Glide.with(this).load(source).centerCrop()
                .placeholder(linked?R.drawable.ic_merchant_bag:R.drawable.ic_merchant_package)
                .error(linked?R.drawable.ic_merchant_bag:R.drawable.ic_merchant_package).into(image);
        }
        LinearLayout details=vertical();
        weight(line,details,8);
        details.addView(text(label(product,"Produk"),15,INK,true));
        place(details,text(rup(product.optLong("price"))+("kg".equals(product.optString("saleMeasure"))?" / kg":""),14,ACCENT,true),3);
        if(!linked&&"pcs".equals(product.optString("unit","pcs"))){
            for(JSONObject tier:rows(MerchantPosUnits.bulkTiers(product)))
                place(details,text(tier.optInt("qty")+" pcs · "+rup(tier.optLong("total")),12,0xff076347,true),2);
        }
        if(product.optInt("factor",1)>1)
            place(details,text("Isi "+product.optInt("factor")+" pcs",12,0xff465a76,false),2);
        boolean inStock=!product.isNull("stock")&&product.optLong("stock")>0;
        place(details,text(stock(product),12,inStock?0xff167844:0xff43526a,false),3);
        String reason=product.optString("reason");
        if (!reason.isEmpty()) {
            TextView status=text(reason,11,0xff875208,true);pad(status,6,3);
            status.setBackground(round(0xffffe6b4,dp(6)));
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-2,-2);params.topMargin=dp(4);details.addView(status,params);
        }
        String expiry=product.optString("expiresOn");
        if (!expiry.isEmpty()){
            boolean expired=expiry.compareTo(day(System.currentTimeMillis()))<0;
            place(details,text((expired?"Kedaluwarsa · ":"Kedaluwarsa ")+expiry,12,expired?0xffa33224:0xff43526a,expired),3);
        }
        if(product.optDouble("posDiscount",0)>0)
            place(details,text("Diskon Kasir "+NumberFormat.getNumberInstance(new Locale("id","ID")).format(product.optDouble("posDiscount"))+"%",12,ACCENT,true),3);
        if (manage) {
            String category=MerchantPosCategory.label(product);
            if(linked) category+=" · TransFood";
            else if(product.optBoolean("publishTransShop")) category+=" · Tayang di TransShop";
            place(details,text(category,12,ACCENT,true),4);
        }
        if (manage&&!linked) {
            java.math.BigDecimal unit=MerchantPosCost.unit(product);
            int packUnits=product.optInt("packSize",1);
            if(packUnits>1)place(details,text("1 pack/dus = "+packUnits+" pcs",12,0xff43526a,false),3);
            if(unit!=null)place(details,text("Modal stok "+rup(MerchantPosCost.valuation(unit,product.optLong("stock")))+
                    " · Rp "+unit.stripTrailingZeros().toPlainString()+("kg".equals(product.optString("saleMeasure"))?"/gram":"/pcs"),12,0xff43526a,false),3);
            place(details,text("Pajak "+NumberFormat.getNumberInstance(new Locale("id","ID")).format(product.optDouble("tax",0))+"%",12,0xff43526a,false),3);
            LinearLayout actions=horizontal();
            weight(actions,action("Edit",0,()->openProduct(product),Color.WHITE,ACCENT,ACCENT,44),0);
            if(!"kg".equals(product.optString("saleMeasure")))
                weight(actions,action("Resep",0,()->recipe(product),Color.WHITE,ACCENT,ACCENT,44),6);
            if(!isStaff()&&retailAvailable)
                place(details,action("Satuan, barcode & harga",0,()->retailProductSettings(product),false),5);
            place(details,actions,5);
        }
        return line;
    }
    private void openProduct(JSONObject product) {
        Intent intent=new Intent(this,MerchantPosProductActivity.class)
                .putExtra(MerchantPosProductActivity.PRODUCT,product==null?"{}":product.toString())
                .putExtra(MerchantPosProductActivity.OUTLET,outlet).putExtra("outlet_name",outletName()).putExtra("revision",revision)
                .putExtra("pos_owner",!isStaff());
        startActivityForResult(intent,PRODUCT_EDITOR);
    }
    private void receiveProduct(Intent data) {
        if (busy || book==null) {deferredProduct=data;return;}
        if (!outlet.equals(data.getStringExtra(MerchantPosProductActivity.OUTLET))) return;
        if (data.getIntExtra("revision",-1)!=revision){
            toast("Stok telah berubah. Buka kembali editor dari daftar produk.");return;
        }
        try {
            JSONObject values=new JSONObject(data.getStringExtra(MerchantPosProductActivity.PRODUCT));
            String id=values.getString("id");
            uniqueBarcode(book,values.optString("barcode"),id);
            commit(next->{
                uniqueBarcode(next,values.optString("barcode"),id);
                JSONObject existing=find(array(next,"products"),"id",id);
                if (existing==null) array(next,"products").put(values);
                else for (Iterator<String> keys=values.keys();keys.hasNext();) {
                    String key=keys.next();put(existing,key,values.opt(key));
                }
            },null);
        } catch(Exception problem) {
            toast(message(problem,"Produk belum dapat disimpan."));
            try {openProduct(new JSONObject(data.getStringExtra(MerchantPosProductActivity.PRODUCT)));}
            catch(Exception ignored){}
        }
    }
    private String singular(String key) {
        switch(key) {
            case "products":return "produk";case "people":return "pelanggan";case "staff":return "pegawai";
            case "materials":return "bahan baku";case "discounts":return "diskon";default:return "tipe order";
        }
    }
    private void entities(String key) {
        if ("types".equals(key)||"discounts".equals(key)){compactOptions(key);return;}
        if ("people".equals(key)) controls(key);
        place(content,action("Tambah "+singular(key),R.drawable.ic_merchant_plus,()->editEntity(key,null),true),8);
        for (JSONObject row:rows(array(book,key))) {
            String detail;
            switch(key) {
                case "people": detail=row.optString("phone")+" · "+row.optLong("points")+" poin · Diskon "+row.optDouble("member",0)+"%";break;
                case "staff": detail=row.optString("role")+" · "+row.optString("phone");break;
                case "materials": detail="Stok "+row.optDouble("stock",0)+" "+row.optString("unit");break;
                case "discounts": detail=row.optDouble("percent",0)+"%";break;
                default: detail="";
            }
            item(content,label(row,""),detail,action("Edit",0,()->editEntity(key,row),false));
        }
    }
    private void compactOptions(String key){
        boolean discount="discounts".equals(key);
        if(discount){
            LinearLayout pricing=card();
            pricing.addView(text("Harga paket per produk",15,INK,true));
            place(pricing,text("Atur jumlah pcs dan harga total. Stok tetap dihitung per pcs.",12,INK,false),4);
            place(pricing,action("Atur harga paket",0,this::choosePackageProduct,true),8);
            place(content,pricing,8);
        }
        LinearLayout heading=horizontal();
        weight(heading,text(discount?"Diskon transaksi":"Pilihan saat checkout",15,INK,true),0);
        heading.addView(action("Tambah",R.drawable.ic_merchant_plus,()->editEntity(key,null),true));
        place(content,heading,8);
        LinearLayout group=card();
        List<JSONObject> options=rows(array(book,key));
        if(options.isEmpty())group.addView(text("Belum ada "+singular(key)+".",13,INK,false));
        for(JSONObject option:options){
            if(group.getChildCount()>0)divider(group);
            String pct=NumberFormat.getNumberInstance(new Locale("id","ID")).format(option.optDouble("percent",0));
            LinearLayout row=horizontal();row.setMinimumHeight(dp(53));
            row.addView(icon(glyph(key),ACCENT),new LinearLayout.LayoutParams(dp(24),dp(24)));
            LinearLayout labels=vertical();labels.addView(text(label(option,""),15,INK,true));
            if(discount)place(labels,text(pct+"% potongan",13,ACCENT,true),3);
            weight(row,labels,9);
            row.addView(action("Edit",0,()->editEntity(key,option),Color.WHITE,ACCENT,LINE,44));
            place(group,row,5);
        }
        place(content,group,8);
    }
    private void choosePackageProduct(){
        if(requiresPin("products")){unlock(this::choosePackageProduct);return;}
        List<JSONObject> products=new ArrayList<>();
        List<String> labels=new ArrayList<>();
        for(JSONObject product:rows(array(book,"products"))){
            if("kg".equals(product.optString("saleMeasure")))continue;
            products.add(product);labels.add(label(product,"Produk"));
        }
        if(products.isEmpty()){toast("Tambahkan produk ecer di Produk & stok.");return;}
        new AlertDialog.Builder(this).setTitle("Pilih produk ecer")
                .setItems(labels.toArray(new String[0]),(dialog,index)->retailProductSettings(products.get(index)))
                .setNegativeButton("Tutup",null).show();
    }

    private void editEntity(String key,JSONObject original) {
        JSONObject old=original==null?new JSONObject():original;
        LinearLayout form=formBody();Map<String,EditText> fields=new LinkedHashMap<>();
        fields.put("name",field(form,"Nama "+singular(key),old.optString("name"),InputType.TYPE_CLASS_TEXT));
        int integer=InputType.TYPE_CLASS_NUMBER, decimal=integer|InputType.TYPE_NUMBER_FLAG_DECIMAL;
        switch(key) {
            case "people":
                fields.put("phone",field(form,"Nomor telepon (opsional)",old.optString("phone"),InputType.TYPE_CLASS_PHONE));
                fields.put("member",field(form,"Diskon anggota (%)",old.optString("member","0"),decimal));break;
            case "staff":
                fields.put("loginUsername",field(form,"Username login kasir (opsional)",old.optString("loginUsername"),InputType.TYPE_CLASS_TEXT));
                fields.put("role",field(form,"Jabatan",old.optString("role"),InputType.TYPE_CLASS_TEXT));
                fields.put("phone",field(form,"Nomor telepon (opsional)",old.optString("phone"),InputType.TYPE_CLASS_PHONE));break;
            case "materials":
                fields.put("unit",field(form,"Satuan (misalnya gram)",old.optString("unit"),InputType.TYPE_CLASS_TEXT));
                fields.put("stock",field(form,"Stok bahan",old.optString("stock","0"),decimal));break;
            case "discounts":
                fields.put("percent",field(form,"Potongan (%)",old.optString("percent","0"),decimal));break;
            default:
        }
        ask((original==null?"Tambah ":"Edit ")+singular(key),form,"Simpan",()->{
            String id=old.optString("id",UUID.randomUUID().toString());
            JSONObject values=record(id,required(fields.get("name")));
            for (Map.Entry<String,EditText> entry:fields.entrySet()) {
                String name=entry.getKey();EditText input=entry.getValue();
                switch(name) {
                    case "name":break;
                    case "price":put(values,name,integer(input,1,1000000000));break;
                    case "stock":put(values,name,"products".equals(key)?integer(input,0,999999):decimal(input,999999));break;
                    case "tax":case "member":case "percent":put(values,name,decimal(input,100));break;
                    case "loginUsername":
                        String login=entered(input);
                        if(login.length()>50)throw new IllegalArgumentException("Username melebihi 50 karakter.");
                        put(values,name,login);break;
                    case "barcode":case "phone":
                        String value=entered(input);
                        if (value.length()>("barcode".equals(name)?80:40)) throw new IllegalArgumentException("Isian terlalu panjang.");
                        put(values,name,value);break;
                    default:put(values,name,required(input));
                }
            }
            commit(next->{
                if ("products".equals(key)) uniqueBarcode(next,values.optString("barcode"),id);
                if("staff".equals(key)&&!values.optString("loginUsername").isEmpty())
                    for(JSONObject person:rows(array(next,"staff")))
                        if(!id.equals(person.optString("id"))&&values.optString("loginUsername").equalsIgnoreCase(person.optString("loginUsername")))
                            throw new IllegalArgumentException("Username login sudah ditautkan ke pegawai lain.");
                JSONObject target=find(array(next,key),"id",id);
                if (target==null) array(next,key).put(values);
                else for (Iterator<String> keys=values.keys();keys.hasNext();) {
                    String name=keys.next();put(target,name,values.opt(name));
                }
            },null);
        });
    }
    private void uniqueBarcode(JSONObject next,String barcode,String id) {
        if (barcode.isEmpty()) return;
        for (JSONObject product:rows(array(next,"products"))) {
            boolean other=!id.equals(product.optString("id"));
            if ((other&&barcode.equals(product.optString("barcode")))||barcode.equals(product.optString("packBarcode"))
                    ||barcode.equals(product.optString("caseBarcode"))) throw new IllegalArgumentException("Barcode sudah digunakan.");
        }
    }
    private void recipe(JSONObject product) {
        List<JSONObject> materials=rows(array(book,"materials"));
        if (materials.isEmpty()) {toast("Tambahkan bahan baku dahulu.");return;}
        LinearLayout form=formBody();Map<String,EditText> entries=new LinkedHashMap<>();
        JSONObject old=product.optJSONObject("recipe");
        for (JSONObject material:materials) {
            String id=material.optString("id");entries.put(id,field(form,label(material,"")+" ("+material.optString("unit")+")",
                    old==null?"0":old.optString(id,"0"),InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL));
        }
        ask("Resep "+label(product,"produk"),form,"Simpan",()->{
            JSONObject recipe=new JSONObject();
            for (Map.Entry<String,EditText> row:entries.entrySet()) {
                double qty=Math.round(decimal(row.getValue(),100000)*1000)/1000.0;
                if (qty>0) put(recipe,row.getKey(),qty);
            }
            commit(next->put(find(array(next,"products"),"id",product.optString("id")),"recipe",recipe),null);
        });
    }
    private void cash() {
        if(writable&&retailAvailable&&!isStaff())
            place(content,action("Buka atau tutup shift",glyph("cash"),()->go("shift"),false),7);
        String date=day(System.currentTimeMillis());long cash=0, refunds=0;
        for (JSONObject sale:rows(array(book,"sales"))) {
            String method=sale.optString("method");
            if("cash".equals(method)&&date.equals(day(sale.optLong("at"))))cash+=sale.optLong("total");
            if(!"qris".equals(method)&&sale.optLong("voidAt")>0&&date.equals(day(sale.optLong("voidAt"))))
                refunds+=sale.optLong("voidRefund");
        }
        long settlements=sum(array(book,"payments"),"amount",date), expenses=sum(array(book,"expenses"),"amount",date);
        JSONObject opening=book.optJSONObject("cashOpening");
        long initial=opening==null?0:opening.optLong(date);
        place(content,metric("Perkiraan saldo laci",rup(initial+cash+settlements-expenses-refunds),glyph("cash")),8);
        place(content,metric("Penjualan tunai",rup(cash),0),7);place(content,metric("Pelunasan kasbon tunai",rup(settlements),0),7);
        place(content,metric("Pengeluaran hari ini",rup(expenses),0),7);
        if(refunds>0) place(content,metric("Pengembalian tunai hari ini",rup(refunds),0),7);
        if(writable){
        place(content,action("Modal awal · "+rup(initial),0,()->{
            LinearLayout form=formBody();EditText amount=field(form,"Modal kas (Rp)",Long.toString(initial),InputType.TYPE_CLASS_NUMBER);
            ask("Modal awal",form,"Simpan",()->{
                long value=integer(amount,0,1000000000);
                commit(next->{
                    JSONObject hours=next.optJSONObject("cashOpening");
                    if (hours==null) {hours=new JSONObject();put(next,"cashOpening",hours);}
                    put(hours,date,value);
                },null);
            });
        },false),7);
        place(content,action("Catat pengeluaran",0,()->{
            LinearLayout form=formBody();EditText name=field(form,"Keperluan","",InputType.TYPE_CLASS_TEXT);
            EditText amount=field(form,"Jumlah (Rp)","",InputType.TYPE_CLASS_NUMBER);
            ask("Pengeluaran tunai",form,"Simpan",()->{
                JSONObject row=record(UUID.randomUUID().toString(),required(name))
                        .put("amount",integer(amount,1,1000000000)).put("at",System.currentTimeMillis());
                commit(next->array(next,"expenses").put(row),null);
            });
        },true),7);
        }
        List<JSONObject> records=rows(array(book,"expenses"));Collections.reverse(records);
        for (JSONObject expense:records.subList(0,Math.min(60,records.size())))
            item(content,label(expense,""),format("dd MMM HH:mm",expense.optLong("at"))+" · "+rup(expense.optLong("amount")),null);
    }
    private String reportMonth="";
    private void report() {
        if (reportMonth.isEmpty()) reportMonth=day(System.currentTimeMillis()).substring(0,7);
        place(content,action("Bulan laporan · "+reportMonth,0,()->{
            LinearLayout form=formBody();EditText month=field(form,"Bulan (YYYY-MM)",reportMonth,InputType.TYPE_CLASS_TEXT);
            ask("Periode laporan",form,"Terapkan",()->{
                String value=entered(month);
                if (!value.matches("[0-9]{4}-(0[1-9]|1[0-2])")) throw new IllegalArgumentException("Gunakan format YYYY-MM.");
                reportMonth=value;render();
            });
        },false),7);
        MerchantPosReportSummary report=MerchantPosReportSummary.build(reportSales(),reportMonth,this::day);
        Map<String,Long> daily=report.daily;
        place(content,metric("Total penjualan · "+report.export.size()+" transaksi",rup(report.total),glyph("report")),7);
        place(content,metric("Pajak produk",rup(report.tax),0),7);place(content,metric("Diskon",rup(report.discount),0),7);
        if(report.known>0){
            place(content,metric("Modal · "+report.known+" transaksi",rup(report.cost),0),7);
            place(content,metric("Laba kotor tercatat",rup(report.profit),0),7);
        }
        place(content,text("Tren harian",17,INK,true),12);
        long peak=Math.max(1,daily.values().stream().mapToLong(Long::longValue).max().orElse(0));
        for (Map.Entry<String,Long> entry:daily.entrySet()) {
            place(content,text(entry.getKey()+"   "+rup(entry.getValue()),13,INK,false),6);
            ProgressBar bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
            bar.setMax(1000);bar.setProgress((int)Math.round(1000.0*entry.getValue()/peak));place(content,bar,2);
        }
        place(content,action("Ekspor laporan CSV",0,()->export("laporan-penjualan.csv",
                new String[]{"tanggal","id","kasir","kasir_id","metode","subtotal","diskon","pajak","poin_rp","total","modal","laba_kotor"},report.export),false),8);
    }
    private void outlets() {
        for (JSONObject branch:rows(branches)) item(content,label(branch,"Outlet"),
                outlet.equals(branch.optString("id"))?"Outlet aktif":"Outlet Merchant",null);
        if (!isStaff()) {
            place(content,action("Pilih outlet",glyph("outlets"),this::chooseOutlet,true),8);
            place(content,action("Kelola cabang Merchant",0,()->open(MerchantBranchesActivity.class),false),7);
        }
        place(content,action("Segarkan outlet",0,()->load(true),false),7);
    }
    private void plan() {
        if(!isStaff())place(content,action("🔒 Atur kunci menu Kasir",0,this::configureLocks,false),8);
        String until=plan==null?"":plan.optString("ends_on");
        item(content,"Premium Merchant",until.isEmpty()?"Hubungi pengelola Transiva untuk informasi paket.":"Aktif sampai "+until,null);
    }
    private LinearLayout personRow(String person,String subtitle,int statusColor,View control) {
        LinearLayout row=horizontal();row.setMinimumHeight(dp(52));
        String symbol=person.isEmpty()?"?":new String(Character.toChars(person.codePointAt(0))).toUpperCase(Locale.ROOT);
        TextView initial=center(text(symbol,17,INK,true));initial.setBackground(round(0xffd5e8ff,dp(25)));
        row.addView(initial,new LinearLayout.LayoutParams(dp(36),dp(36)));
        LinearLayout details=vertical();details.addView(text(person,15,INK,true));
        if (!subtitle.isEmpty()) place(details,text(subtitle,12,statusColor,false),3);
        weight(row,details,8);
        if (control!=null) row.addView(control);
        return row;
    }
    private String maskPhone(String phone) {
        String digits=phone.replaceAll("[^0-9]","");
        if (digits.length()>=9) return digits.substring(0,4)+" •••• "+digits.substring(digits.length()-4);
        return digits.isEmpty()?"":"••••";
    }
    private void employees() {
        List<JSONObject> people=rows(array(book,"staff"));
        LinearLayout heading=horizontal(), description=vertical();
        description.addView(text("Pegawai",22,INK,true));
        place(description,text(people.size()+" pegawai",13,0xff43526a,false),3);
        weight(heading,description,0);
        heading.addView(action("Tambah",R.drawable.ic_merchant_plus,()->editEntity("staff",null),true));
        place(content,heading,13);
        place(content,action(menuLabelFor("sales","Lihat penjualan kasir"),glyph("report"),()->openSales("","Semua kasir"),true),8);
        LinearLayout group=card();
        if (people.isEmpty()) group.addView(text("Belum ada pegawai.",13,INK,false));
        for (JSONObject person:people) {
            if (group.getChildCount()>0) divider(group);
            String role=person.optString("role"), phone=maskPhone(person.optString("phone"));
            String subtitle=phone.isEmpty()?role:role.isEmpty()?phone:role+"\n"+phone;
            place(group,personRow(label(person,"Pegawai"),subtitle,0xff43526a,
                    action("Edit",0,()->editEntity("staff",person),Color.WHITE,ACCENT,ACCENT,44)),4);
            place(group,action(menuLabelFor("sales","Lihat penjualan "+label(person,"pegawai")),glyph("report"),
                    ()->openSales("staff:"+person.optString("id"),label(person,"Pegawai")),false),4);
        }
        place(content,group,10);
        String identity=isStaff()?username():"Pemilik outlet";
        place(content,action(menuLabelFor("sales","Penjualan saya"),glyph("report"),()->openSales(isStaff()?"login:"+username():"owner",identity),false),8);
        place(content,action("Buka absensi",glyph("attendance"),()->go("attendance"),Color.WHITE,ACCENT,LINE,44),10);
    }
    private void openSales(String key,String staffName){
        if(requiresPin("sales")){unlock(()->{deferredSalesKey=key;deferredSalesName=staffName;load(false);});return;}
        startActivity(new Intent(this,MerchantPosSalesActivity.class)
                .putExtra("outlet",outlet).putExtra("staff_key",key).putExtra("staff_name",staffName).putExtra("pos_grant",grant));
    }
    private boolean requiresPin(String screen){
        if("supplier".equals(screen)||"reorder".equals(screen)||("shift".equals(screen)&&!isStaff())){
            boolean locked=lockedMenus.contains("products")||lockedMenus.contains("finance");
            return locked&&!MerchantPosAccess.valid(grant);
        }
        return lockedMenus.contains(MerchantPosAccess.category(screen))&&!MerchantPosAccess.valid(grant);
    }
    private String menuLabel(String key){return menuLabelFor(key,titleOf(key));}
    private String menuLabelFor(String key,String label){
        return requiresPin(key)?"🔒 "+label:label;
    }
    private void unlock(Runnable complete){
        LinearLayout form=formBody();
        EditText pin=field(form,"PIN Pemilik","",InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        ask("Buka menu Kasir",form,"Buka",()->{
            String value=entered(pin);
            if(!value.matches("[0-9]{6}"))throw new IllegalArgumentException("Masukkan PIN 6 angka.");
            JSONObject input=new JSONObject().put("pin",value);
            access("unlock",input,result->{
                grant=result.optString("grant");
                if(!MerchantPosAccess.valid(grant)){toast("PIN perlu diverifikasi ulang.");return;}
                grantTimer.removeCallbacks(expirePin);
                grantTimer.postDelayed(expirePin,Long.parseLong(grant.substring(0,10))*1000L-System.currentTimeMillis());
                complete.run();
            });
        });
    }
    private void configureLocks(){
        if(isStaff())return;
        LinearLayout fields=formBody();
        EditText current=pinConfigured?field(fields,"PIN menu saat ini","",InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_VARIATION_PASSWORD):null;
        EditText next=field(fields,pinConfigured?"PIN baru (opsional)":"Buat PIN 6 angka","",InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        String[] keys={"finance","products","team","pricing"};
        String[] labels={"Laporan, riwayat dan rekap kas","Produk, stok dan bahan","Pegawai dan absensi","Diskon dan tipe order"};
        CheckBox[] checks=new CheckBox[keys.length];
        for(int i=0;i<keys.length;i++){checks[i]=new CheckBox(this);checks[i].setText(labels[i]);checks[i].setChecked(lockedMenus.contains(keys[i]));fields.addView(checks[i]);}
        ask("Kunci menu outlet",fields,"Simpan",()->{
            String value=entered(next);
            if((current==null||!value.isEmpty())&&!value.matches("[0-9]{6}"))throw new IllegalArgumentException("PIN harus 6 angka.");
            JSONArray locks=new JSONArray();for(int i=0;i<keys.length;i++)if(checks[i].isChecked())locks.put(keys[i]);
            access("configure",new JSONObject().put("pin",current==null?"":entered(current)).put("newPin",value).put("locks",locks),result->{grant="";load(false);});
        });
    }
    private void access(String action,JSONObject payload,java.util.function.Consumer<JSONObject> complete){
        if(busy||pending!=null)return;
        String selected=outlet;
        busy=true;
        worker.execute(()->{
            try{
                JSONObject response=checked(postJson(endpoint(selected)+"&access="+action,payload));
                runOnUiThread(()->{if(alive()){busy=false;if(outlet.equals(selected))complete.accept(response);}});
            }catch(Exception error){runOnUiThread(()->{if(alive()){busy=false;toast(message(error,"PIN belum dapat diperiksa."));}});}
        });
    }
    private void attendance() {
        List<JSONObject> team=rows(array(book,"staff"));
        List<JSONObject> shifts=rows(array(book,"attendance"));Collections.reverse(shifts);
        Map<String,JSONObject> active=new LinkedHashMap<>();
        for (JSONObject item:shifts) if (item.isNull("end")) active.putIfAbsent(item.optString("staff"),item);
        long now=System.currentTimeMillis();
        place(content,text(format("dd MMMM yyyy",now),13,0xff43526a,false),3);
        int working=0;for (JSONObject person:team) if (active.containsKey(person.optString("id"))) working++;
        LinearLayout totals=horizontal();
        weight(totals,metric("● Sedang bekerja",Integer.toString(working),0),0);
        weight(totals,metric("● Di luar shift",Integer.toString(team.size()-working),0),6);
        place(content,totals,8);place(content,text("Status shift",17,INK,true),11);
        if (team.isEmpty()) place(content,action("Kelola pegawai",0,()->go("staff"),false),7);
        else {
            LinearLayout group=card();
            for (JSONObject person:team) {
                if (group.getChildCount()>0) divider(group);
                String id=person.optString("id");
                JSONObject shift=active.get(id);
                String status=shift==null?"Di luar shift":"Masuk "+attendanceTime(shift.optLong("at"),now);
                View mark=action(shift==null?"Catat masuk":"Catat pulang",0,()->commit(next->{
                    long timestamp=System.currentTimeMillis();
                    if (shift==null) array(next,"attendance").put(record(UUID.randomUUID().toString(),label(person,"Pegawai"))
                            .put("staff",id).put("at",timestamp));
                    else put(find(array(next,"attendance"),"id",shift.optString("id")),"end",timestamp);
                },null),shift==null?ACCENT:Color.WHITE,shift==null?Color.WHITE:ACCENT,ACCENT,44);
                place(group,personRow(label(person,"Pegawai"),status,shift==null?0xff43526a:0xff167844,mark),4);
            }
            place(content,group,7);
        }
        place(content,text("Riwayat absensi",17,INK,true),12);
        String previous="";int shown=0;
        for (JSONObject shift:shifts) {
            if (shift.isNull("end")) continue;
            if (++shown>60) break;
            long start=shift.optLong("at"), end=shift.optLong("end");
            String date=day(start);
            if (!date.equals(previous)) {place(content,text(format("dd MMMM yyyy",start),13,0xff43526a,false),6);previous=date;}
            TextView done=text("Selesai",11,0xff167844,true);pad(done,6,4);done.setBackground(round(0xffe0f5e9,dp(6)));
            LinearLayout line=card();line.addView(personRow(label(shift,"Pegawai"),
                    "Masuk "+format("HH.mm",start)+" · Pulang "+attendanceTime(end,start),0xff43526a,done));
            place(content,line,6);
        }
        if (shown==0) place(content,text("Belum ada shift yang selesai.",13,0xff43526a,false),6);
    }
    private String attendanceTime(long timestamp,long reference) {
        return format(day(timestamp).equals(day(reference))?"HH.mm":"dd MMM HH.mm",timestamp);
    }
    private void surveys() {
        place(content,action("Catat survei",0,()->{
            LinearLayout form=formBody();List<JSONObject> people=rows(array(book,"people"));people.add(0,record("","Anonim"));
            Spinner customer=select(form,"Pelanggan",people);
            EditText score=field(form,"Nilai 1–5","5",InputType.TYPE_CLASS_NUMBER), note=field(form,"Masukan (opsional)","",InputType.TYPE_CLASS_TEXT);
            ask("Survei pelanggan",form,"Simpan",()->{
                JSONObject person=selected(people,customer);String detail=entered(note);
                if (detail.length()>350) throw new IllegalArgumentException("Masukan maksimal 350 karakter.");
                JSONObject row=record(UUID.randomUUID().toString(),label(person,"Anonim")).put("customer",person.optString("id"))
                        .put("note",detail).put("score",integer(score,1,5)).put("at",System.currentTimeMillis());
                commit(next->array(next,"surveys").put(row),null);
            });
        },true),7);
        List<JSONObject> results=rows(array(book,"surveys"));Collections.reverse(results);
        if (!results.isEmpty()) place(content,metric("Rata-rata kepuasan",
                String.format(new Locale("id","ID"),"%.1f / 5",results.stream().mapToInt(r->r.optInt("score")).average().orElse(0)),0),7);
        for (JSONObject row:results) item(content,label(row,"Anonim")+" · "+row.optInt("score")+"/5",row.optString("note"),null);
    }
    private void qris() {
        place(content,text("QRIS statis resmi milik outlet. Dana dikonfirmasi manual saat transaksi.",13,INK,false),8);
        showQr(content);
        if (!isStaff()) {
            place(content,action("Pasang gambar QRIS",0,()->pickFile(QR,"image/*"),true),8);
            if (book.has("qrImage")) place(content,action("Hapus gambar QRIS",0,()->confirm("Hapus QRIS?","Gambar QRIS outlet akan dihapus.",()->commit(next->next.remove("qrImage"),null)),false),7);
        }
    }
    private void showQr(LinearLayout parent) {
        String image=book.optString("qrImage");
        if (!image.startsWith("data:image/jpeg;base64,")) return;
        try {
            byte[] bytes=android.util.Base64.decode(image.substring(23),android.util.Base64.DEFAULT);
            android.graphics.Bitmap bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.length);
            if (bitmap==null) return;
            ImageView view=new ImageView(this);view.setImageBitmap(bitmap);view.setScaleType(ImageView.ScaleType.FIT_CENTER);
            view.setContentDescription("QRIS outlet "+outletName());parent.addView(view,new LinearLayout.LayoutParams(-1,dp(180)));
        } catch (IllegalArgumentException ignored) {}
    }

    private void scan() {
        if(!"sale".equals(screen)){MerchantPosScanActivity.launch(this);return;}
        prepareScanSound();
        new AlertDialog.Builder(this).setTitle("Pilih scanner").setItems(new String[]{"Kamera perangkat ini","Scanner eksternal · USB / Bluetooth HID"},(dialog,which)->{
            if(which==0&&checkSelfPermission(android.Manifest.permission.CAMERA)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
                requestPermissions(new String[]{android.Manifest.permission.CAMERA},731);return;
            }
            scanMode=which==0?"camera":"external";cameraSelection.torch=false;scanCamera.reset();externalCode.setLength(0);render();
        }).show();
    }
    private void scanSale(){
        LinearLayout panel=card(), row=horizontal(), details=vertical();
        details.addView(text("camera".equals(scanMode)?"Scan dengan kamera":"Scanner eksternal",16,INK,true));
        TextView scanStatus=text("camera".equals(scanMode)?"Mencari barcode…":"Gunakan scanner USB OTG atau Bluetooth yang terhubung sebagai keyboard.",12,INK,false);
        place(details,scanStatus,4);
        place(details,action("Ganti mode",0,this::scan,false),5);
        place(details,action("Kembali ke katalog",0,()->{scanMode="";cameraSelection.torch=false;render();},false),5);
        if("external".equals(scanMode))place(details,action("Pengaturan Bluetooth",0,()->{
            try{startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS));}
            catch(android.content.ActivityNotFoundException error){toast("Buka Pengaturan Bluetooth Android.");}
        },false),5);
        weight(row,details,0);
        if("camera".equals(scanMode)){
            if(checkSelfPermission(android.Manifest.permission.CAMERA)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
                scanMode="";sale();return;
            }
            cameraScanner=new MerchantSmartScanner(this,cameraSelection,value->{
                if(!foreground||busy||pending!=null||!"camera".equals(scanMode))return;
                if(scanCamera.accepts(value,android.os.SystemClock.elapsedRealtime()))scanResult(value,true);
            },scanStatus::setText);
            place(details,cameraScanner.cameraControls(true),4);
            int previewWidth=dp(screenWidthDp()<360?120:160);
            row.addView(cameraScanner,new LinearLayout.LayoutParams(previewWidth,previewWidth*3/4));
        }
        panel.addView(row);
        place(content,panel,8);
        if(cameraScanner!=null&&foreground)cameraScanner.start();
        place(content,text("Daftar belanja",18,INK,true),10);
        saleResults=vertical();place(content,saleResults,4);fillScanned(saleResults);
        checkoutBar=checkoutPanel();
    }
    private void fillScanned(LinearLayout list){
        list.removeAllViews();
        showMissingProducts(list);
        if(cart.isEmpty())list.addView(text("Belum ada barang. Scan barcode untuk menambahkan.",13,INK,false));
        for(Map.Entry<String,Integer> entry:cart.items().entrySet()){
            String id=entry.getKey();int quantity=entry.getValue();JSONObject product=product(book,id);if(product==null)continue;
            LinearLayout card=card(), row=productLine(product,id.startsWith("menu:"),false);
            attachQuantity(card,row,product,id,quantity);
            place(list,card,5);
        }
    }
    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event){
        if("sale".equals(screen)&&"external".equals(scanMode)&&foreground&&!busy&&pending==null
                && (event.getSource()&android.view.InputDevice.SOURCE_KEYBOARD)==android.view.InputDevice.SOURCE_KEYBOARD
                && !(getCurrentFocus() instanceof EditText)){
            int key=event.getKeyCode();
            if(key==android.view.KeyEvent.KEYCODE_ENTER||key==android.view.KeyEvent.KEYCODE_NUMPAD_ENTER||key==android.view.KeyEvent.KEYCODE_TAB){
                if(externalCode.length()==0)return super.dispatchKeyEvent(event);
                if(event.getAction()==android.view.KeyEvent.ACTION_UP){String value=externalCode.toString();externalCode.setLength(0);scanResult(value,true);}
                return true;
            }
            int code=event.getUnicodeChar();
            if(code>=33&&code<127){
                if(event.getAction()==android.view.KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0){
                    if(externalCode.length()<80)externalCode.append((char)code);else externalCode.setLength(0);
                }
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }
    private void prepareScanSound() {
        if (scanSoundPool != null) return;
        try {
            AudioAttributes attributes = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();
            scanSoundPool = new SoundPool.Builder().setMaxStreams(1)
                    .setAudioAttributes(attributes).build();
            scanSoundPool.setOnLoadCompleteListener((pool, sample, status) -> {
                if (pool == scanSoundPool && sample == scanBeep) scanBeepReady = status == 0;
            });
            scanBeep = scanSoundPool.load(this, R.raw.pos_scan_beep, 1);
        } catch (RuntimeException error) {
            if (scanSoundPool != null) scanSoundPool.release();
            scanSoundPool = null;
            scanBeepReady = false;
        }
    }

    private void scanSound() {
        try {
            if (scanBeepReady && scanSoundPool != null
                    && scanSoundPool.play(scanBeep, .9f, .9f, 1, 0, 1f) != 0) return;
        } catch (RuntimeException ignored) {}
        try {
            if (scanTone == null) scanTone = new ToneGenerator(AudioManager.STREAM_MUSIC, 75);
            scanTone.startTone(ToneGenerator.TONE_PROP_BEEP, 70);
        } catch (RuntimeException ignored) {}
    }

    private void scanResult(String value,boolean fromScanner) {
        if ("products".equals(screen)&&book!=null&&!busy&&pending==null){
            String code=value.trim();
            if(code.isEmpty()||code.length()>80){toast("Barcode tidak valid.");return;}
            JSONObject existing=find(array(book,"products"),"barcode",code);
            if(existing==null)existing=find(array(book,"products"),"packBarcode",code);
            if(existing==null)existing=find(array(book,"products"),"caseBarcode",code);
            if(existing!=null)openProduct(existing);
            else try{openProduct(new JSONObject().put("barcode",code));}
            catch(org.json.JSONException failure){toast("Barcode belum dapat diisi.");}
            return;
        }
        if (!"sale".equals(screen)||book==null||busy||pending!=null) return;
        String code=value.trim();
        if(code.isEmpty())return;
        for (JSONObject item:productsList()) {
            String id=item.optString("id");
            if(code.equals(item.optString("barcode"))){
                if("kg".equals(item.optString("saleMeasure")))weigh(MerchantPosUnits.key(id,"kg"),fromScanner);
                else add(id,1,fromScanner);
                return;
            }
            if(code.equals(item.optString("packBarcode"))){
                add(MerchantPosUnits.key(id,"pack"),1,fromScanner);
                return;
            }
            if(code.equals(item.optString("caseBarcode"))){
                add(MerchantPosUnits.key(id,"dus"),1,fromScanner);
                return;
            }
        }
        if (fromScanner) toast("Barcode belum terdaftar.");
    }
    private String[] headings(String kind) {
        return "products".equals(kind)?new String[]{"nama","barcode","harga","stok","pajak","modal_per_pcs","isi_pack","total_modal_stok"}
                :new String[]{"nama","telepon","diskon_anggota"};
    }
    private void controls(String kind) {
        LinearLayout row=horizontal();
        weight(row,action("Template CSV",0,()->export("template-"+kind+".csv",headings(kind),Collections.emptyList()),false),0);
        weight(row,action("Impor CSV",0,()->{importKind=kind;pickFile(IMPORT,"*/*");},false),6);
        place(content,row,7);
    }
    private void pickFile(int request,String mime) {
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType(mime).addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(intent,request);
    }
    private void export(String filename,String[] columns,List<String[]> data) {
        StringBuilder csv=new StringBuilder();
        appendCsv(csv,columns);
        for (String[] line:data) appendCsv(csv,line);
        if (csv.toString().getBytes(StandardCharsets.UTF_8).length>LIMIT) {toast("File melebihi batas ekspor.");return;}
        exportText=csv.toString();
        Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/csv").addCategory(Intent.CATEGORY_OPENABLE);
        intent.putExtra(Intent.EXTRA_TITLE,filename);startActivityForResult(intent,EXPORT);
    }
    private void appendCsv(StringBuilder csv,String[] fields) {
        for (int i=0;i<fields.length;i++) {
            if (i>0) csv.append(',');
            String value=fields[i];
            if (value.matches("(?s)^(\\s*[=+\\-@]|[\\t\\r\\n]).*")&&!value.matches("-[0-9]+")) value="'"+value;
            csv.append('"').append(value.replace("\"","\"\"")).append('"');
        }
        csv.append("\r\n");
    }
    private List<List<String>> parseCsv(String text) {
        List<List<String>> rows=new ArrayList<>();List<String> row=new ArrayList<>();StringBuilder field=new StringBuilder();
        if (text.startsWith("\ufeff")) text=text.substring(1);
        boolean quoted=false,closed=false;
        for (int i=0;i<text.length();i++) {
            char ch=text.charAt(i);
            if (quoted) {
                if (ch=='"' && i+1<text.length() && text.charAt(i+1)=='"') { field.append('"');i++; }
                else if (ch=='"') {quoted=false;closed=true;}
                else field.append(ch);
            } else if (ch=='"' && field.length()==0 && !closed) quoted=true;
            else if (ch==',' || ch=='\n' || ch=='\r') {
                row.add(field.toString().trim());field.setLength(0);closed=false;
                if (ch!=',') {
                    if (ch=='\r' && i+1<text.length() && text.charAt(i+1)=='\n') i++;
                    if (row.stream().anyMatch(v->!v.isEmpty())) rows.add(row);
                    row=new ArrayList<>();
                }
            } else if (closed || ch=='"') throw new IllegalArgumentException("Tanda kutip CSV tidak valid.");
            else field.append(ch);
        }
        if (quoted) throw new IllegalArgumentException("Tanda kutip CSV belum ditutup.");
        row.add(field.toString().trim());
        if (row.stream().anyMatch(v->!v.isEmpty())) rows.add(row);
        return rows;
    }
    private double csvValue(String value,long min,long max,boolean fraction) {
        if (!value.matches(fraction?"[0-9]+(\\.[0-9]{1,2})?":"[0-9]+")) throw new IllegalArgumentException("Format angka tidak valid.");
        double number=Double.parseDouble(value);
        if (number<min || number>max) throw new IllegalArgumentException("Angka berada di luar batas.");
        return number;
    }
    private void importCsv(String kind,String text) {
        if (book==null || busy || pending!=null) return;
        try {
            List<List<String>> records=parseCsv(text);
            if (records.size()<2 || records.size()>301) throw new IllegalArgumentException("Gunakan template CSV Kasir dengan 1–300 baris.");
            List<String> header=records.remove(0);
            boolean products="products".equals(kind);
            boolean legacy=products&&header.equals(Arrays.asList("nama","barcode","harga","stok","pajak"));
            if (!legacy&&!header.equals(Arrays.asList(headings(kind)))) throw new IllegalArgumentException("Kolom CSV tidak sesuai template.");
            String importer=username();
            confirm("Impor "+records.size()+" baris?","Outlet "+outletName()+" · Kasir "+importer,()->commit(next->{
                int line=1;
                for (List<String> source:records) {
                    line++;
                    try {
                        if (source.size()!=header.size() || source.get(0).isEmpty() || source.get(0).length()>120)
                            throw new IllegalArgumentException("Kolom atau nama tidak valid.");
                        JSONObject row=record(UUID.randomUUID().toString(),source.get(0));
                        String code=source.get(1);
                        if ("products".equals(kind)) {
                            if (code.length()>80) throw new IllegalArgumentException("Barcode terlalu panjang.");
                            uniqueBarcode(next,code,"");
                            row.put("barcode",code).put("price",(long)csvValue(source.get(2),1,1000000000,false))
                                    .put("stock",(int)csvValue(source.get(3),0,999999,false)).put("tax",csvValue(source.get(4),0,100,true))
                                    .put("importedBy",importer);
                            if(!legacy){
                                String cost=source.get(5);
                                if(!cost.isEmpty()&&MerchantPosCost.unit(new JSONObject().put("unitCost",cost))==null)
                                    throw new IllegalArgumentException("Modal per pcs tidak valid.");
                                if(!cost.isEmpty())row.put("unitCost",new java.math.BigDecimal(cost).toPlainString());
                                if(!source.get(6).isEmpty())row.put("packSize",(long)csvValue(source.get(6),1,999999,false));
                            }
                        } else {
                            if (code.length()>40) throw new IllegalArgumentException("Nomor terlalu panjang.");
                            row.put("phone",code).put("member",csvValue(source.get(2),0,100,true)).put("points",0);
                        }
                        array(next,kind).put(row);
                    } catch (IllegalArgumentException error) {throw new IllegalArgumentException("Baris "+line+" · "+error.getMessage());}
                }
            },null));
        } catch (IllegalArgumentException error) {toast(error.getMessage());}
    }
    @Override protected void onActivityResult(int code,int status,Intent data) {
        super.onActivityResult(code,status,data);
        IntentResult scan=IntentIntegrator.parseActivityResult(code,status,data);
        if (scan!=null) {
            if(scanBarcodeTarget!=null){
                if(scan.getContents()!=null)scanBarcodeTarget.setText(scan.getContents().trim());
                scanBarcodeTarget=null;
                return;
            }
            if (scan.getContents()!=null) {
                if (busy||book==null) deferredBarcode=scan.getContents();
                else scanResult(scan.getContents(),true);
            }
            return;
        }
        if (status!=RESULT_OK || data==null || !alive()) return;
        if (code==PRODUCT_EDITOR) {receiveProduct(data);return;}
        if (code==CHECKOUT) {receiveCheckout(data);return;}
        if (data.getData()==null) return;
        if (code!=IMPORT && code!=QR && code!=EXPORT) return;
        Uri uri=data.getData();String kind=importKind,csv=exportText,selected=outlet;
        if (code==EXPORT) exportText="";
        worker.execute(()->{
            try {
                if (code==EXPORT) {
                    try (OutputStream output=getContentResolver().openOutputStream(uri)) {
                        if (output==null) throw new IOException("File tidak dapat ditulis.");
                        output.write(csv.getBytes(StandardCharsets.UTF_8));
                    }
                    runOnUiThread(()->{if (alive()) toast("CSV tersimpan.");});
                } else {
                    String result=code==QR?readQr(uri):readCsv(uri);
                    runOnUiThread(()->{
                        if (!alive() || !outlet.equals(selected)) return;
                        if (code==QR && !isStaff()) commit(next->put(next,"qrImage",result),null);
                        else if (code==IMPORT && ("products".equals(kind)||"people".equals(kind))) importCsv(kind,result);
                    });
                }
            } catch (Exception error) {runOnUiThread(()->{if (alive()) toast("File belum dapat diproses.");});}
        });
    }
    private String readCsv(Uri uri) throws IOException {
        try (InputStream input=getContentResolver().openInputStream(uri);ByteArrayOutputStream bytes=new ByteArrayOutputStream()) {
            if (input==null) throw new IOException("File tidak dapat dibuka.");
            byte[] buffer=new byte[8192];int length;
            while ((length=input.read(buffer))!=-1) {
                if (bytes.size()+length>LIMIT) throw new IOException("CSV terlalu besar.");
                bytes.write(buffer,0,length);
            }
            return new String(bytes.toByteArray(),StandardCharsets.UTF_8);
        }
    }
    private String readQr(Uri uri) throws IOException {
        BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;
        try (InputStream in=getContentResolver().openInputStream(uri)) {BitmapFactory.decodeStream(in,null,bounds);}
        if (bounds.outHeight<120||bounds.outWidth<120||bounds.outHeight>10000||bounds.outWidth>10000) throw new IOException("Ukuran QRIS tidak sesuai.");
        BitmapFactory.Options options=new BitmapFactory.Options();options.inSampleSize=1;
        while (Math.max(bounds.outHeight,bounds.outWidth)/options.inSampleSize>1200) options.inSampleSize*=2;
        android.graphics.Bitmap bitmap;
        try (InputStream in=getContentResolver().openInputStream(uri)) {bitmap=BitmapFactory.decodeStream(in,null,options);}
        if (bitmap==null) throw new IOException("Gambar tidak valid.");
        try (ByteArrayOutputStream bytes=new ByteArrayOutputStream()) {
            if (!bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG,90,bytes)||bytes.size()>LIMIT) throw new IOException("Gambar terlalu besar.");
            return "data:image/jpeg;base64,"+android.util.Base64.encodeToString(bytes.toByteArray(),android.util.Base64.NO_WRAP);
        } finally {bitmap.recycle();}
    }
}
