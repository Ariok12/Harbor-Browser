package dev.harbor;

import android.app.*;
import android.os.*;
import android.net.Uri;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

/** A deterministic HTTPS stand-in in the test process only. No network or real links. */
public class Recovery extends Instrumentation {
 static final int SIZE=1048576;
 static final byte[] data=new byte[SIZE];
 static final String LINK="https://test.invalid/recovery.txt",TAG="\"fixture\"";
 static final CountDownLatch reached=new CountDownLatch(1);
 String phase;
 static volatile boolean ranged;
 static void check(boolean b,String name){if(!b)throw new AssertionError(name);}
 public void onCreate(Bundle args){super.onCreate(args);phase=args==null?null:args.getString("phase");start();}
 static class Fixture extends HttpURLConnection {
  int offset;
  Fixture(URL u){super(u);}
  public void connect(){}
  public void disconnect(){}
  public boolean usingProxy(){return false;}
  public int getResponseCode(){
   if(getRequestProperty("Range")!=null){
    check("bytes=524288-".equals(getRequestProperty("Range")),"offset");
    check(TAG.equals(getRequestProperty("If-Range")),"validator");
    offset=524288;ranged=true;return 206;
   }
   return 200;
  }
  public long getContentLengthLong(){return SIZE-offset;}
  public String getHeaderField(String key){
   if("ETag".equalsIgnoreCase(key))return TAG;
   if("Content-Range".equalsIgnoreCase(key))return "bytes 524288-1048575/1048576";
   return null;
  }
  public InputStream getInputStream(){
   return new ByteArrayInputStream(data,offset,SIZE-offset){
    public synchronized int read(byte[] b,int start,int len){
     if(offset==0&&pos>=655360){
      reached.countDown();SystemClock.sleep(60000);
     }
     return super.read(b,start,len);
    }
   };
  }
 }
 public void onStart(){
  Bundle r=new Bundle();
  try{
   check(Build.FINGERPRINT.contains("generic")||Build.MODEL.contains("sdk")||Build.HARDWARE.contains("ranchu"),"emulator only");
   new Random(39).nextBytes(data);
   URL.setURLStreamHandlerFactory(protocol->!"https".equals(protocol)?null:new URLStreamHandler(){
    public URLConnection openConnection(URL url)throws IOException{
     if(!"test.invalid".equals(url.getHost()))throw new IOException();
     return new Fixture(url);
    }
   });
   Transfer.restore(getTargetContext(),"Test");
   if(phase.equals("seed")){
    check(Transfer.jobs.isEmpty(),"Need an empty queue on a disposable emulator");
    Transfer first=new Transfer(getTargetContext(),LINK,"recovery.txt","Test","file",0,null,"https://test.invalid/watch");
    new Transfer(getTargetContext(),"https://test.invalid/waiting.txt","waiting.txt","Test");
    check(reached.await(8,TimeUnit.SECONDS),"missing checkpoint");
    check(first.checkpoint==524288&&first.part.length()>first.checkpoint,"uncommitted tail");
    // End this instrumentation process while the first stream is still open.
    r.putString("stream","PASS: stream paused at 655360 bytes, checkpoint 524288, second job queued\n");
   }else if(phase.equals("resume")){
    check(Transfer.jobs.size()==2,"restored queue");
    Transfer t=null;
    for(Transfer job:Transfer.jobs){
     check(job.recovered&&job.state.equals("Paused"),"restored paused");
     if(job.name.equals("recovery.txt"))t=job;
     else if(job.name.equals("waiting.txt"))check(job.pageUrl.isEmpty(),"legacy pageUrl");
    }
    check(t!=null&&t.done==524288,"restored offset");
    check("https://test.invalid/watch".equals(t.pageUrl),"restored pageUrl");
    t.start();
    for(int i=0;i<100&&!"Saved".equals(t.state);i++)Thread.sleep(100);
    check(ranged&&"Saved".equals(t.state),"resume failed "+t.state);
    try(InputStream in=getTargetContext().getContentResolver().openInputStream(t.result)){
     byte[] b=new byte[8192];int n,count=0;
     while((n=in.read(b))!=-1)for(int i=0;i<n;i++)check(b[i]==data[count++],"wrong bytes");
     check(count==SIZE,"wrong length");
    }
    check(!Transfer.validRange(100,200,100,"bytes 100-199/200",TAG,"changed",LINK,LINK),"wrong tag");
    check(!Transfer.validRange(100,200,100,"bytes 100-198/200",TAG,TAG,LINK,LINK),"wrong extent");
    check(!Transfer.validRange(100,200,100,"bytes 100-199/200",TAG,TAG,LINK,LINK+"2"),"wrong URL");
    r.putString("stream","PASS: recovered two paused jobs, trimmed tail, sent If-Range, checked all 1048576 bytes and rejected bad ranges\n");
   }else{
    check(phase.equals("cleanup")&&Transfer.jobs.size()==2,"saved history");
    for(Transfer job:Transfer.jobs)check(job.name.equals("waiting.txt")||job.name.equals("recovery.txt"),"not test records");
    Transfer saved=null;
    for(Transfer job:Transfer.jobs)if(job.result!=null)saved=job;
    check(saved!=null&&saved.url.isEmpty(),"saved URL retained");
    check("https://test.invalid/watch".equals(saved.pageUrl),"saved pageUrl missing");
    Uri uri=saved.result;
    for(Transfer t:new ArrayList<>(Transfer.jobs))t.stop(true);
    Transfer.worker.submit(()->{}).get();
    try(InputStream in=getTargetContext().getContentResolver().openInputStream(uri)){check(in.read()>=0,"removed saved file");}
    check(Transfer.directory(getTargetContext()).list().length==0,"queue not empty");
    r.putString("stream","PASS: saved history restored without source URL, page URL preserved, removal preserved exported file\n");
   }
   finish(Activity.RESULT_OK,r);
  }catch(Throwable t){
   r.putString("stream",android.util.Log.getStackTraceString(t));
   finish(Activity.RESULT_CANCELED,r);
  }
 }
}
