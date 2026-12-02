package com.transiva.app;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.widget.*;
import org.json.*;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MerchantPosSalesActivity extends MerchantBaseActivity implements MerchantPosAccess.Grantee {
    private static final int EXPORT=851;
    private static final String[] COLUMNS={"tanggal","id","kasir","kasir_id","metode","subtotal","diskon","pajak","poin_rp","total","modal","laba_kotor","sisa_kasbon"};
    private final ExecutorService work=Executors.newSingleThreadExecutor();
    private final NumberFormat currency=NumberFormat.getIntegerInstance(new Locale("id","ID"));
    private final TimeZone zone=TimeZone.getTimeZone("Asia/Makassar");
    private String outlet, filterKey, filterName, method="all", export="";
    private int days=1, shown=40;
    private JSONObject book;
    private Long nextBefore;
    private JSONObject periodSummary;
    private int loadGeneration;
    private boolean loadingPage;
    private String grant="";
    private final android.os.Handler expiryHandler=new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable expiry=()->{if(alive()){book=null;load();}};

    @Override public String posGrant(){return grant;}
    private LinearLayout body;

    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        if(sessionManager.getToken().isEmpty()){finish();return;}
        grant=getIntent().getStringExtra("pos_grant");
        if(MerchantPosAccess.valid(grant))expiryHandler.postDelayed(expiry,Long.parseLong(grant.substring(0,10))*1000L-System.currentTimeMillis());
        outlet=getIntent().getStringExtra("outlet");filterKey=getIntent().getStringExtra("staff_key");filterName=getIntent().getStringExtra("staff_name");
        if(outlet==null||!outlet.matches("[0-9]+")||filterKey==null){finish();return;}
        if(state!=null){days=state.getInt("days",1);method=state.getString("method","all");export=state.getString("export","");}
        load();
    }
    @Override protected void onSaveInstanceState(Bundle state){
        state.putInt("days",days);state.putString("method",method);state.putString("export",export);super.onSaveInstanceState(state);
    }
    @Override protected void onDestroy(){expiryHandler.removeCallbacks(expiry);work.shutdown();super.onDestroy();}
    private boolean alive(){return !isFinishing()&&!isDestroyed();}
    private void load(){
        book=null;
        nextBefore=null;
        periodSummary=null;
        loadPage(null);
    }

    private void loadPage(Long before){
        final int generation=++loadGeneration;
        final int period=days;
        loadingPage=true;
        if(before==null){
            layout();
            body.addView(sub("Memuat penjualan outlet…"));
        } else {
            draw();
        }
        work.execute(()->{
            try{
                String url=BASE+"merchant_pos.php?outlet="+outlet+"&report=sales&paged=1&days="+period;
                if(before!=null)url+="&before="+before;
                else url+="&staff_key="+android.net.Uri.encode(filterKey)+"&staff_name="+android.net.Uri.encode(filterName==null?"":filterName);
                JSONObject result=new JSONObject(get(url));
                if(!result.optBoolean("success"))throw new java.io.IOException(result.optString("message"));
                JSONArray locks=result.optJSONArray("locked_menus");
                if(!result.optBoolean("pin_unlocked",true)&&locks!=null)
                    for(int i=0;i<locks.length();i++)if("finance".equals(locks.optString(i)))
                        throw new java.io.IOException("Laporan terkunci. Kembali ke Kasir dan masukkan PIN Pemilik.");
                runOnUiThread(()->{
                    if(!alive()||generation!=loadGeneration)return;
                    loadingPage=false;
                    try{
                        JSONObject page=result.optJSONObject("book");
                        if(page==null)page=new JSONObject();
                        if(book==null){
                            book=page;
                            periodSummary=result.optJSONObject("summary");
                        }
                        else for(String key:new String[]{"sales","payments"}){
                            JSONArray entries=page.optJSONArray(key);
                            if(entries==null)continue;
                            JSONArray current=book.optJSONArray(key);
                            if(current==null){current=new JSONArray();book.put(key,current);}
                            for(int i=0;i<entries.length();i++)current.put(entries.get(i));
                        }
                        nextBefore=result.isNull("next_before")?null:result.optLong("next_before");
                        if (before!=null) shown+=40;
                        draw();
                    }catch(Exception error){showLoadError(before,"Laporan belum bisa ditampilkan.");}
                });
            }catch(Exception error){
                runOnUiThread(()->{
                    if(!alive()||generation!=loadGeneration)return;
                    loadingPage=false;
                    showLoadError(before,error instanceof java.io.IOException?error.getMessage():"Laporan belum bisa dimuat.");
                });
            }
        });
    }

    private void showLoadError(Long before,String error){
        layout();
        body.addView(sub(error));
        Button retry=outlineBtn("Coba lagi");
        retry.setOnClickListener(v->loadPage(before));
        body.addView(retry);
    }
    private void layout(){
        body=new LinearLayout(this);
        android.view.View hiddenFooter=new android.view.View(this);
        hiddenFooter.setLayoutParams(new LinearLayout.LayoutParams(-1,0));
        setContentView(page(body,hiddenFooter));
        Button back=outlineBtn("‹ Pegawai");back.setOnClickListener(v->finish());body.addView(back);
        body.addView(title("Penjualan kasir"));body.addView(sub(filterName));
    }
    private List<JSONObject> records(String key){
        List<JSONObject> out=new ArrayList<>();
        JSONArray arr=book==null?null:book.optJSONArray(key);
        if(arr!=null)for(int i=0;i<arr.length();i++)if(arr.optJSONObject(i)!=null)out.add(arr.optJSONObject(i));
        return out;
    }
    private String date(long at,String pattern){
        SimpleDateFormat formatter=new SimpleDateFormat(pattern,new Locale("id","ID"));formatter.setTimeZone(zone);
        return formatter.format(new Date(at));
    }
    private long nowStart(){
        Calendar cal=Calendar.getInstance(zone);
        cal.set(Calendar.HOUR_OF_DAY,0);cal.set(Calendar.MINUTE,0);cal.set(Calendar.SECOND,0);cal.set(Calendar.MILLISECOND,0);
        cal.add(Calendar.DAY_OF_YEAR,1-days);return cal.getTimeInMillis();
    }
    private boolean matches(JSONObject sale){
        if(filterKey.isEmpty())return true;
        if(sale.has("staffKey")){
            String key=sale.optString("staffKey");
            if(filterKey.equals(key)||filterKey.equals(sale.optString("operatorAccount")))return true;
            if(filterKey.startsWith("staff:")&&key.startsWith("login:")){
                String login=key.substring(6);
                return records("staff").stream().anyMatch(row->filterKey.equals("staff:"+row.optString("id"))
                        &&login.equalsIgnoreCase(row.optString("loginUsername")));
            }
            return false;
        }
        if(!Objects.equals(filterName,sale.optString("staff")))return false;
        if(filterKey.startsWith("owner"))return records("staff").stream().noneMatch(row->filterName.equals(row.optString("name")));
        if(filterKey.startsWith("staff:"))return !"Pemilik outlet".equals(filterName)&&records("staff").stream().filter(row->filterName.equals(row.optString("name"))).count()==1;
        return false;
    }
    private String money(long amount){return "Rp "+currency.format(amount);}
    private void button(LinearLayout group,String label,boolean selected,Runnable action){
        Button button=selected?btn(label):outlineBtn(label);button.setPadding(0,0,0,0);button.setMinWidth(0);
        button.setOnClickListener(v->action.run());group.addView(button,new LinearLayout.LayoutParams(0,-2,1));
    }
    private void metric(String label,String value){
        LinearLayout row=new LinearLayout(this);row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.addView(tv(label,14,NAVY,true),new LinearLayout.LayoutParams(0,-2,1));
        row.addView(tv(value,14,NAVY,true));row.setPadding(dp(5),dp(6),dp(5),dp(6));body.addView(row);
    }
    private void draw(){
        layout();
        LinearLayout periods=new LinearLayout(this);body.addView(periods);
        for(int value:new int[]{1,7,30})button(periods,value+" hari",value==days,()->{if(days!=value){days=value;shown=40;load();}});
        long start=nowStart();
        List<JSONObject> selected=new ArrayList<>();
        Map<String,Long> payments=new HashMap<>();
        for(JSONObject row:records("payments")) payments.merge(row.optString("sale"),row.optLong("amount"),Long::sum);
        Map<String,Long> sums=new HashMap<>();long total=0,paid=0,cost=0,profit=0,known=0;
        for(JSONObject sale:records("sales")){
            long time=sale.optLong("at");if(time<start||time>System.currentTimeMillis()||!matches(sale))continue;
            long amount=sale.optLong("total");String how=sale.optString("method");
            if(sale.optLong("voidAt")>0){
                if("all".equals(method)||method.equals(how))selected.add(sale);
                continue;
            }
            sums.merge(how,amount,Long::sum);total+=amount;
            paid+="debt".equals(how)?Math.min(amount,payments.getOrDefault(sale.optString("id"),0L)):amount;
            if(!sale.isNull("costOfGoods")&&!sale.isNull("grossProfit")){cost+=sale.optLong("costOfGoods");profit+=sale.optLong("grossProfit");known++;}
            if("all".equals(method)||method.equals(how))selected.add(sale);
        }
        if(periodSummary!=null){
            total=periodSummary.optLong("total");
            paid=periodSummary.optLong("paid");
            cost=periodSummary.optLong("cost");
            profit=periodSummary.optLong("profit");
            known=periodSummary.optLong("known");
            for(String key:new String[]{"cash","qris","debt"})sums.put(key,periodSummary.optLong(key));
        }else if(nextBefore!=null)body.addView(sub("Ringkasan sementara dari transaksi yang sudah dimuat."));
        metric("Total penjualan",money(total));metric("Sudah diterima dari penjualan ini",money(paid));
        metric("Sisa kasbon",money(total-paid));
        metric("Tunai",money(sums.getOrDefault("cash",0L)));metric("QRIS",money(sums.getOrDefault("qris",0L)));
        metric("Kasbon",money(sums.getOrDefault("debt",0L)));
        if(known>0){metric("Modal tercatat · "+known+" transaksi",money(cost));metric("Laba kotor tercatat",money(profit));}
        else body.addView(sub("Modal dan laba belum tersedia untuk transaksi dalam periode ini."));
        body.addView(title("Rincian penjualan"));
        LinearLayout filters=new LinearLayout(this);body.addView(filters);
        String[] keys={"all","cash","qris","debt"}, labels={"Semua","Tunai","QRIS","Kasbon"};
        for(int i=0;i<keys.length;i++){String value=keys[i];button(filters,labels[i],method.equals(value),()->{method=value;shown=40;draw();});}
        selected.sort((a,b)->Long.compare(b.optLong("at"),a.optLong("at")));
        Button csv=outlineBtn("Ekspor penjualan CSV");
        csv.setEnabled(nextBefore==null && !loadingPage);
        csv.setOnClickListener(v->saveCsv(selected,payments));body.addView(csv);
        if(selected.isEmpty())body.addView(sub("Belum ada transaksi pada filter ini."));
        for(int i=0;i<Math.min(shown,selected.size());i++){
            JSONObject sale=selected.get(i);Button detail=outlineBtn(date(sale.optLong("at"),"dd MMM · HH:mm")+" · "+money(sale.optLong("total"))+" · "+sale.optString("staff")+(sale.optLong("voidAt")>0?" · Dibatalkan":"")+" · Lihat selengkapnya");
            detail.setOnClickListener(v->detail(sale,payments));body.addView(detail);
        }
        if(selected.size()>shown){
            Button more=outlineBtn("Tampilkan lebih banyak");
            more.setOnClickListener(v->{shown+=40;draw();});body.addView(more);
        }
        if(nextBefore!=null){
            Button more=outlineBtn(loadingPage?"Memuat transaksi…":"Muat transaksi berikutnya");
            more.setEnabled(!loadingPage);
            more.setOnClickListener(v->loadPage(nextBefore));body.addView(more);
        }
    }
    private long remainder(JSONObject sale,Map<String,Long> payments){
        return sale.optLong("voidAt")==0&&"debt".equals(sale.optString("method"))?Math.max(0,sale.optLong("total")-payments.getOrDefault(sale.optString("id"),0L)):0;
    }
    private void detail(JSONObject sale,Map<String,Long> payments){
        StringBuilder info=new StringBuilder("Kasir: ").append(sale.optString("staff","—")).append('\n')
                .append("Metode: ").append(sale.optString("method").toUpperCase(Locale.ROOT)).append('\n');
        JSONArray lines=sale.optJSONArray("items");
        if(lines!=null)for(int i=0;i<lines.length();i++){
            JSONObject item=lines.optJSONObject(i);if(item!=null)info.append(MerchantPosUnits.quantity(item)).append(" × ").append(item.optString("name")).append(" · ")
                    .append(money(MerchantPosUnits.gross(item))).append('\n');
        }
        info.append("\nTotal ").append(money(sale.optLong("total")));
        if(sale.optLong("voidAt")>0)info.append("\nDibatalkan · ").append(sale.optString("voidReason"));
        if("debt".equals(sale.optString("method")))info.append("\nSisa kasbon ").append(money(remainder(sale,payments)));
        if(!sale.isNull("costOfGoods"))info.append("\nModal ").append(money(sale.optLong("costOfGoods")))
                .append("\nLaba kotor ").append(money(sale.optLong("grossProfit")));
        new AlertDialog.Builder(this).setTitle("Rincian penjualan").setMessage(info.toString()).setPositiveButton("Tutup",null).show();
    }
    static void csvLine(StringBuilder out,String... cells){
        for(int i=0;i<cells.length;i++){
            if(i>0)out.append(',');
            String value=cells[i];
            if(value.matches("(?s)^(?:\\s*[=+@-]|[\\t\\r\\n]).*")&&!value.matches("-[0-9]+"))value="'"+value;
            out.append('"').append(value.replace("\"","\"\"")).append('"');
        }out.append("\r\n");
    }
    private void saveCsv(List<JSONObject> selected,Map<String,Long> payments){
        StringBuilder csv=new StringBuilder();csvLine(csv,COLUMNS);
        for(JSONObject sale:selected)if(sale.optLong("voidAt")==0)csvLine(csv,date(sale.optLong("at"),"yyyy-MM-dd HH:mm:ss"),sale.optString("id"),sale.optString("staff"),sale.optString("staffKey"),
                sale.optString("method"),sale.optString("subtotal"),sale.optString("discount"),sale.optString("tax"),
                sale.optString("redeem"),sale.optString("total"),sale.isNull("costOfGoods")?"":sale.optString("costOfGoods"),
                sale.isNull("grossProfit")?"":sale.optString("grossProfit"),Long.toString(remainder(sale,payments)));
        if(csv.length()>300000){toast("Pilih periode atau metode lebih kecil untuk ekspor.");return;}
        export=csv.toString();
        Intent file=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/csv").addCategory(Intent.CATEGORY_OPENABLE);
        file.putExtra(Intent.EXTRA_TITLE,"penjualan-kasir.csv");startActivityForResult(file,EXPORT);
    }
    @Override protected void onActivityResult(int request,int result,Intent file){
        super.onActivityResult(request,result,file);
        if(request!=EXPORT||result!=RESULT_OK||file==null||file.getData()==null)return;
        android.net.Uri uri=file.getData();String text=export;export="";
        work.execute(()->{
            try(OutputStream stream=getContentResolver().openOutputStream(uri)){
                if(stream==null)throw new java.io.IOException();stream.write(text.getBytes(StandardCharsets.UTF_8));
                runOnUiThread(()->{if(alive())toast("Laporan CSV tersimpan.");});
            }catch(Exception error){runOnUiThread(()->{if(alive())toast("Laporan belum dapat disimpan.");});}
        });
    }
}
