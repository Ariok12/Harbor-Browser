package dev.harbor;

import android.app.Activity;
import android.app.UiAutomation;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayList;
import static dev.harbor.Recovery.check;
import static dev.harbor.PlayerQualityTest.find;

/** Emulator only. Exercise the paste dialog without touching the clipboard or a real URL. */
final class PasteTest {
 private static AccessibilityNodeInfo field(AccessibilityNodeInfo n){
  if(n==null||!"dev.harbor".equals(String.valueOf(n.getPackageName())))return null;
  if(n.isEditable()&&"Paste a YouTube link".equals(String.valueOf(n.getHintText())))return n;
  for(int i=0;i<n.getChildCount();i++){
   AccessibilityNodeInfo child=field(n.getChild(i));
   if(child!=null)return child;
  }
  return null;
 }
 private static AccessibilityNodeInfo awaitField(UiAutomation ui,boolean error)throws Exception{
  for(int i=0;i<45;i++){
   AccessibilityNodeInfo n=field(ui.getRootInActiveWindow());
   if(n!=null&&(!error||n.isContentInvalid()||n.getError()!=null))return n;
   Thread.sleep(125);
  }
  throw new AssertionError(error?"Invalid video link was not rejected":"Missing YouTube link field");
 }
 static void run(Smoke test){
  Bundle result=new Bundle();
  try{
   check(Build.HARDWARE.contains("ranchu")||Build.MODEL.contains("sdk"),"emulator only");
   Main a=(Main)test.startActivitySync(new Intent(test.getTargetContext(),Main.class)
     .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
   test.a=a;
   ArrayList<Main.Tab> tabs=new ArrayList<>();
   ArrayList<Transfer> jobs=new ArrayList<>();
   Main.Tab[] active=new Main.Tab[1];
   test.ui(()->{
    tabs.addAll(a.tabs);jobs.addAll(Transfer.jobs);active[0]=a.current;
    check(a.current.home,"Expected fresh Harbor tab");
    a.current.web.getSettings().setBlockNetworkLoads(true);
    a.destinations[1].performClick();
    check(a.screen==1,"Downloads navigation");
   });
   UiAutomation ui=test.getUiAutomation();
   check(find(ui,"Add download").performAction(AccessibilityNodeInfo.ACTION_CLICK),"Open add sheet");
   AccessibilityNodeInfo source=find(ui,"YouTube link");
   while(source!=null&&!source.isClickable())source=source.getParent();
   check(source!=null&&source.performAction(AccessibilityNodeInfo.ACTION_CLICK),"Open link dialog");
   AccessibilityNodeInfo input=awaitField(ui,false);
   String fake="https://youtube.com.example.invalid/watch?v=TEST-a_Bc12";
   Bundle text=new Bundle();
   text.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,fake);
   check(input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,text),"Set video link");
   check(find(ui,"Download").performAction(AccessibilityNodeInfo.ACTION_CLICK),"Submit link");
   check(fake.equals(String.valueOf(awaitField(ui,true).getText())),"Rejected input should remain editable");
   check(find(ui,"Cancel").performAction(AccessibilityNodeInfo.ACTION_CLICK),"Cancel dialog");
   find(ui,"Manage all");
   test.ui(()->{
    check(a.screen==1&&a.current==active[0]&&a.current.home&&a.tabs.equals(tabs),"Browser changed");
    check(Transfer.jobs.equals(jobs),"Invalid link changed queue");
   });
   test.ui(()->filters(a));
   result.putString("stream","PASS: Downloads, YouTube link input, invalid host, cancel, queue and tabs unchanged, filters and sort\n");
   test.finish(Activity.RESULT_OK,result);
  }catch(Throwable e){
   result.putString("stream",android.util.Log.getStackTraceString(e));
   test.finish(Activity.RESULT_CANCELED,result);
  }
 }
 private static void filters(Main a){
  java.io.File cache=a.getCacheDir();
  Transfer saved=new Transfer(a,"","demo-saved.mp4","",new java.io.File(cache,"test-saved"));
  Transfer failed=new Transfer(a,"","demo-failed.pdf","",new java.io.File(cache,"test-failed"));
  Transfer paused=new Transfer(a,"","demo-active.zip","",new java.io.File(cache,"test-active"));
  saved.result=android.net.Uri.parse("test://fixture");saved.state="Saved";saved.done=100;
  failed.state="Failed · Offline";failed.total=500;
  paused.state="Paused · Waiting for Wi-Fi";paused.pause=true;
  java.util.List<Transfer> fixture=java.util.Arrays.asList(saved,failed,paused);
  Transfer.jobs.addAll(fixture);
  try{
   a.queueSearch.setText("DEMO-");
   check(a.list.getChildCount()==3,"filename search");
   a.queueTabs.get(1).performClick();
   check(a.list.getChildCount()==1&&a.list.getChildAt(0)==a.rows.get(paused).container,"active filter");
   check(a.rows.get(paused).state.getText().toString().contains("Wi-Fi"),"Wi-Fi hold");
   a.queueTabs.get(2).performClick();
   check(a.list.getChildCount()==1&&a.list.getChildAt(0)==a.rows.get(saved).container,"completed filter");
   a.queueTabs.get(3).performClick();
   check(a.list.getChildCount()==1&&a.list.getChildAt(0)==a.rows.get(failed).container,"failed filter");
   a.category=1;a.updateFilters();
   check(a.list.getChildCount()==0&&a.emptyQueue.getVisibility()==android.view.View.VISIBLE,"combined filters");
   a.category=0;a.queueTab=0;a.order=1;a.updateFilters();
   check(a.list.getChildAt(0)==a.rows.get(paused).container,"name order");
   a.order=2;a.updateFilters();
   check(a.list.getChildAt(0)==a.rows.get(failed).container,"size order");
  }finally{
   Transfer.jobs.removeAll(fixture);a.order=0;a.setCategory(0);
  }
 }
}
