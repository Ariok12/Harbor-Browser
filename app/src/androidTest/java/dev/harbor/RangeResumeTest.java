package dev.harbor;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import static dev.harbor.Recovery.check;

/** No network traffic. Pause while four workers have distinct offsets, then reload the job. */
final class RangeResumeTest {
 static final int SIZE=5*1024*1024,CHUNK=SIZE/4;
 static final String URL_BASE="https://range.invalid/";
 final CountDownLatch reached=new CountDownLatch(4),release=new CountDownLatch(1);
 final byte[] data=new byte[SIZE];
 final List<String> requests=Collections.synchronizedList(new ArrayList<>());
 final AtomicLong received=new AtomicLong();
 final boolean completeFirst;
 boolean restarting;
 String tag="\"original\"";

 RangeResumeTest(boolean completeFirst){
  this.completeFirst=completeFirst;
  new Random(100).nextBytes(data);
 }
 int prefix(int i){return completeFirst&&i==0?CHUNK:(i+1)*65536;}

 final class Response extends HttpURLConnection {
  int start,end;
  Response(URL url){super(url);}
  public void connect(){}
  public void disconnect(){}
  public boolean usingProxy(){return false;}
  public String getContentType(){return "application/octet-stream";}
  public int getResponseCode(){
   String range=getRequestProperty("Range");
   if(range==null){start=0;end=SIZE-1;return 200;}
   check(tag.equals(getRequestProperty("If-Range")),"wrong validator");
   String[] positions=range.substring(6).split("-");
   start=Integer.parseInt(positions[0]);end=Integer.parseInt(positions[1]);
   requests.add(range);
   return 206;
  }
  public String getHeaderField(String name){
   if("ETag".equalsIgnoreCase(name))return tag;
   if("Accept-Ranges".equalsIgnoreCase(name))return "bytes";
   if("Content-Range".equalsIgnoreCase(name))return "bytes "+start+"-"+end+"/"+SIZE;
   return null;
  }
  public long getContentLengthLong(){return end-start+1;}
  public InputStream getInputStream()throws IOException{
   if(getRequestProperty("Range")==null)throw new IOException("Unexpected full download");
   return new ByteArrayInputStream(data,start,end-start+1){
    public synchronized int read(byte[] out,int off,int len){
     if(!restarting){
      int limit=start+prefix(start/CHUNK);
      if(pos>=limit){
       reached.countDown();
       try{check(release.await(12,TimeUnit.SECONDS),"pause timeout");}
       catch(InterruptedException e){throw new AssertionError(e);}
       return -1;
      }
      len=Math.min(len,limit-pos);
     }
     int n=super.read(out,off,len);
     if(n>0)received.addAndGet(n);
     if(!restarting&&pos==count)reached.countDown();
     return n;
    }
   };
  }
 }
 static void settle()throws Exception{Transfer.worker.submit(()->{}).get(25,TimeUnit.SECONDS);}
 void exercise(Context app,String path,boolean changed)throws Exception{
  String url=URL_BASE+path;
  Transfer t=new Transfer(app,url,"HarborRangeTest.bin","Test");
  try{
   check(reached.await(12,TimeUnit.SECONDS),"workers failed to reach pause: "+t.state);
   t.stop(false);
  }finally{release.countDown();}
  settle();
  long retained=0;
  for(int i=0;i<4;i++)retained+=prefix(i);
  check("Paused".equals(t.state)&&t.done==retained&&t.result==null,"incorrect paused progress "+t.done);
  check(received.get()==retained,"unexpected data before pause");
  File record=t.record.getBaseFile();
  Transfer.jobs.clear();Transfer.loaded=false;
  Transfer.restore(app,"Test");
  Transfer restored=null;
  for(Transfer job:Transfer.jobs)if(record.equals(job.record.getBaseFile()))restored=job;
  check(restored!=null&&restored.recovered&&restored.done==retained,"checkpoint lost on restore");
  if(changed){tag="\"replacement\"";new Random(101).nextBytes(data);}
  restarting=true;requests.clear();received.set(0);
  if(completeFirst)Transfer.configure(1,1);
  try{restored.start();settle();}finally{Transfer.configure(1,0);}
  check(restored.result!=null&&"Saved".equals(restored.state),"resume failed: "+restored.state);
  List<String> expected=new ArrayList<>();
  for(int i=0;i<4;i++){
   int begin=i*CHUNK+(changed?0:prefix(i)),end=(i+1)*CHUNK-1;
   if(begin<=end)expected.add("bytes="+begin+"-"+end);
  }
  Collections.sort(requests);Collections.sort(expected);
  check(requests.equals(expected),"incorrect resumed ranges "+requests);
  check(received.get()==SIZE-(changed?0:retained),"duplicate or missing bytes");
  try(InputStream in=app.getContentResolver().openInputStream(restored.result)){
   byte[] b=new byte[65536];int n,index=0;
   while((n=in.read(b))!=-1){
    for(int i=0;i<n;i++)if(b[i]!=data[index++])throw new AssertionError("wrong byte at "+(index-1));
   }
   check(index==SIZE,"truncated publication");
  }
  restored.stop(true,true);
  Transfer.cleanup.submit(()->{}).get(10,TimeUnit.SECONDS);
 }
 public static void run(Smoke test){
  Bundle result=new Bundle();
  try{
   check(Build.HARDWARE.contains("ranchu")||Build.MODEL.contains("sdk"),"emulator only");
   Context app=test.getTargetContext();
   Transfer.restore(app,"Test");
   Map<String,RangeResumeTest> cases=new HashMap<>();
   URL.setURLStreamHandlerFactory(protocol->!"https".equals(protocol)?null:new URLStreamHandler(){
    protected URLConnection openConnection(URL url)throws IOException{
     RangeResumeTest scenario=cases.get(url.getPath());
     if(!"range.invalid".equals(url.getHost())||scenario==null)throw new IOException("Unknown fixture");
     return scenario.new Response(url);
    }
   });
   for(String path:new String[]{"paused.bin","complete-first.bin","changed.bin"}){
    RangeResumeTest scenario=new RangeResumeTest(path.equals("complete-first.bin"));
    cases.put("/"+path,scenario);
    scenario.exercise(app,path,path.equals("changed.bin"));
    cases.clear();
    result.putString("stream",result.getString("stream","")+"PASS: "+path+" restored offsets, exact ranges, 5 MiB byte identity\n");
   }
   test.finish(Activity.RESULT_OK,result);
  }catch(Throwable failure){
   result.putString("stream",result.getString("stream","")+android.util.Log.getStackTraceString(failure));
   test.finish(Activity.RESULT_CANCELED,result);
  }
 }
}
