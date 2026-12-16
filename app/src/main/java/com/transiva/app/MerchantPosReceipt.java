package com.transiva.app;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class MerchantPosReceipt {
    interface Formatting {
        String rupiah(long amount);
        String date(long timestamp);
        String product(JSONObject line);
    }

    private MerchantPosReceipt() {}

    static List<String> lines(JSONObject sale, Formatting format, Long outstanding, boolean pending) {
        List<String> lines=new ArrayList<>();
        if(sale.optLong("voidAt")>0) lines.add("TRANSAKSI DIBATALKAN");
        if(pending) lines.add("MENUNGGU SINKRONISASI");
        lines.add("TRANSIVA · "+sale.optString("outlet"));lines.add("No. "+sale.optString("id"));
        lines.add(format.date(sale.optLong("at")));lines.add(sale.optString("customerName")+" · "+sale.optString("type"));
        lines.add("Petugas "+sale.optString("staff"));lines.add(" ");
        JSONArray items=sale.optJSONArray("items");
        for (int index=0;items!=null && index<items.length();index++) {
            JSONObject line=items.optJSONObject(index);
            if (line==null) continue;
            lines.add(MerchantPosUnits.quantity(line)+" × "+format.product(line)+"   "+format.rupiah(MerchantPosUnits.gross(line)));
            if (line.optLong("productDiscount")>0) lines.add("  Diskon produk -"+format.rupiah(line.optLong("productDiscount")));
        }
        lines.add("Subtotal "+format.rupiah(sale.optLong("subtotal")));lines.add("Diskon "+format.rupiah(sale.optLong("discount")));
        lines.add("Pajak "+format.rupiah(sale.optLong("tax")));lines.add("Tukar poin "+format.rupiah(sale.optLong("redeem")));lines.add("Total "+format.rupiah(sale.optLong("total")));
        lines.add("Metode "+sale.optString("method").toUpperCase(Locale.ROOT));
        if ("cash".equals(sale.optString("method"))) {
            lines.add("Uang diterima "+format.rupiah(sale.optLong("cash")));lines.add("Kembalian "+format.rupiah(sale.optLong("cash")-sale.optLong("total")));
        }
        if ("debt".equals(sale.optString("method")) && outstanding!=null)
            lines.add("Sisa kasbon "+format.rupiah(outstanding));
        if (!sale.optString("reference").isEmpty()) lines.add("Ref. QRIS "+sale.optString("reference"));
        return lines;
    }
}
