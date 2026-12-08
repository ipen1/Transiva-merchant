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
    static org.json.JSONArray bulkTiers(JSONObject product) {
        org.json.JSONArray tiers=product.optJSONArray("bulkTiers");
        if(tiers!=null)return tiers;
        tiers=new org.json.JSONArray();
        int bundle=product.optInt("bulkQuantity");
        long total=product.optLong("bulkPrice");
        if(bundle>=2&&total>0)try{
            tiers.put(new JSONObject().put("qty",bundle).put("total",total));
        }catch(org.json.JSONException impossible){throw new IllegalStateException(impossible);}
        return tiers;
    }

    static long retailGross(int qty, long price, String unit, JSONObject product) {
        long best=gross(qty,price,unit);
        if(!"pcs".equals(unit))return best;
        org.json.JSONArray tiers=bulkTiers(product);
        for(int i=0;i<tiers.length();i++){
            JSONObject tier=tiers.optJSONObject(i);
            if(tier==null)continue;
            int bundle=tier.optInt("qty");
            long total=tier.optLong("total");
            if(bundle>=2&&total>0&&total<bundle*price)
                best=Math.min(best,(qty/bundle)*total+(qty%bundle)*price);
        }
        return best;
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
