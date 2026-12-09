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
    @Test public void userCanReachLabAndReturnToInbox(){
        MainActivity a=Robolectric.buildActivity(MainActivity.class).setup().get();
        View root=a.getWindow().getDecorView();
        ((View)find(root,"검사 체험").getParent()).performClick();
        assertNotNull(find(root,"혼합 ZIP 검사"));assertNotNull(find(root,"키로거"));
        a.onBackPressed();assertNotNull(find(root,"링크로 받기"));
    }
    @Test public void sharedUrlRequiresConfirmation(){
        var intent=new android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
            .putExtra(android.content.Intent.EXTRA_TEXT,"https://example.org/rom.nes");
        MainActivity a=Robolectric.buildActivity(MainActivity.class,intent).setup().get();
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        Dialog dialog=org.robolectric.shadows.ShadowDialog.getLatestDialog();assertNotNull(dialog);
        assertNotNull(find(dialog.getWindow().getDecorView(),"https://example.org/rom.nes"));
        assertTrue(Vault.get(a).phase.isEmpty());
        ((View)find(dialog.getWindow().getDecorView(),"앱에서 페이지 열기").getParent()).performClick();
        ShadowActivity activity=Shadow.extract(a);
        var next=activity.getNextStartedActivityForResult();
        assertEquals(BrowserActivity.class.getName(),next.intent.getComponent().getClassName());
        assertEquals("https://example.org/rom.nes",next.intent.getStringExtra("url"));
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
