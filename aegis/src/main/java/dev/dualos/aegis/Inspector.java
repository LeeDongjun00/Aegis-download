package dev.dualos.aegis;

import android.os.Build;
import com.android.apksig.ApkVerifier;
import com.android.apksig.util.DataSources;
import org.json.*;
import java.io.*;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.zip.*;

final class Inspector {
    static final int MIB = 1024 * 1024, MAX_ENTRIES = 200;
    static final long MAX_FILE = 2048L * MIB, MAX_TOTAL = MAX_FILE;
    static final String PASS = "pass", HOLD = "hold", BLOCK = "block", TEST = "test";
    private static final ThreadLocal<Long> DEADLINE=ThreadLocal.withInitial(()->Long.MAX_VALUE);
    private static void checkBudget()throws IOException{
        if(Thread.currentThread().isInterrupted()||System.nanoTime()>DEADLINE.get())
            throw new IOException("검사 시간 한도 초과 · 격리 유지");
    }
    private static final Map<String,String> DENY = Map.of(
        "d277c97b1a8a78f859672b4a20e74b3313e9f964e68a6e857c1e9d33763434a5","DroidKungFu",
        "0713a683567125ea6fdff233cfa850b36a0d2c7d7c964510405cbdf669fe2a8b","SpyNote",
        "059b5f74e053c2966775157cd521580fcfaa3b1a7613560b8f499dbd9c11d4b4","SpyNote",
        "4b2b411e03aafaa19ea93286fadd39a5134f4a039db2d5019b1054547c0d5601","SpyNote");
    private static final String[] TOKENS = {"getRootInActiveWindow","onAccessibilityEvent","getText","Ljava/net/Socket;","Ljava/lang/Runtime;","exec","/system/xbin/su","mount -o remount","/system/bin/su"};
    private static final String EICAR = "275a021bbfb6489e54d471899f7db9d1663fc695ec2fe2a2c4538aabf651fd0f";

