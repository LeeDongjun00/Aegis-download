package dev.dualos.aegis;

import android.app.*;
import android.view.*;
import android.widget.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowWebView;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=35)
public class InterfaceTest {
    @Test public void resultButtonCopiesMemberAndContainerEvidenceOnly()throws Exception{
        MainActivity activity=Robolectric.buildActivity(MainActivity.class).setup().get();
        var row=new org.json.JSONObject().put("index",0).put("name","game.iso").put("sha","b".repeat(64))
            .put("sha1","c".repeat(40)).put("size",855638016)
            .put("state",Inspector.HOLD).put("reason","원본 대조 필요");
        var rec=new org.json.JSONObject().put("name","game.zip").put("sha","a".repeat(64))
            .put("source","private.example").put("items",new org.json.JSONArray().put(row));
        activity.detail(rec);
        View button=find(activity.getWindow().getDecorView(),"AI에 물어볼 내용 복사");
        assertNotNull(button);
        ((View)button.getParent()).performClick();
        var clip=activity.getSystemService(android.content.ClipboardManager.class).getPrimaryClip();
        String report=clip.getItemAt(0).getText().toString();
        assertTrue(report.contains("격리 파일 전체 SHA-256: "+"a".repeat(64)));
        assertTrue(report.contains("이 항목의 SHA-256: "+"b".repeat(64)));
        assertTrue(report.contains("이 항목의 크기(바이트): 855638016"));
        assertTrue(report.contains("이 항목의 SHA-1: "+"c".repeat(40)));
        assertTrue(report.contains("https://www.virustotal.com/gui/search/"+"c".repeat(40)));
        assertTrue(report.contains("압축 내부 항목")&&report.contains("보류")&&report.contains("원본 대조 필요"));
        assertFalse(report.contains("private.example"));
    }
    @Test public void finalResponsePromptRecordsUserDecision(){
        MainActivity activity=Robolectric.buildActivity(MainActivity.class).setup().get();
        Vault vault=Vault.get(activity);
        Vault.DownloadApproval request=new Vault.DownloadApproval("setup.apk","cdn.example.org","application/octet-stream",128);
        vault.pendingDownload=request;activity.changed();
        Dialog dialog=org.robolectric.shadows.ShadowDialog.getLatestDialog();
        assertNotNull(find(dialog.getWindow().getDecorView(),"최종 수신 파일 확인"));
        dialog.dismiss();org.robolectric.shadows.ShadowLooper.idleMainLooper();
        assertFalse(request.accepted);assertEquals(0,request.answer.getCount());
        vault.pendingDownload=null;activity.changed();
    }
    View find(View v,String text){
        if(v instanceof TextView && text.contentEquals(((TextView)v).getText()))return v;
        if(v instanceof ViewGroup g)for(int i=0;i<g.getChildCount();i++){View r=find(g.getChildAt(i),text);if(r!=null)return r;}
        return null;
    }
    View control(View root,String description){
        var views=new java.util.ArrayList<View>();
        root.findViewsWithText(views,description,View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        return views.get(0);
    }
    @Test public void userCanReachLabAndReturnToInbox(){
        MainActivity a=Robolectric.buildActivity(MainActivity.class).setup().get();
        View root=a.getWindow().getDecorView();
        ((View)find(root,"검사 체험").getParent()).performClick();
        assertNotNull(find(root,"혼합 ZIP 검사"));assertNotNull(find(root,"키로거"));
        a.onBackPressed();assertNotNull(control(root,"주소 보내기"));
    }
    @Test public void savedSiteSurvivesRecreationAndOpensTheQuarantineBrowser()throws Exception{
        var controller=Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity activity=controller.get();
        var site=Vault.address("https://roms.example/games/psp");
        activity.getSharedPreferences("saved_sites",android.content.Context.MODE_PRIVATE).edit()
            .putString("addresses",new org.json.JSONArray().put(site.toString()).toString()).apply();
        SavedSites saved=new SavedSites(activity);
        assertEquals("roms.example",saved.list().get(0).title());
        assertFalse(saved.add(site,true));
        activity.render();
        control(activity.getWindow().getDecorView(),"roms.example 별칭 편집").performClick();
        var edit=org.robolectric.shadows.ShadowDialog.getLatestDialog().getWindow().getDecorView();
        ((EditText)find(edit,"")).setText("PSP 롬");
        ((View)find(edit,"저장").getParent()).performClick();
        controller.recreate();
        activity=controller.get();
        View root=activity.getWindow().getDecorView();
        View inbox=(View)find(root,"격리함").getParent();
        View section=(View)find(root,"저장한 사이트").getParent();
        assertSame(inbox.getParent(),section.getParent());
        ViewGroup sections=(ViewGroup)section.getParent();
        assertTrue(sections.indexOfChild(inbox)<sections.indexOfChild(section));
        assertNotNull(find(root,"PSP 롬"));
        View address=find(root,site.toString());
        assertNotNull(address);
        ((View)address.getParent()).performClick();
        ShadowActivity shadow=Shadow.extract(activity);
        var browser=shadow.getNextStartedActivityForResult();
        assertEquals(BrowserActivity.class.getName(),browser.intent.getComponent().getClassName());
        assertEquals(site.toString(),browser.intent.getStringExtra("url"));
        assertEquals(13,browser.requestCode);
        saved.rename(site," ");
        assertEquals("roms.example",saved.list().get(0).title());
        saved.remove(site);
        assertTrue(new SavedSites(activity).list().isEmpty());
    }
    @Test public void sharedUrlIsCleanedAndSavedWithoutStartingADownload(){
        var intent=new android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
            .putExtra(android.content.Intent.EXTRA_TEXT,"게임 정보\n[다운로드](https://example.org/rom.nes)\nhttps://other.example/");
        MainActivity a=Robolectric.buildActivity(MainActivity.class,intent).setup().get();
        View root=a.getWindow().getDecorView();
        String url="https://example.org/rom.nes";
        assertNotNull(find(root,url));
        control(root,"주소 보내기").performClick();
        assertTrue(new SavedSites(a).list().get(0).download());
        assertTrue(Vault.get(a).phase.isEmpty());
        assertTrue(Vault.get(a).records().isEmpty());
        ((View)find(root,url).getParent()).performClick();
        Dialog dialog=org.robolectric.shadows.ShadowDialog.getLatestDialog();
        assertNotNull(find(dialog.getWindow().getDecorView(),"격리함에 받기"));
        assertTrue(Vault.get(a).phase.isEmpty());
    }
    @Test public void siteLinkIsSavedOnlyAfterConfirmation(){
        String url="https://example.org/catalog";
        var intent=new android.content.Intent(android.content.Intent.ACTION_SEND)
            .setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT,url);
        MainActivity a=Robolectric.buildActivity(MainActivity.class,intent).setup().get();
        View root=a.getWindow().getDecorView();
        SavedSites saved=new SavedSites(a);
        control(root,"주소 보내기").performClick();
        Dialog dialog=org.robolectric.shadows.ShadowDialog.getLatestDialog();
        View sheet=dialog.getWindow().getDecorView();
        assertNotNull(find(sheet,"사이트로 저장하시겠습니까?"));
        ((View)find(sheet,"아니오").getParent()).performClick();
        assertTrue(saved.list().isEmpty());
        assertNotNull(find(root,url));
        control(root,"주소 보내기").performClick();
        dialog=org.robolectric.shadows.ShadowDialog.getLatestDialog();
        ((View)find(dialog.getWindow().getDecorView(),"예").getParent()).performClick();
        assertEquals(url,saved.list().get(0).address().toString());
        assertFalse(saved.list().get(0).download());
        assertTrue(Vault.get(a).records().isEmpty());
    }
    @Test public void sharedLinkPreservesAddressAndSkipsUnsupportedOrInvalidCandidates()throws Exception{
        String url="https://example.org/game(v1)?ticket=a%2Fb&part=2#downloads";
        assertEquals(url,SharedLink.fromText(url).toString());
        assertEquals(url,SharedLink.fromText("게임 정보\u00a0<"+url+">\n추가 설명").toString());
        assertEquals(url,SharedLink.fromText("http://old.example https://user@bad.example ["+
            "게임]("+url+")").toString());
        assertThrows(java.io.IOException.class,()->SharedLink.fromText("설명만 있습니다"));
    }
    @Test public void browserConfirmsHttpsAttachmentBeforeReturningIt(){
        var intent=new android.content.Intent().putExtra("url","https://example.org/game");
        BrowserActivity a=Robolectric.buildActivity(BrowserActivity.class,intent).setup().get();
        android.webkit.WebView web=a.findViewById(R.id.browser_view);
        assertFalse(web.getSettings().getAllowContentAccess());
        assertFalse(web.getSettings().getAllowFileAccess());
        ShadowWebView browser=Shadow.extract(web);
        var listener=browser.getDownloadListener();
        String url="https://cdn.example.org/file";
        listener.onDownloadStart(url,"BrowserAgent","attachment; filename=sample.zip","application/zip",128);
        Dialog dialog=org.robolectric.shadows.ShadowDialog.getLatestDialog();
        assertTrue(dialog.isShowing());assertFalse(a.isFinishing());
        ((View)find(dialog.getWindow().getDecorView(),"격리함에 받기").getParent()).performClick();
        ShadowActivity activity=Shadow.extract(a);
        assertEquals(Activity.RESULT_OK,activity.getResultCode());
        assertEquals(url,activity.getResultIntent().getStringExtra("url"));
        assertEquals("BrowserAgent",activity.getResultIntent().getStringExtra("agent"));
    }
    @Test public void browserRejectsExternalSchemesAndLimitsSessionScope()throws Exception{
        assertFalse(BrowserActivity.allowed("intent://other"));
        assertFalse(BrowserActivity.allowed("blob:https://example.org/file"));
        assertFalse(BrowserActivity.allowed("content://com.example/file"));
        var page=Vault.address("https://example.org/game");
        assertTrue(Vault.sameOrigin(page,Vault.address("https://EXAMPLE.org:443/file")));
        assertFalse(Vault.sameOrigin(page,Vault.address("https://cdn.example.org/file")));
        assertFalse(Vault.sameOrigin(page,Vault.address("https://example.org:8443/file")));
    }
}
