package dev.dualos.aegis;

import android.content.*;
import android.net.Uri;
import android.os.*;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.*;
import org.robolectric.shadow.api.Shadow;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=35)
public class VaultFlowTest {
    Vault vault;
    ExecutorService worker;
    @Before public void setup(){
        android.app.Application app=RuntimeEnvironment.getApplication();
        vault=Vault.get(app);worker=Executors.newSingleThreadExecutor();
        ShadowApplication shadow=Shadow.extract(app);
        ScanService service=Robolectric.buildService(ScanService.class).create().get();
        shadow.setComponentNameAndServiceForBindService(new ComponentName(app,ScanService.class),service.onBind(null));
    }
    @After public void close(){worker.shutdownNow();vault.phase="";}
    <T>T run(Callable<T> job)throws Exception {
        Future<T> result=worker.submit(job);
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(16);
        while(!result.isDone()&&System.nanoTime()<end){ShadowLooper.idleMainLooper();Thread.sleep(5);}
        return result.get(1,TimeUnit.SECONDS);
    }
    @Test public void normalEntryInspectsMixedZipAndRejectsBlockedExport()throws Exception {
        byte[] mixed=Samples.archive();
        run(()->vault.receive(new ByteArrayInputStream(mixed),"shared.zip","example.test",mixed.length));
        JSONObject record=vault.load(vault.lastId);
        assertFalse(record.optString("error"),record.has("error"));
        assertEquals(4,record.getJSONArray("items").length());
        assertThrows(IOException.class,()->vault.export(vault.lastId,1,Uri.parse("content://dest/blocked")));
        Uri uri=Uri.parse("content://dest/verified.nes");ByteArrayOutputStream dest=new ByteArrayOutputStream();
        ShadowContentResolver resolver=Shadow.extract(vault.context.getContentResolver());
        resolver.registerOutputStream(uri,dest);resolver.registerInputStream(uri,new ByteArrayInputStream(Samples.rom()));
        run(()->vault.export(vault.lastId,0,uri));assertArrayEquals(Samples.rom(),dest.toByteArray());
        assertTrue(vault.load(vault.lastId).getJSONArray("items").getJSONObject(0).getBoolean("exported"));
    }
    @Test public void corruptDestinationCannotProduceSuccessReceipt()throws Exception {
        byte[] sample=Samples.rom();
        run(()->vault.receive(new ByteArrayInputStream(sample),"r.nes","local",sample.length));
        Uri uri=Uri.parse("content://dest/broken");ShadowContentResolver resolver=Shadow.extract(vault.context.getContentResolver());
        resolver.registerOutputStream(uri,new ByteArrayOutputStream());resolver.registerInputStream(uri,new ByteArrayInputStream(new byte[0]));
        assertThrows(ExecutionException.class,()->run(()->vault.export(vault.lastId,-1,uri)));
        assertTrue(vault.data(vault.lastId).exists());
        assertFalse(vault.load(vault.lastId).getJSONArray("items").getJSONObject(0).optBoolean("exported"));
    }
    static class Reply extends HttpURLConnection {
        final int status;
        final String type,location;
        final byte[] body;
        Reply(URL url,int status,String type,String location,byte[] body){
            super(url);this.status=status;this.type=type;this.location=location;this.body=body;
        }
        @Override public int getResponseCode(){return status;}
        @Override public String getContentType(){return type;}
        @Override public String getHeaderField(String name){return "Location".equalsIgnoreCase(name)?location:null;}
        @Override public long getContentLengthLong(){return body.length;}
        @Override public InputStream getInputStream(){return new ByteArrayInputStream(body);}
        @Override public void connect(){}
        @Override public void disconnect(){}
        @Override public boolean usingProxy(){return false;}
    }
    @Test public void browserRedirectReceivesAndScansWithoutForwardingPageCookie()throws Exception{
        String page="https://example.org/game?choice=1", next="https://cdn.example.org/game.zip";
        Reply first=new Reply(new URL(page),302,"text/html",next,new byte[0]);
        Reply last=new Reply(new URL(next),200,"application/zip",null,Samples.archive());
        android.webkit.CookieManager.getInstance().setCookie(page,"session=local");
        run(()->vault.download(page,page+"#section","TestBrowser",url->url.getHost().equals("example.org")?first:last,request->{
            assertEquals("cdn.example.org",request.host);assertEquals("game.zip",request.name);return true;
        }));
        assertEquals("session=local",first.getRequestProperty("Cookie"));
        assertNull(last.getRequestProperty("Cookie"));
        assertEquals(page,first.getRequestProperty("Referer"));
        assertEquals("https://example.org/",last.getRequestProperty("Referer"));
        assertEquals("TestBrowser",last.getRequestProperty("User-Agent"));
        var record=vault.load(vault.lastId);
        assertEquals("cdn.example.org",record.getString("source"));
        assertEquals(4,record.getJSONArray("items").length());
        assertEquals(Inspector.TEST,record.getJSONArray("items").getJSONObject(1).getString("state"));
    }
    @Test public void htmlResponseDoesNotCreateDownloadRecord()throws Exception{
        String page="https://example.org/game";
        int before=vault.records().size();
        IOException failure=assertThrows(IOException.class,()->vault.download(page,page,null,
            url->new Reply(url,200,"text/html; charset=utf-8",null,new byte[]{1})));
        assertTrue(failure.getMessage().contains("웹페이지"));assertEquals(before,vault.records().size());
    }
    @Test public void resumeAfterTruncationValidatesRangeAndReassemblesOriginal()throws Exception{
        String url="https://example.org/rom.nes";byte[] rom=Samples.rom();
        byte[] prefix=java.util.Arrays.copyOf(rom,12);
        Reply cut=new Reply(new URL(url),200,"application/octet-stream",null,prefix){
            public long getContentLengthLong(){return rom.length;}
            public String getHeaderField(String name){return name.equals("ETag")?"\"sample-v1\"":null;}
        };
        assertThrows(IOException.class,()->vault.download(url,null,null,u->cut,req->true));
        assertEquals(1,vault.pendingTransfers().size());
        Reply tail=new Reply(new URL(url),206,"application/octet-stream",null,java.util.Arrays.copyOfRange(rom,12,rom.length)){
            public String getHeaderField(String name){return name.equals("ETag")?"\"sample-v1\"":name.equals("Content-Range")?
                "bytes 12-"+(rom.length-1)+"/"+rom.length:null;}
        };
        run(()->vault.download(url,null,null,u->tail,req->true));
        assertEquals("bytes=12-",tail.getRequestProperty("Range"));assertTrue(vault.pendingTransfers().isEmpty());
        assertArrayEquals(rom,java.nio.file.Files.readAllBytes(vault.data(vault.lastId).toPath()));
    }
    @Test public void changedRangeCannotAppendAndGameModeRejectsInstaller()throws Exception{
        String address="https://example.org/game";URL url=new URL(address);
        PartialDownload partial=new PartialDownload(vault.root,address);partial.begin(url,"rom.iso",10,"\"one\"",null,null,true);
        java.nio.file.Files.write(partial.data.toPath(),new byte[]{1,2});
        Reply changed=new Reply(url,206,"application/zip",null,new byte[8]);
        assertThrows(IOException.class,()->vault.download(address,null,null,u->changed,req->true));
        assertFalse(partial.data.exists());
        Reply apk=new Reply(url,200,"application/vnd.android.package-archive",null,new byte[]{1});
        assertThrows(IOException.class,()->vault.download(address,null,null,u->apk,req->{fail("unexpected approval");return true;},true,"game.iso"));
    }
    @Test public void rejectingChangedFinalFilePreventsReceipt()throws Exception{
        int before=vault.records().size();
        Reply response=new Reply(new URL("https://cdn.example.org/setup.apk"),200,"application/vnd.android.package-archive",null,Samples.rom());
        assertThrows(IOException.class,()->vault.download(response.getURL().toString(),null,null,url->response,request->{
            assertEquals("setup.apk",request.name);return false;
        }));
        assertEquals(before,vault.records().size());
    }
}
