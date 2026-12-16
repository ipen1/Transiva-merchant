package com.transiva.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;

/** Owns the durable offline queue and its local stock reservations. */
final class MerchantPosOfflineJournal {
    private static final Map<String,MerchantPosOfflineJournal> JOURNALS = new HashMap<>();
    private final MerchantPosQueueStore disk;
    private int visibleScreens;
    private boolean syncInFlight;

    static synchronized MerchantPosOfflineJournal open(MerchantPosPending disk) {
        return JOURNALS.computeIfAbsent(disk.path().getAbsolutePath(), key -> new MerchantPosOfflineJournal(disk));
    }

    synchronized void screenVisible(boolean visible) {
        visibleScreens = Math.max(0, visibleScreens + (visible ? 1 : -1));
    }

    synchronized boolean claimSync(boolean background) {
        if (syncInFlight || (background && visibleScreens > 0)) return false;
        syncInFlight = true;
        return true;
    }

    synchronized void releaseSync() { syncInFlight = false; }
    synchronized boolean isSyncing() { return syncInFlight; }
    private final Map<String,Long> reserved = new HashMap<>();
    private JSONObject state = new JSONObject();

    private MerchantPosOfflineJournal(MerchantPosPending disk) {
        this.disk = new MerchantPosQueueStore(disk);
    }

    synchronized void load() throws Exception {
        JSONObject saved = disk.load();
        if (saved != null) replace(saved);
    }

    synchronized void save(JSONObject next) throws Exception {
        disk.write(next);
        replace(next);
    }

    synchronized JSONObject state() { return state; }

    synchronized JSONArray queue() {
        JSONArray queue = state.optJSONArray("queue");
        return queue == null ? new JSONArray() : queue;
    }

    synchronized long stockUsed(String outlet, String base) {
        return outlet.equals(state.optString("outlet")) ? reserved.getOrDefault(base, 0L) : 0L;
    }

    synchronized void enqueue(JSONObject sale,int revision) throws Exception {
        JSONObject next=new JSONObject(state.toString());
        JSONArray jobs=next.optJSONArray("queue");
        if (jobs==null) jobs=new JSONArray();
        if (jobs.length()>=1000) throw new IllegalStateException("Antrean offline penuh");
        JSONObject lease=next.getJSONObject("lease");
        jobs.put(new JSONObject().put("revision",revision).put("request",java.util.UUID.randomUUID().toString())
                .put("offline_lease",lease.getString("token")).put("sale",sale));
        next.put("queue",jobs).put("lastReceipt",sale).put("lastReceiptId",sale.getString("id"));
        if (next.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>8_000_000)
            throw new IllegalStateException("Antrean offline penuh");
        save(next);
    }

    static JSONObject resolutionPayload(JSONObject job,String replacement,String reason) throws Exception {
        if (reason.isEmpty() || reason.length()>240) throw new IllegalArgumentException("Isi alasan maksimal 240 karakter.");
        JSONObject sale=job.getJSONObject("sale");
        return new JSONObject().put("request",job.getString("request")).put("sale_ref",sale.getString("id"))
                .put("amount",sale.getLong("total")).put("sale_at",sale.getLong("at"))
                .put("offline_lease",job.getString("offline_lease")).put("note",reason)
                .put("outcome",replacement.isEmpty()?"refunded":"recorded")
                .put("replacement_ref",replacement.isEmpty()?JSONObject.NULL:replacement);
    }

    synchronized boolean containsSale(String saleId) {
        JSONArray entries=queue();
        for (int index=0;index<entries.length();index++) {
            JSONObject item=entries.optJSONObject(index);
            JSONObject sale=item==null?null:item.optJSONObject("sale");
            if (sale!=null && saleId.equals(sale.optString("id"))) return true;
        }
        return false;
    }

    synchronized JSONObject issueFor(String saleId) {
        JSONObject issue=state.optJSONObject("syncIssue");
        return issue!=null && saleId.equals(issue.optString("sale_id")) ? issue : null;
    }

