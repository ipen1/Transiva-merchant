package com.transiva.app;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import com.google.zxing.integration.android.IntentIntegrator;
import org.json.JSONObject;
import java.io.*;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MerchantPosProductActivity extends MerchantBaseActivity {
    static final String PRODUCT="pos_product", OUTLET="pos_outlet";
    private static final int PHOTO=819, CAMERA=820, CAMERA_PERMISSION=821;
    private static final int PHOTO_EDGE = 384;
    private static final int MAX_JPEG = 40960;
    private static final String PREFIX="data:image/jpeg;base64,";
    private final ExecutorService images=Executors.newSingleThreadExecutor();
    private EditText name, barcode, price, stock, tax, discount;
    private EditText cost, packSize, packs;
    private TextView stockPreview;
    private Spinner stockUnit, purchaseUnit;
    private JSONObject baseProduct;
    private Switch expiryEnabled, publish;
    private Spinner category;
    private Button expiryDate;
    private String expiry="";
    private ImageView preview;
    private Button save;
    private String photo="", id, outlet;
    private boolean loadingPhoto;
    private File cameraOutput;

    @Override protected EditText input(String hint,int type) {
        EditText input=super.input(hint,type);
        input.setTextColor(0xff0b1530);input.setElevation(0);input.setBackground(stroke(android.graphics.Color.WHITE,0xffd4e0ed,dp(8)));
        return input;
    }
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (sessionManager.getToken().isEmpty()) {finish();return;}
        JSONObject original;
        try { original=new JSONObject(getIntent().getStringExtra(PRODUCT)); }
        catch(Exception ignored) {original=new JSONObject();}
        baseProduct=original;
        String capture=state==null?null:state.getString("capture_file");
        if (capture!=null && capture.matches("product_[A-Za-z0-9]+[.]jpg"))
            cameraOutput=new File(new File(getCacheDir(),"pos_camera"),capture);
        boolean weighed="kg".equals(original.optString("saleMeasure"));
        outlet=getIntent().getStringExtra(OUTLET);
        id=original.optString("id",UUID.randomUUID().toString());
        LinearLayout form=new LinearLayout(this);
        LinearLayout footer=new LinearLayout(this);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(dp(12),dp(6),dp(12),dp(8));
        save=btn("Simpan produk");footer.addView(save,new LinearLayout.LayoutParams(-1,-2));
        setContentView(page(form,footer));
        Button back=outlineBtn("‹  Produk & stok");back.setOnClickListener(v->finish());
        form.addView(back);
        form.addView(title(original.has("id")?"Edit produk Kasir":"Tambah produk Kasir"));
        form.addView(sub(getIntent().getStringExtra("outlet_name")));
        preview=new ImageView(this);
        preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
        preview.setContentDescription("Pratinjau foto produk");
        preview.setBackground(round(0xffe9f3ff,dp(12)));preview.setClipToOutline(true);
        LinearLayout photos=new LinearLayout(this);photos.setGravity(Gravity.CENTER_VERTICAL);
        photos.setPadding(dp(10),dp(8),dp(10),dp(8));photos.setBackground(round(MerchantAppSettings.isDarkMode(this)?0xff17263a:android.graphics.Color.WHITE,dp(12)));
        photos.addView(preview,new LinearLayout.LayoutParams(dp(84),dp(84)));
        LinearLayout photoActions=column();photoActions.setPadding(dp(8),0,0,0);
        photoActions.addView(title("Foto produk"));
        Button pick=outlineBtn("Kelola foto");pick.setOnClickListener(v->new android.app.AlertDialog.Builder(this)
                .setTitle("Foto produk").setItems(new String[]{"Pilih dari galeri","Ambil foto","Hapus foto"},(dialog,which)->{
                    if(loadingPhoto)return;
                    if(which==0) startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),PHOTO);
                    else if(which==1) camera(); else {photo="";showPhoto();}
                }).show());
        pick.setElevation(0);photoActions.addView(pick);photos.addView(photoActions,new LinearLayout.LayoutParams(0,-2,1));form.addView(photos);
        LinearLayout details=column();details.setPadding(dp(11),dp(8),dp(11),dp(8));
        details.setBackground(round(MerchantAppSettings.isDarkMode(this)?0xff17263a:android.graphics.Color.WHITE,dp(12)));
        LinearLayout.LayoutParams detailParams=new LinearLayout.LayoutParams(-1,-2);detailParams.topMargin=dp(9);form.addView(details,detailParams);
        name=field(details,"Nama produk",original.optString("name"),InputType.TYPE_CLASS_TEXT,120);
        details.addView(sub("Kategori produk"));
        category=new Spinner(this);
        category.setMinimumHeight(dp(48));
        ArrayAdapter<String> categories=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,MerchantPosCategory.LABELS);
        categories.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        category.setAdapter(categories);
        category.setSelection(state==null?MerchantPosCategory.index(MerchantPosCategory.code(original)):
                state.getInt("category",0));
        boolean owner=getIntent().getBooleanExtra("pos_owner",false);
        category.setEnabled(owner||!original.optBoolean("publishTransShop"));
        details.addView(category,new LinearLayout.LayoutParams(-1,-2));
        publish=new Switch(this);
        publish.setText("Tayangkan di TransShop");
        publish.setMinimumHeight(dp(48));
        publish.setChecked(state==null?original.optBoolean("publishTransShop"):state.getBoolean("publish_transshop"));
        details.addView(publish);
        TextView categoryHint=sub("");
        details.addView(categoryHint);
        Runnable updateCategory=()->{
            int selection=category.getSelectedItemPosition();
            boolean food=selection==1;
            boolean canPublish=selection>=2&&!weighed;
            publish.setVisibility(canPublish&&owner?View.VISIBLE:View.GONE);
            categoryHint.setText(food?"Untuk berjualan online di TransFood, tambahkan melalui Menu Merchant.":
                    canPublish?"Produk yang ditayangkan muncul setelah outlet terverifikasi, buka, dan memiliki stok.":
                    selection>0?"Pilih satuan pcs untuk menayangkan barang di TransShop.":"Pilih kategori untuk mengelompokkan produk.");
        };
        category.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            @Override public void onItemSelected(AdapterView<?> parent,View view,int position,long rowId){updateCategory.run();}
            @Override public void onNothingSelected(AdapterView<?> parent){updateCategory.run();}
        });
        updateCategory.run();
        details.addView(sub("Barcode (opsional)"));
        LinearLayout barcodeRow=new LinearLayout(this);barcodeRow.setGravity(Gravity.CENTER_VERTICAL);
        barcode=entry("Barcode",original.optString("barcode"),InputType.TYPE_CLASS_TEXT,80);
        barcodeRow.addView(barcode,new LinearLayout.LayoutParams(0,-2,1));
        Button scan=outlineBtn("Scan");scan.setOnClickListener(v->MerchantPosScanActivity.launch(this));barcodeRow.addView(scan,new LinearLayout.LayoutParams(dp(80),-2));details.addView(barcodeRow);
        price=field(details,weighed?"Harga jual per kg (Rp)":"Harga jual (Rp)",original.optString("price"),InputType.TYPE_CLASS_NUMBER,14);
        LinearLayout amounts=new LinearLayout(this), stockColumn=column(), taxColumn=column();
        amounts.addView(stockColumn,new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout.LayoutParams right=new LinearLayout.LayoutParams(0,-2,1);right.setMarginStart(dp(8));amounts.addView(taxColumn,right);
        details.addView(amounts);
        stock=field(stockColumn,weighed?"Stok (gram)":"Stok unit",original.has("stock")?Long.toString(original.optLong("stock")):"0",InputType.TYPE_CLASS_NUMBER,6);
        tax=field(taxColumn,"Pajak (%)",original.optString("tax","0"),InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL,6);
        discount=field(details,"Diskon produk Kasir (%)",original.optString("posDiscount","0"),InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL,6);
        expiry=state!=null?state.getString("expiry",""):original.optString("expiresOn","");
        expiryEnabled=new Switch(this);expiryEnabled.setText("Catat tanggal kedaluwarsa");
        expiryEnabled.setChecked(state!=null?state.getBoolean("expiry_enabled"):!expiry.isEmpty());details.addView(expiryEnabled);
        expiryDate=outlineBtn("");expiryDate.setOnClickListener(v->chooseExpiry());details.addView(expiryDate);
        expiryEnabled.setOnCheckedChangeListener((v,enabled)->showExpiry());showExpiry();
        LinearLayout inventory=column();inventory.setPadding(dp(11),dp(7),dp(11),dp(8));
        inventory.setBackground(round(MerchantAppSettings.isDarkMode(this)?0xff17263a:android.graphics.Color.WHITE,dp(12)));
        LinearLayout.LayoutParams inventoryParams=new LinearLayout.LayoutParams(-1,-2);inventoryParams.topMargin=dp(8);form.addView(inventory,inventoryParams);
        inventory.addView(title("Modal & stok masuk"));
        inventory.addView(sub("Stok di atas tersimpan dalam pcs. Isi stok masuk hanya saat menerima barang."));
        packSize=field(inventory,"Isi per pack/dus (pcs)",original.optString("packSize","1"),InputType.TYPE_CLASS_NUMBER,6);
        purchaseUnit=units(inventory,"Harga modal per");
        stockUnit=units(inventory,"Satuan stok masuk");
        cost=field(inventory,"Harga modal (Rp, opsional)","",InputType.TYPE_CLASS_NUMBER,14);
        packs=field(inventory,"Jumlah stok masuk","0",InputType.TYPE_CLASS_NUMBER,6);
        stockPreview=sub("");inventory.addView(stockPreview);
        photo=state==null?original.optString("photo"):state.getString("photo","");
        if (state!=null) {
            name.setText(state.getString("name"));barcode.setText(state.getString("barcode"));
            price.setText(state.getString("price"));stock.setText(state.getString("stock"));tax.setText(state.getString("tax"));discount.setText(state.getString("discount","0"));
        }
        if(state!=null){
            packSize.setText(state.getString("pack_size","1"));packs.setText(state.getString("packs","0"));cost.setText(state.getString("cost",""));
            stockUnit.setSelection(state.getInt("stock_unit"));purchaseUnit.setSelection(state.getInt("purchase_unit"));
        }
        for(EditText field:new EditText[]{stock,packSize,packs})
            field.addTextChangedListener(new android.text.TextWatcher(){
                public void beforeTextChanged(CharSequence s,int start,int count,int after){}
                public void onTextChanged(CharSequence s,int start,int before,int count){refreshStock();}
                public void afterTextChanged(android.text.Editable editable){}
            });
        stockUnit.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onNothingSelected(android.widget.AdapterView<?> parent){}
            public void onItemSelected(android.widget.AdapterView<?> parent,android.view.View row,int position,long id){refreshStock();}
        });
        MerchantRupiahInput.attach(price);MerchantRupiahInput.attach(cost);
        if(weighed){
            inventory.setVisibility(View.GONE);
            packSize.setText("1");
            packs.setText("0");
            cost.setText("");
            stockUnit.setSelection(0);
            purchaseUnit.setSelection(0);
        }
        refreshStock();showPhoto();save.setOnClickListener(v->submit());
    }
    private Spinner units(LinearLayout parent,String label){
        parent.addView(sub(label));Spinner spinner=new Spinner(this);
        spinner.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"Pcs","Pack / dus"}));
        spinner.setMinimumHeight(dp(44));parent.addView(spinner);return spinner;
    }
    private long count(EditText entry){return value(entry).isEmpty()?0:Long.parseLong(value(entry));}
    private void refreshStock(){
        try{
            long multiplier=stockUnit.getSelectedItemPosition()==1?count(packSize):1;
            long extra=MerchantPosCost.incomingUnits(count(packs),multiplier);
            java.math.BigDecimal old=MerchantPosCost.unit(baseProduct);
            stockPreview.setText("Stok masuk "+extra+" pcs · Stok akhir "+(count(stock)+extra)+" pcs"
                    +(old==null?"":"\nModal rata-rata tersimpan Rp "+old.stripTrailingZeros().toPlainString()+" / pcs"));
        }catch(IllegalArgumentException|ArithmeticException error){stockPreview.setText("Periksa jumlah stok dan isi pack.");}
    }
    private LinearLayout column(){LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.VERTICAL);return row;}
    private void camera(){
        if(checkSelfPermission(android.Manifest.permission.CAMERA)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{android.Manifest.permission.CAMERA},CAMERA_PERMISSION);return;
        }
        try {
            File directory=new File(getCacheDir(),"pos_camera");
            if(!directory.isDirectory()&&!directory.mkdirs()) throw new IOException("Cache kamera tidak tersedia");
            cameraOutput=File.createTempFile("product_",".jpg",directory);
            Uri uri=androidx.core.content.FileProvider.getUriForFile(this,getPackageName()+".posphotos",cameraOutput);
            Intent intent=new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)
                    .putExtra(android.provider.MediaStore.EXTRA_OUTPUT,uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            intent.setClipData(android.content.ClipData.newRawUri("Foto produk",uri));
            startActivityForResult(intent,CAMERA);
        } catch (IOException|RuntimeException failure) {
            if(cameraOutput!=null) cameraOutput.delete();
            cameraOutput=null;
            toast("Kamera Android belum dapat dibuka.");
        }
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] result){
        super.onRequestPermissionsResult(request,permissions,result);
        if(request==CAMERA_PERMISSION&&result.length>0&&result[0]==android.content.pm.PackageManager.PERMISSION_GRANTED)camera();
    }
    private void showExpiry(){
        expiryDate.setVisibility(expiryEnabled.isChecked()?android.view.View.VISIBLE:android.view.View.GONE);
        expiryDate.setText(expiry.isEmpty()?"Pilih tanggal kedaluwarsa":expiry);
    }
    private void chooseExpiry(){
        java.util.Calendar current=java.util.Calendar.getInstance();
        int y=current.get(java.util.Calendar.YEAR),m=current.get(java.util.Calendar.MONTH),d=current.get(java.util.Calendar.DAY_OF_MONTH);
        if(expiry.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")){
            y=Integer.parseInt(expiry.substring(0,4));m=Integer.parseInt(expiry.substring(5,7))-1;d=Integer.parseInt(expiry.substring(8));
        }
        new android.app.DatePickerDialog(this,(view,year,month,day)->{
            expiry=String.format(java.util.Locale.ROOT,"%04d-%02d-%02d",year,month+1,day);showExpiry();
        },y,m,d).show();
    }
    private EditText field(LinearLayout form,String label,String value,int type,int max) {
        form.addView(sub(label));
        EditText field=entry(label,value,type,max);form.addView(field);return field;
    }
    private EditText entry(String label,String value,int type,int max){
        EditText field=input(label,type);field.setText(value);field.setSingleLine(true);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(max)});
        return field;
    }
    private static String value(EditText input){return input.getText().toString().trim();}
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("name",value(name));state.putString("barcode",value(barcode));
        state.putString("price",value(price));state.putString("stock",value(stock));state.putString("tax",value(tax));
        state.putString("discount",value(discount));state.putString("expiry",expiry);state.putBoolean("expiry_enabled",expiryEnabled.isChecked());
        state.putString("pack_size",value(packSize));state.putString("packs",value(packs));state.putString("cost",value(cost));
        state.putInt("stock_unit",stockUnit.getSelectedItemPosition());state.putInt("purchase_unit",purchaseUnit.getSelectedItemPosition());
        state.putInt("category",category.getSelectedItemPosition());
        state.putBoolean("publish_transshop",publish.isChecked());
        if(cameraOutput!=null) state.putString("capture_file",cameraOutput.getName());
        state.putString("photo",photo);super.onSaveInstanceState(state);
    }
    private void submit() {
        try {
            String label=value(name);
            if (label.isEmpty()) {name.setError("Nama produk wajib diisi.");return;}
            long selling=MerchantRupiahInput.parse(value(price)), quantity=Long.parseLong(value(stock));
            double rate=Double.parseDouble(value(tax).replace(',','.'));
            double promo=value(discount).isEmpty()?0:Double.parseDouble(value(discount).replace(',','.'));
            if (!(promo>=0&&promo<=100)) {discount.setError("Diskon harus 0–100%.");return;}
            if(expiryEnabled.isChecked()&&expiry.isEmpty()){toast("Pilih tanggal kedaluwarsa.");return;}
            if (selling<1||selling>1000000000||quantity<0||quantity>999999||!(rate>=0&&rate<=100)) throw new NumberFormatException();
            long size=count(packSize), incoming=MerchantPosCost.incomingUnits(count(packs),stockUnit.getSelectedItemPosition()==1?size:1);
            long enteredCost=value(cost).isEmpty()?0:MerchantRupiahInput.parse(value(cost));
            if(size<1||size>999999||incoming<0||quantity+incoming>999999||enteredCost<0||enteredCost>1000000000){
                toast("Periksa isi pack, stok akhir (maks. 999.999 pcs), dan modal.");return;
            }
            java.math.BigDecimal previous=MerchantPosCost.unit(baseProduct);
            java.math.BigDecimal newCost=value(cost).isEmpty()?previous:
                    MerchantPosCost.unit(enteredCost,purchaseUnit.getSelectedItemPosition()==1?size:1);
            java.math.BigDecimal unit=incoming==0?newCost:MerchantPosCost.average(previous,quantity,newCost,incoming);
            JSONObject data=new JSONObject().put("id",id).put("name",label).put("price",selling)
                    .put("stock",quantity+incoming).put("packSize",size).put("unitCost",unit==null?JSONObject.NULL:unit.toPlainString()).put("tax",Math.round(rate*100)/100.0).put("barcode",value(barcode)).put("photo",photo).put("expiresOn",expiryEnabled.isChecked()?expiry:"").put("posDiscount",Math.round(promo*100)/100.0);
            int selection=Math.max(0,category.getSelectedItemPosition());
            data.put("transivaCategory",MerchantPosCategory.CODES[selection]);
            if(getIntent().getBooleanExtra("pos_owner",false))
                data.put("publishTransShop",publish.getVisibility()==View.VISIBLE&&publish.isChecked());
            setResult(RESULT_OK,new Intent().putExtra(PRODUCT,data.toString()).putExtra(OUTLET,outlet).putExtra("revision",getIntent().getIntExtra("revision",-1)));finish();
        } catch(Exception error){toast("Periksa harga, stok, dan pajak (0–100%).");}
    }
    @Override protected void onActivityResult(int code,int result,Intent data) {
        super.onActivityResult(code,result,data);
        com.google.zxing.integration.android.IntentResult scan=IntentIntegrator.parseActivityResult(code,result,data);
        if (scan!=null) {if (scan.getContents()!=null) barcode.setText(scan.getContents());return;}
        if (code==CAMERA) {
            File captured=cameraOutput;
            cameraOutput=null;
            if (result==RESULT_OK && captured!=null && captured.length()>0) {
                preparePhoto(Uri.fromFile(captured),captured);
            } else {
                if (captured!=null) captured.delete();
                if (result==RESULT_OK) toast("Kamera tidak menyimpan foto.");
            }
            return;
        }
        if (code==PHOTO && result==RESULT_OK && data!=null && data.getData()!=null)
            preparePhoto(data.getData(),null);
    }

    private void preparePhoto(Uri uri,File captured) {
        loadingPhoto=true;save.setEnabled(false);
        images.execute(()->{
            try {
                String image=readPhoto(uri);
                runOnUiThread(()->{if (!isDestroyed()&&!isFinishing()){photo=image;showPhoto();}});
            } catch(Exception failure){runOnUiThread(()->{if (!isDestroyed()) toast("Foto belum dapat dibaca.");});}
            finally {
                if(captured!=null) captured.delete();
                runOnUiThread(()->{if (!isDestroyed()){loadingPhoto=false;save.setEnabled(true);}});
            }
        });
    }
    @Override protected void onDestroy(){images.shutdown();super.onDestroy();}
    private void showPhoto() {
        byte[] bytes=photoBytes(photo);
        if (bytes==null) {com.bumptech.glide.Glide.with(this).clear(preview);preview.setImageResource(R.drawable.ic_merchant_package);}
        else com.bumptech.glide.Glide.with(this).load(bytes).centerCrop().into(preview);
    }
    static byte[] photoBytes(String value) {
        if (!value.startsWith(PREFIX)||value.length()>PREFIX.length()+4*((MAX_JPEG+2)/3)) return null;
        try {
            byte[] bytes=android.util.Base64.decode(value.substring(PREFIX.length()),android.util.Base64.NO_WRAP);
            return bytes.length<=MAX_JPEG?bytes:null;
        }
        catch(IllegalArgumentException error) {return null;}
    }
    private String readPhoto(Uri uri) throws IOException {
        PreparedImage resized;
        try {resized=prepareAiResizeToWebp(uri,"pos_photo",768,0,160*1024);}
        catch(Exception error){throw new IOException("Optimasi foto gagal.",error);}
        if(resized==null)throw new IOException("Foto kosong.");
        File temporary=resized.transformed&&"file".equals(resized.uri.getScheme())?new File(resized.uri.getPath()):null;
        try(InputStream input=getContentResolver().openInputStream(resized.uri)){
            Bitmap image=BitmapFactory.decodeStream(input);
            if(image==null)throw new IOException("Foto tidak dapat dibaca.");
            try{return encodePhoto(image);}finally{image.recycle();}
        }finally{if(temporary!=null)temporary.delete();}
    }
    private String encodePhoto(Bitmap bitmap)throws IOException {
        int side=Math.min(bitmap.getWidth(),bitmap.getHeight());
        Bitmap photo=Bitmap.createBitmap(PHOTO_EDGE,PHOTO_EDGE,Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas=new android.graphics.Canvas(photo);
        canvas.drawColor(android.graphics.Color.WHITE);
        int left=(bitmap.getWidth()-side)/2,top=(bitmap.getHeight()-side)/2;
        canvas.drawBitmap(bitmap,new android.graphics.Rect(left,top,left+side,top+side),
                new android.graphics.Rect(0,0,PHOTO_EDGE,PHOTO_EDGE),
                new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
        try(ByteArrayOutputStream out=new ByteArrayOutputStream()){
            for(int quality=90;quality>=42;quality-=6){
                out.reset();
                if(!photo.compress(Bitmap.CompressFormat.JPEG,quality,out)) break;
                if(out.size()<=MAX_JPEG) return PREFIX+android.util.Base64.encodeToString(out.toByteArray(),android.util.Base64.NO_WRAP);
            }
            throw new IOException("Foto produk terlalu kompleks.");
        }finally{photo.recycle();}
    }
}
