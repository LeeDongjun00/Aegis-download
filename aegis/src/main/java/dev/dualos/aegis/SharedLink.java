package dev.dualos.aegis;

import java.io.IOException;
import java.net.URL;
import java.util.regex.Pattern;

final class SharedLink {
    private static final Pattern HTTPS=Pattern.compile(
        "(?:^|[\\s\\p{Z}(<\"'“‘「『【`:])(?<url>https://[^\\s\\p{Z}\\p{Cc}\\p{Cf}<>\"“”‘’「」『』【】`]+)",
        Pattern.CASE_INSENSITIVE);

    static URL fromText(String text)throws IOException{
        try{return Vault.address(text);}
        catch(IOException ignored){}
        var matches=HTTPS.matcher(text);
        while(matches.find()){
            int start=matches.start("url");
            String candidate=matches.group("url");
            if(start>0){
                char previous=text.charAt(start-1);
                if(previous=='(')candidate=beforeClosingParenthesis(candidate);
                if(previous=='\''&&candidate.endsWith("'"))candidate=candidate.substring(0,candidate.length()-1);
            }
            try{return Vault.address(candidate);}
            catch(IOException ignored){}
        }
        throw new IOException("텍스트에서 유효한 HTTPS 주소를 찾지 못했습니다.");
    }

    private static String beforeClosingParenthesis(String url){
        int depth=0;
        for(int i=0;i<url.length();i++){
            char c=url.charAt(i);
            if(c=='(')depth++;
            if(c==')'&&depth--==0)return url.substring(0,i);
        }
        return url;
    }
}
