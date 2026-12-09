package dev.dualos.aegis;

import android.content.Context;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPInputStream;
import org.json.*;

final class RomCatalog {
    static void identify(Context context,JSONArray items)throws Exception{
        Map<String,List<JSONObject>> wanted=new HashMap<>();
        for(int i=0;i<items.length();i++){
            JSONObject item=items.getJSONObject(i);
            if(item.has("sha1"))wanted.computeIfAbsent(item.optString("sha1"),key->new ArrayList<>()).add(item);
        }
        if(wanted.isEmpty())return;
        try(var in=new BufferedReader(new InputStreamReader(new GZIPInputStream(context.getAssets().open("rom-catalog.bin")),StandardCharsets.UTF_8))){
            String line;
            while(!wanted.isEmpty()&&(line=in.readLine())!=null){
                if(line.length()<42)continue;
                List<JSONObject> matches=wanted.remove(line.substring(0,40));
                if(matches==null)continue;
                String[] fields=line.split("\t",4);
                for(JSONObject item:matches)if(Long.parseLong(fields[1])==item.optLong("size"))
                    item.put("catalog",(fields[2].equals("redump")?"Redump":"No-Intro")+" · 크기·SHA-1 일치\n"+fields[3]);
            }
        }
    }
}
