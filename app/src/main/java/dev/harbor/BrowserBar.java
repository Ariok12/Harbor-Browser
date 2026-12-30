package dev.harbor;

import android.app.AlertDialog;
import android.view.*;
import android.widget.*;

/** Six fixed-size touch targets. History gestures only belong to this row, never to page content. */
final class BrowserBar extends LinearLayout {
 private static final String[] LABELS={"New tab","Bookmarks","History","Tabs","Private tab","Reload","Page controls","Find in page"};
 private static final int[] ICONS={R.drawable.ic_plus,R.drawable.ic_bookmark,R.drawable.ic_history,R.drawable.ic_tabs,
  R.drawable.ic_shield,R.drawable.ic_refresh,R.drawable.ic_settings,R.drawable.ic_search};
 private final Main a;
 private final int[] choices={0,1,2};
 private final ImageView[] slots=new ImageView[3];
 private float downX,downY;
 private boolean swiping;
 BrowserBar(Main app){
  super(app);a=app;
  setOrientation(HORIZONTAL);setGravity(Gravity.CENTER_VERTICAL);a.pad(this,4,4);
  a.prev=a.tool(this,R.drawable.ic_back,"Back",a::back);
  a.prev.setTooltipText("Back");
  a.next=a.tool(this,R.drawable.ic_next,"Forward",()->{
   if(!a.current.home&&a.current.web!=null&&a.current.web.canGoForward())a.current.web.goForward();
  });
  a.next.setTooltipText("Forward");
  for(int i=0;i<3;i++){
   int slot=i;
   int id=a.settings.getInt("browser.tool."+i,i);
   choices[i]=id>=0&&id<LABELS.length?id:i;
   slots[i]=a.tool(this,ICONS[choices[i]],LABELS[choices[i]],()->activate(choices[slot]));
   slots[i].setTooltipText("Hold to customize toolbar");
   slots[i].setOnLongClickListener(v->{choose(slot);return true;});
  }
  a.mediaTool=a.tool(this,R.drawable.ic_play,"Page media",()->{
   if(a.current.home)a.focusSearch();
   else if(a.media.getVisibility()==View.VISIBLE)a.openFind();
   else a.picker();
  });
  a.mediaTool.setOnLongClickListener(v->{a.mediaDocked=false;a.sync();return true;});
  for(int i=0;i<getChildCount();i++){
   View item=getChildAt(i);
   item.setLayoutParams(new LinearLayout.LayoutParams(0,a.dp(48),1));
   ((ImageView)item).setScaleType(ImageView.ScaleType.CENTER_INSIDE);
  }
 }
 private void activate(int action){
  switch(action){
   case 0:a.add();break;
   case 1:a.bookmarks();break;
   case 2:a.showHistory();break;
   case 3:a.tabMenu();break;
   case 4:a.addPrivate();break;
   case 5:if(a.current.home)a.focusSearch();else if(a.current.web!=null)a.current.web.reload();break;
   case 6:a.privacy();break;
   case 7:a.openFind();break;
  }
 }
 private void save(){
  android.content.SharedPreferences.Editor editor=a.settings.edit();
  for(int i=0;i<3;i++){
   editor.putInt("browser.tool."+i,choices[i]);
   slots[i].setImageResource(ICONS[choices[i]]);
   slots[i].setContentDescription(LABELS[choices[i]]);
  }
  editor.apply();
 }
 void customize(){
  String[] rows={"Left  ·  "+LABELS[choices[0]],"Middle  ·  "+LABELS[choices[1]],"Right  ·  "+LABELS[choices[2]],
   "Swipe through history  ·  "+(gestures()?"On":"Off"),"All browser actions"};
  new AlertDialog.Builder(a).setTitle("Browser toolbar").setItems(rows,(d,i)->{
   if(i<3)choose(i);
   else if(i==3){
    boolean enabled=!gestures();
    a.settings.edit().putBoolean("browser.swipeHistory",enabled).apply();
    a.note(enabled?"Swipe the toolbar right to go back or left to go forward":"Toolbar swipes off");
   }else new AlertDialog.Builder(a).setTitle("Browser actions").setItems(LABELS,(b,j)->activate(j)).show();
  }).setNeutralButton("Reset",(d,i)->{
   for(int j=0;j<3;j++)choices[j]=j;
   a.settings.edit().remove("browser.swipeHistory").apply();save();
  }).setNegativeButton("Done",null).show();
 }
 private void choose(int slot){
  new AlertDialog.Builder(a).setTitle("Toolbar action").setSingleChoiceItems(LABELS,choices[slot],(d,id)->{
   for(int i=0;i<3;i++)if(i!=slot&&choices[i]==id){choices[i]=choices[slot];break;}
   choices[slot]=id;save();d.dismiss();
  }).setNegativeButton("Cancel",null).show();
 }
 private boolean gestures(){return a.settings.getBoolean("browser.swipeHistory",true);}
 public boolean onInterceptTouchEvent(MotionEvent e){
  if(e.getActionMasked()==MotionEvent.ACTION_DOWN){downX=e.getX();downY=e.getY();swiping=false;}
  if(e.getActionMasked()==MotionEvent.ACTION_MOVE&&gestures()&&e.getPointerCount()==1){
   float dx=Math.abs(e.getX()-downX);
   if(dx>a.dp(18)&&dx>2*Math.abs(e.getY()-downY))swiping=true;
  }
  return swiping;
 }
 public boolean onTouchEvent(MotionEvent e){
  if(!swiping)return super.onTouchEvent(e);
  if(e.getActionMasked()==MotionEvent.ACTION_UP){
   float dx=e.getX()-downX;
   if(Math.abs(dx)>=a.dp(60)&&Math.abs(dx)>2*Math.abs(e.getY()-downY)){
    if(dx>0){
     if(a.current.web!=null&&a.current.web.canGoBack())a.current.web.goBack();
     else if(!a.current.home)a.back();
     else a.note("No previous page");
    }
    else if(dx<0&&a.current.web!=null&&a.current.web.canGoForward())a.current.web.goForward();
    else a.note("No next page");
   }
   swiping=false;
  }else if(e.getActionMasked()==MotionEvent.ACTION_CANCEL)swiping=false;
  return true;
 }
}