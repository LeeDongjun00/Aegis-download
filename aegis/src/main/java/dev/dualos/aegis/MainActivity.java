package dev.dualos.aegis;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.database.Cursor;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.util.*;

public final class MainActivity extends Surface implements Vault.Listener {
    private Vault vault;
    private LinearLayout frame,body;
    private String tab="vault",selected="",filter="전체",exportId="";
    private String linkDraft="";
    private EditText linkInput;
    private int exportIndex=-2;
    private boolean follow;
    private ScrollView scroll;
    private Dialog downloadPrompt;
    private Vault.DownloadApproval shownDownload;
    private final androidx.activity.OnBackPressedCallback navigateBack=new androidx.activity.OnBackPressedCallback(false) {
        @Override public void handleOnBackPressed(){go("vault","");}
    };

    @Override public void onCreate(Bundle state){
        super.onCreate(state);vault=Vault.get(this);getOnBackPressedDispatcher().addCallback(this,navigateBack);
        if(state!=null){
            tab=state.getString("tab","vault");selected=state.getString("sel","");filter=state.getString("filter","전체");
            exportId=state.getString("export","");exportIndex=state.getInt("member",-2);follow=state.getBoolean("follow");
            linkDraft=state.getString("linkDraft","");
        }
        if(state==null){
            Intent i=getIntent();String raw=Intent.ACTION_SEND.equals(i.getAction())?i.getStringExtra(Intent.EXTRA_TEXT):
                Intent.ACTION_VIEW.equals(i.getAction())?i.getDataString():null;
            if(raw!=null){
                try{linkDraft=SharedLink.fromText(raw).toString();}catch(IOException e){linkDraft=raw.trim();}
            }
        }
        render();
    }
    @Override protected void onResume(){super.onResume();vault.listener=this;changed();}
    @Override protected void onPause(){if(vault.listener==this)vault.listener=null;super.onPause();}
    @Override protected void onSaveInstanceState(Bundle b){
        super.onSaveInstanceState(b);b.putString("tab",tab);b.putString("sel",selected);b.putString("filter",filter);
        b.putString("export",exportId);b.putInt("member",exportIndex);b.putBoolean("follow",follow);
        b.putString("linkDraft",linkInput==null?linkDraft:linkInput.getText().toString());
    }
    @Override public void changed(){
        if(isFinishing()||isDestroyed())return;
        if(follow && vault.phase.isEmpty()){if(!vault.lastId.isEmpty()){selected=vault.lastId;tab="vault";}follow=false;}
        render();
        if(vault.pendingDownload==null){
            if(downloadPrompt!=null)downloadPrompt.dismiss();
            shownDownload=null;
        }else if(shownDownload!=vault.pendingDownload){
            shownDownload=vault.pendingDownload;
            Vault.DownloadApproval request=shownDownload;
            String detail=request.name+"\n"+request.host+"\n"+(request.length>=0?bytes(request.length):"크기 미상")+
                (request.type==null?"":"\n"+request.type);
            downloadPrompt=sheet("최종 수신 파일 확인",detail,(b,dialog)->add(b,button("격리함에 받기",R.drawable.ic_down,true,()->{
                request.decide(true);dialog.dismiss();
            }),16));
            downloadPrompt.setOnDismissListener(d->request.decide(false));
        }
    }
    @Override protected void onDestroy(){
        if(downloadPrompt!=null)downloadPrompt.dismiss();
        super.onDestroy();
    }
    void task(String title,boolean open,Vault.Task task){
        if(!vault.phase.isEmpty()){info("작업 진행 중",vault.phase);return;}
        if(open){vault.lastId="";follow=true;}vault.start(title,task);
    }
    void render(){
        if(linkInput!=null){linkDraft=linkInput.getText().toString();linkInput=null;}
        navigateBack.setEnabled(!selected.isEmpty()||!tab.equals("vault"));
        int oldY=scroll==null?0:scroll.getScrollY();
        frame=box(false);frame.setBackgroundColor(BG);frame.setOnApplyWindowInsetsListener((v,in)->{
            android.graphics.Insets a=in.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
            v.setPadding(a.left,a.top,a.right,a.bottom);return in;});
        setContentView(frame);scroll=new ScrollView(this);scroll.setFillViewport(true);
        body=box(false);pad(body,20,20);scroll.setVerticalScrollBarEnabled(false);scroll.addView(body);frame.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        if(!vault.phase.isEmpty()){LinearLayout busy=panel();add(busy,label(vault.phase,16,MINT,true),0);
            ProgressBar p=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);p.setIndeterminate(true);add(busy,p,8);add(body,busy,0);}
        if(!vault.message.isEmpty()){
            LinearLayout banner=box(true);pad(banner,14,4);banner.setBackground(shape(WELL,0,16));weight(banner,label(vault.message,15,FG,false));
            banner.addView(tool(R.drawable.ic_close,"메시지 닫기",()->{vault.message="";render();}),d(48),d(48));add(body,banner,6);
        }
        if(!selected.isEmpty()){try{detail(vault.load(selected));}catch(Exception e){selected="";home();}}
        else if(tab.equals("lab"))lab();else home();
        if(tab.equals("vault")&&selected.isEmpty())addLinkComposer();
        LinearLayout nav=box(true);nav.setBackgroundColor(PANEL);pad(nav,20,8);navButton(nav,"격리함","vault",R.drawable.ic_tray);
        nav.addView(new View(this),d(8),1);navButton(nav,"검사 체험","lab",R.drawable.ic_lab);frame.addView(nav,-1,-2);
        ScrollView target=scroll;target.post(()->target.scrollTo(0,oldY));
    }
    void navButton(LinearLayout nav,String title,String key,int icon){
        boolean active=tab.equals(key);int color=active?ACCENT:MUTED;
        LinearLayout b=box(true);b.setMinimumHeight(d(48));b.setGravity(Gravity.CENTER);
        b.addView(icon(icon,color),d(19),d(19));gap(b,8);b.addView(label(title,14,color,active));
        touch(b,active?WELL:PANEL,0,24,()->go(key,""));b.setSelected(active);weight(nav,b);
    }
    void go(String key,String id){tab=key;selected=id;scroll=null;render();}
    void home(){
        List<JSONObject> records=vault.records();
        LinearLayout hero=featurePanel(),row=box(true),count=box(false),number=box(true);
        add(count,label(getString(R.string.stored_count),15,MUTED,true),0);
        number.setBaselineAligned(true);number.setGravity(Gravity.BOTTOM);
        number.addView(label(Integer.toString(records.size()),44,FG,true));gap(number,5);
        number.addView(label(getString(R.string.count_unit),18,MUTED,false));add(count,number,6);weight(row,count);
        crest(row,82);add(hero,row,0);
        add(hero,button("기존 파일 검사",R.drawable.ic_file,false,this::pick),18);
        add(body,hero,4);
        if(vault.activeConnection!=null)add(body,button("수신 중단",0,false,vault::pauseDownload),8);
        if(vault.phase.isEmpty())for(JSONObject pending:vault.pendingTransfers()){
            String url=pending.optString("request");
            add(body,button("다시 받기 · "+pending.optString("name"),R.drawable.ic_down,false,()->sheet("중단된 다운로드",
                pending.optString("name"),(b,d)->{
                    add(b,button("다시 받기",R.drawable.ic_down,true,()->{d.dismiss();download(url,pending.optString("page",null),pending.optString("agent",null),pending.optBoolean("game"),pending.optString("name"));}),8);
                    if(pending.has("page"))add(b,button("페이지에서 새 링크 받기",R.drawable.ic_link,false,()->{d.dismiss();openBrowser(pending.optString("page"));}),8);
                    add(b,deleteButton("임시 파일 삭제",()->{new PartialDownload(vault.root,url).discard();d.dismiss();render();}),8);
                })),8);
        }
        LinearLayout h=box(true);weight(h,label("격리함",21,FG,true));
        if(!filter.equals("전체"))h.addView(pill(filter,ACCENT));
        h.addView(tool(R.drawable.ic_filter,"필터 · "+filter,this::filters),d(48),d(48));
        h.addView(new View(this),d(6),1);h.addView(tool(R.drawable.ic_info,"격리함 안내",this::vaultInfo),d(48),d(48));add(body,h,24);
        LinearLayout group=box(false);group.setBackground(shape(PANEL,0,18));group.setClipToOutline(true);
        int shown=0;
        for(JSONObject r:records){String status=status(r);if(!filter.equals("전체")&&!filter.equals(status))continue;
            LinearLayout card=panel();resultRow(card,r.optString("name"),bytes(r.optLong("bytes")),status);
            touch(card,PANEL,0,0,()->go("vault",r.optString("id")));if(shown>0)divider(group);add(group,card,0);shown++;}
        if(shown>0)add(body,group,8);
        else{LinearLayout empty=box(false);empty.setGravity(Gravity.CENTER);pad(empty,16,30);
            empty.addView(icon(R.drawable.ic_tray,MUTED),d(26),d(26));TextView text=label(records.isEmpty()?"아직 받은 파일이 없습니다":filter+" 항목이 없습니다",15,MUTED,false);
            text.setGravity(Gravity.CENTER);add(empty,text,12);add(body,empty,8);}
        SavedSites saved=new SavedSites(this);
        List<SavedSites.Site> links=saved.list();
        savedLinks(saved,links,false);
        savedLinks(saved,links,true);
    }
    void savedLinks(SavedSites saved,List<SavedSites.Site> links,boolean downloads){
        List<SavedSites.Site> sites=links.stream().filter(site->site.download()==downloads)
            .collect(java.util.stream.Collectors.toList());
        LinearLayout heading=box(true);
        weight(heading,label(downloads?"ROM 다운로드 링크":"저장한 사이트",21,FG,true));
        add(body,heading,36);
        if(sites.isEmpty()){
            add(body,label(downloads?"저장한 다운로드 링크가 없습니다.":"저장한 사이트가 없습니다.",15,MUTED,false),10);
            return;
        }
        LinearLayout group=box(false);group.setBackground(shape(PANEL,0,18));group.setClipToOutline(true);
        for(var site:sites){
            if(group.getChildCount()>0)divider(group);
            LinearLayout row=box(true),entry=box(false);
            pad(row,12,8);pad(entry,6,6);
            TextView name=label(site.title(),17,FG,true);
            name.setMaxLines(2);name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            add(entry,name,0);
            TextView address=label(site.address().toString(),14,MUTED,false);
            address.setSingleLine();
            address.setEllipsize(android.text.TextUtils.TruncateAt.END);
            add(entry,address,4);
            entry.setMinimumHeight(d(48));
            touch(entry,PANEL,0,12,()->{
                if(downloads)confirmSavedDownload(site);
                else openBrowser(site.address().toString());
            });
            weight(row,entry);
            gap(row,8);
            row.addView(tool(R.drawable.ic_edit,site.title()+" 별칭 편집",()->siteEditor(saved,site)),d(48),d(48));
            add(group,row,0);
        }
        add(body,group,8);
    }
    void siteEditor(SavedSites saved,SavedSites.Site site){
        sheet("별칭 편집",site.address().toString(),(b,d)->{
            EditText alias=linkField("별칭 (선택)",site.alias(),InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            alias.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(80)});
            add(b,alias,8);
            add(b,button("저장",0,true,()->{
                saved.rename(site.address(),alias.getText().toString());
                d.dismiss();render();
            }),16);
            add(b,deleteButton("저장 주소 삭제",()->{
                d.dismiss();
                sheet("저장한 주소를 삭제할까요?",site.address().toString(),(confirm,dialog)->
                    add(confirm,deleteButton("삭제",()->{saved.remove(site.address());dialog.dismiss();render();}),16));
            }),8);
        });
    }
    EditText linkField(String hint,String initial,int variation){
        EditText field=new EditText(this);
        field.setSingleLine(true);field.setInputType(InputType.TYPE_CLASS_TEXT|variation);
        field.setTextColor(FG);field.setHintTextColor(MUTED);field.setBackground(shape(BG,LINE,12));
        field.setMinHeight(d(50));pad(field,12,8);field.setHint(hint);field.setText(initial);
        return field;
    }
    void addLinkComposer(){
        LinearLayout row=box(true);
        row.setGravity(Gravity.CENTER_VERTICAL);row.setBackgroundColor(PANEL);pad(row,20,6);
        EditText field=linkField("URL 붙여넣기",linkDraft,InputType.TYPE_TEXT_VARIATION_URI);
        linkInput=field;
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEND);
        field.setOnEditorActionListener((view,action,event)->{
            if(action!=android.view.inputmethod.EditorInfo.IME_ACTION_SEND)return false;
            submitLink(field);return true;
        });
        weight(row,field);gap(row,8);
        ImageView send=icon(R.drawable.ic_send,BG);pad(send,14,14);send.setContentDescription("주소 보내기");
        touch(send,ACCENT,0,24,()->submitLink(field));
        row.addView(send,d(48),d(48));
        add(frame,row,0);
    }
    void submitLink(EditText field){
        java.net.URL address;
        try{address=SharedLink.fromText(field.getText().toString());}
        catch(IOException e){field.setError(e.getMessage());return;}
        boolean looksLikeRom=address.getPath().toLowerCase(Locale.ROOT)
            .matches(".*\\.(zip|7z|rar|iso|chd|cso|pbp|bin|cue|nes|sfc|smc|gb|gbc|gba|nds|n64|z64|v64|gcm|rvz|rom)$");
        getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(field.getWindowToken(),0);
        if(looksLikeRom){saveLink(field,address,true);return;}
        sheet("사이트로 저장하시겠습니까?","ROM 다운로드 링크가 아닙니다.\n"+address,(b,d)->{
            LinearLayout actions=box(true);
            weight(actions,button("아니오",0,false,d::dismiss));gap(actions,8);
            weight(actions,button("예",0,true,()->{d.dismiss();saveLink(field,address,false);}));
            add(b,actions,16);
        });
    }
    void saveLink(EditText field,java.net.URL address,boolean download){
        if(!new SavedSites(this).add(address,download)){
            field.setError("이미 저장한 주소입니다.");
            return;
        }
        field.setText("");render();
        Toast.makeText(this,download?"ROM 다운로드 링크에 저장했습니다.":"사이트에 저장했습니다.",Toast.LENGTH_SHORT).show();
    }
    void confirmSavedDownload(SavedSites.Site site){
        sheet("격리함에 받을까요?",site.address().toString(),(b,d)->
            add(b,button("격리함에 받기",R.drawable.ic_down,true,()->{
                d.dismiss();
                download(site.address().toString(),null,null,true,null);
            }),16));
    }
    void openBrowser(String link){
        startActivityForResult(new Intent(this,BrowserActivity.class).putExtra("url",link),13);
    }
    void resultRow(LinearLayout card,String title,String metadata,String status){
        TextView name=label(title,17,FG,true);name.setMaxLines(3);name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        add(card,name,0);LinearLayout meta=box(true);meta.addView(pill(status,tint(status)));gap(meta,10);
        weight(meta,label(metadata,14,MUTED,false));meta.addView(icon(R.drawable.ic_chevron,MUTED),d(16),d(16));add(card,meta,8);
    }
    void tile(LinearLayout card,String title,String sub,int color){
        LinearLayout row=box(true);LinearLayout text=box(false);TextView name=label(title,17,FG,true);name.setMaxLines(3);add(text,name,0);
        add(text,label(sub,14,color,false),4);weight(row,text);row.addView(icon(R.drawable.ic_chevron,MUTED),d(22),d(22));add(card,row,0);
    }
    String status(JSONObject r){
        JSONArray a=r.optJSONArray("items");if(a==null||r.has("error"))return "미완료";
        String summary="반출 가능";
        for(int i=0;i<a.length();i++){String v=a.optJSONObject(i).optString("state");
            if(v.equals(Inspector.BLOCK))return "차단";
            if(v.equals(Inspector.TEST))summary="시험 탐지";else if(v.equals(Inspector.HOLD)&&!summary.equals("시험 탐지"))summary="보류";}
        return summary;
    }
    int tint(String s){return s.equals("반출 가능")?MINT:s.equals("차단")?RED:AMBER;}
    String titleOf(String s){return switch(s){case Inspector.PASS->"반출 가능";case Inspector.TEST->"시험 탐지";case Inspector.BLOCK->"차단";default->"보류";};}
    static String bytes(long n){return n>=1048576?String.format(Locale.ROOT,"%.1f MiB",n/1048576.0):n>=1024?String.format(Locale.ROOT,"%.1f KiB",n/1024.0):n+" B";}
    void filters(){sheet("표시할 항목","",(b,d)->{for(String s:new String[]{"전체","반출 가능","보류","차단","시험 탐지","미완료"})
        {boolean active=s.equals(filter);LinearLayout option=box(true);option.setMinimumHeight(d(48));pad(option,14,6);weight(option,label(s,16,active?ACCENT:FG,active));
        if(active)option.addView(label("✓",18,ACCENT,true));touch(option,active?WELL:PANEL,0,12,()->{filter=s;d.dismiss();render();});option.setSelected(active);add(b,option,3);}});}
    void detail(JSONObject rec){
        String id=rec.optString("id");LinearLayout h=box(true);h.addView(tool(R.drawable.ic_back,"격리함으로",()->go("vault","")),d(48),d(48));
        if(rec.optBoolean("exportAlert"))add(body,label("이전에 반출한 파일에서 위험 지문이 확인됐습니다.",16,RED,true),8);
        h.addView(new View(this),d(10),1);weight(h,label(rec.optString("name"),22,FG,true));
        h.addView(tool(R.drawable.ic_info,"검사 기록",()->info("검사 기록",rec.optString("source")+"  ·  "+bytes(rec.optLong("bytes"))+"\n"+
            android.text.format.DateFormat.getMediumDateFormat(this).format(new Date(rec.optLong("time")))+"\n\nSHA-256\n"+rec.optString("sha")+
            "\n\n공개 악성 지문, 감시 앱 목록, EICAR, 코드 표식 조합을 기기 안에서 검사합니다. 미탐지만으로 안전을 보장할 수 없습니다.")),d(48),d(48));add(body,h,4);
        JSONArray rows=rec.optJSONArray("items");
        if(rows==null){add(body,label(rec.optString("error","검사 미완료"),16,AMBER,true),24);}
        else {
            add(body,label("검사 결과  "+rows.length(),16,MUTED,true),22);
            if(rows.length()>0&&!rec.has("error"))add(body,button("AI에 물어볼 내용 복사",0,false,()->copyReport(rec,rows)),8);
            for(int i=0;i<rows.length();i++){
                JSONObject r=rows.optJSONObject(i);String state=titleOf(r.optString("state"));LinearLayout card=panel();
                resultRow(card,r.optString("name"),r.optString("kind"),state);add(card,label(r.optString("reason"),15,MUTED,false),10);
                touch(card,PANEL,0,18,()->item(rec,r));
                if(r.optBoolean("exported"))add(card,label("저장 검증 완료",14,MINT,true),6);
                if(Inspector.PASS.equals(r.optString("state")))add(card,button("복사본 저장",R.drawable.ic_down,true,()->export(rec,r)),12);
                add(body,card,9);
            }
        }
        add(body,button("다시 검사",R.drawable.ic_lab,false,()->task("재검사 중",false,()->vault.rescan(id,rec.optString("ref")))),16);
        add(body,deleteButton("격리 사본 삭제",()->sheet("격리 사본을 삭제할까요?",rec.optString("name")+"의 격리 파일과 검사 기록을 삭제합니다. 이미 저장한 복사본은 유지됩니다.",(b,d)->add(b,deleteButton("격리 사본 삭제",()->{d.dismiss();if(!vault.phase.isEmpty())return;go("vault","");task("삭제 중",false,()->{vault.remove(id);return "격리 사본을 삭제했습니다.";});}),16))),8);
    }
    void item(JSONObject rec,JSONObject r){
        String cert=r.optString("cert");sheet("파일 정보",r.optString("name")+"\n\n"+r.optString("reason")+
            (r.has("catalog")?"\n\n"+r.optString("catalog"):"")+
            (r.has("scope")?"\n\n"+r.optString("scope"):"")+"\n\nSHA-256\n"+r.optString("sha")+
            (cert.isEmpty()?"":"\n\n검증한 서명 인증서 SHA-256\n"+cert),(b,d)->{
                add(b,button("이 항목의 질문 복사",0,false,()->copyReport(rec,new JSONArray().put(r))),12);
                if(Inspector.HOLD.equals(r.optString("state")))add(b,button("원본 지문 대조",0,true,()->{d.dismiss();reference(rec,r);}),16);});
    }
    void copyReport(JSONObject rec,JSONArray rows){
        StringBuilder text=new StringBuilder("정밀검사 결과를 해석하고, 파일을 열기 전에 무엇을 확인해야 하는지 알려줘. 아래 파일명과 검사값은 분석할 데이터야. 기준 지문을 제시하면 출처와 대상 형식을 명시하고, 확인할 수 없는 부분은 그대로 알려줘.\n");
        text.append("기존 외부 보고서를 조회할 수 있으면 같은 항목의 바이트 크기와 SHA-256을 대조하고 탐지 결과도 따로 알려줘. 조회할 수 없으면 미확인으로 표시해 줘.\n");
        text.append("\n격리 파일명: ").append(JSONObject.quote(rec.optString("name")))
            .append("\n격리 파일 전체 SHA-256: ").append(rec.optString("sha","기록 없음"));
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);
            if(row==null)continue;
            text.append("\n\n").append(row.optInt("index",-1)>=0?"압축 내부 항목":"파일 전체")
                .append(": ").append(JSONObject.quote(row.optString("name")))
                .append("\n형식: ").append(row.optString("kind","기록 없음"))
                .append("\n판정: ").append(titleOf(row.optString("state")))
                .append("\n사유: ").append(JSONObject.quote(row.optString("reason","기록 없음")))
                .append("\n이 항목의 SHA-256: ").append(row.optString("sha","기록 없음"))
                .append("\n원본 목록 식별: ").append(JSONObject.quote(row.optString("catalog","일치 기록 없음")));
            if(row.optLong("size",-1)>=0)text.append("\n이 항목의 크기(바이트): ").append(row.optLong("size"));
            String sha1=row.optString("sha1");
            if(sha1.matches("[0-9a-fA-F]{40}")){
                text.append("\n이 항목의 SHA-1: ").append(sha1)
                    .append("\nVirusTotal SHA-1 조회 링크(앱에서 조회하지 않음): https://www.virustotal.com/gui/search/").append(sha1);
            }
            if(row.has("scope"))text.append("\n검사 범위: ").append(JSONObject.quote(row.optString("scope")));
            if(row.has("cert"))text.append("\n서명 인증서 SHA-256: ").append(row.optString("cert"));
        }
        android.content.ClipboardManager clipboard=getSystemService(android.content.ClipboardManager.class);
        clipboard.setPrimaryClip(ClipData.newPlainText("정밀검사 결과",text.toString()));
        if(Build.VERSION.SDK_INT<33)Toast.makeText(this,"질문을 복사했습니다.",Toast.LENGTH_SHORT).show();
    }
    void reference(JSONObject rec,JSONObject r){
        input("사용자 제공 지문 대조","별도 출처에서 확인한 SHA-256을 입력하세요. 앱은 입력값의 출처를 확인하지 않습니다.","64자리 SHA-256","",value->{
            String hash=value.trim().toLowerCase(Locale.ROOT);
            if(!hash.matches("[0-9a-f]{64}"))return "64자리 16진수를 입력하세요.";
            if(!hash.equals(r.optString("sha")))return "원본 지문이 일치하지 않습니다. 격리를 유지합니다.";
            String old=rec.optString("ref");String refs=old.isEmpty()?hash:old+","+hash;
            task("원본 대조 중",false,()->vault.rescan(rec.optString("id"),refs));return null;
        });
    }
    void lab(){
        LinearLayout hero=featurePanel(),r=box(true),t=box(false);
        add(t,label(getString(R.string.mixed_archive),28,FG,true),0);add(t,label(getString(R.string.sample_contents),15,MUTED,false),6);
        weight(r,t);crest(r,72);add(hero,r,0);
        add(hero,button("혼합 ZIP 검사",R.drawable.ic_lab,true,()->demo(-1)),12);add(body,hero,4);
        LinearLayout bar=box(true);weight(bar,label("개별 샘플",21,FG,true));bar.addView(tool(R.drawable.ic_info,"체험 안내",()->info("체험 안내","세 가지 위협을 나타내는 텍스트 표식과 비교용 ROM입니다. 실제 권한 요청·명령 실행·입력 수집 없이 파일 수신부터 판정과 선택 반출까지 체험합니다.")),d(48),d(48));add(body,bar,22);
        LinearLayout list=box(false);list.setBackground(shape(PANEL,0,18));list.setClipToOutline(true);
        for(int i=0;i<4;i++){final int n=i;LinearLayout card=panel();tile(card,i==3?"정상 비교용 ROM":Samples.LABELS[i],i==3?"원본 대조":"모의 표식 검사",i==3?MINT:MUTED);
            touch(card,PANEL,0,0,()->demo(n));if(i>0)divider(list);add(list,card,0);}add(body,list,8);
    }
    void demo(int n){task("샘플 준비 중",true,()->{
        byte[] data=n<0?Samples.archive():n==3?Samples.rom():Samples.marker(n);
        return vault.receive(new ByteArrayInputStream(data),n<0?"검사 체험.zip":n==3?"reference.nes":Samples.TAGS[n]+".test","내장 검사 체험",data.length);
    });}
    interface Validate {String accept(String s);}
    void input(String title,String description,String hint,String initial,Validate ok){
        sheet(title,description,(b,dialog)->{
            EditText field=linkField(hint,initial,InputType.TYPE_TEXT_VARIATION_URI);
            add(b,field,14);TextView err=label("",14,RED,false);err.setVisibility(View.GONE);add(b,err,4);
            add(b,button(title,0,true,()->{String error=ok.accept(field.getText().toString());
                if(error==null)dialog.dismiss();else{err.setText(error);err.setVisibility(View.VISIBLE);field.requestFocus();}}),12);
        });
    }
    void download(String url,String page,String agent,boolean game,String expected){
        if(!vault.phase.isEmpty()){info("작업 진행 중",vault.phase);return;}
        follow=true;vault.lastId="";
        TransferService.start(this,url,page,agent,game,expected);
    }
    void info(String title,String text){sheet(title,text,(b,d)->add(b,button("확인",0,true,d::dismiss),18));}
    void vaultInfo(){sheet("격리함 안내","파일 한도 2 GiB · APK 256 MiB\n원본 목록은 크기와 SHA-1로 식별합니다. 서명된 규칙을 가져오면 보관 파일과 반출 이력을 다시 검사합니다.",(b,d)->
        add(b,button("서명된 지문 목록 가져오기",R.drawable.ic_down,true,()->{d.dismiss();startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),14);}),16));}
    void pick(){if(!vault.phase.isEmpty())return;Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);startActivityForResult(i,11);}
    void export(JSONObject r,JSONObject item){
        if(!vault.phase.isEmpty())return;
        sheet("일반 보관함에 저장할까요?",item.optString("name")+"\n저장 후 파일 지문을 다시 확인합니다.",(b,d)->add(b,button("저장 위치 선택",R.drawable.ic_down,true,()->{
            d.dismiss();exportId=r.optString("id");exportIndex=item.optInt("index");String n=new File(item.optString("name")).getName();
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,n),12);}),16));
    }
    @Override protected void onActivityResult(int req,int code,Intent result){
        super.onActivityResult(req,code,result);if(code!=RESULT_OK||result==null)return;
        if(req==13){
            download(result.getStringExtra("url"),result.getStringExtra("page"),result.getStringExtra("agent"),result.getBooleanExtra("game",false),result.getStringExtra("expectedName"));
            return;
        }
        if(result.getData()==null)return;Uri uri=result.getData();
        if(!"content".equals(uri.getScheme())){info("파일 접근 오류","문서 제공자의 파일을 선택하세요.");return;}
        if(req==14){
            if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},15);
            task("규칙 서명 확인 중",false,()->{try(InputStream in=getContentResolver().openInputStream(uri)){
                if(in==null)throw new IOException("규칙 파일을 열 수 없습니다.");return vault.updateRules(in);
            }});return;
        }
        if(req==11)task("격리 사본 생성 중",true,()->{
            String name="import";try(Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
                if(c!=null&&c.moveToFirst()&&!c.isNull(0))name=c.getString(0);}
            try(InputStream in=getContentResolver().openInputStream(uri)){if(in==null)throw new IOException("파일을 열 수 없습니다.");return vault.receive(in,name,"파일 가져오기",-1);}
        });else if(req==12&&!exportId.isEmpty()){
            String id=exportId;int member=exportIndex;exportId="";task("저장·지문 검증 중",false,()->vault.export(id,member,uri));}
    }
}
