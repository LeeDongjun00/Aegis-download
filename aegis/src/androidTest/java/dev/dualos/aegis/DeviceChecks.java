package dev.dualos.aegis;

import android.app.*;
import android.content.*;
import android.os.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.zip.*;
import org.json.*;

public final class DeviceChecks extends Instrumentation {
    private final CountDownLatch bound=new CountDownLatch(1);
    private IInspect service;
    private final ServiceConnection connection=new ServiceConnection(){
        public void onServiceConnected(ComponentName name,IBinder binder){service=IInspect.Stub.asInterface(binder);bound.countDown();}
        public void onServiceDisconnected(ComponentName name){}
    };
    private String corpus;
    @Override public void onCreate(Bundle args){super.onCreate(args);corpus=args==null?null:args.getString("corpus");start();}
    @Override public void onStart(){
        Bundle result=new Bundle();boolean connected=false;
        try{
            Context app=getTargetContext();
            connected=app.bindService(new Intent(app,ScanService.class),connection,Context.BIND_AUTO_CREATE);
            if(!connected||!bound.await(10,TimeUnit.SECONDS))throw new IOException("scanner unavailable");
            if(corpus!=null){
                if(!corpus.matches("[0-9a-f]{32}"))throw new IOException("평가 경로 오류");
                File folder=new File(getTargetContext().getCacheDir(),"evaluation/"+corpus);
                try{result.putString("metrics",evaluateCorpus(folder).toString());}
                finally{
                    try(var paths=java.nio.file.Files.walk(folder.toPath())){
                        paths.sorted(java.util.Comparator.reverseOrder()).forEach(path->path.toFile().delete());
                    }
                }
                return;
            }
            File zip=File.createTempFile("checks-",".zip",app.getCacheDir());
            try{
                try(ZipOutputStream out=new ZipOutputStream(new FileOutputStream(zip))){
                    for(String value:new String[]{"dex\nLjava/lang/ProcessBuilder; Ljava/net/Socket; /system/bin/sh","dex\nLjava/lang/ProcessBuilder;"}){
                        out.putNextEntry(new ZipEntry("sample"+value.length()+".dex"));out.write(value.getBytes(StandardCharsets.US_ASCII));out.closeEntry();
                    }
                }
                JSONArray rows=scan(zip).getJSONArray("items");
                if(!"ShellNetwork".equals(rows.getJSONObject(0).optString("yara"))||rows.getJSONObject(1).has("yara"))throw new IOException("YARA mismatch");
                byte[] image=new byte[4096];ByteBuffer hdr=ByteBuffer.wrap(image);
                hdr.put("MComprHD".getBytes(StandardCharsets.US_ASCII)).putInt(124).putInt(5);
                hdr.putLong(32,2048);hdr.putLong(40,124);hdr.putInt(56,2048);hdr.putInt(60,2048);hdr.putInt(124,1);
                try(FileOutputStream out=new FileOutputStream(zip)){out.write(image);}
                JSONObject chd=scan(zip).getJSONArray("items").getJSONObject(0);
                if(!"CHD".equals(chd.optString("kind"))||!Inspector.HOLD.equals(chd.optString("state")))throw new IOException("CHD mismatch");
                result.putString("verified","isolated YARA positive/negative, decoded CHDv5");
            }finally{zip.delete();}
            File temp=java.nio.file.Files.createTempDirectory(app.getCacheDir().toPath(),"device-check-").toFile();
            Context disposable=new ContextWrapper(app){@Override public File getNoBackupFilesDir(){return temp;}};
            try{
                WatchList rules=new WatchList(disposable);
                byte[] issued;
                try(InputStream in=getContext().getAssets().open("issued.json");ByteArrayOutputStream out=new ByteArrayOutputStream()){
                    Inspector.copy(in,out,6L*Inspector.MIB);issued=out.toByteArray();
                }
                JSONObject modified=new JSONObject(new String(issued,StandardCharsets.UTF_8)).put("version",9999);
                boolean rejected=false;
                try{rules.install(new ByteArrayInputStream(modified.toString().getBytes(StandardCharsets.UTF_8)));}catch(IOException expected){rejected=true;}
                if(!rejected)throw new IOException("tampered bundle accepted");
                int count=rules.install(new ByteArrayInputStream(issued));
                rejected=false;try{rules.install(new ByteArrayInputStream(issued));}catch(IOException expected){rejected=true;}
                if(!rejected||new WatchList(disposable).entries().size()!=count)throw new IOException("rule replay or persistence");
                result.putString("rules","signature, tamper rejection, replay rejection, reload: "+count);
                Vault vault=new Vault(disposable);
                try{
                    String link="https://raw.githubusercontent.com/libretro/libretro-database/493bd57d76085920649f3e2e07fb14c766fc638b/README.md";
                    vault.download(link,null,null,url->(java.net.HttpURLConnection)url.openConnection(),request->true);
                    JSONObject record=vault.load(vault.lastId);
                    if(record.has("error")||!Inspector.HOLD.equals(record.getJSONArray("items").getJSONObject(0).optString("state")))throw new IOException("receipt incomplete");
                    result.putString("https","quarantined "+record.getLong("bytes")+" bytes; held");
                }catch(Exception e){result.putString("https_error",e.toString());}
                finally{vault.worker.shutdownNow();}
                java.net.HttpURLConnection site=(java.net.HttpURLConnection)new java.net.URL("https://romsfun.com/").openConnection();
                try{site.setConnectTimeout(6000);site.setReadTimeout(6000);site.setInstanceFollowRedirects(false);result.putInt("romsfun_home_http",site.getResponseCode());}
                catch(IOException e){result.putString("romsfun_home_error",e.toString());}finally{site.disconnect();}
            }finally{
                try(var paths=java.nio.file.Files.walk(temp.toPath())){
                    paths.sorted(java.util.Comparator.reverseOrder()).forEach(path->path.toFile().delete());
                }
            }
        }catch(Throwable e){result.putString("error",e.toString());}
        finally{
            if(connected)getTargetContext().unbindService(connection);
            finish(result.containsKey("error")?Activity.RESULT_CANCELED:Activity.RESULT_OK,result);
        }
    }
    private JSONObject evaluateCorpus(File folder)throws Exception{
        int tp=0,fp=0,fn=0,tn=0,held=0,failures=0,total=0;
        JSONArray errors=new JSONArray();
        for(String label:new String[]{"positive","negative"}){
            File[] files=new File(folder,label).listFiles();
            if(files==null||files.length==0)throw new IOException("평가 폴더 누락: "+label);
            for(File file:files){
                if(!file.isFile())continue;
                total++;
                try{
                    JSONObject record=scan(file);WatchList.apply(record,new WatchList(getTargetContext()).entries());
                    JSONArray rows=record.getJSONArray("items");boolean detected=false,hold=false;
                    for(int i=0;i<rows.length();i++){
                        JSONObject row=rows.getJSONObject(i);String state=row.optString("state"),reason=row.optString("reason");
                        detected|=Inspector.TEST.equals(state)||Inspector.BLOCK.equals(state)||reason.contains("표식")||reason.contains("YARA");
                        hold|=Inspector.HOLD.equals(state);
                    }
                    if(!detected&&hold)held++;
                    if(label.equals("positive")){if(detected)tp++;else fn++;}
                    else{if(detected)fp++;else tn++;}
                }catch(Exception e){
                    failures++;
                    errors.put(new JSONObject().put("file",file.getName()).put("label",label).put("reason",e.toString()));
                }
            }
        }
        return new JSONObject().put("files",total).put("truePositives",tp).put("falsePositives",fp)
            .put("falseNegatives",fn).put("trueNegatives",tn).put("heldWithoutDetection",held).put("failed",failures).put("errors",errors);
    }
    private JSONObject scan(File file)throws Exception{
        File tmp=File.createTempFile("scratch-",".tmp",getTargetContext().getCacheDir());
        try(ParcelFileDescriptor src=ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY);
            ParcelFileDescriptor scratch=ParcelFileDescriptor.open(tmp,ParcelFileDescriptor.MODE_READ_WRITE)){
            JSONObject result=new JSONObject(service.inspect(src,file.getName(),"",-2,null,scratch));
            if(result.has("error"))throw new IOException(result.optString("error"));
            return result;
        }finally{tmp.delete();}
    }
}
