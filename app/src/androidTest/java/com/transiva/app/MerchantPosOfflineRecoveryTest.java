package com.transiva.app;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.util.UUID;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class MerchantPosOfflineRecoveryTest {
    @Test public void queueSurvivesDiskReopenAndOnlyClearsAfterAcknowledgement() throws Exception {
        Context app=InstrumentationRegistry.getInstrumentation().getTargetContext();
        MerchantPosPending pending=new MerchantPosPending(app,UUID.randomUUID().toString(),"test",false,"test-pos-");
        File database=new File(pending.path().getPath()+".sqlite");
        MerchantPosOfflineJournal journal=MerchantPosOfflineJournal.open(pending);
        try {
            JSONObject product=new JSONObject().put("id","item").put("stock",10);
            JSONObject book=new JSONObject().put("products",new JSONArray().put(product));
            journal.save(new JSONObject().put("outlet","17").put("book",book)
                    .put("lease",new JSONObject().put("token","test"))
                    .put("catalog",new JSONArray().put(product)).put("queue",new JSONArray()));
            JSONObject line=new JSONObject().put("id","item").put("qty",2).put("stockQty",2);
            JSONObject sale=new JSONObject().put("id","receipt").put("offline",true)
                    .put("items",new JSONArray().put(line)).put("total",10000);
            journal.enqueue(sale,4);
            JSONObject disk=new MerchantPosQueueStore(pending).load();
            JSONObject job=disk.getJSONArray("queue").getJSONObject(0);
            assertEquals("receipt",job.getJSONObject("sale").getString("id"));
            assertEquals(2,journal.stockUsed("17","item"));
            assertTrue(journal.containsSale("receipt"));
            JSONObject conflict=new JSONObject().put("success",false).put("code","POS_CATALOG_CHANGED")
                    .put("message","Data produk berubah");
            assertEquals("",journal.applyReply(job,conflict,4));
            disk=new MerchantPosQueueStore(pending).load();
            assertEquals(1,disk.getJSONArray("queue").length());
            assertEquals("receipt",disk.getJSONObject("syncIssue").getString("sale_id"));
            assertEquals(job.getString("request"),disk.getJSONArray("queue").getJSONObject(0).getString("request"));
            journal.load();
            JSONObject ack=new JSONObject().put("success",true).put("revision",5);
            assertEquals("receipt",journal.applyReply(job,ack,4));
            disk=new MerchantPosQueueStore(pending).load();
            assertEquals(0,disk.getJSONArray("queue").length());
            assertFalse(disk.has("syncIssue"));
            assertFalse(journal.containsSale("receipt"));
            assertEquals(8,disk.getJSONArray("catalog").getJSONObject(0).getInt("stock"));
            assertEquals(0,journal.stockUsed("17","item"));
        } finally {
            SQLiteDatabase.deleteDatabase(database);
        }
    }
}
