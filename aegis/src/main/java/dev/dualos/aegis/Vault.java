package dev.dualos.aegis;

import android.content.*;
import android.net.Uri;
import android.os.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import org.json.*;
import javax.net.ssl.HttpsURLConnection;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

final class Vault {
    interface Listener {void changed();}
    interface Task {String run() throws Exception;}
    private static Vault instance;
    static synchronized Vault get(Context c){
        Context app=c.getApplicationContext();
        if(instance==null||instance.context!=app)instance=new Vault(app);
        return instance;
    }
    final Context context;
    final File root;
    final WatchList watch;
    final Handler main=new Handler(Looper.getMainLooper());
    final ExecutorService worker=Executors.newSingleThreadExecutor();
    volatile String phase="",message="",lastId="";
    volatile DownloadApproval pendingDownload;
    volatile boolean stopDownload;
    volatile HttpURLConnection activeConnection;
    void pauseDownload(){
        stopDownload=true;
        DownloadApproval pending=pendingDownload;if(pending!=null)pending.decide(false);
        HttpURLConnection connection=activeConnection;
        if(connection!=null)new Thread(connection::disconnect,"download-stop").start();
    }
    static final class DownloadApproval {
        final String name,host,type;
        final long length;
        final CountDownLatch answer=new CountDownLatch(1);
        volatile boolean accepted;
        DownloadApproval(String name,String host,String type,long length){
            this.name=name;this.host=host;this.type=type;this.length=length;
        }
        synchronized void decide(boolean value){
            if(answer.getCount()==0)return;
            accepted=value;answer.countDown();
        }
    }
    Listener listener;
    Vault(Context c){
        context=c;watch=new WatchList(c);root=new File(c.getNoBackupFilesDir(),"vault");root.mkdirs();
        File[] files=root.listFiles();
        if(files!=null)for(File f:files)if(f.getName().endsWith(".tmp") ||
            (f.getName().endsWith(".blob") && !new File(root,f.getName().replace(".blob",".json")).exists()))f.delete();
    }
    File data(String id){return new File(root,UUID.fromString(id)+".blob");}
    private File note(String id){return new File(root,UUID.fromString(id)+".json");}
    void notifyUi(){main.post(()->{if(listener!=null)listener.changed();});}
    void progress(String s){phase=s;notifyUi();}
    synchronized boolean start(String label,Task task){
        if(!phase.isEmpty())return false;
        message="";progress(label);
        worker.execute(()->{String msg;
            try{msg=task.run();}catch(Exception e){msg=e.getMessage()==null?"작업을 마치지 못했습니다.":Inspector.clean(e.getMessage());}
            synchronized(this){message=msg;phase="";}notifyUi();
        });return true;
    }
    JSONObject load(String id)throws Exception{return new JSONObject(new String(Files.readAllBytes(note(id).toPath()),StandardCharsets.UTF_8));}
    List<JSONObject> records(){
        ArrayList<JSONObject> rows=new ArrayList<>();File[] notes=root.listFiles((d,n)->n.endsWith(".json"));
        if(notes!=null)for(File f:notes)try{rows.add(load(f.getName().replace(".json","")));}catch(Exception ignored){}
        rows.sort((a,b)->Long.compare(b.optLong("time"),a.optLong("time")));return rows;
    }
    void save(JSONObject rec)throws Exception{
        File file=note(rec.getString("id")),tmp=File.createTempFile("record-",".tmp",root);
        try{
            try(FileOutputStream out=new FileOutputStream(tmp)){
                out.write(rec.toString().getBytes(StandardCharsets.UTF_8));out.getFD().sync();
            }
            Files.move(tmp.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{tmp.delete();}
    }
    static URL address(String raw)throws IOException {
        try{
            URI u=new URI(raw.trim());
            if(!"https".equalsIgnoreCase(u.getScheme())||u.getHost()==null||u.getRawUserInfo()!=null)
                throw new IOException("직접 다운로드할 HTTPS 주소를 입력하세요.");
            return u.toURL();
        }catch(URISyntaxException e){throw new IOException("올바른 HTTPS 주소를 입력하세요.");}
    }
    String download(String raw)throws Exception{
        return download(raw,null,null);
    }
    static boolean sameOrigin(URL a,URL b){
        return a.getProtocol().equalsIgnoreCase(b.getProtocol()) && a.getHost().equalsIgnoreCase(b.getHost()) &&
            (a.getPort()<0?a.getDefaultPort():a.getPort())==(b.getPort()<0?b.getDefaultPort():b.getPort());
    }
    String download(String raw,String page,String agent)throws Exception{
        return download(raw,page,agent,false,null);
    }
    String download(String raw,String page,String agent,boolean game,String expected)throws Exception{
        return download(raw,page,agent,url->(HttpsURLConnection)url.openConnection(),this::confirmDownload,game,expected);
    }
    interface ConnectionFactory {HttpURLConnection open(URL url)throws IOException;}
    interface Approval {boolean accept(DownloadApproval request)throws Exception;}
    private boolean confirmDownload(DownloadApproval request)throws Exception{
        pendingDownload=request;progress("수신 파일 확인 대기");
        try{return request.answer.await(90,TimeUnit.SECONDS)&&request.accepted;}
        finally{pendingDownload=null;notifyUi();}
    }
    String download(String raw,String page,String agent,ConnectionFactory connections)throws Exception{
        return download(raw,page,agent,connections,this::confirmDownload);
    }
    String download(String raw,String page,String agent,ConnectionFactory connections,Approval approval)throws Exception{
        return download(raw,page,agent,connections,approval,false,null);
    }
    String download(String raw,String page,String agent,ConnectionFactory connections,Approval approval,boolean game,String expected)throws Exception{
        URL url=address(raw);
        stopDownload=false;
        PartialDownload partial=new PartialDownload(root,url.toString());
        URL origin=page==null?null:address(page);
        for(int i=0;i<6;i++){
            HttpURLConnection conn=connections.open(url);
            activeConnection=conn;
            conn.setConnectTimeout(15000);conn.setReadTimeout(20000);conn.setInstanceFollowRedirects(false);
            try {
                if(stopDownload)throw new IOException("수신 중단");
                conn.setRequestProperty("Accept-Encoding","identity");
                long offset=partial.offset(url);
                if(offset>0){
                    conn.setRequestProperty("Range","bytes="+offset+"-");
                    conn.setRequestProperty("If-Range",partial.saved.getString("etag"));
                }
                if(origin!=null){
                    conn.setRequestProperty("Referer",origin.toURI().resolve("/").toASCIIString());
                    if(sameOrigin(origin,url)){
                        String cookie=android.webkit.CookieManager.getInstance().getCookie(url.toString());
                        if(cookie!=null)conn.setRequestProperty("Cookie",cookie);
                        conn.setRequestProperty("Referer",page.split("#",2)[0]);
                    }
                    if(agent!=null)conn.setRequestProperty("User-Agent",agent);
                }
                int status=conn.getResponseCode();
                if(Set.of(301,302,303,307,308).contains(status)){
                    String next=conn.getHeaderField("Location");if(next==null)throw new IOException("이동할 주소가 없습니다.");
                    url=address(new URL(url,next).toString());continue;
                }
                if(origin!=null && (status==403||status==410))
                    throw new IOException("서버가 파일 요청을 거절했습니다(HTTP "+status+"). 페이지를 다시 열어 새 다운로드를 시도하세요.");
                if(status==416&&offset>0){partial.discard();continue;}
                if(status==206&&!partial.matches(conn,offset)){
                    partial.discard();throw new IOException("이어받을 파일이 변경됐습니다. 처음부터 다시 받아주세요.");
                }
                if(status!=200&&status!=206)throw new IOException("다운로드 실패 · HTTP "+status);
                if(status==200)offset=0;
                long length=status==206?partial.saved.getLong("size"):conn.getContentLengthLong();
                if(length>Inspector.MAX_FILE)throw new IOException("파일당 최대 2 GiB입니다.");
                if(length>0 && length-offset+64L*Inspector.MIB>root.getUsableSpace())throw new IOException("격리 저장 공간이 부족합니다.");
                String type=conn.getContentType();
                if(type!=null && (type.toLowerCase(Locale.ROOT).contains("text/html")||type.toLowerCase(Locale.ROOT).contains("application/xhtml")))throw new IOException("웹페이지가 반환됐습니다. 앱에서 페이지를 열고 새 다운로드 버튼을 눌러주세요.");
                String name=Uri.parse(url.toString()).getLastPathSegment();
                String disposition=conn.getHeaderField("Content-Disposition");
                if(disposition!=null)name=android.webkit.URLUtil.guessFileName(url.toString(),disposition,type);
                String filename=status==206&&disposition==null?partial.saved.getString("name"):Inspector.clean(name==null?"download":name);
                if(game&&(filename.toLowerCase(Locale.ROOT).matches(".*\\.(apk|exe|msi|lnk|bat|cmd|ps1|vbs|py|sh)$")||
                    type!=null&&type.contains("android.package-archive")))throw new IOException("게임 파일 모드에서 설치 파일 또는 스크립트 수신을 중단했습니다.");
                String display=expected!=null&&!expected.equals(filename)?"요청한 이름  "+Inspector.clean(expected)+"\n받을 이름  "+filename:filename;
                if(!approval.accept(new DownloadApproval(display,url.getHost(),type,length)))
                    throw new IOException("다운로드를 취소했습니다.");
                progress("격리 다운로드 중");
                if(offset==0)partial.begin(url,filename,length,conn.getHeaderField("ETag"),page,agent,game);
                try(InputStream in=conn.getInputStream();FileOutputStream out=new FileOutputStream(partial.data,true)){
                    byte[] bytes=new byte[65536];int n;long written=offset,last=0;
                    while((n=in.read(bytes))!=-1){
                        if(stopDownload)throw new IOException("다운로드 중단 · 재시도 가능");
                        written+=n;
                        if(written>Inspector.MAX_FILE||(length>=0&&written>length))throw new IOException("수신 크기 초과");
                        if(written-last>=Inspector.MIB){
                            if(root.getUsableSpace()<16L*Inspector.MIB)throw new IOException("저장 공간 부족");
                            progress("격리 다운로드 중 · "+MainActivity.bytes(written));last=written;
                        }
                        out.write(bytes,0,n);
                    }
                    out.getFD().sync();
                    if(written==0||length>=0&&written!=length)throw new IOException("전송 중단 · 재시도 가능");
                }
                String id=UUID.randomUUID().toString(),hash;
                try(InputStream in=new FileInputStream(partial.data)){hash=Inspector.copy(in,null,Inspector.MAX_FILE);}
                JSONObject rec=new JSONObject().put("id",id).put("name",filename).put("source",url.getHost()).put("sha",hash)
                    .put("game",game).put("time",System.currentTimeMillis()).put("bytes",partial.data.length()).put("error","검사 대기");
                if(!partial.data.renameTo(data(id)))throw new IOException("격리 저장 실패");
                save(rec);partial.discard();lastId=id;return rescan(id,"");
            }finally{activeConnection=null;conn.disconnect();}
        }
        throw new IOException("주소 이동이 너무 많습니다.");
    }
    List<JSONObject> pendingTransfers(){
        List<JSONObject> list=new ArrayList<>();
        File[] files=root.listFiles((d,n)->n.endsWith(".resume"));
        if(files!=null)for(File file:files)try{
            list.add(new JSONObject(new String(new android.util.AtomicFile(file).readFully(),StandardCharsets.UTF_8)));
        }catch(Exception ignored){}
        return list;
    }
    String receive(InputStream in,String name,String source,long expected)throws Exception{
        String id=UUID.randomUUID().toString();File tmp=new File(root,id+".tmp"), blob=data(id);
        try{
            String hash;
            try(FileOutputStream out=new FileOutputStream(tmp)){
                hash=Inspector.copy(in,new FilterOutputStream(out){
                    long written,nextCheck;
                    @Override public void write(byte[] bytes,int offset,int count)throws IOException{
                        if(written>=nextCheck){
                            if(root.getUsableSpace()<count+16L*Inspector.MIB)throw new IOException("격리 저장 공간이 부족합니다.");
                            nextCheck=written+Inspector.MIB;
                        }
                        out.write(bytes,offset,count);written+=count;
                    }
                },Inspector.MAX_FILE);out.getFD().sync();
            }
            if(tmp.length()==0 || (expected>=0 && expected!=tmp.length()))throw new IOException("수신이 완료되지 않았습니다.");
            JSONObject r=new JSONObject().put("id",id).put("name",Inspector.clean(name)).put("source",source)
                .put("sha",hash).put("time",System.currentTimeMillis()).put("bytes",tmp.length()).put("error","검사 대기");
            if(!tmp.renameTo(blob))throw new IOException("격리 저장 실패");
            save(r);lastId=id;return rescan(id,"");
        }finally{tmp.delete();}
    }
    String rescan(String id,String ref)throws Exception{
        JSONObject r=load(id);r.remove("items");r.put("error","검사 미완료");save(r);progress("격리 검사 중");
        try{
            JSONObject report=inspect(id,r.getString("name"),ref,-2,null);
            if(!report.has("items")||!r.getString("sha").equals(report.optString("sha")))
                throw new IOException(report.optString("error","파일 지문이 변경되었습니다."));
            r.put("items",report.getJSONArray("items")).put("ref",ref);r.remove("error");
            RomCatalog.identify(context,r.getJSONArray("items"));
            if(r.optBoolean("game"))for(int i=0;i<r.getJSONArray("items").length();i++){
                JSONObject row=r.getJSONArray("items").getJSONObject(i);
                if("APK".equals(row.optString("kind"))&&!Inspector.BLOCK.equals(row.optString("state")))
                    row.put("state",Inspector.HOLD).put("reason","게임 파일 모드에서 APK 반출 제한");
            }
            r.put("referenceSource","user").put("checkedAt",System.currentTimeMillis());
        }catch(Exception e){r.put("error",e.getMessage()==null?"검사 실패":e.getMessage());}
        WatchList.apply(r,watch.entries());
        JSONArray checked=r.optJSONArray("items");
        JSONObject receipts=r.optJSONObject("exports");
        if(checked!=null && receipts!=null)for(int i=0;i<checked.length();i++){
            JSONObject item=checked.getJSONObject(i);if(receipts.has(item.optString("sha")))item.put("exported",true);
        }
        save(r);lastId=id;return r.has("error")?"검사 미완료 · 격리 유지":"검사를 마쳤습니다.";
    }
    String updateRules(InputStream input)throws Exception{
        int count=watch.install(input),flagged=0,exported=0;
        for(JSONObject previous:records()){
            String id=previous.getString("id");rescan(id,previous.optString("ref"));JSONObject rec=load(id);
            JSONArray a=rec.optJSONArray("items");if(a!=null)for(int i=0;i<a.length();i++)
                if(a.getJSONObject(i).optString("reason").contains("Échap")){
                    flagged++;JSONObject row=a.getJSONObject(i);
                    if(row.optBoolean("exported")){
                        exported++;rec.put("exportAlert",true);save(rec);
                    }
                }
        }
        if(exported>0)TransferService.warn(context,exported);
        return "지문 "+count+"개 갱신 · 지난 파일 "+flagged+"개 일치 · 반출 이력 "+exported+"개";
    }
    private JSONObject inspect(String id,String name,String ref,int index,File stage)throws Exception{
        CountDownLatch latch=new CountDownLatch(1);IInspect[] remote=new IInspect[1];
        ServiceConnection link=new ServiceConnection(){
            public void onServiceConnected(ComponentName n,IBinder b){remote[0]=IInspect.Stub.asInterface(b);latch.countDown();}
            public void onServiceDisconnected(ComponentName n){latch.countDown();}
        };
        if(!context.bindService(new Intent(context,ScanService.class),link,Context.BIND_AUTO_CREATE))
            throw new IOException("격리 검사기를 시작할 수 없습니다.");
        File work=File.createTempFile("scan-",".tmp",root);
        try(ParcelFileDescriptor scratch=ParcelFileDescriptor.open(work,ParcelFileDescriptor.MODE_READ_WRITE);
            ParcelFileDescriptor in=ParcelFileDescriptor.open(data(id),ParcelFileDescriptor.MODE_READ_ONLY);
            ParcelFileDescriptor out=stage==null?null:ParcelFileDescriptor.open(stage,ParcelFileDescriptor.MODE_CREATE|ParcelFileDescriptor.MODE_TRUNCATE|ParcelFileDescriptor.MODE_WRITE_ONLY)){
            if(!latch.await(12,TimeUnit.SECONDS)||remote[0]==null)throw new IOException("검사기 연결 시간 초과");
            return new JSONObject(remote[0].inspect(in,name,ref,index,out,scratch));
        }finally{work.delete();context.unbindService(link);}
    }
    String export(String id,int index,Uri dest)throws Exception{
        JSONObject rec=load(id);WatchList.apply(rec,watch.entries());
        JSONArray items=rec.getJSONArray("items");JSONObject row=find(items,index);
        if(!Inspector.PASS.equals(row.getString("state"))) throw new IOException("반출할 수 없는 파일입니다.");
        File stage=File.createTempFile("export-",".tmp",root);
        try{
            JSONObject report=inspect(id,rec.getString("name"),rec.optString("ref"),index,stage);
            JSONObject current=find(report.getJSONArray("items"),index);
            String hash=row.getString("sha");
            String demo=Inspector.hex(Inspector.digest().digest(Samples.rom()));
            if(!hash.equals(demo) && !Inspector.matchesReference(hash,rec.optString("ref")))
                throw new IOException("신뢰한 원본 지문이 없습니다.");
            if(!Inspector.PASS.equals(current.getString("state"))||!hash.equals(current.getString("sha"))||
                !rec.getString("sha").equals(report.optString("sha")))throw new IOException("재검증 실패 · 격리 유지");
            try(InputStream in=new FileInputStream(stage)){
                if(!hash.equals(Inspector.copy(in,null,Inspector.MAX_FILE)))throw new IOException("반출 전 지문 불일치");
            }
            try(InputStream in=new FileInputStream(stage);OutputStream out=context.getContentResolver().openOutputStream(dest,"wt")){
                if(out==null)throw new IOException("목적지를 열 수 없습니다.");Inspector.copy(in,out,Inspector.MAX_FILE);
            }
            try(InputStream in=context.getContentResolver().openInputStream(dest)){
                if(in==null||!hash.equals(Inspector.copy(in,null,Inspector.MAX_FILE)))throw new IOException("저장 결과 검증 실패 · 격리 원본 보존");
            }
            JSONObject receipts=rec.optJSONObject("exports");if(receipts==null)receipts=new JSONObject();
            receipts.put(hash,System.currentTimeMillis());rec.put("exports",receipts);
            row.put("exported",true);save(rec);return "저장한 복사본의 SHA-256이 일치합니다.";
        }finally{stage.delete();}
    }
    static JSONObject find(JSONArray rows,int index)throws Exception{
        for(int i=0;i<rows.length();i++){JSONObject r=rows.getJSONObject(i);if(r.getInt("index")==index)return r;}
        throw new IOException("파일 항목이 없습니다.");
    }
    void remove(String id)throws Exception{
        File f=data(id);if(f.exists()&&!f.delete())throw new IOException("격리 사본 삭제 실패");note(id).delete();
    }
}
