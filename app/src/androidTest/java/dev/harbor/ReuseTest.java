package dev.harbor;

import android.content.Intent;
import android.net.Uri;
import android.os.*;
import android.view.View;
import android.widget.TextView;
import java.io.File;
import java.util.*;
import static dev.harbor.Recovery.check;

/** Verify identities after scrolling, filtering, and opening a metadata-only tab. */
final class ReuseTest {
 static void run(Smoke s){
  Bundle result=new Bundle();
  ArrayList<Transfer> jobs=new ArrayList<>();
  try{
   check(Build.HARDWARE.contains("ranchu")||Build.MODEL.contains("sdk"),"emulator only");
   check("dev.harbor.testbuild".equals(s.getTargetContext().getPackageName()),"isolated test only");
   Main a=s.a=(Main)s.startActivitySync(new Intent(s.getTargetContext(),Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
   for(int i=0;i<100;i++){
    Transfer t=new Transfer(a,"","rowcheck-"+i+(i%2==0?".mp4":".bin"),"",new File(a.getCacheDir(),"check-row-"+i));
    t.state="Saved";t.result=Uri.parse("test://fixture/"+i);t.done=t.total=i+1;jobs.add(t);
   }
   s.ui(()->{
    Main.Tab home=a.current;
    Main.Tab pending=a.new Tab("about:blank","Title","Research");
    a.tabs.add(pending);a.applyProtection();
    check(pending.web==null&&pending.tabTitle().equals("Title"),"lazy title");
    a.select(pending);
    android.webkit.WebView first=pending.web;
    check(first!=null&&pending.pendingUrl==null&&pending.group.equals("Research"),"select restored");
    a.select(home);a.select(pending);check(pending.web==first,"reuse selected WebView");
    a.close(pending);
    Main.Tab untouched=a.new Tab("https://fixture.invalid/","","Work");
    a.tabs.add(untouched);a.close(untouched);
    check(untouched.disposed&&untouched.web==null,"close without WebView");
    Transfer.jobs.addAll(jobs);a.show(1);a.queueSearch.setText("rowcheck-");
   });
   s.waitForIdleSync();
   s.ui(()->{
    check(a.downloads.getCount()==100&&a.list.getChildCount()<30,"bounded rows");
    a.list.setSelection(80);
   });
   s.waitForIdleSync();
   s.ui(()->{
    check(a.list.getFirstVisiblePosition()>50,"scroll");
    int h=a.list.getHeaderViewsCount();
    Main.DownloadRow visible=(Main.DownloadRow)a.list.getChildAt(0).getTag();
    check(visible.t==jobs.get(a.list.getFirstVisiblePosition()-h),"correct visible job");
    Transfer paused=jobs.get(1);
    paused.result=null;paused.state="Paused · Waiting for Wi-Fi";paused.pause=true;
    View card=a.downloads.getView(0,null,a.list);
    Main.DownloadRow row=(Main.DownloadRow)card.getTag();
    row.graph.sample(100);row.graph.sample(200);
    check(card==a.downloads.getView(1,card,a.list),"card reuse");
    check(row.t==paused&&row.name.getText().toString().equals(paused.name),"identity");
    check(row.state.getText().toString().contains("Wi-Fi")&&row.graph.count==0,"state reset");
    check(row.more.getContentDescription().toString().contains(paused.name),"menu label");
    check(((TextView)row.actions.getChildAt(0)).getText().toString().equals("Resume"),"resume action");
    a.queueTab=1;a.updateFilters();
    check(a.downloads.getCount()==1&&a.downloads.getItem(0)==paused,"active filter");
    paused.state="Saved";paused.result=Uri.parse("test://fixture/1");paused.pause=false;
    a.refresh();check(a.downloads.getCount()==0,"completion removes active row");
    a.queueTab=0;a.updateFilters();
    a.downloads.getView(0,card,a.list);
    View dismiss=row.actions.getChildAt(row.actions.getChildCount()-1);
    a.downloads.getView(2,card,a.list);
    check(dismiss==row.actions.getChildAt(row.actions.getChildCount()-1),"button reuse");
    dismiss.performClick();
    check(!Transfer.jobs.contains(jobs.get(2))&&Transfer.jobs.contains(jobs.get(0)),"dismiss bound job only");
    Transfer.jobs.removeAll(jobs);a.setCategory(0);a.finish();
   });
   result.putString("result","PASS lazy tabs, scroll, row identity, graph reset, actions, filter transitions");
   s.finish(-1,result);
  }catch(Throwable e){result.putString("result",android.util.Log.getStackTraceString(e));s.finish(0,result);}
  finally{Transfer.jobs.removeAll(jobs);}
 }
}
