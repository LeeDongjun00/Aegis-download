package dev.dualos.aegis;

import android.content.Context;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

final class WatchList {
    private static final String SOURCE="https://raw.githubusercontent.com/AssoEchap/stalkerware-indicators/master/samples.csv";
    private static final Pattern SHA=Pattern.compile("[0-9a-f]{64}");
    private final Context context;
    private final File saved;
    private volatile Set<String> hashes;
    WatchList(Context context){
        this.context=context;saved=new File(context.getNoBackupFilesDir(),"echap.sha256");
    }
    synchronized Set<String> entries()throws IOException{
        if(hashes!=null)return hashes;
        try{
            JSONObject json=new JSONObject(new String(bundle().readFully(),StandardCharsets.UTF_8));
            hashes=Collections.unmodifiableSet(parse(android.util.Base64.decode(json.getString("payload"),0)));
            return hashes;
        }catch(FileNotFoundException ignored){}catch(JSONException e){throw new IOException("규칙 파일 오류",e);}
        try(InputStream in=saved.exists()?new FileInputStream(saved):context.getResources().openRawResource(R.raw.monitor_hashes);
            BufferedReader reader=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){
            Set<String> result=new HashSet<>();String line;
            while((line=reader.readLine())!=null) {
                if(!SHA.matcher(line).matches())throw new IOException("지문 목록 형식 오류");result.add(line);
            }
            if(result.isEmpty())throw new IOException("지문 목록이 비었습니다.");
            hashes=Collections.unmodifiableSet(result);return hashes;
        }
    }
    static Set<String> parse(byte[] csv)throws IOException{
        Set<String> result=new TreeSet<>();
        try(BufferedReader reader=new BufferedReader(new InputStreamReader(new ByteArrayInputStream(csv),StandardCharsets.UTF_8))){
            if(!"SHA256,Package Name,Certificate,Version,App".equals(reader.readLine()))throw new IOException("지문 목록 형식이 변경되었습니다.");
            String line;while((line=reader.readLine())!=null){
                if(line.isEmpty())continue;
                if(line.length()<66 || line.charAt(64)!=',')throw new IOException("유효하지 않은 지문 목록");
                String sha=line.substring(0,64).toLowerCase(Locale.ROOT);
                if(!SHA.matcher(sha).matches())throw new IOException("잘못된 SHA-256");result.add(sha);
            }
        }
        if(result.isEmpty())throw new IOException("빈 지문 목록");return result;
    }
    private android.util.AtomicFile bundle(){
        return new android.util.AtomicFile(new File(context.getNoBackupFilesDir(),"verified-rules.json"));
    }
    synchronized int install(InputStream input)throws Exception{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        Inspector.copy(input,bytes,6L*Inspector.MIB);
        JSONObject json=new JSONObject(bytes.toString("UTF-8"));
        long version=json.getLong("version"),expires=json.getLong("expires");
        String payload=json.getString("payload");
        java.security.Signature signature=java.security.Signature.getInstance("SHA256withRSA");
        try(InputStream key=context.getAssets().open("rules-public.der")){
            ByteArrayOutputStream der=new ByteArrayOutputStream();Inspector.copy(key,der,8192);
            signature.initVerify(java.security.KeyFactory.getInstance("RSA").generatePublic(
                new java.security.spec.X509EncodedKeySpec(der.toByteArray())));
        }
        signature.update((version+"\n"+expires+"\n"+payload).getBytes(StandardCharsets.US_ASCII));
        if(!signature.verify(android.util.Base64.decode(json.getString("signature"),0)))throw new IOException("규칙 서명 불일치");
        long installed=1;
        try{installed=new JSONObject(new String(bundle().readFully(),StandardCharsets.UTF_8)).getLong("version");}
        catch(FileNotFoundException ignored){}
        if(version<=installed||expires<=System.currentTimeMillis()/1000)throw new IOException("이전 버전 또는 만료된 규칙");
        Set<String> fresh=parse(android.util.Base64.decode(payload,0));
        android.util.AtomicFile file=bundle();FileOutputStream out=file.startWrite();
        try{out.write(bytes.toByteArray());file.finishWrite(out);}catch(IOException e){file.failWrite(out);throw e;}
        hashes=Collections.unmodifiableSet(fresh);return fresh.size();
    }
    static void apply(JSONObject record,Set<String> hashes)throws JSONException {
        if(hashes.contains(record.optString("sha"))){
            JSONObject top=new JSONObject().put("index",-1).put("name",record.optString("name")).put("kind","파일")
                .put("size",record.optLong("bytes")).put("sha",record.optString("sha"));
            record.put("items",new JSONArray().put(top));record.remove("error");
        }
        JSONArray rows=record.optJSONArray("items");
        if(rows==null)return;
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.getJSONObject(i);
            if(hashes.contains(row.optString("sha")))row.put("state",Inspector.BLOCK).put("reason","Échap 감시 앱 지문과 일치");
            JSONArray children=row.optJSONArray("childHashes");
            if(children!=null)for(int j=0;j<children.length();j++)
                if(hashes.contains(children.optString(j)))
                    row.put("state",Inspector.BLOCK).put("reason","ISO 내부 파일의 Échap 감시 앱 지문 일치");
        }
    }
}