    synchronized JSONObject currentIssue() {
        JSONObject job=queue().optJSONObject(0);
        JSONObject sale=job==null?null:job.optJSONObject("sale");
        return sale==null?null:issueFor(sale.optString("id"));
    }

    static boolean canResolve(String code) {
        return "POS_INVALID_SALE".equals(code) || "POS_CATALOG_CHANGED".equals(code);
    }

    synchronized void recordIssue(JSONObject job,JSONObject reply) throws Exception {
        JSONObject head=queue().optJSONObject(0);
        if (head==null || !head.optString("request").equals(job.getString("request"))) return;
        JSONObject sale=head.getJSONObject("sale");
        String code=reply.optString("code","POS_TEMPORARY");
        String message=reply.optString("message","Transaksi perlu diperiksa.");
        JSONObject issue=new JSONObject().put("sale_id",sale.getString("id")).put("code",code)
                .put("message",message.substring(0,Math.min(240,message.length())));
        save(new JSONObject(state.toString()).put("syncIssue",issue));
    }

    synchronized String applyReply(JSONObject job,JSONObject reply,int revision) throws Exception {
        if ("POS_OFFLINE_RESOLVED".equals(reply.optString("code"))
                && job.getString("request").equals(reply.optString("resolved_request"))) {
            discardResolved(job,reply.optString("resolution_id"),"Penyelesaian sudah tercatat di server.");
            return job.getJSONObject("sale").getString("id");
        }
        if (!reply.optBoolean("success")) { recordIssue(job,reply); return ""; }
        return acknowledge(job,reply.optInt("revision",revision),offlineProducts(reply.optJSONObject("book")));
    }

    static JSONArray offlineProducts(JSONObject book) throws Exception {
        return book==null?null:cleanProducts(book.optJSONArray("products"));
    }

    static JSONArray cleanProducts(JSONArray source) throws Exception {
        JSONArray clean=new JSONArray();
        String[] keys={"id","name","price","stock","barcode","category","tax","posDiscount","reason",
                "saleMeasure","packSize","packPrice","caseSize","casePrice","packBarcode","caseBarcode",
                "bulkQuantity","bulkPrice","bulkTiers","requiresTopping","transivaCategory"};
        for (int i=0;source!=null&&i<source.length();i++) {
            JSONObject row=source.optJSONObject(i);
            if (row==null) continue;
            JSONObject copy=new JSONObject();
            for (String key:keys) if (row.has(key)) copy.put(key,row.opt(key));
            clean.put(copy);
        }
        return clean;
    }

    synchronized String acknowledge(JSONObject request, int revision, JSONArray serverProducts) throws Exception {
        JSONObject confirmed = request.getJSONObject("sale");
        String id = confirmed.getString("id");
        JSONObject latest = new JSONObject(state.toString());
        JSONArray pending = latest.getJSONArray("queue");
        JSONObject head = pending.optJSONObject(0);
        if (head == null || !request.getString("request").equals(head.optString("request"))) {
            throw new IllegalStateException("Transaksi pertama pada antrean telah berubah.");
        }
        pending.remove(0);
        latest.remove("syncIssue");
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

    synchronized void discardResolved(JSONObject request, String resolutionId, String note) throws Exception {
        JSONObject next = new JSONObject(state.toString());
        JSONArray entries = next.getJSONArray("queue");
        JSONObject head = entries.optJSONObject(0);
        if (head == null || !request.getString("request").equals(head.optString("request"))) return;
        entries.remove(0);
        next.remove("syncIssue");
        JSONArray audit = next.optJSONArray("reconciled");
        if (audit == null) audit = new JSONArray();
        audit.put(new JSONObject().put("job",request).put("resolution_id",resolutionId)
                .put("note",note).put("at",System.currentTimeMillis()));
        while (audit.length() > 30) audit.remove(0);
        next.put("reconciled", audit);
        if (request.getJSONObject("sale").optString("id").equals(next.optString("lastReceiptId"))) {
            next.remove("lastReceiptId");
            next.remove("lastReceipt");
        }
        save(next);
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
