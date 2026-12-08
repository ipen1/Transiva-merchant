package com.transiva.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;

/** Owns the durable offline queue and its local stock reservations. */
final class MerchantPosOfflineJournal {
    private final MerchantPosPending disk;
    private final Map<String,Long> reserved = new HashMap<>();
    private JSONObject state = new JSONObject();

    MerchantPosOfflineJournal(MerchantPosPending disk) {
        this.disk = disk;
    }

    void load() throws Exception {
        JSONObject saved = disk.read();
        if (saved != null) replace(saved);
    }

    void save(JSONObject next) throws Exception {
        disk.write(next);
        replace(next);
    }

    JSONObject state() { return state; }

    JSONArray queue() {
        JSONArray queue = state.optJSONArray("queue");
        return queue == null ? new JSONArray() : queue;
    }

    long stockUsed(String outlet, String base) {
        return outlet.equals(state.optString("outlet")) ? reserved.getOrDefault(base, 0L) : 0L;
    }

    String acknowledge(JSONObject request, int revision, JSONArray serverProducts) throws Exception {
        JSONObject confirmed = request.getJSONObject("sale");
        String id = confirmed.getString("id");
        JSONObject latest = new JSONObject(state.toString());
        JSONArray pending = latest.getJSONArray("queue");
        JSONObject head = pending.optJSONObject(0);
        if (head == null || !request.getString("request").equals(head.optString("request"))) {
            throw new IllegalStateException("Transaksi pertama pada antrean telah berubah.");
        }
        pending.remove(0);
        if (serverProducts != null) latest.getJSONObject("book").put("products",serverProducts);
        JSONArray catalog=latest.optJSONArray("catalog");
        JSONArray items=confirmed.getJSONArray("items");
        if (catalog != null) for (int i=0;i<items.length();i++) {
            JSONObject item=items.getJSONObject(i);
            for (int j=0;j<catalog.length();j++) {
                JSONObject linked=catalog.optJSONObject(j);
                if (linked == null || !item.optString("id").equals(linked.optString("id")) || linked.isNull("stock")) continue;
                linked.put("stock",Math.max(0,linked.optInt("stock")-item.optInt("stockQty",item.optInt("qty"))));
                break;
            }
        }
        if (id.equals(latest.optString("lastReceiptId"))) {
            latest.remove("lastReceiptId");
            latest.remove("lastReceipt");
        }
        latest.put("revision",revision);
        save(latest);
        return id;
    }

    private void replace(JSONObject next) {
        state = next;
        reserved.clear();
        JSONArray entries = queue();
        for (int i = 0; i < entries.length(); i++) {
            JSONObject job = entries.optJSONObject(i);
            JSONObject sale = job == null ? null : job.optJSONObject("sale");
            JSONArray items = sale == null ? null : sale.optJSONArray("items");
            if (items == null) continue;
            for (int j = 0; j < items.length(); j++) {
                JSONObject item = items.optJSONObject(j);
                if (item == null) continue;
                reserved.merge(item.optString("id"), item.optLong("stockQty", item.optLong("qty")), Long::sum);
            }
        }
    }
}
