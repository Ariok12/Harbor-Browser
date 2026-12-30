package dev.harbor;

import android.app.*;
import android.os.*;
import android.widget.*;
import android.view.*;
import android.content.*;
import java.io.*;
import static dev.harbor.Recovery.check;
import androidx.webkit.*;

final class RedesignTest {
 static EditText search(View view){
  if(view instanceof EditText&&"Search settings".contentEquals(String.valueOf(((EditText)view).getHint())))return (EditText)view;
  if(view instanceof ViewGroup){
   ViewGroup g=(ViewGroup)view;
   for(int i=0;i<g.getChildCount();i++){EditText e=search(g.getChildAt(i));if(e!=null)return e;}
  }
  return null;
 }
 static boolean visible(View v,String q){
  if(v.getVisibility()!=View.VISIBLE)return false;
  if(v instanceof TextView&&((TextView)v).getText().toString().contains(q))return true;
  if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++)if(visible(g.getChildAt(i),q))return true;}
  return false;
 }
 static void run(Smoke s){
  Bundle out=new Bundle();
  try{
   check(Build.MODEL.contains("sdk")||Build.HARDWARE.contains("ranchu"),"Emulator only");
   Main a=(Main)s.startActivitySync(new Intent(s.getTargetContext(),Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
   s.a=a;int jobs=Transfer.jobs.size();
   s.ui(()->{
    Main.Tab first=a.current;int mode=a.mode,accent=a.accent;
    a.show(2);EditText box=search(a.screens[2]);check(box!=null,"Settings search");
    box.setText("DNS");check(visible(a.screens[2],"Custom DNS"),"DNS match");
    box.setText("Wi-Fi");check(visible(a.screens[2],"Wi-Fi"),"wifi match");box.setText("");
    a.applyPalette(2,1);a.applyPalette(1,2);a.applyPalette(mode,accent);
    check(a.current==first&&jobs==Transfer.jobs.size(),"preserve tabs and jobs");a.show(0);
    if(PrivateTabs.supported()){
     String normal=WebViewCompat.getProfile(first.web).getName();
     a.addPrivate();check(a.current.incognito,"create private");
     String id=WebViewCompat.getProfile(a.current.web).getName();
     check(!normal.equals(id),"separate profiles");
     a.current.home=false;a.home();
     check(a.current.incognito&&id.equals(WebViewCompat.getProfile(a.current.web).getName()),"private home");
     a.close(a.current);a.addPrivate();
     check(!id.equals(WebViewCompat.getProfile(a.current.web).getName()),"fresh private session");
     a.close(a.current);out.putString("profile","separate profiles verified");
    }else{a.addPrivate();check(first==a.current,"fail closed");out.putString("profile","unsupported, failed closed");}
    Transfer t=new Transfer(a,"https://example.invalid/test","test","UA",new File(a.getCacheDir(),"schedule-check"));
    t.pause=true;t.state="Paused · Waiting for Wi-Fi";
    check(Schedule.plan(t,System.currentTimeMillis()+3600000),"schedule");
    check(t.scheduleId>0,"id");Schedule.clear(t);check(t.scheduleId==0,"cancel");t.record.delete();
    a.acceptShare(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,"Title https://youtu.be/TEST-a_Bc12"));
    check(a.screen==1&&jobs==Transfer.jobs.size(),"share review");
   });
   PlayerQualityTest.find(s.getUiAutomation(),"YouTube link");
   out.putString("result","PASS search, themes, schedule, sharing, "+out.getString("profile"));s.finish(-1,out);
  }catch(Throwable e){out.putString("result",android.util.Log.getStackTraceString(e));s.finish(0,out);}
 }
}