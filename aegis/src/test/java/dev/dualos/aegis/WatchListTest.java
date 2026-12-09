package dev.dualos.aegis;

import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=35)
public class WatchListTest {
    @Test public void bundledListRetroactivelyBlocksMemberAndRoot()throws Exception {
        Set<String> list=new WatchList(RuntimeEnvironment.getApplication()).entries();
        String sha="2f3bc9ebe8c249f0416f5b0367f34b4b8f6aaa7d351dc5b4912fe2558491b6b7";
        assertEquals(3228,list.size());assertTrue(list.contains(sha));
        JSONObject row=new JSONObject().put("sha",sha).put("state","pass");
        JSONObject record=new JSONObject().put("sha","outer").put("items",new JSONArray().put(row));
        WatchList.apply(record,list);assertEquals("block",row.getString("state"));
        JSONObject iso=new JSONObject().put("sha","iso").put("state","pass").put("childHashes",new JSONArray().put(sha));
        JSONObject isoRecord=new JSONObject().put("sha","iso").put("items",new JSONArray().put(iso));
        WatchList.apply(isoRecord,list);assertEquals("block",iso.getString("state"));
        record.put("sha",sha).put("error","미완료");WatchList.apply(record,list);
        assertFalse(record.has("error"));assertEquals(-1,record.getJSONArray("items").getJSONObject(0).getInt("index"));
    }
    @Test public void malformedUpdateIsRejected()throws Exception{
        assertThrows(java.io.IOException.class,()->WatchList.parse("<html>login</html>".getBytes(StandardCharsets.UTF_8)));
        String csv="SHA256,Package Name,Certificate,Version,App\n"+"a".repeat(64)+",test,cert,1,example\n";
        assertEquals(1,WatchList.parse(csv.getBytes(StandardCharsets.UTF_8)).size());
    }
}
