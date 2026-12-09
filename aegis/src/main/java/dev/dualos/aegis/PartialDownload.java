package dev.dualos.aegis;

import android.util.AtomicFile;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

final class PartialDownload {
    final File data;
    final AtomicFile metadata;
    final String request;
    JSONObject saved;
    PartialDownload(File root,String request){
        this.request=request;
        String id=Inspector.hex(Inspector.digest().digest(request.getBytes(StandardCharsets.UTF_8)));
        data=new File(root,id+".partial");metadata=new AtomicFile(new File(root,id+".resume"));
        try{saved=new JSONObject(new String(metadata.readFully(),StandardCharsets.UTF_8));}
        catch(Exception ignored){saved=new JSONObject();}
    }
    long offset(URL url){
        long n=data.length();
        return saved.optString("url").equals(url.toString())&&strong(saved.optString("etag"))&&n>0&&n<saved.optLong("size")?n:0;
    }
    static boolean strong(String tag){return tag!=null&&tag.matches("\"[^\"\\r\\n]*\"");}
    boolean matches(HttpURLConnection c,long offset)throws IOException{
        long size=saved.optLong("size");
        return offset>0&&saved.optString("etag").equals(c.getHeaderField("ETag"))&&
            ("bytes "+offset+"-"+(size-1)+"/"+size).equals(c.getHeaderField("Content-Range"))&&
            (c.getContentLengthLong()<0||c.getContentLengthLong()==size-offset);
    }
    void begin(URL url,String name,long size,String etag,String page,String agent,boolean game)throws Exception{
        try(FileOutputStream empty=new FileOutputStream(data)){empty.getFD().sync();}
        saved=new JSONObject().put("request",request).put("url",url.toString()).put("size",size)
            .put("name",name).put("etag",etag).put("page",page).put("agent",agent).put("game",game);
        FileOutputStream out=metadata.startWrite();
        try{out.write(saved.toString().getBytes(StandardCharsets.UTF_8));metadata.finishWrite(out);}
        catch(IOException e){metadata.failWrite(out);throw e;}
    }
    void discard(){metadata.delete();data.delete();}
}
