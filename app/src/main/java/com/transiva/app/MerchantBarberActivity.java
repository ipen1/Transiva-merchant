package com.transiva.app;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Button;
import org.json.JSONArray;
import org.json.JSONObject;

public final class MerchantBarberActivity extends MerchantBaseActivity {
    private static final int SELECT_PHOTO=731;
    private static final String URL=BASE+"transbarber.php?mode=merchant";
    private LinearLayout root;
    private boolean busy;
    private int slot;
    private String draftName="",draftPrice="",draftDuration="30";
    private Uri photo;
    private BarberOrderChat chat;
    private boolean editing;
    private boolean refreshPending;
    private final android.content.BroadcastReceiver orderUpdates = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context context, Intent intent) {
            if (!"barber_order".equals(intent.getStringExtra(MerchantRealtime.EXTRA_REASON))) return;
            if (editing || busy) refreshPending = true;
            else load();
        }
    };

    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        root=new LinearLayout(this);setContentView(page(root));
        if(state!=null){
            slot=state.getInt("slot");
            draftName=state.getString("name","");
            draftPrice=state.getString("price","");
            draftDuration=state.getString("duration","30");
            String selected=state.getString("photo","");
            if(!selected.isEmpty())photo=Uri.parse(selected);
        }
        load();
    }

    @Override protected void onStart() {
        super.onStart();
        MerchantRealtime.register(this, orderUpdates);
        if (refreshPending && !editing) load();
    }

    @Override protected void onStop() {
        unregisterReceiver(orderUpdates);
        if (chat != null) chat.close();
        super.onStop();
    }

    @Override protected void onNewIntent(Intent intent) {
        boolean branchChanged = isBranchChange(intent);
        super.onNewIntent(intent);
        if (branchChanged) return;
        setIntent(intent);
        if (busy || editing) refreshPending = true;
        else load();
    }

    private void load() {
        if(busy)return;
        refreshPending=false;
        busy=true;
        root.removeAllViews();root.addView(title("TransBarber"));
        root.addView(sub("Memuat paket dan pesanan…"));
        if(MerchantNetworkExecutor.executeRead(this,"barber-merchant",()->{
            JSONObject result=new JSONObject();
            try{result=new JSONObject(get(URL));}catch(Exception ignored){}
            JSONObject reply=result;
            runOnUiThread(() -> {
                busy=false;
                if (!active()) return;
                if (refreshPending && !editing) load();
                else render(reply);
            });
        })==null){busy=false;render(new JSONObject());}
    }

    private void render(JSONObject data){
        root.removeAllViews();root.addView(title("TransBarber"));
        action(root,"Muat ulang",this::load);
        if(!data.optBoolean("success")){
            root.addView(sub(data.optString("message","Paket dan pesanan belum dapat dimuat.")));return;
        }
        action(root,"Atur jam, zona waktu, dan kapasitas",()->editHours(data.optJSONObject("hours")));
        root.addView(sub("Paket · Pelanggan membayar tambahan Rp2.000 per pesanan"));
        JSONArray packages=data.optJSONArray("packages");
        for(int i=1;i<=2;i++){
            JSONObject selected=null;
            if(packages!=null)for(int j=0;j<packages.length();j++){
                JSONObject row=packages.optJSONObject(j);
                if(row!=null&&row.optInt("slot")==i)selected=row;
            }
            final JSONObject item=selected;
            final int index=i;
            if (item != null) packagePhoto(root, item.optString("image_url"), null);
            action(root,item==null?"Atur paket "+i:item.optString("name")+" · Rp"+item.optInt("price"),()->{
                slot=index;draftName=item==null?"":item.optString("name");
                                draftPrice=item==null?"":String.valueOf(item.optInt("price"));
                draftDuration=String.valueOf(item==null?30:item.optInt("duration_minutes",30));
                photo=null;edit();
            });
        }
        root.addView(title("Permintaan pelanggan"));
        String requested = getIntent().getStringExtra("order_id");
        LinearLayout focus = null;
        JSONArray orders=data.optJSONArray("orders");
        if(orders==null||orders.length()==0)root.addView(sub("Belum ada permintaan."));
        else for(int i=0;i<orders.length();i++){
            JSONObject order=orders.optJSONObject(i);if(order==null)continue;
            LinearLayout card=new LinearLayout(this);card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(12),dp(9),dp(12),dp(9));card.setBackground(round(0xffffffff,dp(14)));
            String status=order.optString("status");
            String mode="home".equals(order.optString("mode"))?"Panggilan · "+order.optString("address"):"Datang ke Barbershop";
            card.addView(tv("#"+order.optLong("id")+" · "+order.optString("package_name"),15,NAVY,true));
            card.addView(sub(order.optString("username")+" · "+mode+"\nTotal Rp"+(order.optInt("base_price")+order.optInt("fee"))+" · "+status(status)));
            long scheduled=order.optLong("scheduled_epoch");
            long deadline=order.optLong("reply_deadline_epoch");
            if (scheduled>0) card.addView(sub("Jadwal · "+appointmentTime(scheduled)));
            if ("pending".equals(status) && deadline>0)
                card.addView(sub("Konfirmasi hingga "+appointmentTime(deadline)));
            action(card,"Chat pelanggan",()->openChat(order));
            if (Long.toString(order.optLong("id")).equals(requested)) {
                focus = card;
                if (getIntent().getBooleanExtra("open_secure_barber_chat", false)) {
                    getIntent().removeExtra("open_secure_barber_chat");
                    openChat(order);
                }
            }
            if("pending".equals(status)){
                action(card,"Terima",()->update(order,"accepted"));
                action(card,"Tolak",()->update(order,"declined"));
            }else if("accepted".equals(status))action(card,"Selesaikan",()->update(order,"finished"));
            LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(-1,-2);size.bottomMargin=dp(7);
            root.addView(card,size);
        }
        if (focus != null) {
            LinearLayout target = focus;
            target.post(() -> target.requestRectangleOnScreen(
                    new android.graphics.Rect(0, 0, target.getWidth(), target.getHeight()), false));
            getIntent().removeExtra("order_id");
        }
        if(slot>0 && !editing)edit();
        MerchantAppSettings.apply(this);
    }

    private void openChat(JSONObject order) {
        if (chat != null) chat.close();
        long id = order.optLong("id");
        String endpoint = URL + "&action=chat&order_id=" + id;
        chat = new BarberOrderChat(this, "merchant", order.optString("username","Pelanggan"), id,
                new BarberOrderChat.Api() {
                    @Override public JSONObject read(long before) throws Exception {
                        return new JSONObject(get(endpoint + "&before_id=" + before));
                    }
                    @Override public JSONObject send(JSONObject message) throws Exception {
                        return new JSONObject(postJson(URL, message));
                    }
                });
        chat.show();
    }

    private void packagePhoto(LinearLayout target, String url, Uri local) {
        if (local == null && !url.startsWith(BASE + "transbarber.php?mode=merchant_photo&")) return;
        android.widget.ImageView image = new android.widget.ImageView(this);
        image.setContentDescription("Foto paket Barber");
        target.addView(image, new LinearLayout.LayoutParams(-1, dp(112)));
        com.bumptech.glide.RequestManager images = com.bumptech.glide.Glide.with(this);
        if (local != null) {
            images.load(local).centerCrop().into(image);
            return;
        }
        com.bumptech.glide.load.model.LazyHeaders headers = new com.bumptech.glide.load.model.LazyHeaders.Builder()
                .addHeader("Authorization", "Bearer " + screenToken())
                .addHeader("X-App-Scope", "merchant")
                .addHeader("X-Device-UUID", DeviceIdentityManager.getInstallationUuid(this)).build();
        images.load(new com.bumptech.glide.load.model.GlideUrl(url, headers)).centerCrop()
                .skipMemoryCache(true).diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.NONE)
                .into(image);
    }

    private void editHours(JSONObject hours) {
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(16), 0, dp(16), 0);
        EditText opens = input("Jam buka (HH:mm)", InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_TIME);
        EditText closes = input("Jam tutup (HH:mm)", InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_TIME);
        opens.setText(hourLabel(hours == null ? 540 : hours.optInt("opens_minute")));
        closes.setText(hourLabel(hours == null ? 1140 : hours.optInt("closes_minute")));
        fields.addView(opens);
        fields.addView(closes);
        EditText capacity = input("Jumlah barber yang melayani bersamaan", InputType.TYPE_CLASS_NUMBER);
        capacity.setText(String.valueOf(hours == null ? 1 : hours.optInt("capacity", 1)));
        fields.addView(capacity);
        String[] zones = {"Asia/Jakarta", "Asia/Makassar", "Asia/Jayapura"};
        android.widget.Spinner timeZone = new android.widget.Spinner(this);
        android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, new String[]{"WIB", "WITA", "WIT"});
        timeZone.setAdapter(adapter);
        int previous = hours == null ? 1 : java.util.Arrays.asList(zones).indexOf(hours.optString("timezone_name"));
        timeZone.setSelection(Math.max(0, previous));
        fields.addView(timeZone);
        AlertDialog dialog = PremiumDialogs.builder(this).setTitle("Jam layanan setiap hari").setView(fields)
                .setNegativeButton("Kembali", null).setPositiveButton("Simpan", null).create();
        dialog.setOnShowListener(window -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            int opening = parseHour(opens.getText().toString());
            int closing = parseHour(closes.getText().toString());
            if (opening < 0 || closing - opening < 15) {
                toast("Isi jam buka dan jam tutup yang valid.");
                return;
            }
            String count = capacity.getText().toString().trim();
            if (!count.matches("[1-8]")) {
                toast("Isi kapasitas 1 hingga 8 barber.");
                return;
            }
            int simultaneous = Integer.parseInt(count);
            String timezone = zones[timeZone.getSelectedItemPosition()];
            request(() -> new JSONObject(postJson(URL, new JSONObject().put("action", "hours")
                    .put("opens_minute", opening).put("closes_minute", closing).put("timezone_name", timezone)
                    .put("capacity", simultaneous))), dialog::dismiss);
        }));
        dialog.show();
    }

    private static String hourLabel(int minutes) {
        return String.format(java.util.Locale.US, "%02d:%02d", minutes / 60, minutes % 60);
    }

    private static int parseHour(String input) {
        String value = input.trim();
        if ("24:00".equals(value)) return 1440;
        if (!value.matches("(?:[01]?[0-9]|2[0-3]):[0-5][0-9]")) return -1;
        String[] parts = value.split(":");
        return Integer.parseInt(parts[0]) * 60 + Integer.parseInt(parts[1]);
    }

    private void edit(){
        editing=true;
        LinearLayout fields=new LinearLayout(this);fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(16),0,dp(16),0);
        EditText name=input("Nama paket",InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(100)});name.setText(draftName);fields.addView(name);
        EditText price=input("Harga dasar (Rp)",InputType.TYPE_CLASS_NUMBER);price.setText(draftPrice);fields.addView(price);
        EditText duration=input("Durasi (kelipatan 15 menit)",InputType.TYPE_CLASS_NUMBER);
        duration.setText(draftDuration);fields.addView(duration);
        AlertDialog dialog=PremiumDialogs.builder(this).setTitle("Paket "+slot).setView(fields)
                .setNegativeButton("Batal",(d,w)->slot=0)
                .setPositiveButton("Simpan",null).create();
        dialog.setOnCancelListener(d->slot=0);
        dialog.setOnDismissListener(d->{
            editing=false;
            if (slot == 0 && refreshPending && !busy) load();
        });
        if (photo != null) packagePhoto(fields, "", photo);
        action(fields,photo==null?"Pilih foto paket":"Ganti foto terpilih",()->{
            remember(name,price,duration);dialog.dismiss();
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("image/*"),SELECT_PHOTO);
        });
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v->{
                    remember(name,price,duration);
                    if(draftName.isEmpty()||!draftPrice.matches("[0-9]{1,8}")){
                        toast("Isi nama dan harga dasar.");return;
                    }
                    int minutes = draftDuration.matches("[0-9]{1,3}") ? Integer.parseInt(draftDuration) : 0;
                    if (minutes < 15 || minutes > 120 || minutes % 15 != 0) {
                        toast("Isi durasi 15–120 menit, kelipatan 15.");
                        return;
                    }
                    final int index=slot;final Uri selected=photo;
                    final String label=draftName,amount=draftPrice;
                    request(()->{
                        JSONObject fieldsPayload=new JSONObject().put("action","package").put("slot",index)
                                .put("name",label).put("price",amount).put("duration_minutes",minutes);
                        java.util.Map<String,PreparedImage> files=new java.util.LinkedHashMap<>();
                        PreparedImage resized = null;
                        try {
                            if (selected != null) {
                                resized = prepareAiResizeToWebp(selected,"barber",960,0,240000);
                                files.put("image", resized);
                                fieldsPayload.put("has_image", "1");
                            }
                            return new JSONObject(MerchantHttpClient.postMultipart(this,URL,fieldsPayload,files));
                        } finally {
                            if (resized != null && "file".equals(resized.uri.getScheme())) {
                                String cachePath = resized.uri.getPath();
                                if (cachePath != null) new java.io.File(cachePath).delete();
                            }
                        }
                    },()->{slot=0;photo=null;dialog.dismiss();});
                }));
        dialog.show();
    }

    private void remember(EditText name,EditText price,EditText duration){
        draftDuration=duration.getText().toString().trim();
        draftName=name.getText().toString().trim();draftPrice=price.getText().toString().trim();
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==SELECT_PHOTO&&slot>0){
            if(result==RESULT_OK&&data!=null){
                photo=data.getData();
                if(photo!=null)try{
                    getContentResolver().takePersistableUriPermission(photo,Intent.FLAG_GRANT_READ_URI_PERMISSION);
                }catch(SecurityException ignored){}
            }
            edit();
        }
    }
    private void update(JSONObject order,String action){
        new android.app.AlertDialog.Builder(this).setTitle(status(action)+" pesanan?")
                .setNegativeButton("Batal",null).setPositiveButton("Konfirmasi",(d,w)->request(
                        ()->new JSONObject(postJson(URL,new JSONObject().put("order_id",order.optLong("id"))
                                .put("action",action))),()->{})).show();
    }
    private void request(java.util.concurrent.Callable<JSONObject> task,Runnable done){
        if(busy)return;busy=true;
        if(!MerchantNetworkExecutor.executeWrite("merchant-barber",()->{
            JSONObject result=new JSONObject();
            try{result=task.call();}catch(Exception ignored){}
            JSONObject reply=result;
            runOnUiThread(()->{
                busy=false;if(!active())return;
                toast(reply.optString("message","Perubahan belum dapat disimpan."));
                if(reply.optBoolean("success")){done.run();load();}
            });
        })){busy=false;toast("Sistem sedang sibuk.");}
    }
    private void action(LinearLayout host,String text,Runnable action){
        Button button=outlineBtn(text);button.setOnClickListener(v->action.run());host.addView(button);
    }
    private boolean active(){return !isFinishing()&&!isDestroyed()&&screenToken().equals(sessionManager.getToken());}
    private String appointmentTime(long epoch) {
        return new java.text.SimpleDateFormat("EEE, d MMM · HH:mm",new java.util.Locale("id","ID"))
                .format(new java.util.Date(epoch*1000));
    }

    private String status(String value){
        if ("expired".equals(value)) return "Konfirmasi kedaluwarsa";
        switch(value){case "accepted":return "Diterima";case "declined":return "Ditolak";case "finished":return "Selesai";case "cancelled":return "Dibatalkan";default:return "Menunggu konfirmasi";}
    }
    @Override protected void onSaveInstanceState(Bundle state){
        super.onSaveInstanceState(state);state.putInt("slot",slot);state.putString("name",draftName);state.putString("price",draftPrice);state.putString("duration",draftDuration);
        if(photo!=null)state.putString("photo",photo.toString());
    }
}
