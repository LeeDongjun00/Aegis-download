package dev.dualos.aegis;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.IOException;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class SavedSites {
    record Site(URL address,String alias,boolean download){
        String title(){return alias.isEmpty()?address.getHost():alias;}
    }
    private final SharedPreferences preferences;

    SavedSites(Context context){
        preferences=context.getSharedPreferences("saved_sites",Context.MODE_PRIVATE);
    }

    List<Site> list(){
        List<Site> sites=new ArrayList<>();
        try{
            JSONArray stored=new JSONArray(preferences.getString("addresses","[]"));
            for(int i=0;i<stored.length();i++){
                try{
                    JSONObject site=stored.optJSONObject(i);
                    if(site==null)sites.add(new Site(Vault.address(stored.getString(i)),"",false));
                    else sites.add(new Site(Vault.address(site.getString("address")),site.optString("alias"),site.optBoolean("download")));
                }
                catch(IOException | JSONException ignored){}
            }
        }catch(JSONException ignored){}
        return sites;
    }

    boolean add(URL site){
        return add(site,false);
    }

    boolean add(URL address,boolean download){
        List<Site> sites=list();
        if(sites.stream().anyMatch(saved->saved.address().toString().equals(address.toString())))return false;
        sites.add(0,new Site(address,"",download));
        write(sites);
        return true;
    }

    void rename(URL address,String alias){
        List<Site> sites=list();
        sites.replaceAll(site->site.address().toString().equals(address.toString())
            ?new Site(site.address(),alias.trim(),site.download()):site);
        write(sites);
    }

    void remove(URL address){
        List<Site> sites=list();
        sites.removeIf(saved->saved.address().toString().equals(address.toString()));
        write(sites);
    }

    private void write(List<Site> sites){
        JSONArray stored=new JSONArray();
        for(Site site:sites)stored.put(new JSONObject(Map.of("address",site.address().toString(),"alias",site.alias(),"download",site.download())));
        preferences.edit().putString("addresses",stored.toString()).apply();
    }
}
