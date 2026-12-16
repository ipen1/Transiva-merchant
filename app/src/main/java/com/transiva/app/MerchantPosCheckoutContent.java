package com.transiva.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.Map;

final class MerchantPosCheckoutContent {
    interface ProductLookup { JSONObject find(String key); }
    interface StockCheck { boolean canSell(JSONObject product,int quantity); }

    private MerchantPosCheckoutContent() {}

    static String build(Map<String,Integer> cart,JSONObject book,String outlet,String outletName,int revision,
                        boolean offline,ProductLookup lookup,StockCheck stock) throws Exception {
        JSONArray items=new JSONArray();
        int photoBudget=96000;
        for (Map.Entry<String,Integer> entry:cart.entrySet()) {
            String key=entry.getKey();
            JSONObject product=lookup.find(key);
            int quantity=entry.getValue();
            if (!stock.canSell(product,quantity)) throw new IllegalArgumentException("Ketersediaan produk berubah.");
            String unit=MerchantPosUnits.unit(key);
            long price=product.optLong("price");
            JSONObject line=new JSONObject().put("id",MerchantPosUnits.base(key))
                    .put("name",label(product,"Produk")).put("qty",quantity).put("unit",unit)
                    .put("stockQty",quantity*(long)product.optInt("factor",1)).put("price",price)
                    .put("gross",MerchantPosUnits.retailGross(quantity,price,unit,product))
                    .put("tax",product.optDouble("tax",0)).put("productPercent",product.optDouble("posDiscount",0))
                    .put("image",product.optString("image"));
            String photo=product.optString("photo");
            if (photo.length()<=photoBudget) {
                line.put("photo",photo);
                photoBudget-=photo.length();
            }
            items.put(line);
        }
        JSONObject data=new JSONObject().put("items",items).put("outlet",outlet).put("revision",revision)
                .put("offline",offline).put("outlet_name",outletName).put("qr",book.optString("qrImage"));
        for (String key:new String[]{"types","people","discounts","staff"}) {
            JSONArray options=new JSONArray();
            JSONArray choices=book.optJSONArray(key);
            for (int i=0;choices!=null && i<choices.length() && (!offline || "types".equals(key));i++) {
                JSONObject choice=choices.optJSONObject(i);
                if (choice==null) continue;
                options.put(new JSONObject().put("id",choice.optString("id")).put("name",label(choice,""))
                        .put("points",choice.optLong("points")).put("member",choice.optDouble("member",0))
                        .put("percent",choice.optDouble("percent",0)));
            }
            data.put(key,options);
        }
        String payload=data.toString();
        if (payload.getBytes(StandardCharsets.UTF_8).length>550000) {
            throw new IllegalArgumentException("Data checkout terlalu besar. Kurangi produk pada keranjang.");
        }
        return payload;
    }

    private static String label(JSONObject item,String fallback) {
        return item==null?fallback:item.optString("name",fallback);
    }
}