    static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); } catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }

    static String hex(byte[] b) {
        char[] out = new char[b.length*2], digits = "0123456789abcdef".toCharArray();
        for(int i=0;i<b.length;i++){out[i*2]=digits[(b[i]&255)>>>4];out[i*2+1]=digits[b[i]&15];}
        return new String(out);
    }

    static String copy(InputStream in, OutputStream out, long limit) throws IOException {
        MessageDigest md = digest(); byte[] buffer = new byte[65536]; long total=0; int n;
        while ((n=in.read(buffer))!=-1) {
            if ((total+=n)>limit) throw new IOException("크기 한도를 넘었습니다.");
            md.update(buffer,0,n); if(out!=null) out.write(buffer,0,n);
        }
        return hex(md.digest());
    }

    private static class Part {
        final String name;
        final int index;
        final boolean[] seen = new boolean[TOKENS.length];
        byte[] head = new byte[336];
        final byte[] volumeDescriptor = new byte[7];
        String hash,sha1;
        long size;
        Part(String name, int index) { this.name=name; this.index=index; }
        boolean zip(){return size>=4 && head[0]==80 && head[1]==75 && head[2]==3 && head[3]==4;}
        boolean iso(){return size>=34816 && Arrays.equals(volumeDescriptor,new byte[]{1,'C','D','0','0','1',1});}
        boolean rom(){
            boolean nes = size>=16 && head[0]=='N' && head[1]=='E' && head[2]=='S' && head[3]==26;
            boolean gba = size>192 && (head[178]&255)==150 && (head[4]&255)==36 && (head[5]&255)==255;
            boolean gb = size>=32768 && (head[0x104]&255)==0xce && (head[0x105]&255)==0xed &&
                (head[0x106]&255)==0x66 && (head[0x107]&255)==0x66;
            boolean iso=size>=34816 && volumeDescriptor[0]==1 && volumeDescriptor[1]=='C' &&
                volumeDescriptor[2]=='D' && volumeDescriptor[3]=='0' && volumeDescriptor[4]=='0' &&
                volumeDescriptor[5]=='1' && volumeDescriptor[6]==1;
            return nes || gba || gb || iso;
        }
        String behavior() {
            if ((seen[0]||seen[1])&&seen[2]&&seen[3]) return "접근성·텍스트·통신 코드 표식";
            if (seen[3]&&seen[4]&&seen[5]) return "소켓 통신·명령 실행 코드 표식";
            if ((seen[6]||seen[8])&&seen[7]) return "루트 도구·시스템 변경 표식";
            return "";
        }
    }

    private static Part read(InputStream in, String name, int index, long limit, OutputStream target) throws IOException {
        Part p = new Part(name,index); MessageDigest md=digest(); byte[] buf=new byte[65536];
        MessageDigest identity;
        try{identity=MessageDigest.getInstance("SHA-1");}catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
        int n; String tail="";
        while((n=in.read(buf))!=-1) {
            checkBudget();
            if(p.size+n>limit) throw new IOException("압축 해제 또는 파일 크기 한도 초과");
            if(p.size<p.head.length) System.arraycopy(buf,0,p.head,(int)p.size,Math.min(n,p.head.length-(int)p.size));
            long start=Math.max(p.size,32768),end=Math.min(p.size+n,32775);
            if(end>start)System.arraycopy(buf,(int)(start-p.size),p.volumeDescriptor,(int)(start-32768),(int)(end-start));
            p.size+=n; md.update(buf,0,n);identity.update(buf,0,n); if(target!=null)target.write(buf,0,n);
            boolean code = (p.head[0]=='d' && p.head[1]=='e' && p.head[2]=='x') || p.head[0]==127;
            if(code) {
                String window=tail+new String(buf,0,n,StandardCharsets.ISO_8859_1);
                for(int i=0;i<TOKENS.length;i++) if(!p.seen[i]) p.seen[i]=window.contains(TOKENS[i]);
                tail=window.substring(Math.max(0,window.length()-40));
            }
        }
        p.hash=hex(md.digest());p.sha1=hex(identity.digest()); return p;
    }

    static JSONObject scan(FileInputStream input,String name,String reference,int extract,OutputStream stage) throws Exception {
        File temp=File.createTempFile("inspection-",".tmp");
        try(RandomAccessFile f=new RandomAccessFile(temp,"rw")){
            return scan(input,name,reference,extract,stage,f.getChannel(),f.getChannel());
        }finally{temp.delete();}
    }
    static JSONObject scan(FileInputStream input,String name,String reference,int extract,OutputStream stage,FileChannel reader,FileChannel writer) throws Exception {
        DEADLINE.set(System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(120));
        try{return scanWithinBudget(input,name,reference,extract,stage,reader,writer);}
        finally{DEADLINE.remove();}
    }
    private static JSONObject scanWithinBudget(FileInputStream input,String name,String reference,int extract,OutputStream stage,FileChannel reader,FileChannel writer)throws Exception{
        FileChannel channel=input.getChannel(); channel.position(0);
        Part root=read(input,name,-1,MAX_FILE,extract==-1?stage:null);
        JSONObject result=new JSONObject().put("sha",root.hash);
        JSONArray entries=new JSONArray(); result.put("items",entries);
        String known=deny(root.hash);
        if(known==null && Arrays.equals(Arrays.copyOf(root.head,6),new byte[]{55,122,-68,-81,39,28})){
            channel.position(0);
            try(var archive=org.apache.commons.compress.archivers.sevenz.SevenZFile.builder().setSeekableByteChannel(channel)
                    .setMaxMemoryLimitKiB(65536).get()){
                long remaining=MAX_TOTAL;int index=0;
                for(var entry=archive.getNextEntry();entry!=null;entry=archive.getNextEntry()){
                    if(index>=MAX_ENTRIES)throw new IOException("7z 항목 수 한도 초과");
                    if(!entry.isDirectory()){
                        try(InputStream stream=archive.getInputStream(entry)){
                            Part part=archivePart(stream,entry.getName()==null?"파일":entry.getName(),index,remaining,
                                index==extract?stage:null,writer);
                            remaining-=part.size;entries.put(memberVerdict(part,reference,reader));
                        }
                    }
                    index++;
                }
                if(entries.length()==0)throw new IOException("빈 7z입니다.");
            }
            return result;
        }
        if(known!=null || !root.zip()) {
            JSONObject item=verdict(root,reference,false,null);
            if(known==null && root.iso()){
                inspectIso(channel,item);
            }
            entries.put(item); return result;
        }
        channel.position(0);
        ZipInputStream zip=new ZipInputStream(new BufferedInputStream(input));
        long remaining=MAX_TOTAL;
        Set<String> names=new HashSet<>(); boolean manifest=false;
        boolean apkName=name.toLowerCase(Locale.ROOT).endsWith(".apk");
        String childAlert=null, childState=HOLD; int index=0;
        String manifestDetails=null;JSONArray apkHashes=new JSONArray();
        ZipEntry e;
        int paddingEntries=0;
        while((e=zip.getNextEntry())!=null) {
            String path=e.getName();
            if(path.isEmpty()){
                byte[] extra=e.getExtra();
                if(!(apkName||manifest)||++paddingEntries>4096||e.getMethod()!=ZipEntry.STORED||
                    e.getSize()!=0||e.getCompressedSize()!=0||e.getCrc()!=0||zip.read()!=-1)
                    throw new IOException("비어 있는 ZIP 경로입니다.");
                if(extra!=null)for(byte value:extra)if(value!=0)throw new IOException("지원하지 않는 APK 정렬 항목입니다.");
                continue;
            }
            if(index>=(apkName||manifest?4096:MAX_ENTRIES) || path.length()>240 || path.startsWith("/") || path.contains("\\") || Arrays.asList(path.split("/")).contains("..") || !names.add(path))
                throw new IOException("중복 경로 또는 지원 범위를 벗어난 ZIP입니다.");
            if(e.isDirectory()) {
                if(zip.read()!=-1)throw new IOException("잘못된 폴더 항목입니다.");
                index++; continue;
            }
            InputStream member=zip;
            if(path.equals("AndroidManifest.xml")){
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();copy(zip,bytes,4L*MIB);
                byte[] contents=bytes.toByteArray();member=new ByteArrayInputStream(contents);
                try{manifestDetails=ApkManifest.describe(contents);}catch(Exception ignored){manifestDetails=null;}
            }
            Part part=archivePart(member,path,index,Math.min(remaining,MAX_FILE),extract==index?stage:null,writer);
            apkHashes.put(part.hash);
            remaining-=part.size;
            manifest |= path.equals("AndroidManifest.xml");
            if((manifest||apkName) && root.size>256L*MIB)throw new IOException("APK 정밀 검사 한도는 256 MiB입니다.");
            JSONObject row=memberVerdict(part,reference,reader);
            if(!apkName&&!manifest)entries.put(row);
            String state=row.getString("state");
            if(BLOCK.equals(state) || TEST.equals(state) && !BLOCK.equals(childState)) {
                childAlert=row.getString("reason")+" · "+clean(path); childState=state;
            } else if(childAlert==null && (!part.behavior().isEmpty() || part.zip() || row.has("yara"))) {
                childAlert=row.getString("reason")+" · "+clean(path);
            }
            index++;
        }
        checkDirectory(channel,index);
        if(manifest || apkName) {
            String cert=null, issue=childAlert;
            try {
                ApkVerifier.Result verified=new ApkVerifier.Builder(DataSources.asDataSource(channel))
                    .setMinCheckedPlatformVersion(Build.VERSION.SDK_INT).setMaxCheckedPlatformVersion(Build.VERSION.SDK_INT).build().verify();
                if(verified.isVerified() && !verified.getSignerCertificates().isEmpty())
                    cert=hex(digest().digest(verified.getSignerCertificates().get(0).getEncoded()));
            } catch(Exception ignored) { cert=null; }
            if(cert==null && issue==null) issue="APK 서명을 검증할 수 없습니다.";
            if(issue==null&&manifestDetails==null)issue="APK 매니페스트 검사 미완료";
            JSONObject apk=verdict(root,reference,true,issue);
            apk.put("childHashes",apkHashes);
            if(manifestDetails!=null)apk.put("scope",manifestDetails);
            if(!HOLD.equals(childState))apk.put("state",childState);
            if(cert!=null)apk.put("cert",cert);
            result.put("items",new JSONArray().put(apk));
        } else if(entries.length()==0) throw new IOException("비어 있는 압축파일입니다.");
        return result;
    }

    private static Part archivePart(InputStream input,String name,int index,long limit,OutputStream stage,FileChannel writer)throws IOException{
        BufferedInputStream buffered=new BufferedInputStream(input,65536);
        buffered.mark(34816);
        byte[] prefix=new byte[34816];
        int count=0;
        while(count<prefix.length){
            int n=buffered.read(prefix,count,prefix.length-count);
            if(n<0)break;
            count+=n;
        }
        buffered.reset();
        boolean code=count>=4&&((prefix[0]=='d'&&prefix[1]=='e'&&prefix[2]=='x')||prefix[0]==127);
        if(!code&&(count<prefix.length || prefix[32768]!=1 || !"CD001".equals(new String(prefix,32769,5,StandardCharsets.US_ASCII))))
            return read(buffered,name,index,limit,stage);
        writer.truncate(0);writer.position(0);
        OutputStream file=Channels.newOutputStream(writer);
        OutputStream both=new OutputStream(){
            public void write(int value)throws IOException{file.write(value);if(stage!=null)stage.write(value);}
            public void write(byte[] bytes,int off,int len)throws IOException{file.write(bytes,off,len);if(stage!=null)stage.write(bytes,off,len);}
        };
        return read(buffered,name,index,limit,both);
    }
    private static JSONObject memberVerdict(Part part,String reference,FileChannel reader)throws Exception{
        JSONObject item=verdict(part,reference,false,null);
        if(part.iso()&&!BLOCK.equals(item.optString("state")))inspectIso(reader,item);
        if(part.size>0&&part.size<=256L*MIB&&(part.head[0]==127||part.head[0]=='d'&&part.head[1]=='e'&&part.head[2]=='x')&&
            "Dalvik".equals(System.getProperty("java.vm.name"))){
            String match=NativeInspection.match(reader.map(FileChannel.MapMode.READ_ONLY,0,part.size));
            if(!match.isEmpty()&&!BLOCK.equals(item.optString("state")))item.put("state",HOLD).put("yara",match).put("reason","YARA 규칙 일치 · "+match);
        }
        return item;
    }
    private static void inspectIso(FileChannel channel,JSONObject item)throws Exception{
        IsoReport iso=new IsoReport();
        byte[] pvd=block(channel,32768,2048);
        if(unsigned16(pvd,128)!=2048||unsigned16(pvd,130)!=8)
            throw new IOException("지원하지 않는 ISO 논리 블록 크기입니다.");
        inspectIsoDirectory(channel,pvd,156,0,new HashSet<>(),iso);
        boolean joliet=false;
        for(int sector=17;sector<80&&(sector+1L)*2048<=channel.size();sector++){
            byte[] descriptor=block(channel,sector*2048L,2048);
            if(!"CD001".equals(new String(descriptor,1,5,StandardCharsets.US_ASCII))||descriptor[0]==-1)break;
            if(descriptor[0]==2 && descriptor[88]=='%' && descriptor[89]=='/' &&
                (descriptor[90]=='@'||descriptor[90]=='C'||descriptor[90]=='E')){
                iso.joliet=true;joliet=true;
                inspectIsoDirectory(channel,descriptor,156,0,new HashSet<>(),iso);
            }
        }
        item.put("scope","ISO 9660"+(joliet?" · Joliet":"")+" 파일 항목 "+iso.files+"개 검사 · UDF 미검사");
        item.put("childHashes",iso.hashes);
        if(iso.issue!=null)item.put("state",iso.state).put("reason",iso.issue);
    }
    static void inspectDecodedDisc(FileInputStream file,JSONObject report,String reference)throws Exception{
        DEADLINE.set(System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(120));
        try{
            file.getChannel().position(0);
            Part disc=read(file,"decoded",-1,MAX_FILE,null);
            JSONObject item=report.getJSONArray("items").getJSONObject(0);
            if(BLOCK.equals(item.optString("state")))return;
            item.put("state",HOLD).put("kind","CHD").put("scope","CHD 블록 해제 완료 · 디스크 파일시스템 미확인");
            item.put("reason","CHD 내부 파일시스템 추가 확인 필요").put("childHashes",new JSONArray().put(disc.hash));
            if(disc.iso()){
                item.put("state",matchesReference(report.getString("sha"),reference)?PASS:HOLD);
                item.put("reason",PASS.equals(item.optString("state"))?"사용자 제공 SHA-256 일치 · 출처 미확인":"별도 출처의 원본 SHA-256 대조 필요");
                inspectIso(file.getChannel(),item);
                item.getJSONArray("childHashes").put(disc.hash);
            }
            if(deny(disc.hash)!=null)item.put("state",BLOCK).put("reason","CHD 내부 공개 악성 지문 일치");
        }finally{DEADLINE.remove();}
    }
    private static final class IsoReport{
        boolean joliet;
        int files,entries;
        long bytes;
        String issue,state=HOLD;
        final JSONArray hashes=new JSONArray();
        void flag(String severity,String message){
            if(issue==null || BLOCK.equals(severity) || TEST.equals(severity)&&!BLOCK.equals(state)){
                state=severity;issue=message;
            }
        }
    }
    private static int unsigned16(byte[] bytes,int offset){
        return (bytes[offset]&255)|((bytes[offset+1]&255)<<8);
    }
    private static long mirrored32(byte[] bytes,int offset)throws IOException{
        java.nio.ByteBuffer buffer=java.nio.ByteBuffer.wrap(bytes);
        long little=Integer.toUnsignedLong(buffer.order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(offset));
        long big=Integer.toUnsignedLong(buffer.order(java.nio.ByteOrder.BIG_ENDIAN).getInt(offset+4));
        if(little!=big)throw new IOException("ISO 디렉터리 주소가 일치하지 않습니다.");
        return little;
    }
    private static byte[] block(FileChannel channel,long offset,int length)throws IOException{
        if(offset<0||offset>channel.size()-length)throw new IOException("ISO 파일 범위를 벗어났습니다.");
        java.nio.ByteBuffer buffer=java.nio.ByteBuffer.allocate(length);
        while(buffer.hasRemaining()){
            checkBudget();
            if(channel.read(buffer,offset+buffer.position())<0)throw new EOFException("ISO 수신이 불완전합니다.");
        }
        return buffer.array();
    }
    private static void inspectIsoDirectory(FileChannel channel,byte[] record,int offset,int depth,Set<Long> visited,IsoReport report)throws Exception{
        checkBudget();
        if(depth>8)throw new IOException("ISO 디렉터리 깊이 한도 초과");
        long extent=mirrored32(record,offset+2)*2048,length=mirrored32(record,offset+10);
        if(!visited.add(extent)||length>1024*1024||length<34)throw new IOException("순환되거나 지원 범위를 넘는 ISO 디렉터리입니다.");
        byte[] directory=block(channel,extent,(int)length);
        for(int pos=0;pos<directory.length;){
            checkBudget();
            int size=directory[pos]&255;
            if(size==0){pos=(pos/2048+1)*2048;continue;}
            if(size<34||pos+size>directory.length||pos%2048+size>2048)throw new IOException("손상된 ISO 항목입니다.");
            int nameLength=directory[pos+32]&255,flags=directory[pos+25]&255;
            if(nameLength==0||33+nameLength>size)throw new IOException("손상된 ISO 이름입니다.");
            boolean dot=nameLength==1&&(directory[pos+33]==0||directory[pos+33]==1);
            if(!dot){
                if(++report.entries>MAX_ENTRIES)throw new IOException("ISO 항목 수 한도 초과");
                if((flags&128)!=0||directory[pos+1]!=0||directory[pos+26]!=0||directory[pos+27]!=0)
                    throw new IOException("분할 또는 확장 ISO 항목은 지원하지 않습니다.");
                if((flags&2)!=0)inspectIsoDirectory(channel,directory,pos,depth+1,visited,report);
                else{
                    long start=mirrored32(directory,pos+2)*2048,bytes=mirrored32(directory,pos+10);
                    if(start>channel.size()-bytes||(report.bytes+=bytes)>MAX_TOTAL)throw new IOException("ISO 파일 크기 한도 초과");
                    String name=new String(directory,pos+33,nameLength,report.joliet?StandardCharsets.UTF_16BE:StandardCharsets.US_ASCII);
                    InputStream slice=new InputStream(){
                        long position=start,left=bytes;
                        @Override public int read()throws IOException{
                            byte[] one=new byte[1];return read(one,0,1)<0?-1:one[0]&255;
                        }
                        @Override public int read(byte[] target,int at,int count)throws IOException{
                            if(count==0)return 0;
                            if(left==0)return -1;
                            int n=channel.read(java.nio.ByteBuffer.wrap(target,at,(int)Math.min(count,left)),position);
                            if(n<0)throw new EOFException("ISO 내부 파일이 잘렸습니다.");
                            position+=n;left-=n;return n;
                        }
                    };
                    Part part=read(slice,name,-2,MAX_FILE,null);report.files++;report.hashes.put(part.hash);
                    JSONObject verdict=verdict(part,"",false,null);
                    String state=verdict.getString("state");
                    if(BLOCK.equals(state)||TEST.equals(state)||!part.behavior().isEmpty())
                        report.flag(state,verdict.getString("reason")+" · "+clean(name));
                    String lower=name.toLowerCase(Locale.ROOT).replaceFirst(";[0-9]+$","");
                    if((part.head[0]=='M'&&part.head[1]=='Z')||
                        lower.matches(".*\\.(apk|exe|msi|lnk|bat|cmd|ps1|vbs|py)$"))
                        report.flag(HOLD,"설치 파일 또는 스크립트 포함 · "+clean(name));
                }
            }
            pos+=size;
        }
    }
    private static void checkDirectory(FileChannel ch,int count) throws IOException {
        int len=(int)Math.min(65557,ch.size());
        ch.position(ch.size()-len);
        java.nio.ByteBuffer b=java.nio.ByteBuffer.allocate(len).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        while(b.hasRemaining() && ch.read(b)>=0) { }
        for(int i=len-22;i>=0;i--) if(b.getInt(i)==0x06054b50 && i+22+(b.getShort(i+20)&65535)==len
            && b.getInt(i+4)==0 && (b.getShort(i+8)&65535)==count && (b.getShort(i+10)&65535)==count
            && Integer.toUnsignedLong(b.getInt(i+12))+Integer.toUnsignedLong(b.getInt(i+16))==ch.size()-len+i) return;
        throw new IOException("손상되었거나 지원하지 않는 ZIP 구조입니다.");
    }

    static String clean(String name) {
        String value=name.replaceAll("[\\p{Cc}\\p{Cf}]","").trim();
        return value.substring(0,Math.min(180,value.length()));
    }

    static String deny(String hash) {return DENY.get(hash);}
    static boolean matchesReference(String hash,String references){return Arrays.asList(references.split(",")).contains(hash);}

    private static JSONObject verdict(Part p,String reference,boolean apk,String issue) throws JSONException {
        String state=HOLD, reason="지원하지 않는 형식", kind=apk?"APK":p.zip()?"압축":p.rom()?"ROM":"파일";
        String known=deny(p.hash);
        if(known!=null){ state=BLOCK;reason="공개 악성 SHA-256 일치 · "+known; }
        else if(EICAR.equals(p.hash)){state=TEST; reason="표준 백신 시험 파일 · EICAR";}
        else {
            for(int i=0;i<Samples.TAGS.length;i++) if(p.hash.equals(hex(digest().digest(Samples.marker(i))))) {
                state=TEST;reason="무해한 "+Samples.LABELS[i]+" 모의 표식";break;
            }
            if(!TEST.equals(state)) {
                if(issue!=null) reason=issue;
                else if(!p.behavior().isEmpty()) reason=p.behavior();
                else if(p.zip()&&!apk) reason="중첩 압축 또는 내부 APK · 격리 유지";
                else if(apk||p.rom()) {
                    boolean demo=p.hash.equals(hex(digest().digest(Samples.rom())));
                    if(demo||matchesReference(p.hash,reference)){state=PASS;reason=demo?"내장 비교용 ROM 원본 일치":"사용자 제공 SHA-256 일치 · 출처 미확인";}
                    else reason="별도 출처의 원본 SHA-256 대조 필요";
                }
            }
        }
        return new JSONObject().put("name",clean(p.name)).put("index",p.index).put("size",p.size).put("sha",p.hash)
            .put("state",state).put("reason",reason).put("kind",kind).put("sha1",p.sha1);
    }
}
