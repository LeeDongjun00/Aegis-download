package dev.dualos.aegis;

import com.android.apksig.internal.apk.AndroidBinXmlParser;
import java.nio.ByteBuffer;
import java.util.*;

final class ApkManifest {
    static String describe(byte[] bytes)throws Exception{
        AndroidBinXmlParser xml=new AndroidBinXmlParser(ByteBuffer.wrap(bytes));
        Set<String> permissions=new TreeSet<>();String pkg="",version="";int components=0,exported=0;
        for(int event=xml.next();event!=AndroidBinXmlParser.EVENT_END_DOCUMENT;event=xml.next()){
            if(event!=AndroidBinXmlParser.EVENT_START_ELEMENT)continue;
            String tag=xml.getName();
            boolean component=Set.of("receiver","service","provider","activity","activity-alias").contains(tag);
            if(component)components++;
            for(int i=0;i<xml.getAttributeCount();i++){
                String attr=xml.getAttributeName(i);int type=xml.getAttributeValueType(i);
                if(component&&attr.equals("exported")&&type==AndroidBinXmlParser.VALUE_TYPE_BOOLEAN&&xml.getAttributeBooleanValue(i))exported++;
                if(type!=AndroidBinXmlParser.VALUE_TYPE_STRING)continue;
                String value=Inspector.clean(xml.getAttributeStringValue(i));
                if(tag.equals("manifest")&&attr.equals("package"))pkg=value;
                if(tag.equals("manifest")&&attr.equals("versionName"))version=value;
                if((tag.startsWith("uses-permission")&&attr.equals("name"))||(component&&attr.equals("permission")))
                    permissions.add(value.replace("android.permission.",""));
            }
        }
        if(pkg.isEmpty())throw new IllegalArgumentException("빈 패키지명");
        return pkg+" "+version+"\n구성요소 "+components+"개 · 명시적 외부 공개 "+exported+"개\n권한 "+String.join(", ",permissions);
    }
}
