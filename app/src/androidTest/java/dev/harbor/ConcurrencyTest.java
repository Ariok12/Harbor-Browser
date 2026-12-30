package dev.harbor;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import java.io.*;
import java.net.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static dev.harbor.Recovery.check;

/** Only an in-process HTTPS fixture. Hold two slots and check that the third waits. */
final class ConcurrencyTest {
 static final String ROOT="https://parallel.invalid/";
 static final class Gate {
  final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
  final byte[] data;
  Gate(int number){data=new byte[]{(byte)number,7,12};}
  HttpURLConnection response(URL url){
   return new StreamTest.Response(url,data){
    public String getContentType(){return "application/octet-stream";}
    public InputStream getInputStream(){
     entered.countDown();
     try{check(release.await(30,TimeUnit.SECONDS),"fixture release timeout");}
     catch(InterruptedException interrupted){throw new AssertionError(interrupted);}
     return super.getInputStream();
    }
   };
  }
 }
 static void saved(Context app,Transfer t,Gate gate)throws Exception{
  long until=SystemClock.elapsedRealtime()+12000;
  while(!"Saved".equals(t.state)&&!t.state.startsWith("Failed")&&SystemClock.elapsedRealtime()<until)
   Thread.sleep(50);
  check("Saved".equals(t.state)&&t.result!=null,"transfer did not finish: "+t.state);
  try(InputStream in=app.getContentResolver().openInputStream(t.result)){
   for(byte b:gate.data)check(in.read()==(b&255),"wrong file contents");
   check(in.read()==-1,"unexpected extra data");
  }
 }
 static void run(Smoke test){
  Bundle result=new Bundle();
  try{
   check(Build.HARDWARE.contains("ranchu")||Build.MODEL.contains("sdk"),"emulator only");
   Context app=test.getTargetContext();
   Gate[] gates={new Gate(0),new Gate(1),new Gate(2)};
   Transfer[] jobs=new Transfer[3];
   URL.setURLStreamHandlerFactory(protocol->!"https".equals(protocol)?null:new URLStreamHandler(){
    protected URLConnection openConnection(URL url)throws IOException{
     for(int i=0;i<gates.length;i++)
      if((ROOT+i+".bin").equals(url.toString()))return gates[i].response(url);
     throw new IOException("Unknown fixture");
    }
   });
   try{
    Transfer.configure(2,2);
    for(int i=0;i<jobs.length;i++)
     jobs[i]=new Transfer(app,ROOT+i+".bin","HarborConcurrency"+i+".bin","Test");
    check(gates[0].entered.await(8,TimeUnit.SECONDS),"first slot");
    check(gates[1].entered.await(8,TimeUnit.SECONDS),"second slot");
    check(!gates[2].entered.await(400,TimeUnit.MILLISECONDS)&&"Queued".equals(jobs[2].state),
      "third download started while both slots occupied");
    check(jobs[0].threads==2&&jobs[1].threads==2,"configured per-download thread count");
    gates[0].release.countDown();
    check(gates[2].entered.await(12,TimeUnit.SECONDS),"third job did not reuse first slot");
    check(jobs[2].threads==2,"queued job thread count");
    check(jobs[1].result==null,"second job must still be blocked");
    gates[1].release.countDown();gates[2].release.countDown();
    for(int i=0;i<jobs.length;i++)saved(app,jobs[i],gates[i]);
   }finally{
    for(Gate gate:gates)gate.release.countDown();
    Transfer.configure(1,0);
    for(Transfer job:jobs)if(job!=null)job.stop(true,true);
    Transfer.cleanup.submit(()->{}).get(10,TimeUnit.SECONDS);
   }
   result.putString("stream","PASS: two active downloads, one queued, slot reuse, two threads per job, three exact files\n");
   test.finish(Activity.RESULT_OK,result);
  }catch(Throwable failure){
   result.putString("stream",android.util.Log.getStackTraceString(failure));
   test.finish(Activity.RESULT_CANCELED,result);
  }
 }
}
