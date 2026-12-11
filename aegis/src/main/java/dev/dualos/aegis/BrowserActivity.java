package dev.dualos.aegis;

import android.app.Dialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.*;
import android.widget.*;
import androidx.activity.OnBackPressedCallback;
import java.io.IOException;

public final class BrowserActivity extends Surface {
    private WebView web;
    private TextView host;
    private Dialog prompt;

    static boolean allowed(String url) {
        if(url==null)return false;
        try { Vault.address(url); return true; } catch(IOException e){ return false; }
    }

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        String url=getIntent().getStringExtra("url");
        if(!allowed(url)){finish();return;}
        LinearLayout frame=box(false),bar=box(true);
        frame.setBackgroundColor(BG);
        frame.setOnApplyWindowInsetsListener((v,in)->{
            var a=in.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
            v.setPadding(a.left,a.top,a.right,a.bottom);return in;
        });
        bar.addView(tool(R.drawable.ic_back,"뒤로",this::back),d(48),d(48));
        host=label("",15,FG,true);host.setSingleLine();host.setEllipsize(android.text.TextUtils.TruncateAt.END);
        weight(bar,host);
        bar.addView(tool(R.drawable.ic_bookmark,"현재 사이트 저장",this::saveSite),d(48),d(48));
        bar.addView(tool(R.drawable.ic_close,"브라우저 닫기",this::finish),d(48),d(48));add(frame,bar,0);
        ProgressBar progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        frame.addView(progress,-1,d(3));
        web=new WebView(this);web.setId(R.id.browser_view);frame.addView(web,-1,-1);setContentView(frame);
        WebSettings settings=web.getSettings();
        settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setSafeBrowsingEnabled(true);settings.setJavaScriptEnabled(true);settings.setDomStorageEnabled(true);
        settings.setSupportMultipleWindows(false);settings.setJavaScriptCanOpenWindowsAutomatically(false);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web,false);
        web.setWebChromeClient(new WebChromeClient(){
            @Override public void onProgressChanged(WebView view,int value){
                progress.setProgress(value);progress.setVisibility(value==100?View.INVISIBLE:View.VISIBLE);
            }
        });
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){
                return !allowed(r.getUrl().toString());
            }
            @Override public void onPageStarted(WebView v,String location,android.graphics.Bitmap icon){
                host.setText(android.net.Uri.parse(location).getHost());
            }
            @Override public void onReceivedError(WebView v,WebResourceRequest r,WebResourceError e){
                if(r.isForMainFrame())Toast.makeText(BrowserActivity.this,R.string.browser_error,Toast.LENGTH_LONG).show();
            }
        });
        web.setDownloadListener(this::confirm);
        getOnBackPressedDispatcher().addCallback(this,new OnBackPressedCallback(true){
            @Override public void handleOnBackPressed(){back();}
        });
        if(saved==null || web.restoreState(saved)==null)web.loadUrl(url);
    }
    private void back(){if(web.canGoBack())web.goBack();else finish();}
    private void saveSite(){
        String address=web.getUrl();
        if(!allowed(address))return;
        try{
            var site=Vault.address(address);
            sheet("현재 사이트 저장",site.toString(),(body,dialog)->
                add(body,button("사이트 저장",R.drawable.ic_bookmark,true,()->{
                    boolean added=new SavedSites(this).add(site);
                    Toast.makeText(this,added?"사이트를 저장했습니다.":"이미 저장한 주소입니다.",Toast.LENGTH_SHORT).show();
                    dialog.dismiss();
                }),16));
        }catch(IOException e){Toast.makeText(this,R.string.unsupported_link,Toast.LENGTH_SHORT).show();}
    }
    private void confirm(String url,String agent,String disposition,String mime,long length){
        if(isFinishing()||isDestroyed()||(prompt!=null&&prompt.isShowing()))return;
        if(!allowed(url)){Toast.makeText(this,R.string.unsupported_link,Toast.LENGTH_LONG).show();return;}
        String page=web.getUrl();
        String name=Inspector.clean(URLUtil.guessFileName(url,disposition,mime));
        String detail=name+"\n"+android.net.Uri.parse(url).getHost()+(length>0?"  ·  "+MainActivity.bytes(length):"");
        prompt=sheet(getString(R.string.download_detected),detail,(b,dialog)->{
            CheckBox game=new CheckBox(this);game.setText("게임 파일만 받기");game.setTextColor(FG);
            game.setChecked(!name.toLowerCase(java.util.Locale.ROOT).endsWith(".apk"));add(b,game,8);
            add(b,button(getString(R.string.capture),R.drawable.ic_down,true,()->{
            setResult(RESULT_OK,new Intent().putExtra("url",url).putExtra("page",page).putExtra("agent",agent)
                .putExtra("game",game.isChecked()).putExtra("expectedName",name));
            dialog.dismiss();finish();
        }),16);});
    }
    @Override protected void onSaveInstanceState(Bundle state){super.onSaveInstanceState(state);if(web!=null)web.saveState(state);}
    @Override protected void onDestroy(){
        if(web!=null){web.stopLoading();web.setDownloadListener(null);((android.view.ViewGroup)web.getParent()).removeView(web);web.destroy();}
        super.onDestroy();
    }
}
