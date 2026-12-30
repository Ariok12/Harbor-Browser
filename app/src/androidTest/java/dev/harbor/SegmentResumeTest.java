package dev.harbor;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static dev.harbor.Recovery.check;

/** Emulator-only tests. HTTPS never leaves this instrumentation process. */
final class SegmentResumeTest {
 static final class Fixture extends URLStreamHandler {
  final byte[][] pieces=new byte[12][];
  final byte[] init;
  final String manifest;
  final CountDownLatch waiting=new CountDownLatch(6),release=new CountDownLatch(1);
  final AtomicIntegerArray requests=new AtomicIntegerArray(12);
  volatile boolean changed;
  Fixture(Smoke test)throws IOException{
   init=StreamTest.asset(test,"fixture-init.mp4");
   StringBuilder s=new StringBuilder("#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-TARGETDURATION:6\n"+
     "#EXT-X-MEDIA-SEQUENCE:0\n#EXT-X-MAP:URI=\"init.mp4\"\n");
   for(int i=0;i<pieces.length;i++){
    pieces[i]=StreamTest.asset(test,"fixture-"+i+".m4s");
    s.append("#EXTINF:6.0,\n").append(i).append(".m4s\n");
   }
   manifest=s.append("#EXT-X-ENDLIST\n").toString();
  }
  protected URLConnection openConnection(URL url)throws IOException{
   String path=url.getPath();
   if(!"resume.invalid".equals(url.getHost()))throw new IOException("Fixture only");
   if("/video.m3u8".equals(path)){
    String playlist=changed?manifest.replace("MEDIA-SEQUENCE:0","MEDIA-SEQUENCE:12"):manifest;
    return new StreamTest.Response(url,playlist.getBytes(StandardCharsets.UTF_8));
   }
   if("/init.mp4".equals(path))return new StreamTest.Response(url,init);
   if(!path.matches("/(1[01]|[0-9])\\.m4s"))throw new IOException("Unknown fixture");
   int index=Integer.parseInt(path.substring(1,path.indexOf('.')));
   requests.incrementAndGet(index);
   // Once all six workers block here, the first six pieces have been committed.
   if(index>=6&&release.getCount()>0){
    waiting.countDown();
    try{
     if(!release.await(20,TimeUnit.SECONDS))throw new IOException("Fixture timed out");
    }catch(InterruptedException ie){throw new InterruptedIOException();}
   }
   return new StreamTest.Response(url,pieces[index]);
  }
 }
 static void drain()throws Exception{
  Transfer.worker.submit(()->{}).get(30,TimeUnit.SECONDS);
 }
 static String exercise(Context app,Fixture fixture,int scenario)throws Exception{
  Transfer job=new Transfer(app,"https://resume.invalid/video.m3u8","ResumeTest"+scenario+".mp4","Test","hls",72000L);
  try{
   check(fixture.waiting.await(15,TimeUnit.SECONDS),"Missing second wave: "+job.state);
   job.stop(false);
  }finally{fixture.release.countDown();}
  drain();
  check("Paused".equals(job.state)&&job.result==null,"Pause failed: "+job.state);
  long bytes=0;
  for(int i=0;i<6;i++)bytes+=fixture.pieces[i].length;
  check(job.segmentCount==6&&job.done==bytes,"Paused progress: "+job.segmentCount+" / "+job.done);
  if(scenario==1){
   File[] files=job.segmentDir().listFiles((dir,name)->name.contains("_2_"));
   check(files!=null&&files.length==1,"Missing saved segment");
   try(RandomAccessFile f=new RandomAccessFile(files[0],"rw")){
    int first=f.read();f.seek(0);f.write(first^1);
   }
  }
  if(scenario==2)fixture.changed=true;
  if(scenario!=0){
   File old=job.part;
   Transfer.jobs.clear();Transfer.loaded=false;Transfer.restore(app,"Test");
   job=null;
   for(Transfer restored:Transfer.jobs)if(old.equals(restored.part))job=restored;
   check(job!=null&&job.recovered&&job.segmentCount==6&&job.done==bytes,"Restore failed");
  }
  for(int i=0;i<12;i++)fixture.requests.set(i,0);
  job.start();drain();
  check(job.result!=null&&"Saved".equals(job.state),"Resume failed: "+job.state);
  for(int i=0;i<12;i++){
   int expected=i>=6||scenario==2||(scenario==1&&i==2)?1:0;
   check(fixture.requests.get(i)==expected,"Scenario "+scenario+", segment "+i+" requests "+fixture.requests.get(i));
  }
  check(!job.segmentDir().exists(),"Published cache left behind");
  String details=StreamTest.verify(app,job,72,10);
  job.stop(true,true);
  return details;
 }
 static void run(Smoke test){
  Bundle result=new Bundle();
  String report="";
  try{
   check(Build.HARDWARE.contains("ranchu")||Build.MODEL.contains("sdk"),"emulator only");
   Context app=test.getTargetContext();
   Transfer.restore(app,"Test");
   AtomicReference<Fixture> current=new AtomicReference<>();
   // URL caches its handler per protocol, so resolve the active fixture on every request.
   URL.setURLStreamHandlerFactory(protocol->!"https".equals(protocol)?null:new URLStreamHandler(){
    protected URLConnection openConnection(URL url)throws IOException{return current.get().openConnection(url);}
   });
   String[] labels={"resume fetched only 6 missing pieces","restore refetched only 1 damaged + 6 missing pieces",
     "changed playlist invalidated old pieces"};
   for(int i=0;i<labels.length;i++){
    Fixture f=new Fixture(test);current.set(f);
    String details=exercise(app,f,i);
    report+="PASS: "+labels[i]+", 72s MP4, "+details+"\n";
   }
   result.putString("stream",report);
   test.finish(Activity.RESULT_OK,result);
  }catch(Throwable failure){
   result.putString("stream",report+android.util.Log.getStackTraceString(failure));
   test.finish(Activity.RESULT_CANCELED,result);
  }
 }
}
