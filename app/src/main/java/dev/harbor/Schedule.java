package dev.harbor;
import android.app.*;
import android.app.job.*;
import android.content.*;
import android.os.*;
import java.util.*;
import java.io.IOException;

public final class Schedule extends JobService {
 static String label(long at){return "Paused · Scheduled "+java.text.DateFormat.getDateTimeInstance(3,3).format(new Date(at));}
 static void choose(Main a,Transfer t){
  Calendar when=Calendar.getInstance();when.add(Calendar.MINUTE,15);
  new TimePickerDialog(a,(v,h,m)->{
   Calendar date=Calendar.getInstance();date.set(Calendar.HOUR_OF_DAY,h);date.set(Calendar.MINUTE,m);
   date.set(Calendar.SECOND,0);date.set(Calendar.MILLISECOND,0);
   if(date.getTimeInMillis()<=System.currentTimeMillis())date.add(Calendar.DATE,1);
   long at=date.getTimeInMillis();
   new AlertDialog.Builder(a).setTitle("Schedule download")
    .setMessage("Start after "+java.text.DateFormat.getDateTimeInstance(2,3).format(date.getTime())+" when online. Android may delay the start. Temporary links can expire.")
    .setPositiveButton("Schedule",(d,i)->{a.note(plan(t,at)?"Scheduled":"Pause the download first or try again");a.refresh();})
    .setNegativeButton("Cancel",null).show();
  },when.get(Calendar.HOUR_OF_DAY),when.get(Calendar.MINUTE),android.text.format.DateFormat.is24HourFormat(a)).show();
 }
 static boolean plan(Transfer t,long at){
  synchronized(t){
   if(t.cancel||t.result!=null||!(t.state.startsWith("Paused")||t.state.startsWith("Failed")))return false;
   int id=1000+new Random().nextInt(1000000000);
   JobScheduler scheduler=t.app.getSystemService(JobScheduler.class);
   try{
    if(scheduler.getPendingJob(id)!=null)return false;
    PersistableBundle args=new PersistableBundle();
    args.putString("record",t.record.getBaseFile().getName());
    JobInfo job=new JobInfo.Builder(id,new ComponentName(t.app,Schedule.class)).setExtras(args)
     .setPersisted(true).setMinimumLatency(Math.max(1000,at-System.currentTimeMillis()))
     .setRequiredNetworkType(DownloadPrefs.wifiOnly(t.app)?JobInfo.NETWORK_TYPE_UNMETERED:JobInfo.NETWORK_TYPE_ANY).build();
    if(scheduler.schedule(job)!=JobScheduler.RESULT_SUCCESS)return false;
    int old=t.scheduleId;long oldTime=t.scheduledAt;
    t.scheduleId=id;t.scheduledAt=at;
    try{t.persist(null);}catch(IOException ex){t.scheduleId=old;t.scheduledAt=oldTime;scheduler.cancel(id);return false;}
    if(old>0)scheduler.cancel(old);
    ResumeAfterBoot.mark(t,false);t.pause=true;t.state=label(at);return true;
   }catch(RuntimeException e){return false;}
  }
 }
 static void clear(Transfer t){
  synchronized(t){
   int id=t.scheduleId;t.scheduleId=0;t.scheduledAt=0;
   if(id>0)t.app.getSystemService(JobScheduler.class).cancel(id);
   if(t.state.startsWith("Paused"))t.state="Paused";
   if(!t.cancel)try{t.persist(null);}catch(IOException ignored){}
  }
 }
 final Handler handler=new Handler(Looper.getMainLooper());
 final Set<Transfer> booted=new HashSet<>();
 boolean startRecovered(JobParameters p){
  String[] ids=p.getExtras().getStringArray("jobs");
  if(ids==null||!ResumeAfterBoot.enabled(this))return false;
  if(DownloadPrefs.isMeteredBlocked(this)){handler.post(()->jobFinished(p,true));return true;}
  Set<String> keys=new HashSet<>(Arrays.asList(ids));
  for(Transfer t:Transfer.jobs)if(ResumeAfterBoot.eligible(t,keys)){booted.add(t);t.start();}
  if(booted.isEmpty())return false;
  final boolean[] wifiPaused={false};
  handler.postDelayed(new Runnable(){public void run(){
   if(booted.isEmpty())return;
   if(DownloadPrefs.isMeteredBlocked(Schedule.this)){
    for(Transfer t:booted){t.waitForWifi();if(t.wifiHold)wifiPaused[0]=true;}
   }
   booted.removeIf(t->{
    if(DownloadService.isActive(t))return false;
    if(t.wifiHold)wifiPaused[0]=true;
    return true;
   });
   if(booted.isEmpty()){jobFinished(p,wifiPaused[0]);return;}
   handler.postDelayed(this,1000);
  }},1000);
  return true;
 }
 final Map<Integer,Transfer> running=new HashMap<>();
 public boolean onStartJob(JobParameters p){
  Doh.load(getApplicationContext());
  SharedPreferences prefs=getSharedPreferences("Main",0);
  Transfer.configure(prefs.getInt("simultaneous",1),prefs.getInt("threads",0));
  Transfer.restore(getApplicationContext(),android.webkit.WebSettings.getDefaultUserAgent(this));
  if(p.getJobId()==ResumeAfterBoot.JOB_ID)return startRecovered(p);
  for(Transfer t:Transfer.jobs)if(t.scheduleId==p.getJobId()&&t.record.getBaseFile().getName().equals(p.getExtras().getString("record"))){
   if(DownloadPrefs.isMeteredBlocked(this)){handler.post(()->jobFinished(p,true));return true;}
   t.scheduleId=0;t.scheduledAt=0;
   try{t.persist(null);}catch(IOException e){t.state="Paused";return false;}
   running.put(p.getJobId(),t);t.start();
   handler.postDelayed(new Runnable(){public void run(){
    if(running.get(p.getJobId())!=t)return;
    if(t.result!=null||t.cancel||t.state.startsWith("Failed")||t.state.startsWith("Paused")){
     running.remove(p.getJobId());jobFinished(p,false);
    }else{
     if(DownloadPrefs.isMeteredBlocked(t.app))t.waitForWifi();
     handler.postDelayed(this,1000);
    }
   }},1000);
   return true;
  }
  return false;
 }
 public boolean onStopJob(JobParameters p){
  if(p.getJobId()==ResumeAfterBoot.JOB_ID){
   for(Transfer job:booted)if(DownloadService.isActive(job))job.stopKeepBootMark();
   booted.clear();return false;
  }
  Transfer t=running.remove(p.getJobId());
  if(t!=null&&DownloadService.isActive(t))t.stopKeepBootMark();
  return false;
 }
}