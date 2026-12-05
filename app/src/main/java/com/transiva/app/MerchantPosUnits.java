package com.transiva.app;

import org.json.JSONObject;
import java.math.BigDecimal;

final class MerchantPosUnits {
    private MerchantPosUnits() {}

    static String key(String id,String unit) {return "pcs".equals(unit)?id:id+"|"+unit;}
    static String base(String key) {
        int split=key.lastIndexOf('|');
        return split<0?key:key.substring(0,split);
    }
    static String unit(String key) {
        int split=key.lastIndexOf('|');
        return split<0?"pcs":key.substring(split+1);
    }
    static long gross(int qty,long price,String unit) {
        return "kg".equals(unit)?(qty*price+500)/1000:qty*price;
    }
    static long retailGross(int qty, long price, String unit, JSONObject product) {
        int bundle = product.optInt("bulkQuantity");
        long bundlePrice = product.optLong("bulkPrice");
        if ("pcs".equals(unit) && bundle >= 2 && bundlePrice > 0 && bundlePrice < bundle * price) {
            return (qty / bundle) * bundlePrice + (qty % bundle) * price;
        }
        return gross(qty, price, unit);
    }

    static long gross(JSONObject line) {
        return line.optLong("gross",gross(line.optInt("qty"),line.optLong("price"),line.optString("unit","pcs")));
    }
    static String quantity(int qty,String unit) {
        if("kg".equals(unit)) return BigDecimal.valueOf(qty,3).stripTrailingZeros().toPlainString().replace('.',',')+" kg";
        return qty+" "+unit;
    }
    static String quantity(JSONObject line) {
        return quantity(line.optInt("qty"),line.optString("unit","pcs"));
    }
    static int grams(String input) {
        try {
            int value=new BigDecimal(input.trim().replace(',','.')).movePointRight(3).intValueExact();
            if(value>0&&value<=999999)return value;
        } catch (RuntimeException ignored) {}
        throw new IllegalArgumentException("Isi berat 0,001–999,999 kg (maksimal 3 angka desimal).");
    }
}
