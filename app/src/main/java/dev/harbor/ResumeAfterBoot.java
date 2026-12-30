package dev.harbor;

import android.content.*;
import android.app.job.*;
import android.os.*;
import java.util.*;

/** Only user-enabled queue entries that were actually running before reboot. */
public final class ResumeAfterBoot extends BroadcastReceiver {
 static final int JOB_ID=532;
 static SharedPreferences prefs(Context c){return c.getSharedPreferences("resume_after_boot",0);}
 static boolean enabled(Context c){return prefs(c).getBoolean("enabled",false);}
 static void enable(Context c,boolean on){
  prefs(c).edit().clear().putBoolean("enabled",on).apply();
  if(on)for(Transfer t:Transfer.jobs)if(DownloadService.isActive(t)&&!t.pause)mark(t,true);
 }
 static void mark(Transfer t,boolean on){
  if(t.internal||!enabled(t.app))return;
  String key=t.record.getBaseFile().getName();
  if(!key.endsWith(".job"))return;
  SharedPreferences.Editor editor=prefs(t.app).edit();
  if(on)editor.putBoolean(key,true);else editor.remove(key);
  editor.apply();
 }
 public void onReceive(Context c,Intent intent){
  if(!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())||!enabled(c))return;
  ArrayList<String> ids=new ArrayList<>();
  for(String key:prefs(c).getAll().keySet())if(key.endsWith(".job")&&ids.size()<200)ids.add(key);
  if(ids.isEmpty())return;
  PersistableBundle data=new PersistableBundle();data.putStringArray("jobs",ids.toArray(new String[0]));
  JobInfo request=new JobInfo.Builder(JOB_ID,new ComponentName(c,Schedule.class))
   .setRequiredNetworkType(DownloadPrefs.wifiOnly(c)?JobInfo.NETWORK_TYPE_UNMETERED:JobInfo.NETWORK_TYPE_ANY)
   .setExtras(data).build();
  try{c.getSystemService(JobScheduler.class).schedule(request);}catch(RuntimeException ignored){}
 }
 static boolean eligible(Transfer t,Set<String> ids){
  String key=t.record.getBaseFile().getName();
  boolean resumable=(t.recovered&&t.state.equals("Paused"))||(t.wifiHold&&t.state.equals("Paused · Waiting for Wi-Fi"));
  return ids.contains(key)&&enabled(t.app)&&prefs(t.app).getBoolean(key,false)&&t.scheduleId==0&&
   resumable&&t.result==null&&!t.cancel;
 }
}