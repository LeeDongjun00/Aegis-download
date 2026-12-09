package dev.dualos.aegis;

import android.app.Service;
import android.content.Intent;
import android.os.*;
import org.json.JSONObject;
import java.io.*;

public final class ScanService extends Service {
    private final IInspect.Stub scanner=new IInspect.Stub() {
        @Override public String inspect(ParcelFileDescriptor src,String name,String reference,int member,ParcelFileDescriptor stage,ParcelFileDescriptor scratch) {
            try(FileInputStream in=new ParcelFileDescriptor.AutoCloseInputStream(src);
                OutputStream out=stage==null?null:new ParcelFileDescriptor.AutoCloseOutputStream(stage);
                FileOutputStream writer=new ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.dup(scratch.getFileDescriptor()));
                FileInputStream reader=new ParcelFileDescriptor.AutoCloseInputStream(scratch)) {
                byte[] magic=new byte[8];
                boolean chd=in.read(magic)==8&&java.util.Arrays.equals(magic,"MComprHD".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                JSONObject report=Inspector.scan(in,name,reference,member,out,reader.getChannel(),writer.getChannel());
                if(chd){
                    if(NativeInspection.decode(src.getFd(),scratch.getFd())<0)throw new IOException("CHD 압축 또는 블록 검증 실패");
                    Inspector.inspectDecodedDisc(reader,report,reference);
                }
                return report.toString();
            } catch(Exception e) {
                try {return new JSONObject().put("error",e instanceof IOException && e.getMessage()!=null?
                    Inspector.clean(e.getMessage()):"파일 구조를 확인할 수 없습니다.").toString();}
                catch(Exception ignored){return "{}";}
            }
        }
    };
    @Override public IBinder onBind(Intent intent){return scanner;}
}
