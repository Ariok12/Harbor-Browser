package dev.harbor;
import android.os.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import static dev.harbor.Recovery.check;

final class QueueTest {
 static void run(Smoke s){
  Bundle result=new Bundle();
  CountDownLatch gate=new CountDownLatch(1);
  List<String> requests=new CopyOnWriteArrayList<>();
  List<Transfer> queue=new ArrayList<>();
  try{
   check(Build.HARDWARE.contains("ranchu")||Build.MODEL.contains("sdk"),"emulator only");
   URL.setURLStreamHandlerFactory(protocol->!"https".equals(protocol)?null:new URLStreamHandler(){
    protected URLConnection openConnection(URL url)throws IOException{
     String path=url.getPath();
     if(!url.getHost().equals("fixture.invalid"))throw new IOException();
     requests.add(path);
     int status=path.equals("/denied")?403:path.equals("/first")&&Collections.frequency(requests,path)==1?503:200;
     return new StreamTest.Response(url,new byte[]{3,2,1}){
      public int getResponseCode(){return status;}
      public String getContentType(){return "application/octet-stream";}
     };
    }
   });
   Transfer.configure(1,1);
   Transfer.worker.submit(()->{gate.await(10,TimeUnit.SECONDS);return null;});
   for(String name:new String[]{"second","first","denied"}){
    Transfer t=new Transfer(s.getTargetContext(),"https://fixture.invalid/"+name,name,"Harbor",new File(s.getTargetContext().getCacheDir(),"fixture-"+name));
    t.internal=true;t.state="Paused · Waiting for Wi-Fi";t.pause=true;
    queue.add(t);Transfer.jobs.add(t);t.start();
   }
   check(Transfer.moveBefore(queue.get(1),queue.get(0)),"reorder");
   gate.countDown();Transfer.worker.submit(()->{}).get(16,TimeUnit.SECONDS);
   check(requests.equals(Arrays.asList("/first","/first","/second","/denied")),"order and retry "+requests);
   check(queue.get(1).retryCount==1&&queue.get(1).state.equals("Ready")&&queue.get(2).state.startsWith("Failed"),"recovery");
   result.putString("result","PASS queued reorder, Wi-Fi resume, 503 recovery, no retry on 403");
   s.finish(-1,result);
  }catch(Throwable error){result.putString("result",android.util.Log.getStackTraceString(error));s.finish(0,result);}
  finally{gate.countDown();for(Transfer t:queue){Transfer.jobs.remove(t);t.record.delete();t.part.delete();}}
 }
}