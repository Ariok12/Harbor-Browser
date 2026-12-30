package dev.harbor;
import android.app.job.*;
import android.content.*;
import android.util.AtomicFile;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

public class Updates extends JobService {
 static final ExecutorService io=Executors.newSingleThreadExecutor();
 static final long DAY=86400000L;
 static volatile boolean busy;
 static volatile boolean scheduled;
 static boolean initialized;
 static final ExecutorService schedulerThread=Executors.newSingleThreadExecutor();
 static volatile boolean scheduling;
 static volatile String progress="";
 static volatile String outcome="";
 static boolean automatic(Context c){return prefs(c).getBoolean("daily",true);}
 static void setAutomatic(Context c,boolean enabled){
  prefs(c).edit().putBoolean("daily",enabled).apply();
  configure(c);
 }
 static void configure(Context c){
  scheduling=true;
  schedulerThread.execute(()->{
   scheduled=scheduleDaily(c);
   scheduling=false;
  });
 }
 static synchronized boolean refresh(Context c,boolean manual){
  if(busy||(!manual&&!automatic(c)))return false;
  busy=true;
  progress="Connecting to HaGeZi…";
  io.execute(()->update(c));
  return true;
 }
 static SharedPreferences prefs(Context c){return c.getSharedPreferences("filters",0);}
 static AtomicFile file(Context c,boolean pro){return new AtomicFile(new File(c.getFilesDir(),pro?"pro.txt":"light.txt"));}
 static void init(Context c){
  if(initialized)return;
  initialized=true;
  configure(c);
  io.execute(()->{
   try(InputStream in=file(c,false).openRead()){Feed.active=Feed.parse(in);}catch(Exception ignored){}
   try(InputStream in=file(c,true).openRead()){Feed.pro=Feed.parse(in);}catch(Exception ignored){}
   if(Feed.active.isEmpty()||Feed.pro.isEmpty()||System.currentTimeMillis()-prefs(c).getLong("success",0)>=DAY)refresh(c,false);
  });
 }
 // Scheduling is optional. A rejected job must not prevent cached or manual updates.
 static boolean scheduleDaily(Context c){
  try{
   JobScheduler scheduler=c.getSystemService(JobScheduler.class);
   if(scheduler==null)return false;
   if(!automatic(c)){
    scheduler.cancel(42);
    return false;
   }
   if(scheduler.getPendingJob(42)!=null)return true;
   JobInfo job=new JobInfo.Builder(42,new ComponentName(c,Updates.class))
    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(DAY).setPersisted(true).build();
   return scheduler.schedule(job)==JobScheduler.RESULT_SUCCESS;
  }catch(RuntimeException ex){
   android.util.Log.w("Harbor","Daily filter scheduling unavailable",ex);
   return false;
  }
 }
 private static void update(Context c){
  try{
   String light=fetch(c,false);
   String pro=fetch(c,true);
   if(light==null&&pro==null){
    prefs(c).edit().putLong("success",System.currentTimeMillis()).remove("error").remove("failed").apply();
    outcome="Filters are up to date.";
   }else{
    outcome=(light!=null?"Light: "+light:"Pro mini: "+pro)+" Previous rules kept for failed lists.";
    prefs(c).edit().putString("error",outcome).apply();
   }
  }finally{busy=false;}
 }
 private static String fetch(Context c,boolean pro){
  String name=pro?"Pro mini":"Light";
  progress="Connecting to "+name+"…";
  String failure="Connection failed. Check your network and retry.";
  HttpURLConnection h=null;
  try{
   Doh.load(c);
   h=Doh.open(new URL("https://raw.githubusercontent.com/hagezi/dns-blocklists/main/wildcard/"+(pro?"pro.mini":"light")+"-onlydomains.txt"));
   h.setInstanceFollowRedirects(false);h.setConnectTimeout(12000);h.setReadTimeout(18000);
   int code=h.getResponseCode();
   if(code!=200){
    failure="Server returned HTTP "+code+". Try again later.";
    throw new IOException();
   }
   progress="Downloading "+name+"…";
   ByteArrayOutputStream data=new ByteArrayOutputStream();
   try(InputStream in=h.getInputStream()){
    byte[] b=new byte[16384];int n;
    while((n=in.read(b))!=-1){
     if(data.size()+n>8000000){failure="Filter file is too large.";throw new IOException();}
     data.write(b,0,n);
    }
   }
   progress="Checking "+name+"…";
   failure="Incomplete or invalid filter list. Try again later.";
   Set<String> next=Feed.parse(new ByteArrayInputStream(data.toByteArray()));
   failure="Cannot save filters. Check free storage.";
   AtomicFile f=file(c,pro);
   FileOutputStream out=f.startWrite();
   try{data.writeTo(out);f.finishWrite(out);}
   catch(Exception e){f.failWrite(out);throw e;}
   if(pro)Feed.pro=next;else Feed.active=next;
   return null;
  }catch(Exception e){
   return failure;
  }finally{if(h!=null)h.disconnect();}
 }
 public boolean onStartJob(JobParameters p){
  if(!refresh(getApplicationContext(),false))return false;
  io.execute(()->jobFinished(p,false));
  return true;
 }
 public boolean onStopJob(JobParameters p){return false;}
}
