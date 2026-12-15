package com.transiva.app;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.LongFunction;

final class MerchantPosReportSummary {
    final Map<String,Long> daily=new TreeMap<>();
    final List<String[]> export=new ArrayList<>();
    long total, tax, discount, cost, profit;
    int known;

    static MerchantPosReportSummary build(JSONArray sales,String month,LongFunction<String> dateFor) {
        MerchantPosReportSummary result=new MerchantPosReportSummary();
        for(int i=0;i<sales.length();i++){
            JSONObject sale=sales.optJSONObject(i);
            if(sale==null)continue;
            String day=dateFor.apply(sale.optLong("at"));
            if(!day.startsWith(month))continue;
            long total=sale.optLong("total");
            result.daily.merge(day,total,Long::sum);
            result.total+=total;
            result.tax+=sale.optLong("tax");
            result.discount+=sale.optLong("discount");
            if(!sale.isNull("costOfGoods")&&!sale.isNull("grossProfit")){
                result.cost+=sale.optLong("costOfGoods");
                result.profit+=sale.optLong("grossProfit");
                result.known++;
            }
            result.export.add(new String[]{day,sale.optString("id"),sale.optString("staff"),sale.optString("staffKey"),
                    sale.optString("method"),sale.optString("subtotal"),sale.optString("discount"),sale.optString("tax"),
                    sale.optString("redeem"),sale.optString("total"),
                    sale.isNull("costOfGoods")?"":sale.optString("costOfGoods"),
                    sale.isNull("grossProfit")?"":sale.optString("grossProfit")});
        }
        return result;
    }
}
