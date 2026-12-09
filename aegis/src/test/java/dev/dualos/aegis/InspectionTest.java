package dev.dualos.aegis;

import android.content.*;
import android.os.IBinder;
import org.json.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=35)
public class InspectionTest {
    @Rule public TemporaryFolder dir=new TemporaryFolder();
    JSONObject scan(byte[] data,String name,String ref,int member,OutputStream out)throws Exception{
        File f=dir.newFile();try(FileOutputStream os=new FileOutputStream(f)){os.write(data);}
        try(FileInputStream in=new FileInputStream(f)){return Inspector.scan(in,name,ref,member,out);}
    }
    JSONObject first(byte[] data,String name,String ref)throws Exception{
        return scan(data,name,ref,-2,null).getJSONArray("items").getJSONObject(0);
    }
    byte[] zip(String name,byte[] data)throws Exception{
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        try(ZipOutputStream z=new ZipOutputStream(out)){z.putNextEntry(new ZipEntry(name));z.write(data);}
        return out.toByteArray();
    }
    @Test public void mixedArchiveOnlyExportsMatchingRomBytes()throws Exception{
        ByteArrayOutputStream extracted=new ByteArrayOutputStream();
        JSONArray rows=scan(Samples.archive(),"mixed.zip","",0,extracted).getJSONArray("items");
        assertEquals(4,rows.length());assertArrayEquals(Samples.rom(),extracted.toByteArray());
        assertEquals(Inspector.PASS,rows.getJSONObject(0).getString("state"));
        for(int i=0;i<3;i++){
            JSONObject r=rows.getJSONObject(i+1);assertEquals(Inspector.TEST,r.getString("state"));
            assertTrue(r.getString("reason").contains(Samples.LABELS[i]));
        }
    }
    @Test public void renamedAndMutatedSampleAreClassifiedFromBytes()throws Exception{
        assertEquals(Inspector.TEST,first(Samples.marker(0),"holiday.jpg","").getString("state"));
        byte[] changed=Samples.marker(0);changed[3]=1;
        assertEquals(Inspector.HOLD,first(changed,"REMOTE-CONTROL.test","").getString("state"));
    }
    @Test public void eicarIsDetectedInZipWithoutFilenameHint()throws Exception{
        String sample="X5O!P%@AP[4"+(char)92+"PZX54(P^)7CC)7}$"+"EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*";
        JSONObject r=first(zip("photo.raw",sample.getBytes(StandardCharsets.US_ASCII)),"z.zip","");
        assertEquals(Inspector.TEST,r.getString("state"));assertTrue(r.getString("reason").contains("EICAR"));
    }
    @Test public void changedRomRequiresMatchingIndependentReference()throws Exception{
        byte[] data=Samples.rom();data[103]=3;String hash=Inspector.hex(Inspector.digest().digest(data));
        assertEquals(Inspector.HOLD,first(data,"r.nes","").getString("state"));
        assertEquals(Inspector.PASS,first(data,"r.nes",hash).getString("state"));
        data[44]=4;assertEquals(Inspector.HOLD,first(data,"r.nes",hash).getString("state"));
    }
    @Test public void filenameAndMatchingHashCannotReleaseUnknownFormat()throws Exception{
        byte[] opaque=new byte[35000];String hash=Inspector.hex(Inspector.digest().digest(opaque));
        assertEquals(Inspector.HOLD,first(opaque,"game.gb",hash).getString("state"));
    }
    @Test public void isoVolumeNeedsIndependentReferenceEvenInsideZip()throws Exception{
        byte[] iso=isoImage(Samples.rom());
        String hash=Inspector.hex(Inspector.digest().digest(iso));
        assertEquals(Inspector.HOLD,first(iso,"game.iso","").getString("state"));
        assertEquals(Inspector.PASS,first(zip("game.iso",iso),"game.zip",hash).getString("state"));
        iso[32774]=0;
        assertEquals(Inspector.HOLD,first(iso,"game.iso",Inspector.hex(Inspector.digest().digest(iso))).getString("state"));
    }
    void mirrored(byte[] image,int offset,int value){
        java.nio.ByteBuffer buffer=java.nio.ByteBuffer.wrap(image);
        buffer.order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(offset,value);
        buffer.order(java.nio.ByteOrder.BIG_ENDIAN).putInt(offset+4,value);
    }
    byte[] isoImage(byte[] content){
        byte[] image=new byte[22*2048+content.length];
        System.arraycopy(new byte[]{1,'C','D','0','0','1',1},0,image,32768,7);
        image[32768+129]=8;image[32768+130]=8;
        int root=32768+156;image[root]=34;image[root+25]=2;image[root+32]=1;
        mirrored(image,root+2,20);mirrored(image,root+10,2048);
        int file=20*2048;byte[] name="GAME.BIN;1".getBytes(StandardCharsets.US_ASCII);
        image[file]=(byte)(33+name.length);image[file+32]=(byte)name.length;
        System.arraycopy(name,0,image,file+33,name.length);
        mirrored(image,file+2,21);mirrored(image,file+10,content.length);
        System.arraycopy(content,0,image,21*2048,content.length);
        return image;
    }
    @Test public void isoNestedTestMarkerOverridesMatchingOuterReference()throws Exception{
        byte[] image=isoImage(Samples.marker(0));
        JSONObject row=first(image,"game.iso",Inspector.hex(Inspector.digest().digest(image)));
        assertEquals(Inspector.TEST,row.getString("state"));assertTrue(row.getString("scope").contains("1개"));
    }
    @Test public void zipAndSevenZipInspectTheEmbeddedIso()throws Exception{
        byte[] image=isoImage(Samples.marker(1));
        String hash=Inspector.hex(Inspector.digest().digest(image));
        assertEquals(Inspector.TEST,first(zip("game.iso",image),"game.zip",hash).getString("state"));
        File f=dir.newFile();File source=dir.newFile();java.nio.file.Files.write(source.toPath(),image);
        try(var archive=new org.apache.commons.compress.archivers.sevenz.SevenZOutputFile(f)){
            archive.putArchiveEntry(archive.createArchiveEntry(source,"game.iso"));archive.write(image);archive.closeArchiveEntry();
        }
        JSONObject result=first(java.nio.file.Files.readAllBytes(f.toPath()),"game.7z",hash);
        assertEquals(Inspector.TEST,result.getString("state"));assertTrue(result.has("childHashes"));
    }
    @Test public void malformedIsoExtentAndCycleFailClosed()throws Exception{
        byte[] image=isoImage(Samples.rom());
        mirrored(image,20*2048+2,Integer.MAX_VALUE);
        assertThrows(IOException.class,()->first(image,"game.iso",""));
        byte[] cycle=isoImage(Samples.rom());cycle[20*2048+25]=2;
        mirrored(cycle,20*2048+2,20);mirrored(cycle,20*2048+10,2048);
        assertThrows(IOException.class,()->first(cycle,"game.iso",""));
    }
    @Test public void traversalAndBrokenArchivesFailClosed()throws Exception{
        assertThrows(IOException.class,()->first(zip("../reference.nes",Samples.rom()),"a.zip",""));
        byte[] z=Samples.archive();
        assertThrows(IOException.class,()->first(Arrays.copyOf(z,z.length-1),"z.zip",""));
    }
    @Test public void nestedArchiveNeedsSeparateInspection()throws Exception{
        assertEquals(Inspector.HOLD,first(zip("second.zip",Samples.archive()),"a.zip","").getString("state"));
    }
    @Test public void unsignedApkHeldEvenWithCorrectFileHash()throws Exception{
        byte[] fake=zip("AndroidManifest.xml",new byte[]{1,2,3});
        JSONObject r=first(fake,"something.zip",Inspector.hex(Inspector.digest().digest(fake)));
        assertEquals(Inspector.HOLD,r.getString("state"));assertTrue(r.getString("reason").contains("서명"));
    }
    @Test public void inertCodeStringsExerciseHeuristicWithoutExecutableCode()throws Exception{
        byte[] prefix=("dex\n"+"getRootInActiveWindow getText Ljava/net/Socket;").getBytes(StandardCharsets.US_ASCII);
        JSONObject r=first(zip("classes.dex",prefix),"bundle.zip","");
        assertEquals(Inspector.HOLD,r.getString("state"));assertTrue(r.getString("reason").contains("접근성"));
        byte[] near="dex\nonAccessibilityEvent getText".getBytes(StandardCharsets.US_ASCII);
        assertFalse(first(near,"a.dex","").getString("reason").contains("접근성"));
    }
    @Test public void lookupAndHttpsPolicy(){
        assertEquals("SpyNote",Inspector.deny("0713a683567125ea6fdff233cfa850b36a0d2c7d7c964510405cbdf669fe2a8b"));
        assertNull(Inspector.deny("f".repeat(64)));
        assertThrows(IOException.class,()->Vault.address("http://example.com/file"));
        assertThrows(IOException.class,()->Vault.address("https://user:secret@example.com/file"));
        assertThrows(IOException.class,()->Vault.address("file:///sdcard/file"));
    }
    @Test public void scanLimitsBoundPartialInput()throws Exception{
        assertThrows(IOException.class,()->Inspector.copy(new ByteArrayInputStream(new byte[65]),null,64));
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        try(ZipOutputStream z=new ZipOutputStream(out)){
            for(int i=0;i<201;i++){z.putNextEntry(new ZipEntry("f"+i));z.closeEntry();}
        }
        assertThrows(IOException.class,()->first(out.toByteArray(),"large.zip",""));
    }
    @Test public void releaseBuildComponentBoundaries()throws Exception{
        Context app=RuntimeEnvironment.getApplication();
        android.content.pm.ServiceInfo info=app.getPackageManager().getServiceInfo(new ComponentName(app,ScanService.class),0);
        assertFalse(info.exported);assertTrue((info.flags&android.content.pm.ServiceInfo.FLAG_ISOLATED_PROCESS)!=0);
        var pkg=app.getPackageManager().getPackageInfo(app.getPackageName(),android.content.pm.PackageManager.GET_PERMISSIONS);
        assertFalse(Arrays.asList(pkg.requestedPermissions).contains("android.permission.REQUEST_INSTALL_PACKAGES"));
    }
    @Test public void failedReceiptDoesNotPublishPartialFile()throws Exception{
        Vault v=Vault.get(RuntimeEnvironment.getApplication());int before=v.records().size();
        assertThrows(IOException.class,()->v.receive(new ByteArrayInputStream(new byte[5]),"partial","local",6));
        assertEquals(before,v.records().size());
    }
}
