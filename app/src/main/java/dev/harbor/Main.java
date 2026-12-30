package dev.harbor;
import android.app.*;
import android.os.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.webkit.*;
import android.net.Uri;
import android.content.*;
import android.text.format.Formatter;
import org.json.*;
import java.util.*;
import java.io.*;

public class Main extends HarborUI {
 final ArrayList<Tab> tabs=new ArrayList<>();
 Tab current;
 FrameLayout stage,pages;
 LinearLayout addressRow;
 TextView compactAddress,shieldBadge;
 boolean mediaDocked;
 ImageView mediaTool;
 BrowserBar browserBar;
 EditText address;
 TextView count,media,summary,filterStatus,filterInfo,updateButton,engineLabel,homeShield,dnsLabel,speedLabel,folderLabel,findCount;
 LinearLayout findBar;
 EditText findInput;
 String defaultUa="";
 boolean notifRequested;
 boolean locked,authInFlight,suppressNextLock,sensitiveUnlocked,unlockCancelled;
 LinearLayout appRoot;
 View lockOverlay;
 Runnable pendingUnlockAction;
 Intent pendingShareIntent;
 boolean pendingActionOpen;
 final Set<String> collapsedGroups=new HashSet<>();
 String tabGroupFilter="";
 static final int SITE_DEFAULT=-1,SITE_OFF=0,SITE_STANDARD=1,SITE_STRICT=2;
 volatile Map<String,Integer> siteModes=Collections.emptyMap();
 static final int REQ_FOLDER=8101,REQ_EXPORT=8102,REQ_IMPORT=8103,REQ_NOTIF=8104,REQ_UNLOCK=8105;
 ProgressBar loading;
 ImageView prev,next,shield;
 volatile boolean blocking;
 final Handler timer=new Handler(Looper.getMainLooper());
 volatile Transfer refreshTarget;
 Transfer matchingRefresh(String pageUrl){
  Transfer t=refreshTarget;
  if(t==null||t.cancel||t.result!=null||t.state.equals("Saving")||
     !(t.state.startsWith("Paused")||t.state.startsWith("Failed"))){
   refreshTarget=null;return null;
  }
  if(pageUrl==null||pageUrl.isEmpty()||t.pageUrl.isEmpty())return null;
  if(t.pageUrl.equals(pageUrl))return t;
  String a=YouTubeSources.videoId(t.pageUrl),b=YouTubeSources.videoId(pageUrl);
  if(!a.isEmpty()&&a.equals(b))return t;
  return null;
 }
 ListView list;
 final View[] screens=new View[3];
 final LinearLayout[] destinations=new LinearLayout[3];
 int screen=-1;
 SharedPreferences settings;
 static final String[] engines={"DuckDuckGo","Google","Bing"};
 static final String[] queries={"https://duckduckgo.com/?q=","https://www.google.com/search?q=","https://www.bing.com/search?q="};
 int engine(){return settings.getInt("engine",0);}
 public void onCreate(Bundle b){
  super.onCreate(b);
  PrivateTabs.cleanUnused();
  Updates.init(getApplicationContext());
  Doh.load(getApplicationContext());
  settings=getPreferences(0);
  defaultUa=WebSettings.getDefaultUserAgent(this);
  applyDownloadLimits();
  Transfer.restore(getApplicationContext(),defaultUa);
  custom=new HashSet<>(settings.getStringSet("custom",Collections.emptySet()));
  strict=settings.getBoolean("strict",true);
  exceptions=new HashSet<>(settings.getStringSet("exceptions",Collections.emptySet()));
  loadSiteModes();
  blocking=settings.getBoolean("block",true);
  LinearLayout root=layout(true);
  appRoot=root;
  root.setFocusableInTouchMode(true);root.requestFocus();root.setBackgroundColor(BG);
  root.setOnApplyWindowInsetsListener((v,i)->{
   v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());
   return i.consumeSystemWindowInsets();
  });
  pages=new FrameLayout(this);fill(root,pages);
  screens[0]=browser();
  screens[1]=downloadsPage();
  screens[2]=settingsPage();
  for(View page:screens){page.setVisibility(View.GONE);pages.addView(page,-1,-1);}
  divider(root);
  LinearLayout nav=layout(false);pad(nav,8,6);root.addView(nav,-1,-2);
  String[] titles={"Browser","Downloads","Settings"};
  int[] icons={R.drawable.ic_globe,R.drawable.ic_download,R.drawable.ic_settings};
  for(int i=0;i<3;i++){
   int index=i;
   LinearLayout item=layout(true);item.setGravity(Gravity.CENTER);
   pad(item,0,6);item.setMinimumHeight(dp(56));destinations[i]=item;
   item.addView(icon(icons[i],MUTE),dp(23),dp(23));gap(item,3);
   item.addView(bold(titles[i],12,MUTE),-2,-2);
   tap(item,()->show(index));flex(nav,item);
  }
  FrameLayout shell=new FrameLayout(this);
  shell.setBackgroundColor(BG);
  shell.addView(root,-1,-1);
  lockOverlay=buildLockOverlay();
  shell.addView(lockOverlay,-1,-1);
  setContentView(shell);bars();
  for(SavedTabs.Entry e:SavedTabs.load(this)){
   tabs.add(new Tab(e.url,e.title,e.group));
  }
  Tab fresh=new Tab();tabs.add(fresh);select(fresh);
  locked=AppLock.lockOnResume(this)&&AppLock.canAuthenticate(this);
  applyLockUi();
  boolean openDl=getIntent()!=null&&DownloadService.ACTION_OPEN.equals(getIntent().getAction());
  if(locked){
   if(openDl)pendingActionOpen=true;
   if(b==null&&getIntent()!=null&&Intent.ACTION_SEND.equals(getIntent().getAction()))pendingShareIntent=getIntent();
   show(0);
  }else{
   show(openDl?1:0);
   if(b==null)acceptShare(getIntent());
  }
  if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0,this::back);
 }
 View buildLockOverlay(){
  LinearLayout overlay=layout(true);
  overlay.setBackgroundColor(BG);
  overlay.setGravity(Gravity.CENTER);
  overlay.setClickable(true);
  overlay.setFocusable(true);
  pad(overlay,28,28);
  ImageView badge=icon(R.drawable.ic_shield,MINT);
  box(badge,TEAL,32);pad(badge,18,18);
  overlay.addView(badge,dp(72),dp(72));gap(overlay,18);
  overlay.addView(bold("Harbor is locked",22,WHITE),-2,-2);gap(overlay,8);
  TextView sub=txt("Verify with biometrics or your device PIN to continue.",14,MUTE);
  sub.setGravity(Gravity.CENTER);
  overlay.addView(sub,-2,-2);gap(overlay,24);
  overlay.addView(button("Unlock",true,this::triggerUnlock),-2,-2);
  overlay.setVisibility(View.GONE);
  return overlay;
 }
 void applyLockUi(){
  if(appRoot!=null)appRoot.setVisibility(locked?View.INVISIBLE:View.VISIBLE);
  if(lockOverlay!=null)lockOverlay.setVisibility(locked?View.VISIBLE:View.GONE);
 }
 void onUnlockSuccess(){
  authInFlight=false;locked=false;unlockCancelled=false;
  applyLockUi();
  Runnable next=pendingUnlockAction;pendingUnlockAction=null;
  if(next!=null)next.run();
  if(pendingActionOpen){pendingActionOpen=false;show(1);}
  if(pendingShareIntent!=null){
   Intent sh=pendingShareIntent;pendingShareIntent=null;
   acceptShare(sh);
  }
  if(screen==0&&current!=null&&!current.home)current.web.onResume();
  timer.removeCallbacks(tick);timer.post(tick);
 }
 void triggerUnlock(){
  if(!AppLock.canAuthenticate(this)){onUnlockSuccess();return;}
  if(authInFlight)return;
  authInFlight=true;unlockCancelled=false;
  AppLock.prompt(this,"Unlock Harbor","Confirm your identity to continue",REQ_UNLOCK,
   this::onUnlockSuccess,
   ()->{authInFlight=false;unlockCancelled=true;pendingUnlockAction=null;});
 }
 void runWithSensitiveLock(Runnable action){
  if(!AppLock.lockSensitive(this)||sensitiveUnlocked||!AppLock.canAuthenticate(this)){
   action.run();return;
  }
  if(authInFlight)return;
  authInFlight=true;
  pendingUnlockAction=()->{sensitiveUnlocked=true;action.run();};
  AppLock.prompt(this,"Unlock protected area","Confirm your identity to open this section",REQ_UNLOCK,
   this::onUnlockSuccess,
   ()->{authInFlight=false;pendingUnlockAction=null;note("Unlock cancelled");});
 }
 @Override
 protected void onNewIntent(Intent intent){
  super.onNewIntent(intent);
  setIntent(intent);
  if(locked){
   if(intent!=null&&Intent.ACTION_SEND.equals(intent.getAction()))pendingShareIntent=intent;
   if(intent!=null&&DownloadService.ACTION_OPEN.equals(intent.getAction()))pendingActionOpen=true;
   return;
  }
  acceptShare(intent);
  if(intent!=null&&DownloadService.ACTION_OPEN.equals(intent.getAction()))show(1);
 }
 void acceptShare(Intent intent){
  if(intent==null||!Intent.ACTION_SEND.equals(intent.getAction())||!"text/plain".equals(intent.getType()))return;
  setIntent(new Intent(this,Main.class));
  String text;
  try{text=intent.getStringExtra(Intent.EXTRA_TEXT);}catch(RuntimeException bad){text=null;}
  if(text==null||text.length()>65536){note("Share a shorter HTTPS link");return;}
  java.util.regex.Matcher m=java.util.regex.Pattern.compile("https://[^\\s<>\"\\u0000-\\u001f]+").matcher(text);
  ArrayList<String> urls=new ArrayList<>();
  while(m.find()&&urls.size()<51)if(Transfer.safePage(m.group()))urls.add(m.group());
  if(urls.isEmpty()||urls.size()>50){note("Share 1–50 HTTPS links");return;}
  show(1);
  String first=urls.get(0);
  if(urls.size()==1&&!YouTubeSources.canonicalPage(first).isEmpty())youtubeLink(first);
  else if(urls.size()==1&&"HLS".equals(Rules.type(Uri.parse(first).getPath())))confirmStream(first,"hls");
  else pasteLinks(String.join("\n",urls));
 }
 void show(int index){
  if(screen==index)return;
  if(index==2&&!locked&&AppLock.lockSensitive(this)&&!sensitiveUnlocked&&AppLock.canAuthenticate(this)){
   runWithSensitiveLock(()->show(2));return;
  }
  blur();screen=index;
  for(int i=0;i<3;i++){
   boolean selected=i==screen;
   screens[i].setVisibility(selected?View.VISIBLE:View.GONE);
   LinearLayout item=destinations[i];item.setSelected(selected);
   box(item,selected?TEAL:0,18);
   ((ImageView)item.getChildAt(0)).setColorFilter(selected?MINT:MUTE);
   ((TextView)item.getChildAt(2)).setTextColor(selected?MINT:MUTE);
  }
  if(screen==0){
   if(!current.home)current.web.onResume();
   sync();
  }else{
   current.web.onPause();
   if(screen==1)refresh();else renderStatus();
  }
 }
 View browser(){
  LinearLayout body=layout(true),top=layout(false),bar=layout(false);
  addressRow=top;
  compactAddress=bold("",14,WHITE);
  pad(compactAddress,18,0);compactAddress.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);
  compactAddress.setSingleLine();compactAddress.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
  compactAddress.setVisibility(View.GONE);
  tap(compactAddress,()->compactToolbar(false));
  body.addView(compactAddress,-1,dp(48));
  pad(top,10,7);body.addView(top,-1,-2);box(bar,CARD,18);flex(top,bar);
  FrameLayout shieldSlot=new FrameLayout(this);bar.addView(shieldSlot,dp(48),dp(48));
  shield=icon(R.drawable.ic_shield,MINT);pad(shield,12,12);
  box(shield,0,16);tap(shield,this::privacy);shieldSlot.addView(shield,-1,-1);
  shieldBadge=bold("",10,INK);shieldBadge.setGravity(Gravity.CENTER);
  pad(shieldBadge,4,1);box(shieldBadge,MINT,10);
  shieldBadge.setVisibility(View.GONE);
  shieldBadge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
  shieldSlot.addView(shieldBadge,new FrameLayout.LayoutParams(-2,-2,Gravity.END|Gravity.BOTTOM));
  address=new EditText(this);
  address.setTextSize(15);address.setHint("Search or enter address");address.setHintTextColor(MUTE);
  address.setTextColor(WHITE);address.setBackground(null);pad(address,0,0);
  address.setSingleLine();address.setSelectAllOnFocus(true);address.setMinimumHeight(dp(48));
  address.setInputType(17);address.setImeOptions(EditorInfo.IME_ACTION_GO);
  flex(bar,address);
  GestureDetector barSwipe=new GestureDetector(this,new GestureDetector.SimpleOnGestureListener(){
   public boolean onFling(MotionEvent e1,MotionEvent e2,float vx,float vy){
    if(e1==null||e2==null||address.hasFocus()||tabs.size()<2)return false;
    float dx=e2.getX()-e1.getX(),dy=e2.getY()-e1.getY();
    if(Math.abs(dx)<dp(40)||Math.abs(dx)<Math.abs(dy)*2f||Math.abs(vx)<dp(120))return false;
    int idx=tabs.indexOf(current);
    if(idx<0)return false;
    int nextIdx=dx<0?(idx+1)%tabs.size():(idx-1+tabs.size())%tabs.size();
    select(tabs.get(nextIdx));
    return true;
   }
  });
  address.setOnTouchListener((v,ev)->{
   if(!address.hasFocus()&&barSwipe.onTouchEvent(ev))return true;
   return false;
  });
  tool(bar,R.drawable.ic_refresh,"Reload",()->{if(!current.home)current.web.reload();else focusSearch();});
  gap(top,6);
  count=bold("",14,WHITE);count.setGravity(Gravity.CENTER);box(count,LINE,15);
  tap(count,this::tabMenu);top.addView(count,dp(48),dp(48));
  address.setOnEditorActionListener((v,i,e)->{
   String q=v.getText().toString().trim();
   if(q.isEmpty())return true;
   if(android.util.Patterns.WEB_URL.matcher(q).matches()){
    if(!q.contains("://"))q="https://"+q;
    if(q.startsWith("http://")){
     if(PrivacyTools.httpsOnly(this))q="https://"+q.substring(7);
     else{note("Cleartext HTTP is disabled for security · Enter https://");return true;}
    }
   }else q=queries[engine()]+Uri.encode(q);
   go(q);return true;
  });
  loading=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
  body.addView(loading,-1,dp(3));
  findBar=layout(false);pad(findBar,10,6);box(findBar,CARD,0);findBar.setVisibility(View.GONE);
  findInput=new EditText(this);findInput.setSingleLine();findInput.setHint("Find in page");
  findInput.setHintTextColor(MUTE);findInput.setTextColor(WHITE);findInput.setTextSize(14);
  findInput.setBackground(null);findInput.setMinimumHeight(dp(40));
  findInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
  flex(findBar,findInput);
  findCount=txt("",12,MUTE);pad(findCount,8,0);findBar.addView(findCount,-2,-2);
  TextView fPrev=button("Prev",false,()->{if(!current.home)current.web.findNext(false);});
  TextView fNext=button("Next",false,()->{if(!current.home)current.web.findNext(true);});
  pad(fPrev,10,6);pad(fNext,10,6);
  findBar.addView(fPrev,-2,-2);gap(findBar,4);findBar.addView(fNext,-2,-2);gap(findBar,4);
  ImageView fClose=icon(R.drawable.ic_close,MUTE);fClose.setContentDescription("Close find in page");
  pad(fClose,8,8);tap(fClose,this::closeFind);findBar.addView(fClose,dp(40),dp(40));
  findInput.setOnEditorActionListener((v,i,e)->{
   if(!current.home&&!findInput.getText().toString().isEmpty())current.web.findNext(true);
   return true;
  });
  findInput.addTextChangedListener(new android.text.TextWatcher(){
   public void beforeTextChanged(CharSequence s,int st,int c,int a){}
   public void onTextChanged(CharSequence s,int st,int b,int c){}
   public void afterTextChanged(android.text.Editable s){
    if(current==null||current.home)return;
    String q=s.toString();
    if(q.isEmpty()){current.web.clearMatches();findCount.setText("");}
    else current.web.findAllAsync(q);
   }
  });
  body.addView(findBar,-1,-2);
  FrameLayout viewport=new FrameLayout(this);fill(body,viewport);
  stage=new FrameLayout(this);viewport.addView(stage,-1,-1);
  browserBar=new BrowserBar(this);
  body.addView(browserBar,-1,-2);
  media=button("Media",true,this::picker);
  media.setElevation(dp(5));pad(media,15,10);box(media,MINT,26);
  media.setTooltipText("Hold to dock media in the toolbar");
  media.setOnLongClickListener(v->{mediaDocked=true;sync();note("Media moved to the toolbar for this page");return true;});
  Drawable play=getDrawable(R.drawable.ic_download).mutate();play.setTint(INK);
  media.setCompoundDrawablesWithIntrinsicBounds(play,null,null,null);media.setCompoundDrawablePadding(dp(6));
  FrameLayout.LayoutParams floating=new FrameLayout.LayoutParams(-2,-2,Gravity.END|Gravity.BOTTOM);
  floating.setMarginEnd(dp(14));floating.bottomMargin=dp(14);
  media.setVisibility(View.GONE);viewport.addView(media,floating);return body;
 }
 void compactToolbar(boolean compact){
  if(compact&&(current==null||current.home||address.hasFocus()||findBar.getVisibility()==View.VISIBLE))return;
  addressRow.setVisibility(compact?View.GONE:View.VISIBLE);
  compactAddress.setVisibility(compact?View.VISIBLE:View.GONE);
 }
 void focusSearch(){
  compactToolbar(false);
  address.requestFocus();
  getSystemService(InputMethodManager.class).showSoftInput(address,InputMethodManager.SHOW_IMPLICIT);
 }
 void back(){
  if(locked){finish();return;}
  if(screen!=0){show(0);return;}
  if(findBar!=null&&findBar.getVisibility()==View.VISIBLE){closeFind();return;}
  if(address.hasFocus()){blur();sync();}
  else if(current.web!=null&&current.web.canGoBack())current.web.goBack();
  else if(!current.home)home();
  else if(tabs.size()>1)close(current);
  else finish();
 }
 // Legacy callback for API 29–32 only. API 33+ uses the dispatcher in onCreate.
 @android.annotation.SuppressLint("GestureBackNavigation")
 public void onBackPressed(){back();}
 void blur(){
  address.clearFocus();
  getSystemService(InputMethodManager.class).hideSoftInputFromWindow(address.getWindowToken(),0);
 }
 void add(){
  if(tabs.size()>=12){note("Close a tab first");return;}
  Tab t=new Tab();tabs.add(t);select(t);
 }
 void addPrivate(){
  runWithSensitiveLock(()->{
   if(tabs.size()>=12){note("Close a tab first");return;}
   Tab t;
   try{t=new Tab(true);}catch(RuntimeException unavailable){note("Isolated tabs need a compatible Android System WebView");return;}
   tabs.add(t);select(t);
   note("Private session · Separate cookies until the last private tab closes");
  });
 }
 void openFind(){
  if(current.home){note("Open a page first");return;}
  compactToolbar(false);
  findBar.setVisibility(View.VISIBLE);
  findInput.requestFocus();
  getSystemService(InputMethodManager.class).showSoftInput(findInput,InputMethodManager.SHOW_IMPLICIT);
 }
 void closeFind(){
  if(findBar!=null)findBar.setVisibility(View.GONE);
  if(findInput!=null&&findInput.length()>0)findInput.setText("");
  if(findCount!=null)findCount.setText("");
  if(current!=null&&!current.home)current.web.clearMatches();
  blur();
 }
 void maybeRequestNotifications(){
  if(Build.VERSION.SDK_INT>=33&&!notifRequested){
   notifRequested=true;
   if(checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
    suppressNextLock=true;
    requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},REQ_NOTIF);
   }
  }
 }
 void openBackground(String url){
  if(!safe(url)){note("Only HTTPS pages are supported");return;}
  if(tabs.size()>=12){note("Tab limit reached");return;}
  Tab t;
  try{t=new Tab(current!=null&&current.incognito);}catch(RuntimeException e){note("Private tab unavailable");return;}
  t.home=false;t.requestedUrl=url;t.site=host(url);
  t.web.getSettings().setSupportMultipleWindows(t.strong());
  t.web.loadUrl(url);
  t.web.onPause();
  tabs.add(t);
  persistTabs();
  sync();
  note("Opened in background tab");
 }
 void persistTabs(){
  List<SavedTabs.Entry> list=new ArrayList<>();
  for(Tab t:tabs){
   if(t.home||t.incognito)continue;
   String u=t.tabUrl();
   if(!Transfer.safePage(u))continue;
   list.add(new SavedTabs.Entry(u,t.tabTitle(),t.group));
  }
  SavedTabs.save(getApplicationContext(),list);
 }
 void close(Tab t){
  if(t==current)stage.removeAllViews();
  tabs.remove(t);
  if(current==t)current=null;
  t.dispose();
  if(tabs.isEmpty())add();
  else if(current==null){
   Tab live=null;
   for(int i=tabs.size()-1;i>=0;i--)if(tabs.get(i).pendingUrl==null){live=tabs.get(i);break;}
   if(live!=null)select(live);
   else{Tab nextHome=new Tab();tabs.add(nextHome);select(nextHome);}
  }
  persistTabs();
  sync();
 }
 void select(Tab t){
  if(t.web==null)t.createWeb(false);
  compactToolbar(false);mediaDocked=false;
  if(current!=null&&current!=t)current.capturePreview();
  closeFind();
  blur();
  if(current!=null&&current!=t)current.web.onPause();
  current=t;stage.removeAllViews();
  if(t.home)home();
  else{
   if(t.pendingUrl!=null){
    String target=t.pendingUrl;
    t.requestedUrl=target;t.pendingUrl=null;
    t.site=host(target);
    t.web.getSettings().setSupportMultipleWindows(t.strong());
    t.web.loadUrl(target);
   }
   stage.addView(t.web);t.web.onResume();
  }
  sync();
 }
 void home(){
  compactToolbar(false);
  stage.removeAllViews();
  if(!current.home){
   Tab old=current;
   try{current=new Tab(old.incognito);}catch(RuntimeException e){stage.addView(old.web);return;}
   current.group=old.incognito?"":old.group;
   tabs.set(tabs.indexOf(old),current);
   old.dispose();
  }
  current.web.onPause();
  LinearLayout l=layout(true);
  FrameLayout hero=new FrameLayout(this);
  hero.addView(new Coast(),-1,-1);
  LinearLayout title=layout(true);pad(title,20,26);
  title.addView(bold("Harbor",32,HERO_TEXT));gap(title,4);
  title.addView(txt(current.incognito?"Private tab":"New tab",14,0xffc6e6f2));hero.addView(title,-1,-2);
  l.addView(hero,-1,dp(168));
  gap(l,12);
  LinearLayout sectionHeader=layout(false);
  TextView shortcutTitle=bold("Shortcuts",16,WHITE);shortcutTitle.setAccessibilityHeading(true);
  flex(sectionHeader,shortcutTitle);
  TextView edit=button("Edit",false,()->BrowserShortcuts.editMenu(this));
  box(edit,0,12);edit.setContentDescription("Edit home shortcuts");
  sectionHeader.addView(edit,-2,-2);l.addView(sectionHeader,-1,-2);
  LinearLayout row=layout(false);l.addView(row,-1,-2);
  BrowserShortcuts.populate(this,row);
  gap(l,22);
  LinearLayout panel=card(l),status=layout(false);panel.addView(status);
  status.addView(icon(R.drawable.ic_shield,MINT),dp(24),dp(24));gap(status,12);
  LinearLayout copy=layout(true);flex(status,copy);
  copy.addView(bold("Ad & tracker blocking",16,WHITE));gap(copy,4);
  homeShield=txt("",14,MUTE);copy.addView(homeShield);
  status.addView(icon(R.drawable.ic_next,MUTE),dp(20),dp(20));tap(panel,()->show(2));
  stage.addView(scroll(l));sync();
 }
 void shortcut(LinearLayout row,String name,int drawable,String url,int tint,int slot){
  LinearLayout tile=layout(true);tile.setGravity(Gravity.CENTER);
  box(tile,CARD,18);pad(tile,0,17);
  tile.addView(icon(drawable,tint),dp(26),dp(26));gap(tile,10);
  TextView label=bold(name,13,WHITE);label.setGravity(Gravity.CENTER);
  label.setMaxLines(1);label.setEllipsize(android.text.TextUtils.TruncateAt.END);pad(label,4,0);
  tile.addView(label,-1,-2);
  tap(tile,()->go(url));
  tile.setOnLongClickListener(v->{BrowserShortcuts.edit(this,slot);return true;});
  tile.setContentDescription(name+", "+host(url));flex(row,tile);
 }
 void go(String url){
  if(!safe(url)){note("Only HTTPS pages are supported");return;}
  current.requestedUrl=url;current.savedTitle=null;current.site=host(url);current.web.getSettings().setSupportMultipleWindows(current.strong());
  current.home=false;select(current);current.web.loadUrl(url);
 }
 boolean safe(String s){return s!=null&&s.startsWith("https://")&&Uri.parse(s).getHost()!=null;}
 static volatile byte[] blankAdMp4;
 static final byte[] BLANK_GIF=new byte[]{
  71,73,70,56,57,97,1,0,1,0,(byte)128,0,0,0,0,0,(byte)255,(byte)255,(byte)255,33,(byte)249,4,1,0,0,0,0,44,0,0,0,0,1,0,1,0,0,2,2,68,1,0,59
 };
 static byte[] getBlankAd(android.content.Context ctx){
  byte[] cached=blankAdMp4;
  if(cached!=null)return cached;
  synchronized(Main.class){
   if(blankAdMp4!=null)return blankAdMp4;
   try(InputStream in=ctx.getResources().openRawResource(R.raw.blank_ad);
       ByteArrayOutputStream out=new ByteArrayOutputStream(2048)){
    byte[] b=new byte[1024];int n;
    while((n=in.read(b))!=-1)out.write(b,0,n);
    blankAdMp4=out.toByteArray();
   }catch(IOException e){blankAdMp4=new byte[0];}
   return blankAdMp4;
  }
 }
 static WebResourceResponse blankVideoResponse(Map<String,String> headers,String rangeHdr,byte[] mp4){
  int total=mp4.length;
  if(total==0)return new WebResourceResponse("text/plain","UTF-8",404,"Not Found",headers,new ByteArrayInputStream(new byte[0]));
  headers.put("Accept-Ranges","bytes");
  headers.put("Access-Control-Expose-Headers","Content-Range, Content-Length, Accept-Ranges");
  if(rangeHdr!=null&&!rangeHdr.isEmpty()){
   java.util.regex.Matcher m=java.util.regex.Pattern.compile("bytes=([0-9]*)-([0-9]*)").matcher(rangeHdr.trim().toLowerCase(Locale.ROOT));
   if(m.matches()){
    String s1=m.group(1),s2=m.group(2);
    if(!s1.isEmpty()||!s2.isEmpty()){
     try{
      int start,end;
      if(s1.isEmpty()){int suf=Integer.parseInt(s2);start=Math.max(0,total-suf);end=total-1;}
      else{start=Integer.parseInt(s1);end=s2.isEmpty()?total-1:Math.min(total-1,Integer.parseInt(s2));}
      if(start>=0&&start<total&&end>=start){
       int len=end-start+1;
       headers.put("Content-Range","bytes "+start+"-"+end+"/"+total);
       headers.put("Content-Length",Integer.toString(len));
       return new WebResourceResponse("video/mp4",null,206,"Partial Content",headers,new ByteArrayInputStream(mp4,start,len));
      }
      headers.put("Content-Range","bytes */"+total);
      headers.put("Content-Length","0");
      return new WebResourceResponse("text/plain","UTF-8",416,"Range Not Satisfiable",headers,new ByteArrayInputStream(new byte[0]));
     }catch(NumberFormatException ignored){}
    }
   }
  }
  headers.put("Content-Length",Integer.toString(total));
  return new WebResourceResponse("video/mp4",null,200,"OK",headers,new ByteArrayInputStream(mp4));
 }
 static WebResourceResponse blockedResponse(WebResourceRequest r,String path){
  return blockedResponse(r,path,null);
 }
 static WebResourceResponse blockedResponse(WebResourceRequest r,String path,byte[] blankMp4){
  String origin=null,accept="",dest="",reqHeaders="",rangeHdr=null;
  Map<String,String> req=r.getRequestHeaders();
  if(req!=null){
   for(Map.Entry<String,String> e:req.entrySet()){
    String k=e.getKey();
    if(k==null)continue;
    if("origin".equalsIgnoreCase(k))origin=e.getValue();
    else if("accept".equalsIgnoreCase(k)&&e.getValue()!=null)accept=e.getValue();
    else if("sec-fetch-dest".equalsIgnoreCase(k)&&e.getValue()!=null)dest=e.getValue();
    else if("access-control-request-headers".equalsIgnoreCase(k)&&e.getValue()!=null)reqHeaders=e.getValue();
    else if("range".equalsIgnoreCase(k))rangeHdr=e.getValue();
   }
  }
  Map<String,String> headers=new HashMap<>();
  if(origin!=null&&Transfer.safePage(origin)&&origin.indexOf('\r')<0&&origin.indexOf('\n')<0){
   headers.put("Access-Control-Allow-Origin",origin);
   headers.put("Access-Control-Allow-Credentials","true");
   headers.put("Vary","Origin");
   String safeReqHeaders=reqHeaders.replaceAll("[^a-zA-Z0-9, _-]","").trim();
   headers.put("Access-Control-Allow-Headers",safeReqHeaders.isEmpty()?"Content-Type, Accept, Range, X-Requested-With":safeReqHeaders);
  }else{
   headers.put("Access-Control-Allow-Origin","*");
   headers.put("Access-Control-Allow-Headers","*");
  }
  headers.put("Access-Control-Allow-Methods","GET, POST, OPTIONS");
  headers.put("Cache-Control","no-store");
  if("OPTIONS".equalsIgnoreCase(r.getMethod())){
   headers.put("Content-Length","0");
   return new WebResourceResponse("text/plain","UTF-8",204,"No Content",headers,new ByteArrayInputStream(new byte[0]));
  }
  String pLow=path==null?"":path.toLowerCase(Locale.ROOT);
  String aLow=accept.toLowerCase(Locale.ROOT);
  String dLow=dest.toLowerCase(Locale.ROOT);
  if(dLow.equals("iframe")||dLow.equals("frame")||dLow.equals("document")||aLow.contains("text/html")||pLow.matches(".*\\.html?$")){
   headers.put("Content-Length","0");
   return new WebResourceResponse("text/html","UTF-8",200,"OK",headers,new ByteArrayInputStream(new byte[0]));
  }
  if(dLow.equals("style")||aLow.contains("text/css")||pLow.endsWith(".css")){
   headers.put("Content-Length","0");
   return new WebResourceResponse("text/css","UTF-8",200,"OK",headers,new ByteArrayInputStream(new byte[0]));
  }
  if(dLow.equals("image")||aLow.contains("image/")||pLow.matches(".*\\.(png|jpe?g|gif|webp|avif|svg|ico)$")){
   if(pLow.endsWith(".svg")){
    byte[] svg="<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(java.nio.charset.StandardCharsets.UTF_8);
    headers.put("Content-Length",Integer.toString(svg.length));
    return new WebResourceResponse("image/svg+xml","UTF-8",200,"OK",headers,new ByteArrayInputStream(svg));
   }
   headers.put("Content-Length",Integer.toString(BLANK_GIF.length));
   return new WebResourceResponse("image/gif",null,200,"OK",headers,new ByteArrayInputStream(BLANK_GIF));
  }
  if(dLow.equals("font")||dLow.equals("track")){
   headers.put("Content-Length","0");
   return new WebResourceResponse("text/plain","UTF-8",200,"OK",headers,new ByteArrayInputStream(new byte[0]));
  }
  boolean isStreamOrAudio=dLow.equals("audio")||aLow.contains("audio/")||pLow.matches(".*\\.(m3u8|mpd|webm|ts|m4s)$");
  if(isStreamOrAudio){
   headers.put("Content-Length","0");
   return new WebResourceResponse("text/plain","UTF-8",404,"Not Found",headers,new ByteArrayInputStream(new byte[0]));
  }
  boolean isProgVideo=dLow.equals("video")||pLow.matches(".*\\.(mp4|m4v|mov)$")||aLow.contains("video/mp4");
  if(isProgVideo){
   if(blankMp4!=null&&blankMp4.length>0)return blankVideoResponse(headers,rangeHdr,blankMp4);
   headers.put("Content-Length","0");
   return new WebResourceResponse("text/plain","UTF-8",404,"Not Found",headers,new ByteArrayInputStream(new byte[0]));
  }
  boolean isScript=dLow.equals("script")||aLow.contains("javascript")||pLow.endsWith(".js")||pLow.endsWith(".mjs")||pLow.endsWith("/gtag/js");
  if(isScript){
   byte[] stub="/* */".getBytes(java.nio.charset.StandardCharsets.UTF_8);
   headers.put("Content-Length",Integer.toString(stub.length));
   return new WebResourceResponse("application/javascript","UTF-8",200,"OK",headers,new ByteArrayInputStream(stub));
  }
  boolean isVmap=pLow.contains("/vmap/")||pLow.endsWith("/vmap.xml")||pLow.endsWith("/vmap");
  boolean isVast=pLow.contains("/vast/")||pLow.endsWith("/vast.xml")||pLow.endsWith(".xml")||(aLow.contains("xml")&&!aLow.contains("xhtml"));
  if(isVmap){
   byte[] vmap="<?xml version=\"1.0\" encoding=\"UTF-8\"?><vmap:VMAP xmlns:vmap=\"http://www.iab.net/videosuite/vmap\" version=\"1.0\"/>".getBytes(java.nio.charset.StandardCharsets.UTF_8);
   headers.put("Content-Length",Integer.toString(vmap.length));
   return new WebResourceResponse("application/xml","UTF-8",200,"OK",headers,new ByteArrayInputStream(vmap));
  }
  if(isVast){
   byte[] vast="<?xml version=\"1.0\" encoding=\"UTF-8\"?><VAST version=\"3.0\"></VAST>".getBytes(java.nio.charset.StandardCharsets.UTF_8);
   headers.put("Content-Length",Integer.toString(vast.length));
   return new WebResourceResponse("application/xml","UTF-8",200,"OK",headers,new ByteArrayInputStream(vast));
  }
  boolean nonJsonText=pLow.endsWith(".txt")||(aLow.contains("text/plain")&&!aLow.contains("application/json"));
  boolean fetchLike=dLow.equals("empty")&&!nonJsonText&&(aLow.isEmpty()||aLow.contains("*/*")||aLow.contains("application/json"));
  boolean wantJson=Rules.jsonAd(path)||aLow.contains("application/json")||pLow.endsWith(".json")||fetchLike;
  String mime=wantJson?"application/json":"text/plain";
  byte[] body=wantJson?"{}".getBytes(java.nio.charset.StandardCharsets.UTF_8):new byte[0];
  headers.put("Content-Length",Integer.toString(body.length));
  return new WebResourceResponse(mime,"UTF-8",200,"OK",headers,new ByteArrayInputStream(body));
 }
 void sync(){
  if(current==null||current.disposed||isDestroyed())return;
  String url=current.tabUrl();
  if(!address.hasFocus()&&!url.contentEquals(address.getText()))address.setText(url);
  shield.setColorFilter(current.filtering()?MINT:MUTE);
  int blocked=current.rejected.get();
  String domain=host(url);
  shield.setContentDescription("Privacy settings, blocking "+(current.filtering()?"on":"off")+", "+blocked+" requests blocked");
  shieldBadge.setVisibility(blocked>0&&!current.home?View.VISIBLE:View.GONE);
  shieldBadge.setText(blocked>99?"99+":String.valueOf(blocked));
  compactAddress.setText((current.incognito?"Private  ·  ":"")+domain+(blocked>0?"  ·  "+blocked+" blocked":""));
  compactAddress.setContentDescription(compactAddress.getText()+", show address bar");
  address.setHint(current.incognito?"Private search or address":"Search or enter address");
  if(current.home&&homeShield!=null){
   int overrides=exceptions.size()+siteModes.size();
   homeShield.setText(blocking?(strict?"Strict":"Standard")+(overrides==0?" protection":" · "+overrides+" overrides"):"Off for all tabs");
  }
  count.setText(String.format(Locale.getDefault(),"%d",tabs.size()));count.setContentDescription((current.incognito?"Private tab, ":"")+"Tabs, "+tabs.size()+" open");
  if(count.isSelected()!=current.incognito){
   count.setSelected(current.incognito);
   box(count,current.incognito?BLUE:LINE,15);count.setTextColor(current.incognito?INK:WHITE);
  }
  prev.setEnabled(!current.home||tabs.size()>1);
  next.setEnabled(!current.home&&current.web!=null&&current.web.canGoForward());
  prev.setAlpha(prev.isEnabled()?1f:0.4f);next.setAlpha(next.isEnabled()?1f:0.4f);
  int available=current.available();
  boolean yt=!YouTubeSources.videoId(current.tabUrl()).isEmpty();
  media.setText(yt?"YouTube":"Media"+(available==0?"":"  "+available));
  media.setContentDescription(yt?"Download YouTube video and choose quality":"Media, "+available+" possible sources");
  boolean floating=!current.home&&!mediaDocked&&(yt||available>0);
  media.setVisibility(floating?View.VISIBLE:View.GONE);
  mediaTool.setImageResource(current.home||floating?R.drawable.ic_search:R.drawable.ic_play);
  mediaTool.setColorFilter(!floating&&(yt||available>0)?MINT:WHITE);
  mediaTool.setContentDescription(current.home?"Search":floating?"Find in page":media.getContentDescription());
  loading.setProgress(current.home||current.web==null||current.web.getProgress()==100?0:current.web.getProgress());
 }
 volatile boolean strict;
 volatile Set<String> exceptions=Collections.emptySet();
 static String host(String url){
  if(url==null)return "";
  String h=Uri.parse(url).getHost();
  return h==null?"":h.toLowerCase(Locale.ROOT);
 }
 boolean protectedSite(String site){
  int m=siteMode(site);
  if(m==SITE_OFF)return false;
  if(m==SITE_STANDARD||m==SITE_STRICT)return true;
  return blocking&&!exceptions.contains(site);
 }
 void loadSiteModes(){
  Map<String,Integer> map=new HashMap<>();
  Set<String> raw=settings.getStringSet("siteModes",Collections.emptySet());
  if(raw!=null)for(String item:raw){
   int eq=item.lastIndexOf('=');
   if(eq<=0||eq+1>=item.length())continue;
   try{
    int m=Integer.parseInt(item.substring(eq+1));
    if(m==SITE_OFF||m==SITE_STANDARD||m==SITE_STRICT)map.put(item.substring(0,eq).toLowerCase(Locale.ROOT),m);
   }catch(NumberFormatException ignored){}
  }
  siteModes=map;
 }
 int siteMode(String site){
  if(site==null||site.isEmpty())return SITE_DEFAULT;
  String s=site.toLowerCase(Locale.ROOT);
  Integer m=siteModes.get(s);
  if(m!=null)return m;
  if(exceptions.contains(s))return SITE_OFF;
  return SITE_DEFAULT;
 }
 void setSiteMode(String site,int mode){
  if(site==null||site.isEmpty())return;
  String s=site.toLowerCase(Locale.ROOT);
  Map<String,Integer> next=new HashMap<>(siteModes);
  if(mode==SITE_DEFAULT)next.remove(s);
  else next.put(s,mode);
  siteModes=next;
  Set<String> serialized=new HashSet<>();
  for(Map.Entry<String,Integer> e:next.entrySet())serialized.add(e.getKey()+"="+e.getValue());
  Set<String> nextEx=new HashSet<>(exceptions);
  nextEx.remove(s);
  exceptions=nextEx;
  settings.edit().putStringSet("siteModes",serialized).putStringSet("exceptions",nextEx).apply();
  applyProtection();
 }
 void setException(String site,boolean allow){
  if(site==null||site.isEmpty())return;
  String s=site.toLowerCase(Locale.ROOT);
  Set<String> next=new HashSet<>(exceptions);
  if(allow)next.add(s);else next.remove(s);
  exceptions=next;
  settings.edit().putStringSet("exceptions",next).apply();
  applyProtection();
 }
 void applyProtection(){
  for(Tab t:tabs)if(!t.home&&t.pendingUrl==null)t.applyPolicy();
  sync();
 }
 void privacy(){
  if(current.home){show(2);return;}
  String site=host(current.tabUrl());
  int mode=siteMode(site);
  int effective=mode==SITE_DEFAULT?(!blocking?SITE_OFF:strict?SITE_STRICT:SITE_STANDARD):mode;
  LinearLayout body=layout(true);pad(body,18,10);
  LinearLayout summaryCard=layout(true);box(summaryCard,CARD,14);pad(summaryCard,14,12);
  String modeLabel=effective==SITE_OFF?"Blocking off":effective==SITE_STANDARD?"Standard protection":"Strict protection";
  summaryCard.addView(bold(modeLabel+(current.incognito?" · Private":""),15,effective==SITE_OFF?MUTE:MINT),-1,-2);
  gap(summaryCard,4);
  summaryCard.addView(txt(current.rejected.get()+" requests blocked on this page"+(mode==SITE_DEFAULT?" · Global default":" · Site override"),13,MUTE),-1,-2);
  body.addView(summaryCard,-1,-2);gap(body,12);
  AlertDialog[] ref=new AlertDialog[1];
  if(!site.isEmpty()){
   LinearLayout modes=layout(false);
   String[] mLabels={"Standard","Strict","Off"};
   int[] mVals={SITE_STANDARD,SITE_STRICT,SITE_OFF};
   for(int i=0;i<3;i++){
    int chosen=mVals[i];
    boolean sel=effective==chosen;
    TextView b=button(mLabels[i],false,()->{
     setSiteMode(site,chosen);
     note(mLabels[chosen==SITE_OFF?2:chosen==SITE_STANDARD?0:1]+" set for "+site+" · Reloading");
     if(ref[0]!=null)ref[0].dismiss();
     if(!current.home)current.web.reload();
    });
    b.setTextColor(sel?INK:MUTE);box(b,sel?MINT:LINE,12);
    flex(modes,b);if(i<2)gap(modes,6);
   }
   body.addView(modes,-1,-2);gap(body,mode!=SITE_DEFAULT?6:12);
   if(mode!=SITE_DEFAULT){
    body.addView(button("Use global default",false,()->{
     setSiteMode(site,SITE_DEFAULT);
     note(site+" reset to global default · Reloading");
     if(ref[0]!=null)ref[0].dismiss();
     if(!current.home)current.web.reload();
    }),-1,-2);
    gap(body,10);
   }
  }
  LinearLayout row1=layout(false);
  flex(row1,button(current.desktop?"Desktop: On":"Desktop site",current.desktop,()->{
   current.desktop=!current.desktop;
   BrowserTools.applyDesktop(current.web,current.desktop,defaultUa);
   current.web.reload();
   if(ref[0]!=null)ref[0].dismiss();
  }));
  gap(row1,8);
  flex(row1,button("Reader mode",false,()->{
   current.web.evaluateJavascript(BrowserTools.READER_JS,v->{
    if("\"empty\"".equals(v)||"null".equals(v))note("No article text found for Reader mode");
   });
   if(ref[0]!=null)ref[0].dismiss();
  }));
  body.addView(row1,-1,-2);gap(body,8);
  LinearLayout row2=layout(false);
  flex(row2,button(current.darkMode?"Dark mode: On":"Dark mode",current.darkMode,()->{
   current.darkMode=!current.darkMode;
   current.applyPolicy();
   if(ref[0]!=null)ref[0].dismiss();
  }));
  gap(row2,8);
  flex(row2,button("Find in page",false,()->{
   if(ref[0]!=null)ref[0].dismiss();
   openFind();
  }));
  body.addView(row2,-1,-2);gap(body,8);
  LinearLayout row3=layout(false);
  flex(row3,button("New private tab",false,()->{
   if(ref[0]!=null)ref[0].dismiss();
   addPrivate();
  }));
  gap(row3,8);
  int cssCount=0;
  try{cssCount=PrivacyTools.validateSelectors(PrivacyTools.customCss(this)).size();}catch(Exception ignored){}
  flex(row3,button(cssCount>0?"CSS ("+cssCount+")":"Custom CSS",false,()->{
   if(ref[0]!=null)ref[0].dismiss();
   editCustomCss();
  }));
  body.addView(row3,-1,-2);
  LinkedHashMap<String,Integer> combined=new LinkedHashMap<>(current.blockedLog.snapshot());
  for(String ex:exceptions)if(!ex.equals(site)&&!combined.containsKey(ex))combined.put(ex,0);
  if(!combined.isEmpty()){
   gap(body,14);
   body.addView(bold("Blocked & allowed hosts",13,MINT),-1,-2);
   gap(body,6);
   int shown=0;
   for(Map.Entry<String,Integer> e:combined.entrySet()){
    if(++shown>16)break;
    String h=e.getKey();
    boolean allowedHost=exceptions.contains(h);
    LinearLayout hRow=layout(false);box(hRow,CARD,12);pad(hRow,10,8);
    LinearLayout copy=layout(true);flex(hRow,copy);
    TextView hName=txt(h,13,allowedHost?MINT:WHITE);hName.setMaxLines(1);hName.setEllipsize(android.text.TextUtils.TruncateAt.END);
    copy.addView(hName,-1,-2);
    copy.addView(txt(allowedHost?"Allowed":e.getValue()+"× blocked",11,MUTE),-1,-2);
    gap(hRow,8);
    TextView pill=bold(allowedHost?"Resume":"Allow",12,allowedHost?INK:WHITE);
    pad(pill,10,6);box(pill,allowedHost?MINT:LINE,10);
    hRow.addView(pill,-2,-2);
    tap(hRow,()->{
     setException(h,!allowedHost);
     note(allowedHost?"Blocking resumed for "+h:"Allowed "+h+" · Reloading");
     if(ref[0]!=null)ref[0].dismiss();
     if(!current.home)current.web.reload();
    });
    body.addView(hRow,-1,-2);gap(body,6);
   }
   if(combined.size()>16){
    body.addView(txt("Showing top 16 of "+combined.size()+" hosts.",11,MUTE),-1,-2);
   }
  }
  AlertDialog d=new AlertDialog.Builder(this).setTitle(site.isEmpty()?"Page controls":site)
   .setView(scroll(body))
   .setNeutralButton("All settings",(dlg,i)->show(2))
   .setNegativeButton("Done",null).create();
  ref[0]=d;d.show();
 }
 void bookmarks(){
  SharedPreferences saved=getSharedPreferences("bookmarks",0);
  Map<String,?> map=saved.getAll();
  ArrayList<String> urls=new ArrayList<>(map.keySet());
  urls.sort(Comparator.comparing(u->String.valueOf(map.get(u)),String.CASE_INSENSITIVE_ORDER));
  String here=current.home?null:current.web.getUrl();
  AlertDialog.Builder b=new AlertDialog.Builder(this).setTitle("Bookmarks").setNegativeButton("Done",null);
  if(safe(here)){
   boolean exists=saved.contains(here);
   b.setPositiveButton(exists?"Remove page":"Save page",(d,i)->{
    if(exists)saved.edit().remove(here).apply();
    else{
     String title=current.web.getTitle();
     if(title==null||title.isEmpty())title=host(here);
     saved.edit().putString(here,title.substring(0,Math.min(100,title.length()))).apply();
    }
    note(exists?"Bookmark removed":"Bookmark saved");
   });
  }
  if(urls.isEmpty())b.setMessage("Open a page and tap the bookmark icon to save it here.");
  else{
   ArrayList<String> titles=new ArrayList<>();
   for(String u:urls)titles.add(map.get(u)+"\n"+host(u));
   b.setItems(titles.toArray(new String[0]),(d,i)->go(urls.get(i)));
   b.setNeutralButton("Manage",(d,i)->{
    boolean[] remove=new boolean[urls.size()];
    new AlertDialog.Builder(this).setTitle("Select bookmarks to remove")
     .setMultiChoiceItems(titles.toArray(new String[0]),remove,(x,j,v)->remove[j]=v)
     .setPositiveButton("Remove selected",(x,j)->{
      SharedPreferences.Editor ed=saved.edit();
      for(int k=0;k<remove.length;k++)if(remove[k])ed.remove(urls.get(k));
      ed.apply();
     }).setNegativeButton("Cancel",null).show();
   });
  }
  b.show();
 }
 void applyDownloadLimits(){
  Transfer.configure(settings.getInt("simultaneous",1),settings.getInt("threads",0));
 }
 void downloadChoice(LinearLayout parent,String label,String key,int first,String[] values){
  LinearLayout row=layout(false);parent.addView(row,-1,-2);row.setMinimumHeight(dp(56));
  flex(row,bold(label,16,WHITE));
  int initial=Math.max(0,Math.min(values.length-1,settings.getInt(key,first)-first));
  TextView value=txt(values[initial],15,MINT);row.addView(value);
  gap(row,6);row.addView(icon(R.drawable.ic_next,MUTE),dp(18),dp(18));
  tap(row,()->new AlertDialog.Builder(this).setTitle(label)
   .setSingleChoiceItems(values,settings.getInt(key,first)-first,(d,i)->{
    settings.edit().putInt(key,first+i).apply();value.setText(values[i]);
    applyDownloadLimits();d.dismiss();
   }).setNegativeButton("Cancel",null).show());
 }
 View settingsPage(){
  SettingsIndex indexPage=new SettingsIndex(this);
  indexPage.appearance();
  LinearLayout general=card(indexPage.group("Browser","text size zoom search engine DuckDuckGo Google Bing toolbar customize buttons swipe actions")),search=layout(false);general.addView(search);
  search.setMinimumHeight(dp(52));
  flex(search,bold("Search engine",16,WHITE));
  engineLabel=txt(engines[engine()],14,MINT);search.addView(engineLabel,-2,-2);
  gap(search,4);search.addView(icon(R.drawable.ic_next,MUTE),dp(18),dp(18));
  tap(search,()->new AlertDialog.Builder(this).setTitle("Search engine")
   .setSingleChoiceItems(engines,engine(),(dialog,index)->{
    settings.edit().putInt("engine",index).apply();engineLabel.setText(engines[index]);dialog.dismiss();
   }).show());
  divider(general);
  toggle(general,"Larger page text","Increase web text size to 125%",settings.getBoolean("large",false),enabled->{
   settings.edit().putBoolean("large",enabled).apply();
   for(Tab t:tabs)if(t.web!=null)t.web.getSettings().setTextZoom(enabled?125:100);
  });
  divider(general);
  LinearLayout tbRow=layout(false);general.addView(tbRow,-1,-2);tbRow.setMinimumHeight(dp(56));
  flex(tbRow,bold("Customize toolbar",16,WHITE));
  tbRow.addView(icon(R.drawable.ic_next,MUTE),dp(18),dp(18));
  tap(tbRow,()->{if(browserBar!=null)browserBar.customize();});
  LinearLayout transfers=card(indexPage.group("Downloads","network storage directory location bandwidth parallel connections wifi transfer"));
  downloadChoice(transfers,"Simultaneous downloads","simultaneous",1,new String[]{"1","2","3","4"});
  divider(transfers);
  downloadChoice(transfers,"Threads per download","threads",0,new String[]{"Auto","1","2","3","4","5","6","7","8"});
  divider(transfers);
  toggle(transfers,"Wi-Fi only","Pause downloads on metered or mobile data",DownloadPrefs.wifiOnly(this),on->DownloadPrefs.setWifiOnly(getApplicationContext(),on));
  divider(transfers);
  toggle(transfers,"Resume after restart","Restart unfinished active downloads when device boots",ResumeAfterBoot.enabled(this),on->ResumeAfterBoot.enable(getApplicationContext(),on));
  divider(transfers);
  toggle(transfers,"Folders by file type","Sort saved files into Video, Audio, Documents, Archives, Images or Other",DownloadPrefs.typeFolders(this),on->DownloadPrefs.setTypeFolders(getApplicationContext(),on));
  divider(transfers);
  LinearLayout spdRow=layout(false);transfers.addView(spdRow,-1,-2);spdRow.setMinimumHeight(dp(56));
  flex(spdRow,bold("Speed limit",16,WHITE));
  speedLabel=txt(speedLabelText(DownloadPrefs.speedLimitKbps(this)),15,MINT);spdRow.addView(speedLabel);
  gap(spdRow,6);spdRow.addView(icon(R.drawable.ic_next,MUTE),dp(18),dp(18));
  tap(spdRow,this::chooseSpeedLimit);
  divider(transfers);
  LinearLayout fldRow=layout(false);transfers.addView(fldRow,-1,-2);fldRow.setMinimumHeight(dp(56));
  flex(fldRow,bold("Storage folder",16,WHITE));
  folderLabel=txt(folderLabelText(),14,MINT);folderLabel.setMaxLines(1);folderLabel.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
  folderLabel.setMaxWidth(dp(132));
  fldRow.addView(folderLabel);gap(fldRow,6);fldRow.addView(icon(R.drawable.ic_next,MUTE),dp(18),dp(18));
  tap(fldRow,this::chooseFolder);
  divider(transfers);gap(transfers,10);
  transfers.addView(txt("Auto uses up to 4 threads for files and 6 for streams. Speed and folder changes apply to new or resumed downloads.",13,MUTE));
  LinearLayout backupRow=layout(false);
  flex(backupRow,button("Export backup",false,this::exportBackup));gap(backupRow,8);
  flex(backupRow,button("Import backup",false,this::importBackup));
  LinearLayout net=card(indexPage.group("Network","DNS over HTTPS DoH provider Cloudflare Google Quad9"));
  LinearLayout dnsRow=layout(false);net.addView(dnsRow,-1,-2);dnsRow.setMinimumHeight(dp(56));
  flex(dnsRow,bold("Custom DNS",16,WHITE));
  dnsLabel=txt(Doh.summary(this),14,MINT);dnsRow.addView(dnsLabel,-2,-2);
  gap(dnsRow,6);dnsRow.addView(icon(R.drawable.ic_next,MUTE),dp(18),dp(18));
  tap(dnsRow,this::chooseDns);
  gap(net,4);
  net.addView(txt("Applies to Harbor's direct downloads, HLS fetches, YouTube probes and filter updates. WebView browsing and yt-dlp use your device DNS.",13,MUTE));
  gap(net,10);
  net.addView(button("Open system network settings",false,this::openNetworkSettings),-1,-2);
  LinearLayout privacy=card(indexPage.group("Privacy","clear data browser history site cookies banners security lock biometric fingerprint PIN password"));
  LinearLayout body=indexPage.group("Ad blocking","privacy filters shield protection adblock updates domains exceptions whitelist tracker blocking");
  LinearLayout protection=card(body);
  toggle(protection,"Block ads & trackers","Applies unless paused for a site",blocking,enabled->{
   blocking=enabled;settings.edit().putBoolean("block",enabled).apply();applyProtection();
  });
  toggle(privacy,"Hide cookie banners","Hide common consent pop-ups without accepting them",PrivacyTools.hideConsent(this),enabled->{
   PrivacyTools.setHideConsent(getApplicationContext(),enabled);applyProtection();
  });
  divider(privacy);
  toggle(privacy,"Upgrade HTTP links","Try HTTPS for typed HTTP addresses. Unencrypted connections stay disabled.",PrivacyTools.httpsOnly(this),enabled->{
   PrivacyTools.setHttpsOnly(getApplicationContext(),enabled);
  });
  divider(privacy);
  toggle(privacy,"Auto-clear on exit","Clear history, saved tabs, cookies and site storage when closing Harbor",PrivacyTools.clearOnExit(this),enabled->{
   PrivacyTools.setClearOnExit(getApplicationContext(),enabled);
  });
  divider(privacy);
  addLockToggle(privacy,"App lock","Require biometric or device PIN when opening Harbor",true);
  divider(privacy);
  addLockToggle(privacy,"Lock private tabs & settings","Require unlock before opening Private tabs or Settings",false);
  divider(protection);
  LinearLayout levels=layout(false);gap(protection,8);protection.addView(levels,-1,-2);
  TextView standard=button("Standard",false,()->{}),strong=button("Strict",false,()->{});
  flex(levels,standard);gap(levels,8);flex(levels,strong);
  TextView description=txt("",13,MUTE);gap(protection,8);protection.addView(description);
  Runnable redraw=()->{
   standard.setSelected(!strict);strong.setSelected(strict);
   for(TextView v:new TextView[]{standard,strong}){
    v.setTextColor(v.isSelected()?INK:MUTE);box(v,v.isSelected()?MINT:LINE,12);
   }
   description.setText(strict?"Light + Pro mini, pop-up blocking and ad hiding":"Light domain filters only");
  };
  redraw.run();
  for(TextView v:new TextView[]{standard,strong})tap(v,()->{
   strict=v==strong;settings.edit().putBoolean("strict",strict).apply();
   redraw.run();applyProtection();
  });
  gap(protection,12);divider(protection);
  toggle(protection,"Daily updates","Automatically refresh when online",Updates.automatic(this),enabled->{
   Updates.setAutomatic(getApplicationContext(),enabled);renderStatus();
  });
  divider(protection);gap(protection,14);
  protection.addView(bold("HaGeZi filters",17,WHITE));gap(protection,5);
  filterInfo=txt("",14,MUTE);protection.addView(filterInfo);gap(protection,8);
  filterStatus=txt("",14,MINT);filterStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
  protection.addView(filterStatus);gap(protection,12);
  updateButton=button("Update now",true,()->{Updates.refresh(getApplicationContext(),true);renderStatus();});
  protection.addView(updateButton,-1,-2);gap(body,16);
  body.addView(button("Blocked domains",false,this::editDomains),-1,-2);
  gap(body,10);
  body.addView(button("Custom CSS rules",false,this::editCustomCss),-1,-2);
  gap(body,10);
  body.addView(button("Site exceptions",false,()->{
   LinkedHashMap<String,Integer> entries=new LinkedHashMap<>();
   for(String ex:exceptions)entries.put(ex,SITE_OFF);
   for(Map.Entry<String,Integer> e:siteModes.entrySet())entries.put(e.getKey(),e.getValue());
   if(entries.isEmpty()){note("Tap the shield on a page to set per-site controls");return;}
   String[] hosts=entries.keySet().toArray(new String[0]);
   String[] labels=new String[hosts.length];
   for(int i=0;i<hosts.length;i++){
    int m=entries.get(hosts[i]);
    String tag=m==SITE_STANDARD?"Standard":m==SITE_STRICT?"Strict":"Allowed / Off";
    labels[i]=hosts[i]+" · "+tag;
   }
   new AlertDialog.Builder(this).setTitle("Tap a host to reset to default").setItems(labels,(d,i)->{
    String h=hosts[i];
    if(siteModes.containsKey(h))setSiteMode(h,SITE_DEFAULT);
    else setException(h,false);
    note("Reset "+h+" to default");
   }).show();
  }),-1,-2);
  gap(privacy,10);
  privacy.addView(button("Clear browsing data",false,()->new AlertDialog.Builder(this)
    .setTitle("Clear browsing data?").setMessage("Close all tabs and remove saved tabs, browsing history, cookies, WebView site storage and cached pages? This can sign you out. Bookmarks, downloads and settings stay.")
    .setNegativeButton("Cancel",null).setPositiveButton("Clear",(d,i)->{
     History.clear(getApplicationContext());
     SavedTabs.clear(getApplicationContext());
     CookieManager.getInstance().removeAllCookies(null);WebStorage.getInstance().deleteAllData();current.web.clearCache(true);
     stage.removeAllViews();current=null;
     for(Tab t:tabs)t.dispose();
     tabs.clear();add();
     note("Tabs closed and browsing data cleared");
    }).show()),-1,-2);
  LinearLayout backup=card(indexPage.group("Backup","bookmarks transfer export import restore JSON settings"));
  backup.addView(txt("Save your main preferences and HTTPS bookmarks. Downloads, tabs and browsing history stay on this device.",14,MUTE));
  gap(backup,12);backup.addView(backupRow,-1,-2);
  return indexPage.finish();
 }
 void addLockToggle(LinearLayout card,String title,String hint,boolean isAppLock){
  LinearLayout row=layout(false),copy=layout(true);pad(row,0,12);
  copy.addView(bold(title,16,WHITE));gap(copy,3);copy.addView(txt(hint,13,MUTE));
  copy.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
  flex(row,copy);gap(row,8);
  Switch sw=new Switch(this);
  boolean initial=isAppLock?AppLock.lockOnResume(this):AppLock.lockSensitive(this);
  sw.setChecked(initial);sw.setContentDescription(title+". "+hint);tintSwitch(sw);
  sw.setMinimumHeight(dp(48));sw.setMinimumWidth(dp(48));
  boolean[] busy=new boolean[1];
  sw.setOnCheckedChangeListener((v,value)->{
   if(busy[0])return;
   if(value){
    if(!AppLock.canAuthenticate(this)){
     busy[0]=true;sw.setChecked(false);busy[0]=false;
     new AlertDialog.Builder(this).setTitle("No screen lock set")
      .setMessage("Set a device PIN, pattern, password, or biometric lock in Android Settings before enabling "+title+".")
      .setPositiveButton("Open Settings",(d,i)->{
       suppressNextLock=true;
       try{startActivity(new Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS));}
       catch(Exception e){try{startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));}catch(Exception ignored){}}
      }).setNegativeButton("Cancel",null).show();
     return;
    }
    if(isAppLock)AppLock.setLockOnResume(getApplicationContext(),true);
    else{AppLock.setLockSensitive(getApplicationContext(),true);sensitiveUnlocked=true;}
   }else{
    busy[0]=true;sw.setChecked(true);busy[0]=false;
    if(authInFlight)return;
    authInFlight=true;
    pendingUnlockAction=()->{
     if(isAppLock)AppLock.setLockOnResume(getApplicationContext(),false);
     else AppLock.setLockSensitive(getApplicationContext(),false);
     busy[0]=true;sw.setChecked(false);busy[0]=false;
     note(title+" turned off");
    };
    AppLock.prompt(this,"Disable "+title,"Confirm your identity to turn off this lock",REQ_UNLOCK,
     this::onUnlockSuccess,
     ()->{authInFlight=false;pendingUnlockAction=null;});
   }
  });
  row.addView(sw,-2,-2);row.setOnClickListener(v->sw.toggle());
  row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);card.addView(row,-1,-2);
 }
 void toggle(LinearLayout card,String title,String hint,boolean on,java.util.function.Consumer<Boolean> changed){
  LinearLayout row=layout(false),copy=layout(true);pad(row,0,12);
  copy.addView(bold(title,16,WHITE));gap(copy,3);copy.addView(txt(hint,13,MUTE));
  copy.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
  flex(row,copy);gap(row,8);
  Switch sw=new Switch(this);sw.setChecked(on);sw.setContentDescription(title+". "+hint);tintSwitch(sw);
  sw.setMinimumHeight(dp(48));sw.setMinimumWidth(dp(48));
  sw.setOnCheckedChangeListener((v,value)->changed.accept(value));
  row.addView(sw,-2,-2);row.setOnClickListener(v->sw.toggle());
  row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);card.addView(row,-1,-2);
 }
 void setIfChanged(TextView v,String s){if(!s.contentEquals(v.getText()))v.setText(s);}
 void renderStatus(){
  SharedPreferences p=Updates.prefs(this);
  long last=p.getLong("success",0);
  String when=last==0?"Never":java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM,java.text.DateFormat.SHORT).format(new Date(last));
  setIfChanged(filterInfo,String.format(Locale.getDefault(),"Light %,d  ·  Pro mini %,d  ·  Built in %d\nLast full update · %s",Feed.active.size(),Feed.pro.size(),Rules.denied.length,when));
  boolean busy=Updates.busy;
  String error=p.getString("error",p.getBoolean("failed",false)?"Last update failed. Try again.":"");
  String status=busy?Updates.progress:!error.isEmpty()?error:Updates.outcome;
  if(status.isEmpty())status=Feed.active.isEmpty()?"Using built-in rules":"Filters ready";
  if(!busy&&!Updates.scheduling&&Updates.automatic(this)&&!Updates.scheduled)status+="\nDaily job unavailable. Update manually.";
  filterStatus.setTextColor(!busy&&!error.isEmpty()?WARN:MINT);
  setIfChanged(filterStatus,status);
  if(dnsLabel!=null)setIfChanged(dnsLabel,Doh.summary(this));
  if(speedLabel!=null)setIfChanged(speedLabel,speedLabelText(DownloadPrefs.speedLimitKbps(this)));
  if(folderLabel!=null)setIfChanged(folderLabel,folderLabelText());
  updateButton.setEnabled(!busy);updateButton.setAlpha(busy?0.72f:1f);
  setIfChanged(updateButton,busy?"Updating…":"Update now");
 }
 String speedLabelText(int kbps){
  if(kbps<=0)return "Unlimited";
  return kbps>=1024?(kbps/1024)+" MB/s":kbps+" KB/s";
 }
 String folderLabelText(){
  String f=DownloadPrefs.folderUri(this);
  if(f.isEmpty())return "Downloads (default)";
  try{
   String seg=Uri.parse(f).getLastPathSegment();
   if(seg!=null&&seg.contains(":"))seg=seg.substring(seg.lastIndexOf(':')+1);
   return seg!=null&&!seg.isEmpty()?seg:"Custom folder";
  }catch(Exception e){return "Custom folder";}
 }
 void chooseSpeedLimit(){
  int[] presets=DownloadPrefs.SPEED_LIMITS;
  String[] labels=new String[presets.length];
  int cur=0;
  int saved=DownloadPrefs.speedLimitKbps(this);
  for(int i=0;i<presets.length;i++){
   labels[i]=speedLabelText(presets[i]);
   if(presets[i]==saved)cur=i;
  }
  new AlertDialog.Builder(this).setTitle("Speed limit")
   .setSingleChoiceItems(labels,cur,(d,i)->{
    DownloadPrefs.setSpeedLimitKbps(getApplicationContext(),presets[i]);
    if(speedLabel!=null)speedLabel.setText(labels[i]);
    d.dismiss();
   }).setNegativeButton("Cancel",null).show();
 }
 void chooseFolder(){
  new AlertDialog.Builder(this).setTitle("Storage folder")
   .setMessage("Current: "+folderLabelText()+"\n\nChoose a custom folder using Android's file picker, or reset to the default Downloads folder.")
   .setPositiveButton("Choose folder…",(d,i)->{
    try{
     Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
     intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
     suppressNextLock=true;
     startActivityForResult(intent,REQ_FOLDER);
    }catch(Exception e){note("Folder picker unavailable on this device");}
   })
   .setNeutralButton("Reset to Downloads",(d,i)->{
    DownloadPrefs.setFolderUri(getApplicationContext(),"");
    if(folderLabel!=null)folderLabel.setText(folderLabelText());
    note("Using default Downloads folder");
   })
   .setNegativeButton("Cancel",null).show();
 }
 void chooseDns(){
  String[] options={"System default","Cloudflare","Google","Quad9","Custom DoH URL…"};
  int cur=Doh.mode(this);
  new AlertDialog.Builder(this).setTitle("Custom DNS (DoH)")
   .setSingleChoiceItems(options,cur,(d,i)->{
    d.dismiss();
    if(i==Doh.MODE_CUSTOM){editCustomDns();return;}
    Doh.save(getApplicationContext(),i,Doh.customUrl(this));
    if(dnsLabel!=null)dnsLabel.setText(Doh.summary(this));
    note("DNS set to "+Doh.summary(this));
   }).setNegativeButton("Cancel",null).show();
 }
 void editCustomDns(){
  EditText input=new EditText(this);input.setSingleLine();input.setInputType(17);
  input.setHint("https://dns.example.org/dns-query");
  input.setText(Doh.customUrl(this));
  AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Custom DoH URL")
   .setMessage("Enter an HTTPS DNS-over-HTTPS endpoint (RFC 8484). Private or loopback addresses are blocked.")
   .setView(input).setPositiveButton("Save",null).setNegativeButton("Cancel",null).show();
  dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
   String clean=Doh.validateUrl(input.getText().toString());
   if(clean.isEmpty()){input.setError("Enter a valid HTTPS DoH URL");return;}
   try{
    Doh.save(getApplicationContext(),Doh.MODE_CUSTOM,clean);
    if(dnsLabel!=null)dnsLabel.setText(Doh.summary(this));
    dialog.dismiss();note("Custom DNS saved");
   }catch(IllegalArgumentException e){input.setError(e.getMessage());}
  });
 }
 void openNetworkSettings(){
  suppressNextLock=true;
  try{startActivity(new Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS));}
  catch(Exception e){
   try{startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));}
   catch(Exception ignored){note("Open device Settings → Network & internet");}
  }
 }
 void editCustomCss(){
  EditText input=new EditText(this);input.setMinLines(4);input.setMaxLines(8);
  input.setHint(".promo-banner\n#newsletter-popup");
  input.setText(PrivacyTools.customCss(this));
  input.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
  AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Custom CSS rules")
   .setMessage("One CSS selector per line to hide on pages when blocking is on. Up to "+PrivacyTools.MAX_SELECTORS+" selectors. Leave blank to clear.")
   .setView(input).setPositiveButton("Save",null).setNegativeButton("Cancel",null).show();
  dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
   try{
    List<String> valid=PrivacyTools.validateSelectors(input.getText().toString());
    PrivacyTools.setCustomCss(getApplicationContext(),String.join("\n",valid));
    applyProtection();
    dialog.dismiss();note(valid.size()+" CSS rule"+(valid.size()==1?"":"s")+" saved");
   }catch(IllegalArgumentException bad){input.setError(bad.getMessage());}
  });
 }
 void exportBackup(){
  try{
   Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
    .setType("application/json").putExtra(Intent.EXTRA_TITLE,"harbor-backup.json");
   suppressNextLock=true;
   startActivityForResult(i,REQ_EXPORT);
  }catch(Exception e){note("File picker unavailable");}
 }
 void importBackup(){
  try{
   Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
    .setType("*/*");
   i.putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"application/json","text/plain","application/octet-stream"});
   suppressNextLock=true;
   startActivityForResult(i,REQ_IMPORT);
  }catch(Exception e){note("File picker unavailable");}
 }
 @Override
 protected void onActivityResult(int req,int res,Intent data){
  super.onActivityResult(req,res,data);
  if(req==REQ_UNLOCK){
   if(res==RESULT_OK)onUnlockSuccess();
   else{authInFlight=false;unlockCancelled=true;pendingUnlockAction=null;}
   return;
  }
  if(res!=RESULT_OK||data==null||data.getData()==null)return;
  Uri uri=data.getData();
  if(req==REQ_FOLDER){
   try{
    getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
    DownloadPrefs.setFolderUri(getApplicationContext(),uri.toString());
    if(folderLabel!=null)folderLabel.setText(folderLabelText());
    note("Custom download folder saved");
   }catch(Exception e){note("Could not persist folder access");}
  }else if(req==REQ_EXPORT){
   try{
    SharedPreferences bmPrefs=getSharedPreferences("bookmarks",0);
    List<String[]> bms=new ArrayList<>();
    for(Map.Entry<String,?> e:bmPrefs.getAll().entrySet())bms.add(new String[]{String.valueOf(e.getValue()),e.getKey()});
    String json=BrowserTools.exportBackupJson(getApplicationContext(),bms,settings,Doh.prefs(this),getSharedPreferences(DownloadPrefs.PREFS,0));
    try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){
     if(out==null)throw new IOException();
     out.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    note("Backup exported ("+bms.size()+" bookmarks)");
   }catch(Exception e){note("Could not export backup");}
  }else if(req==REQ_IMPORT){
   try{
    ByteArrayOutputStream buf=new ByteArrayOutputStream();
    try(InputStream in=getContentResolver().openInputStream(uri)){
     if(in==null)throw new IOException();
     byte[] chunk=new byte[8192];int n,total=0;
     while((n=in.read(chunk))!=-1){
      total+=n;
      if(total>BrowserTools.MAX_BACKUP_BYTES)throw new IllegalArgumentException("Backup exceeds 256 KB limit");
      buf.write(chunk,0,n);
     }
    }
    String json=buf.toString("UTF-8");
    BrowserTools.ImportResult r=BrowserTools.importBackupJson(json,getApplicationContext(),settings,Doh.prefs(this),getSharedPreferences(DownloadPrefs.PREFS,0));
    if(!r.bookmarks.isEmpty()){
     SharedPreferences.Editor ed=getSharedPreferences("bookmarks",0).edit();
     for(String[] pair:r.bookmarks)ed.putString(pair[1],pair[0]);
     ed.apply();
    }
    blocking=settings.getBoolean("block",true);
    strict=settings.getBoolean("strict",true);
    custom=new HashSet<>(settings.getStringSet("custom",Collections.emptySet()));
    exceptions=new HashSet<>(settings.getStringSet("exceptions",Collections.emptySet()));
    Doh.load(getApplicationContext());
    applyDownloadLimits();
    boolean largeText=settings.getBoolean("large",false);
    for(Tab t:tabs)if(t.web!=null)t.web.getSettings().setTextZoom(largeText?125:100);
    applyProtection();
    pages.removeView(screens[2]);
    screens[2]=settingsPage();
    pages.addView(screens[2],-1,-1);
    screens[2].setVisibility(screen==2?View.VISIBLE:View.GONE);
    if(screen==2)renderStatus();
    note(r.summary());
   }catch(Exception e){note("Import failed: "+(e.getMessage()!=null?e.getMessage():"Invalid file"));}
  }
 }
 volatile Set<String> custom=Collections.emptySet();
 void editDomains(){
  EditText input=new EditText(this);input.setMinLines(4);input.setMaxLines(8);
  input.setHint("ads.example.org");input.setText(String.join("\n",new TreeSet<>(custom)));
  input.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
  AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Blocked domains")
   .setMessage("One domain per line. Blocks resources from this host and its subdomains in both modes. Site exceptions take priority. Leave blank to reset.")
   .setView(input).setPositiveButton("Save",null).setNegativeButton("Cancel",null).show();
  dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
   try{
    custom=Protection.parse(input.getText().toString());
    settings.edit().putStringSet("custom",custom).apply();
    dialog.dismiss();note(custom.size()+" custom domains. Reload open pages to apply.");
   }catch(IllegalArgumentException bad){input.setError(bad.getMessage());}
  });
 }
 void printPage(){
  if(current.home){note("Open a page to print");return;}
  try{
   android.print.PrintManager manager=getSystemService(android.print.PrintManager.class);
   if(manager==null)throw new IllegalStateException();
   String title="Harbor page";
   manager.print(title,current.web.createPrintDocumentAdapter(title),new android.print.PrintAttributes.Builder().build());
  }catch(RuntimeException e){note("Printing is unavailable on this device");}
 }
 void showHistory(){
  LinearLayout container=layout(true);pad(container,16,12);
  ScrollView scroll=new ScrollView(this);scroll.addView(container,-1,-2);
  AlertDialog[] ref=new AlertDialog[1];
  Runnable[] rebuild=new Runnable[1];
  rebuild[0]=()->{
   container.removeAllViews();
   List<History.Entry> entries=History.list(getApplicationContext());
   if(entries.isEmpty()){
    TextView empty=txt("Pages you visit in Harbor will appear here.",15,MUTE);
    pad(empty,8,20);empty.setGravity(Gravity.CENTER);container.addView(empty,-1,-2);
    return;
   }
   java.text.DateFormat df=java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.SHORT);
   for(History.Entry e:entries){
    LinearLayout row=layout(false);box(row,CARD,14);pad(row,12,8);
    LinearLayout copy=layout(true);flex(row,copy);
    String title=e.title.isEmpty()?host(e.url):e.title;
    TextView t1=bold(title,14,WHITE);t1.setMaxLines(1);t1.setEllipsize(android.text.TextUtils.TruncateAt.END);
    copy.addView(t1,-1,-2);
    String sub=host(e.url)+(e.time>0?"  ·  "+df.format(new Date(e.time)):"");
    TextView t2=txt(sub,12,MUTE);t2.setMaxLines(1);t2.setEllipsize(android.text.TextUtils.TruncateAt.END);
    copy.addView(t2,-1,-2);
    tap(row,()->{if(ref[0]!=null)ref[0].dismiss();show(0);go(e.url);});
    ImageView del=icon(R.drawable.ic_close,MUTE);del.setContentDescription("Remove from history");
    pad(del,12,12);box(del,0,16);
    tap(del,()->{History.remove(getApplicationContext(),e.url);rebuild[0].run();});
    row.addView(del,dp(44),dp(44));
    container.addView(row,-1,-2);gap(container,8);
   }
  };
  rebuild[0].run();
  AlertDialog dialog=new AlertDialog.Builder(this).setTitle("History").setView(scroll)
   .setNeutralButton("Clear history",(d,i)->new AlertDialog.Builder(this)
    .setTitle("Clear browsing history?").setMessage("Remove all visited pages from Harbor's history? Bookmarks, downloads and open tabs stay.")
    .setNegativeButton("Cancel",null).setPositiveButton("Clear",(x,j)->{
     History.clear(getApplicationContext());note("Browsing history cleared");
    }).show())
   .setNegativeButton("Done",null).create();
  ref[0]=dialog;
  dialog.show();
 }
 static final class ClosedTab {
  final String url,title,group;
  final int index;
  ClosedTab(String url,String title,String group,int index){this.url=url;this.title=title;this.group=group==null?"":group;this.index=index;}
 }
 void assignGroup(Tab t,Runnable after){
  if(t.incognito){note("Private tabs aren't grouped");return;}
  LinkedHashSet<String> names=new LinkedHashSet<>();
  for(Tab other:tabs)if(!other.incognito&&!other.group.isEmpty())names.add(other.group);
  ArrayList<String> items=new ArrayList<>(names);
  items.add("+ New group…");
  if(!t.group.isEmpty())items.add("Remove from group");
  new AlertDialog.Builder(this).setTitle("Tab group")
   .setItems(items.toArray(new String[0]),(d,i)->{
    String pick=items.get(i);
    if("+ New group…".equals(pick)){
     EditText input=new EditText(this);input.setSingleLine();input.setHint("Work, Reading, Video…");
     input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(SavedTabs.GROUP_LIMIT)});
     new AlertDialog.Builder(this).setTitle("New group").setView(input)
      .setPositiveButton("Save",(x,j)->{
       String g=input.getText().toString().trim();
       if(g.isEmpty())return;
       t.group=g;persistTabs();after.run();
      }).setNegativeButton("Cancel",null).show();
    }else if("Remove from group".equals(pick)){
     t.group="";persistTabs();after.run();
    }else{
     t.group=pick;persistTabs();after.run();
    }
   }).setNegativeButton("Cancel",null).show();
 }
 void editGroupName(String groupName,Runnable after){
  new AlertDialog.Builder(this).setTitle(groupName)
   .setItems(new String[]{"Rename group","Ungroup all"},(d,i)->{
    if(i==0){
     EditText input=new EditText(this);input.setSingleLine();input.setText(groupName);
     input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(SavedTabs.GROUP_LIMIT)});
     new AlertDialog.Builder(this).setTitle("Rename group").setView(input)
      .setPositiveButton("Save",(x,j)->{
       String next=input.getText().toString().trim();
       if(next.isEmpty())return;
       for(Tab t:tabs)if(groupName.equals(t.group))t.group=next;
       if(collapsedGroups.remove(groupName))collapsedGroups.add(next);
       if(groupName.equals(tabGroupFilter))tabGroupFilter=next;
       persistTabs();after.run();
      }).setNegativeButton("Cancel",null).show();
    }else{
     for(Tab t:tabs)if(groupName.equals(t.group))t.group="";
     collapsedGroups.remove(groupName);
     if(groupName.equals(tabGroupFilter))tabGroupFilter="";
     persistTabs();after.run();
    }
   }).setNegativeButton("Cancel",null).show();
 }
 View buildTabCard(Tab t,ArrayDeque<ClosedTab> closed,AlertDialog[] ref,Runnable[] rebuild){
  boolean active=t==current;
  LinearLayout card=layout(true);box(card,active?TEAL:CARD,16);pad(card,8,8);
  View thumbnail;
  if(t.incognito){
   thumbnail=icon(R.drawable.ic_shield,MUTE);pad(thumbnail,18,18);box(thumbnail,LINE,10);
  }else if(t.home){
   thumbnail=new Coast();
  }else if(t.preview!=null){
   ImageView preview=new ImageView(this);preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
   preview.setImageBitmap(t.preview);box(preview,LINE,10);preview.setClipToOutline(true);thumbnail=preview;
  }else{
   thumbnail=icon(R.drawable.ic_globe,active?MINT:MUTE);pad(thumbnail,18,18);box(thumbnail,LINE,10);
  }
  card.addView(thumbnail,-1,dp(92));gap(card,8);
  LinearLayout footer=layout(false);
  LinearLayout copy=layout(true);flex(footer,copy);
  String urlNow=t.tabUrl();
  String pageTitle=t.tabTitle();
  if(pageTitle==null||pageTitle.trim().isEmpty())pageTitle=t.home?"Harbor":host(urlNow);
  if(pageTitle==null||pageTitle.isEmpty())pageTitle="New tab";
  TextView t1=bold(pageTitle,13,active?MINT:WHITE);
  t1.setMaxLines(1);t1.setEllipsize(android.text.TextUtils.TruncateAt.END);
  copy.addView(t1,-1,-2);
  String sub=t.home?(t.incognito?"Private tab":"New tab"):(t.incognito?"Private · ":"")+(t.pendingUrl!=null?"Saved · ":"")+host(urlNow);
  TextView t2=txt(sub.isEmpty()?"Tab":sub,11,MUTE);
  t2.setMaxLines(1);t2.setEllipsize(android.text.TextUtils.TruncateAt.END);
  copy.addView(t2,-1,-2);
  final String finalTitle=pageTitle;
  ImageView closeBtn=icon(R.drawable.ic_close,active?MINT:MUTE);
  closeBtn.setContentDescription("Close "+finalTitle);
  pad(closeBtn,8,8);box(closeBtn,0,14);
  tap(closeBtn,()->{
   String liveUrl=t.tabUrl();
   if(!t.home&&!t.incognito&&Transfer.safePage(liveUrl))closed.addFirst(new ClosedTab(liveUrl,finalTitle,t.group,tabs.indexOf(t)));
   close(t);rebuild[0].run();
  });
  footer.addView(closeBtn,dp(36),dp(36));
  card.addView(footer,-1,-2);
  tap(card,()->{
   if(t.incognito&&AppLock.lockSensitive(this)&&!sensitiveUnlocked&&AppLock.canAuthenticate(this)){
    if(ref[0]!=null)ref[0].dismiss();
    runWithSensitiveLock(()->select(t));return;
   }
   select(t);if(ref[0]!=null)ref[0].dismiss();
  });
  card.setOnLongClickListener(v->{assignGroup(t,rebuild[0]);return true;});
  return card;
 }
 void addTabGrid(LinearLayout container,List<Tab> list,ArrayDeque<ClosedTab> closed,AlertDialog[] ref,Runnable[] rebuild){
  for(int i=0;i<list.size();i+=2){
   LinearLayout row=layout(false);
   flex(row,buildTabCard(list.get(i),closed,ref,rebuild));
   gap(row,8);
   if(i+1<list.size())flex(row,buildTabCard(list.get(i+1),closed,ref,rebuild));
   else flex(row,new Space(this));
   container.addView(row,-1,-2);gap(container,8);
  }
 }
 void tabMenu(){
  current.capturePreview();
  LinearLayout container=layout(true);pad(container,14,10);
  ScrollView scroll=new ScrollView(this);scroll.addView(container,-1,-2);
  ArrayDeque<ClosedTab> closed=new ArrayDeque<>();
  AlertDialog[] ref=new AlertDialog[1];
  Runnable[] rebuild=new Runnable[1];
  rebuild[0]=()->{
   container.removeAllViews();
   LinearLayout topRow=layout(false);
   flex(topRow,button("+ New tab",true,()->{add();if(ref[0]!=null)ref[0].dismiss();}));
   gap(topRow,6);
   topRow.addView(button("Private",false,()->{if(ref[0]!=null)ref[0].dismiss();addPrivate();}),-2,-2);
   if(!closed.isEmpty()){
    gap(topRow,6);
    String undoLabel=closed.size()>1?"Undo ("+closed.size()+")":"Undo";
    topRow.addView(button(undoLabel,false,()->{
     if(tabs.size()>=12){note("Tab limit reached");return;}
     ClosedTab c=closed.pollFirst();
     if(c==null)return;
     Tab restored=new Tab(c.url,c.title,c.group);
     tabs.add(Math.max(0,Math.min(c.index,tabs.size())),restored);
     persistTabs();sync();rebuild[0].run();
    }),-2,-2);
   }
   container.addView(topRow,-1,-2);
   gap(container,10);
   LinkedHashMap<String,List<Tab>> grouped=new LinkedHashMap<>();
   List<Tab> ungrouped=new ArrayList<>();
   for(Tab t:new ArrayList<>(tabs)){
    if(!t.incognito&&!t.group.isEmpty())grouped.computeIfAbsent(t.group,k->new ArrayList<>()).add(t);
    else ungrouped.add(t);
   }
   if(!tabGroupFilter.isEmpty()&&!grouped.containsKey(tabGroupFilter))tabGroupFilter="";
   if(!grouped.isEmpty()){
    HorizontalScrollView rail=new HorizontalScrollView(this);
    LinearLayout chips=layout(false);rail.addView(chips);
    ArrayList<String> keys=new ArrayList<>();keys.add("");keys.addAll(grouped.keySet());
    for(String key:keys){
     boolean sel=tabGroupFilter.equals(key);
     TextView chip=button(key.isEmpty()?"All":key,false,()->{tabGroupFilter=key;rebuild[0].run();});
     pad(chip,12,6);chip.setTextColor(sel?INK:MUTE);box(chip,sel?MINT:CARD,14);
     chips.addView(chip,-2,-2);gap(chips,6);
    }
    container.addView(rail,-1,-2);gap(container,10);
    for(Map.Entry<String,List<Tab>> e:grouped.entrySet()){
     String g=e.getKey();
     if(!tabGroupFilter.isEmpty()&&!tabGroupFilter.equals(g))continue;
     boolean col=collapsedGroups.contains(g);
     LinearLayout hdr=layout(false);box(hdr,CARD,12);pad(hdr,12,8);
     flex(hdr,bold((col?"▸  ":"▾  ")+g+"  ·  "+e.getValue().size(),13,MINT));
     TextView editBtn=txt("Edit",12,MUTE);pad(editBtn,8,4);
     tap(editBtn,()->editGroupName(g,rebuild[0]));
     hdr.addView(editBtn,-2,-2);
     tap(hdr,()->{if(!collapsedGroups.add(g))collapsedGroups.remove(g);rebuild[0].run();});
     container.addView(hdr,-1,-2);gap(container,6);
     if(!col)addTabGrid(container,e.getValue(),closed,ref,rebuild);
    }
    if(tabGroupFilter.isEmpty()&&!ungrouped.isEmpty()){
     container.addView(bold("Open tabs",12,MUTE),-1,-2);gap(container,6);
     addTabGrid(container,ungrouped,closed,ref,rebuild);
    }
   }else{
    addTabGrid(container,ungrouped,closed,ref,rebuild);
   }
  };
  rebuild[0].run();
  AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Tabs · Hold card to group").setView(scroll)
   .setNeutralButton("Toolbar",(d,i)->{if(browserBar!=null)browserBar.customize();})
   .setPositiveButton("Print / PDF",(d,i)->printPage())
   .setNegativeButton("Done",null).create();
  ref[0]=dialog;
  dialog.show();
 }
 class Tab {
  WebView web; // Restored tabs hold metadata only until selected.
  final java.util.concurrent.ConcurrentHashMap<String,String> found=new java.util.concurrent.ConcurrentHashMap<>();
  boolean home=true;
  String pendingUrl,savedTitle,requestedUrl,group="";
  volatile String site="";
  String tabUrl(){
   if(pendingUrl!=null)return pendingUrl;
   if(home)return "";
   if(web==null)return requestedUrl==null?"":requestedUrl;
   String u=web.getUrl();
   return u!=null&&!u.isEmpty()?u:(requestedUrl==null?"":requestedUrl);
  }
  String tabTitle(){
   if(savedTitle!=null&&!savedTitle.isEmpty())return savedTitle;
   if(home)return "Harbor";
   if(web==null)return host(tabUrl());
   String t=web.getTitle();
   return t!=null&&!t.isEmpty()?t:host(tabUrl());
  }
  final java.util.concurrent.atomic.AtomicInteger rejected=new java.util.concurrent.atomic.AtomicInteger();
  final java.util.concurrent.atomic.AtomicBoolean updateBadge=new java.util.concurrent.atomic.AtomicBoolean();
  void recordBlock(){
   rejected.incrementAndGet();
   if(updateBadge.compareAndSet(false,true))timer.postDelayed(()->{
    updateBadge.set(false);
    if(screen==0&&current==this&&!home&&!disposed&&!isDestroyed())sync();
   },350);
  }
  final PrivacyTools.BlockedLog blockedLog=new PrivacyTools.BlockedLog();
  Bitmap preview;
  int lastBarY;
  // A small in-memory snapshot only. Never capture private pages or write previews to disk.
  void capturePreview(){
   if(incognito||home||pendingUrl!=null||web.getParent()!=stage||!web.isShown()||web.getWidth()<1||web.getHeight()<1)return;
   try{
    Bitmap image=Bitmap.createBitmap(204,144,Bitmap.Config.RGB_565);
    Canvas canvas=new Canvas(image);canvas.drawColor(CARD);
    float scale=Math.max(204f/web.getWidth(),144f/web.getHeight());
    canvas.scale(scale,scale);canvas.translate(-web.getScrollX(),-web.getScrollY());
    web.draw(canvas);preview=image;
   }catch(RuntimeException unavailable){preview=null;}
  }
  boolean desktop,incognito,darkMode;
  boolean filtering(){
   int m=siteMode(site);
   if(m==SITE_OFF)return false;
   if(m==SITE_STANDARD||m==SITE_STRICT)return true;
   return protectedSite(site);
  }
  boolean strong(){
   int m=siteMode(site);
   if(m==SITE_STANDARD)return false;
   if(m==SITE_STRICT)return true;
   if(m==SITE_OFF)return false;
   return strict&&filtering();
  }
  void applyPolicy(){
   web.getSettings().setSupportMultipleWindows(strong());
   web.evaluateJavascript(strong()?Protection.STRICT:Protection.CLEAR,null);
   if(filtering()){
    web.evaluateJavascript(PrivacyTools.hideConsent(Main.this)?PrivacyTools.CONSENT_CSS_SCRIPT:PrivacyTools.CONSENT_CLEAR_SCRIPT,null);
    try{
     List<String> sel=PrivacyTools.validateSelectors(PrivacyTools.customCss(Main.this));
     web.evaluateJavascript(PrivacyTools.customCssScript(sel),null);
    }catch(IllegalArgumentException ignored){}
   }else{
    web.evaluateJavascript(PrivacyTools.CONSENT_CLEAR_SCRIPT,null);
    web.evaluateJavascript(PrivacyTools.customCssScript(Collections.emptyList()),null);
   }
   web.evaluateJavascript(darkMode?BrowserTools.DARK_CSS_JS:BrowserTools.DARK_CLEAR_JS,null);
  }
  volatile Playback playback=new Playback();
  volatile int page;
  final Map<String,Long> lengths=new HashMap<>();
  long playerMs;
  boolean announced;
  int available(){
   int count=0;
   for(String k:found.values())if(!unsupported(k))count++;
   return count;
  }
  long expected(String u){
   return Math.max(lengths.getOrDefault(u,0L),playerMs);
  }
  boolean blockedUrl(Uri ru){
   if(ru==null||!filtering())return false;
   String rh=ru.getHost();
   if(rh!=null&&exceptions.contains(rh.toLowerCase(Locale.ROOT)))return false;
   return Protection.matches(custom,rh)||Rules.block(rh,strict)||
    (strict&&(Rules.intrusive(ru.getPath())||Rules.videoAd(rh,ru.getPath(),ru.getEncodedQuery())));
  }
  void report(String u,String k,long ms,boolean playing,boolean locked){
   if(home||isDestroyed()||!tabs.contains(this))return;
   if(!u.startsWith("blob:")&&blockedUrl(Uri.parse(u)))return;
   detect(u,k);
   if(!found.containsKey(u))return;
   if(locked){found.put(u,"Protected");if(current==this)sync();return;}
   if(ms>0&&ms<604800000L&&!"Audio".equals(k)){
    lengths.put(u,ms);
    if(playing)playerMs=ms;
   }
  }
  boolean directMp4(Uri uri){
   if(!"https".equals(uri.getScheme())||uri.getHost()==null||
      !uri.getHost().endsWith(".googlevideo.com")||!"/videoplayback".equals(uri.getPath()))return false;
   // Accept only already exposed, muxed progressive MP4 URLs as-is.
   String itag=uri.getQueryParameter("itag");
   return ("18".equals(itag)||"22".equals(itag))&&"video/mp4".equals(uri.getQueryParameter("mime"))
    &&uri.getQueryParameter("range")==null&&uri.getQueryParameter("sq")==null;
  }
  boolean segment(String u){
   if(u==null)return false;
   String path=u.contains("://")?Uri.parse(u).getPath():u;
   if(path==null)return false;
   path=path.toLowerCase(Locale.ROOT);
   return path.endsWith(".ts")||path.endsWith(".m4s")||path.endsWith(".cmfv")||path.endsWith(".cmfa")||path.endsWith(".fmp4");
  }
  void detect(String u,String kind){
   if(home||u.length()>8192||segment(u))return;
   if(found.containsKey(u)){
    if("HLS".equals(kind)&&!"Protected".equals(found.get(u)))found.put(u,kind);
    return;
   }
   if(u.startsWith("blob:"))kind="Blob";
   else if(!safe(u))return;
   else if(host(u).endsWith(".googlevideo.com")&&"/videoplayback".equals(Uri.parse(u).getPath())){
    if(!directMp4(Uri.parse(u)))return;
    kind="Video";
   }
   String type=Rules.type(u);
   if(!type.isEmpty()&&!"HLS".equals(kind))kind=type;
   if(kind.isEmpty())return;
   if(found.size()>=80){
    if(!"HLS".equals(kind))return;
    String evict=null;
    for(String key:found.keySet())if(!"HLS".equals(found.get(key))&&!"Protected".equals(found.get(key))){evict=key;break;}
    if(evict==null)return;
    found.remove(evict);
   }
   found.put(u,kind);
   if(this==current)sync();
   if(!announced&&("Video".equals(kind)||"HLS".equals(kind))){
    int generation=page;
    timer.postDelayed(()->{
     if(!announced&&generation==page&&current==this&&screen==0&&hasWindowFocus()&&
        (found.containsValue("Video")||found.containsValue("HLS"))){
      announced=true;note(YouTubeSources.videoId(tabUrl()).isEmpty()?"Video source found · Tap Media to review":"Tap YouTube to choose video quality");
     }
    },600);
   }
  }
  boolean disposed;
  void dispose(){
   if(disposed)return;
   disposed=true;if(web!=null)web.destroy();if(incognito)PrivateTabs.release();
  }
  Tab(String url,String title,String group){
   home=false;pendingUrl=url;savedTitle=title;this.group=group;site=host(url);
  }
  Tab(){this(false);}
  Tab(boolean isolated){createWeb(isolated);}
  void createWeb(boolean isolated){
   web=new WebView(Main.this);
   if(isolated){
    try{PrivateTabs.attach(web);incognito=true;}catch(RuntimeException e){web.destroy();throw e;}
   }
   WebSettings s=web.getSettings();
   s.setTextZoom(settings.getBoolean("large",false)?125:100);
   s.setJavaScriptEnabled(true);s.setDomStorageEnabled(true);
   s.setAllowFileAccess(false);s.setAllowContentAccess(false);
   s.setGeolocationEnabled(false);s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
   s.setBuiltInZoomControls(true);s.setDisplayZoomControls(false);
   CookieManager.getInstance().setAcceptThirdPartyCookies(web,false);
   if(androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)){
    try{
     Set<String> ytOrigins=new HashSet<>(Arrays.asList("https://youtube.com","https://*.youtube.com","https://youtube-nocookie.com","https://*.youtube-nocookie.com"));
     androidx.webkit.WebViewCompat.addDocumentStartJavaScript(web,Protection.YT_PRUNE,ytOrigins);
    }catch(Exception ignored){}
   }
   PlayerMonitor.install(web,this::report);
   web.setOnScrollChangeListener((v,x,y,oldX,oldY)->{
    if(current!=Tab.this||screen!=0||home)return;
    if(y<=dp(12)||y<lastBarY-dp(28)){
     compactToolbar(false);lastBarY=y;
    }else if(y>dp(100)&&y>lastBarY+dp(44)){
     compactToolbar(true);lastBarY=y;
    }else if(compactAddress.getVisibility()==View.VISIBLE)lastBarY=Math.max(lastBarY,y);
    else lastBarY=Math.min(lastBarY,y);
   });
   web.setFindListener((active,total,done)->{
    if(current==Tab.this&&findCount!=null)findCount.setText(total==0?"0/0":(active+1)+"/"+total);
   });
   web.setWebChromeClient(new WebChromeClient(){
    public boolean onCreateWindow(WebView v,boolean dialog,boolean gesture,android.os.Message result){
     if(strong())recordBlock();
     return false;
    }
    public void onProgressChanged(WebView v,int n){if(current==Tab.this)sync();}
    public void onReceivedTitle(WebView v,String title){
     if(home||isDestroyed()||!tabs.contains(Tab.this))return;
     if(title!=null&&!title.isEmpty())savedTitle=null;
     if(!incognito)History.updateTitle(getApplicationContext(),v.getUrl(),title);
    }
   });
   web.setWebViewClient(new WebViewClient(){
    public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){
     if(!safe(r.getUrl().toString()))return true;
     if(r.isForMainFrame()&&!r.hasGesture()&&strong()&&
        (Protection.matches(custom,r.getUrl().getHost())||Rules.block(r.getUrl().getHost(),true)||Rules.intrusive(r.getUrl().getPath()))){
      recordBlock();return true;
     }
     return false;
    }
    public void onPageStarted(WebView v,String url,Bitmap icon){
     preview=null;lastBarY=0;
     if(current==Tab.this){compactToolbar(false);mediaDocked=false;}
     site=host(url);rejected.set(0);blockedLog.clear();web.getSettings().setSupportMultipleWindows(strong());
     playback=new Playback();page++;found.clear();lengths.clear();playerMs=0;announced=false;if(current==Tab.this)sync();
    }
    public void doUpdateVisitedHistory(WebView v,String url,boolean reload){
     if(current==Tab.this&&!home&&!isDestroyed())sync();
    }
    public void onPageFinished(WebView v,String url){
     if(!tabs.contains(Tab.this)||isDestroyed()||home)return;
     String currentUrl=web.getUrl();
     if(currentUrl!=null&&!currentUrl.isEmpty()){requestedUrl=null;savedTitle=null;}
     site=host(currentUrl);applyPolicy();
     if(!incognito)History.record(getApplicationContext(),currentUrl,web.getTitle());
     persistTabs();
     if(current==Tab.this)sync();
    }
    public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest r){
     Uri ru=r.getUrl();
     if(!r.isForMainFrame()&&blockedUrl(ru)){
      recordBlock();
      blockedLog.record(ru.getHost());
      return blockedResponse(r,ru.getPath(),getBlankAd(Main.this));
     }
     int id=page;
     String u=ru.toString();
     if("GET".equals(r.getMethod())&&u.length()<=8192){
      String p=ru.getPath();
      boolean seg=segment(p!=null?p:"");
      String rt=Rules.type(u);
      boolean playerRequest=ru.getHost()!=null&&ru.getHost().endsWith(".googlevideo.com")&&
        "/videoplayback".equals(p);
      boolean maybeMedia=seg||!rt.isEmpty()||playerRequest||found.containsKey(u);
      if(!maybeMedia){
       String low=u.toLowerCase(Locale.ROOT);
       maybeMedia=low.contains("m3u8")||low.contains("playlist")||low.contains("master")||
        low.contains("manifest")||low.contains("/hls/");
      }
      if(maybeMedia)playback.remember(u,r.getRequestHeaders());
      if(!seg&&(!rt.isEmpty()||directMp4(ru)))
       timer.post(()->{if(id==page&&!isDestroyed()&&tabs.contains(Tab.this))detect(u,"");});
     }
     return null;
    }
   });
   web.setDownloadListener((u,a,d,m,n)->{
    if(current!=this)return;
    String pageUrl=home?"":web.getUrl();
    if(safe(u)&&m!=null&&m.toLowerCase(Locale.ROOT).contains("mpegurl")&&!"Protected".equals(found.get(u)))
     confirmStream(u,"hls",pageUrl);
    else confirm(u,URLUtil.guessFileName(u,d,m),pageUrl);
   });
   web.setOnLongClickListener(v->{
    String u=web.getHitTestResult().getExtra();
    if(!safe(u))return false;
    String pageUrl=home?"":web.getUrl();
    new AlertDialog.Builder(Main.this).setItems(new String[]{"Open in new tab","Open in background tab","Download link"},(dialog,i)->{
     if(i==0){if(tabs.size()<12){if(incognito){addPrivate();if(current==this||!current.incognito)return;}else add();go(u);}else note("Tab limit reached");}
     else if(i==1)openBackground(u);
     else confirm(u,URLUtil.guessFileName(u,null,null),pageUrl);
    }).show();return true;
   });
  }
  void scan(Runnable after){
   int id=page;
   String script="(()=>{const out=[],seen=new Set();"+
    "function add(u,k,locked,p){if(!u||u.length>8192||out.length>=120)return;"+
    "if(!locked&&seen.has(u)&&k!=='HLS')return;seen.add(u);out.push([u,k,!!locked,p&&isFinite(p.duration)?Math.round(p.duration*1000):0,!!p&&!p.paused]);}"+
    "const nodes=document.querySelectorAll('audio,video,audio source,video source');"+
    "for(let i=0;i<Math.min(nodes.length,80);i++){const e=nodes[i],p=e.closest('audio,video');"+
    "const k=/mpegurl/i.test(e.type||'')?'HLS':p.tagName==='AUDIO'?'Audio':'Video';"+
    "add(e.currentSrc||e.src,k,p.mediaKeys,p);if(e.src!==e.currentSrc)add(e.src,k,p.mediaKeys,p);}"+
    "try{const res=performance.getEntriesByType('resource');"+
    "for(let i=res.length-1;i>=Math.max(0,res.length-500);i--){const a=res[i];"+
    "if(/\\.m3u8(?:[?#]|$)/i.test(a.name)||/mpegurl/i.test(a.contentType||''))add(a.name,'HLS',false);"+
    "else if(/\\.(mp4|webm|m4a|mp3)(?:[?#]|$)/i.test(a.name))add(a.name,'',false);}}catch(e){}"+
    "return out;})()";
   web.evaluateJavascript(script,json->{
    if(current!=this||page!=id||home)return;
    try{
     JSONArray arr=new JSONArray(json);
     for(int i=0;i<arr.length();i++){
      JSONArray item=arr.getJSONArray(i);
      String u=item.getString(0);
      report(u,item.getString(1),item.optLong(3),item.optBoolean(4),item.getBoolean(2));
     }
    }catch(Exception ignored){}
    if(after!=null&&screen==0&&!isFinishing()&&!isDestroyed())after.run();
   });
  }
 }
 static String lengthText(long ms){
  long seconds=Math.round(ms/1000d);
  return String.format(Locale.ROOT,"%d:%02d",seconds/60,seconds%60);
 }
 String lengthHint(long ms){
  return ms>0?"\nExpected duration · "+lengthText(ms)+"\nShorter previews will be rejected.":"\nPlayer duration unknown. The source may be a preview.";
 }
 boolean unsupported(String k){return k.equals("Protected")||k.equals("Blob")||k.equals("Stream");}
 void picker(){
  if(current.home){note("Open a page first");return;}
  if(!YouTubeSources.videoId(current.tabUrl()).isEmpty()){new YouTubePicker(this).open();return;}
  pageMedia();
 }
 void pageMedia(){
  current.scan(()->{
   Tab tab=current;
   int generation=tab.page;
   String h=host(tab.web.getUrl());
   boolean youtube=h.equals("youtu.be")||h.equals("youtube.com")||h.endsWith(".youtube.com")||
    h.equals("youtube-nocookie.com")||h.endsWith(".youtube-nocookie.com");
   ArrayList<String> urls=new ArrayList<>(current.found.keySet());
   boolean hidden=urls.removeIf(u->unsupported(tab.found.get(u)));
   urls.sort(Comparator.comparingInt(u->"HLS".equals(tab.found.get(u))?0:unsupported(tab.found.get(u))?2:1));
   if(urls.stream().anyMatch(u->"HLS".equals(tab.found.get(u))))
    urls.removeIf(u->"Blob".equals(tab.found.get(u)));
   if(youtube)urls.removeIf(u->unsupported(tab.found.get(u)));
   ArrayList<String> names=new ArrayList<>();
   for(String u:urls){
    String k=current.found.get(u);
    Uri uri=Uri.parse(u);
    String name=uri.getLastPathSegment();
    if(name==null||genericName(name.replaceFirst("(?i)\\.(m3u8|ts|mp4|webm|m4a|mp3)$","")))
     name=smartTitle(u,tab.home?"":tab.web.getTitle());
    String label="HLS".equals(k)?"HLS → MP4":k;
    if(tab.directMp4(uri)){
     String itag=uri.getQueryParameter("itag");
     label="22".equals(itag)?"Video · 720p MP4":"18".equals(itag)?"Video · 360p MP4":"Video · MP4";
    }
    Long ms=tab.lengths.get(u);
    if(ms!=null)label+=" · "+lengthText(ms)+(ms+1500<tab.playerMs?" · Shorter clip":"");
    names.add(label+(unsupported(k)?" · unavailable":" · "+uri.getHost())+"\n"+name.substring(0,Math.min(65,name.length())));
   }
   AlertDialog.Builder b=new AlertDialog.Builder(this).setTitle(tab.playerMs>0?"Page media · "+lengthText(tab.playerMs):"Page media").setNegativeButton("Done",null);
   if(youtube)b.setNeutralButton("YouTube help",(d,i)->go("https://support.google.com/youtube/answer/56100?co=GENIE.Platform%3DAndroid"));
   if(urls.isEmpty())b.setMessage(youtube?
    "No direct file or compatible playlist found. For your own uploads, open YouTube Studio and choose Save to device. For eligible videos, YouTube Premium offers offline playback in YouTube.":
    hidden?"The player is using a private browser URL, a protected source or an unsupported format. No usable file or playlist found yet.":"Start the video and tap Media again. No usable source found yet.");
   else b.setItems(names.toArray(new String[0]),(d,i)->{
    String u=urls.get(i);
    if(tab!=current||generation!=tab.page||!tab.found.containsKey(u)){note("Page changed. Open Media again.");return;}
    String pageUrl=tab.home?"":tab.web.getUrl();
    if(unsupported(tab.found.get(u)))note("Requires a direct file or unencrypted on-demand HLS playlist");
    else if("HLS".equals(tab.found.get(u)))confirmStream(u,"hls",pageUrl);
    else if(tab.directMp4(Uri.parse(u)))confirm(u,"video.mp4",pageUrl);
    else confirm(u,URLUtil.guessFileName(u,null,null),pageUrl);
   });
   b.show();
  });
 }
 void confirm(String u,String name){
  confirm(u,name,current.home?"":current.web.getUrl());
 }
 void confirm(String u,String name,String pageUrl){
  if(safe(u)&&"HLS".equals(Rules.type(u))&&!"Protected".equals(current.found.get(u))){confirmStream(u,"hls",pageUrl);return;}
  if(!safe(u)||unsupported(Rules.type(u))||"Protected".equals(current.found.get(u))){
   note("Requires a direct, unprotected HTTPS file");return;
  }
  boolean video="Video".equals(current.found.get(u));
  long expected=video?current.expected(u):0;
  String guessed=video&&Rules.type(name).isEmpty()?"Harbor video.mp4":name;
  if(video&&pageUrl!=null&&!pageUrl.isEmpty()){
   int dot=guessed.lastIndexOf('.');
   String stem=dot>0?guessed.substring(0,dot):guessed;
   String ext=dot>0?guessed.substring(dot):".mp4";
   if(genericName(stem)||stem.equalsIgnoreCase("Harbor video"))
    guessed=smartTitle(u,current.home?"":current.web.getTitle())+ext;
  }
  String file=filename(guessed);
  String nextMode=video?"video":"file";
  Transfer existing=matchingRefresh(pageUrl);
  boolean canKeepDirect=existing!=null&&existing.hasPartialData()&&existing.validator!=null&&existing.mode.equals(nextMode)&&existing.total>0&&existing.checkpoint>0&&existing.checkpoint<existing.total&&existing.part.length()>=existing.checkpoint;
  String dup=existing==null?DownloadPrefs.findDuplicateName(Transfer.jobs,file,0):null;
  String partialNote=existing!=null&&existing.hasPartialData()?
   (canKeepDirect?"\nSaved progress: "+Formatter.formatFileSize(this,Math.max(existing.done,existing.part.length()))+" (kept if server matches)":
    "\nDiscards "+Formatter.formatFileSize(this,Math.max(existing.done,existing.part.length()))+" saved and restarts"):"";
  String noteLine=(existing!=null?"\nUpdates existing download: "+existing.name+partialNote:"")+(dup!=null?"\nAlready in Downloads: "+dup:"");
  new AlertDialog.Builder(this).setTitle(existing!=null?"Update download?":"Save to Downloads?").setMessage(file+"\n"+Uri.parse(u).getHost()+(video?lengthHint(expected):"")+noteLine+"\n\nOnly save files you have permission to download.")
   .setPositiveButton(existing!=null?"Update":"Download",(d,i)->{
    maybeRequestNotifications();
    try{
     Transfer target=matchingRefresh(pageUrl);
     if(target!=null){
      boolean keep=target.hasPartialData()&&target.validator!=null&&target.mode.equals(nextMode)&&target.total>0&&target.checkpoint>0&&target.checkpoint<target.total&&target.part.length()>=target.checkpoint;
      target.refreshWith(u,nextMode,expected,video?current.playback:null,pageUrl,null,null,null,keep);
      refreshTarget=null;note("Updated "+target.name);
     }else new Transfer(this,u,file,current.web.getSettings().getUserAgentString(),nextMode,expected,video?current.playback:null,pageUrl);
     setCategory(0);show(1);
    }catch(IOException e){note("Check the HTTPS file link and available storage");}
   }).setNegativeButton("Cancel",null).show();
 }
 static boolean genericName(String s){
  if(s==null)return true;
  String t=s.trim();
  return t.isEmpty()||t.matches("(?i)(master|index|playlist|manifest|stream|video|media|audio|chunk|segment|playback|videoplayback|source|file|download|out|output|clip|hd|sd|low|high|\\d{3,4}p|\\d+|[0-9a-f-]{16,})");
 }
 static String cleanTitle(String raw){
  if(raw==null)return "";
  String t=raw.replaceAll("[\\r\\n\\t/\\\\:*?\"<>|—–]+"," ").replaceAll("\\s+"," ").trim();
  if(t.length()>80)t=t.substring(0,80).trim();
  while(t.endsWith(".")||t.endsWith("-")||t.endsWith("_"))t=t.substring(0,t.length()-1).trim();
  return t;
 }
 static String smartTitle(String url,String pageTitle){
  String page=cleanTitle(pageTitle);
  String hostName=host(url);
  if(!page.isEmpty()&&!page.equalsIgnoreCase("Harbor")&&!page.equalsIgnoreCase(hostName)&&!genericName(page)&&!page.startsWith("https://"))
   return page;
  String seg=Uri.parse(url).getLastPathSegment();
  if(seg!=null){
   seg=cleanTitle(seg.replaceFirst("(?i)\\.(m3u8|ts|mp4|webm|m4a|mp3)$",""));
   if(!genericName(seg))return seg;
  }
  return "Harbor video";
 }
 static String filename(String name){
  int dot=name.lastIndexOf('.');
  String candidateExt=dot>0&&name.length()-dot<=8?name.substring(dot):"";
  boolean hasExt=candidateExt.matches("\\.[a-zA-Z0-9]{1,7}");
  String stem=hasExt?name.substring(0,dot):name;
  String ext=hasExt?candidateExt:"";
  String clean=stem.replaceAll("[\\p{Cntrl}/\\\\:*?\"<>|]+"," ").replaceAll("\\s+"," ").trim();
  while(clean.startsWith(".")||clean.endsWith("."))clean=clean.replaceAll("^\\.+|\\.+$","").trim();
  if(clean.isEmpty())clean=ext.isEmpty()?"download.bin":"Harbor file";
  ext=ext.replaceAll("[^a-zA-Z0-9.]","");
  int max=Math.max(1,120-ext.length());
  if(clean.length()>max)clean=clean.substring(0,max).trim();
  return clean+ext;
 }
 int category=0;
 final List<TextView> queueTabs=new ArrayList<>();
 final String[] queueLabels={"All","Active","Completed","Failed"};
 final String[] orderLabels={"Queue order","Name A–Z","Largest first"};
 int queueTab,order;
 String searchText="";
 EditText queueSearch;
 TextView categoryFilter,orderFilter;
 LinearLayout emptyQueue;
 TextView emptyTitle,emptyHelp,emptyAction;
 void pasteLinks(String previous){
  EditText input=new EditText(this);input.setMinLines(4);input.setMaxLines(8);
  input.setHint("https://example.org/file.pdf");input.setText(previous);
  input.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
  input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(100000)});
  AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Add download links")
   .setMessage("Paste direct HTTPS links separated by spaces or lines. Up to 50 files per batch.")
   .setView(input).setPositiveButton("Preview",null).setNegativeButton("Cancel",null).show();
  dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
   String text=input.getText().toString();
   List<String> queued=new ArrayList<>();
   for(Transfer t:Transfer.jobs)if(t.result==null)queued.add(t.url);
   Links links=new Links(text,queued);
   if(links.urls.isEmpty()){input.setError(links.summary());return;}
   dialog.dismiss();
   preview(links,text);
  });
 }
 void preview(Links links,String text){
  List<String> names=new ArrayList<>();
  StringBuilder body=new StringBuilder("Only download files you have permission to save.");
  for(String url:links.urls){
   String name=filename(URLUtil.guessFileName(url,null,null));
   names.add(name);body.append("\n\n").append(name).append("\n").append(host(url));
  }
  new AlertDialog.Builder(this).setTitle(links.summary()).setMessage(body)
   .setNegativeButton("Cancel",null).setNeutralButton("Edit",(d,i)->pasteLinks(text))
   .setPositiveButton("Queue "+names.size(),(d,i)->{
    int started=0;
    for(int n=0;n<names.size();n++){
     try{new Transfer(this,links.urls.get(n),names.get(n),current.web.getSettings().getUserAgentString());started++;}
     catch(IOException e){break;}
    }
    setCategory(0);note(started==names.size()?"Added to queue":"Added "+started+" files. Check storage.");
   }).show();
 }
 void setCategory(int index){
  category=index;queueTab=0;
  if(queueSearch!=null)queueSearch.setText("");
  updateFilters();
 }
 final DownloadAdapter downloads=new DownloadAdapter();
 void manageQueue(){
  new AlertDialog.Builder(this).setTitle("Manage all downloads")
   .setItems(new String[]{"Pause all","Resume paused","Retry failed","Clear saved history","Remove unfinished…"},(d,i)->{
    if(i==4){
     new AlertDialog.Builder(this).setTitle("Remove unfinished downloads?")
      .setMessage("Discard queued items, partial files and their links across all categories. Files already saving or saved are kept.")
      .setNegativeButton("Keep",null).setPositiveButton("Remove",(dialog,n)->batchAction(4)).show();
    }else batchAction(i);
   }).show();
 }
 void batchAction(int which){
  List<Transfer> copy=new ArrayList<>(Transfer.jobs);
  Collections.reverse(copy);
  for(Transfer t:copy){
   String s=t.state;
   if(s.equals("Saving"))continue;
   boolean failed=s.startsWith("Failed"),paused=s.startsWith("Paused");
   if(which==0&&t.result==null&&!paused&&!failed)t.stop(false);
   if((which==1&&paused&&t.scheduleId==0)||(which==2&&failed))t.start();
   if((which==3&&t.result!=null)||(which==4&&t.result==null))t.stop(true);
  }
  refresh();
 }
 void replaceLink(Transfer t){
  EditText input=new EditText(this);input.setSingleLine();input.setHint("https://…");
  input.setInputType(17);
  boolean canResume=t.hasPartialData()&&((!t.stream()&&t.validator!=null&&t.total>0&&t.checkpoint>0&&t.checkpoint<t.total&&t.part.length()>=t.checkpoint)||"hls".equals(t.mode));
  long savedBytes=Math.max(t.done,t.part.length());
  String msg=canResume?
   ("hls".equals(t.mode)?
    "Use a new HTTPS playlist link for "+t.name+". Segments are reused only if the playlist address and contents match; otherwise Harbor restarts cleanly.":
    "Use a new direct HTTPS link for "+t.name+". Harbor will keep "+Formatter.formatFileSize(this,savedBytes)+" saved if the server matches, or restart cleanly if you choose Discard & restart."):
   "Use a new direct HTTPS link for "+t.name+(t.hasPartialData()?". This discards "+Formatter.formatFileSize(this,savedBytes)+" saved and starts from the beginning.":".");
  AlertDialog.Builder b=new AlertDialog.Builder(this).setTitle("Replace expired link")
   .setMessage(msg).setView(input).setNegativeButton("Cancel",null)
   .setPositiveButton(canResume?"Resume with link":"Restart",null);
  if(canResume)b.setNeutralButton("Discard & restart",null);
  AlertDialog dialog=b.show();
  dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
   try{
    t.replace(input.getText().toString().trim(),canResume);dialog.dismiss();refresh();
   }catch(IOException ex){input.setError("Check the HTTPS file link and available storage");}
  });
  if(canResume){
   dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->{
    try{
     t.replace(input.getText().toString().trim(),false);dialog.dismiss();refresh();
    }catch(IOException ex){input.setError("Check the HTTPS file link and available storage");}
   });
  }
 }
 void addStream(){
  EditText input=new EditText(this);input.setSingleLine();input.setInputType(17);
  input.setHint("https://example.org/video.m3u8");
  AlertDialog d=new AlertDialog.Builder(this).setTitle("Save video as MP4")
   .setMessage("Paste an HTTPS HLS playlist or a complete .ts file link. For a webpage, play the video in Browser and tap Media.")
   .setView(input).setNegativeButton("Cancel",null).setPositiveButton("Review",null).show();
  d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
   String u=input.getText().toString().trim();
   String path=Uri.parse(u).getPath();
   if(!safe(u)||path==null||(!path.toLowerCase(Locale.ROOT).endsWith(".ts")&&!Rules.type(u).equals("HLS"))){
    input.setError("Enter a .m3u8 or .ts link");return;
   }
   d.dismiss();confirmStream(u,Rules.type(u).equals("HLS")?"hls":"ts","");
  });
 }
 void confirmStream(String url,String mode){
  confirmStream(url,mode,current.found.containsKey(url)&&!current.home?current.web.getUrl():"");
 }
 void confirmStream(String url,String mode,String pageUrl){
  long expected=current.found.containsKey(url)?current.expected(url):0;
  Playback hints=current.found.containsKey(url)?current.playback:null;
  confirmStream(url,mode,pageUrl,expected,hints);
 }
 void confirmStream(String url,String mode,String pageUrl,long expected,Playback hints){
  confirmStream(url,mode,pageUrl,expected,hints,null,null,false);
 }
 void confirmStream(String url,String mode,String pageUrl,long expected,Playback hints,String requestAgent,String suppliedTitle,boolean pasted){
  if(!safe(url)||(!pasted&&"Protected".equals(current.found.get(url)))){note("Protected or unsupported source");return;}
  String ua=requestAgent!=null?requestAgent:current.web.getSettings().getUserAgentString();
  String pageTitle=suppliedTitle!=null?suppliedTitle:pageUrl!=null&&!pageUrl.isEmpty()&&!current.home?current.web.getTitle():"";
  String title=smartTitle(url,pageTitle);
  LinearLayout body=layout(true);pad(body,20,8);
  Transfer existing=pasted?null:matchingRefresh(pageUrl);
  boolean canKeep=existing!=null&&existing.hasPartialData()&&"hls".equals(mode)&&"hls".equals(existing.mode);
  String partialNote=existing!=null&&existing.hasPartialData()?
   (canKeep?"\nSaved segments ("+existing.segmentCount+") are reused only if playlist address and contents match":"\nDiscards "+Formatter.formatFileSize(this,Math.max(existing.done,existing.part.length()))+" saved and restarts"):"";
  String dup=existing==null?DownloadPrefs.findDuplicateName(Transfer.jobs,filename(title)+".mp4",0):null;
  TextView msg=txt(host(url)+lengthHint(expected)+(existing!=null?"\nUpdates existing download: "+existing.name+partialNote:"")+(dup!=null?"\nAlready in Downloads: "+dup:"")+"\n\n"+(mode.equals("hls")?"Choose video quality once loaded, or keep Auto for the highest supported stream. ":"Complete MPEG-TS file. ")+
   "Only save video you have permission to download. Encrypted or live playlists are unsupported. "+
   (mode.equals("hls")?"Resume reuses complete segments if the playlist is unchanged.":"Pausing restarts this single TS file."),14,MUTE);
  body.addView(msg,-1,-2);gap(body,10);
  EditText field=new EditText(this);field.setSingleLine();field.setText(title);field.setSelectAllOnFocus(true);
  body.addView(field,-1,-2);
  List<String> optionUrls=new ArrayList<>();optionUrls.add(url);
  List<String> optionLabels=new ArrayList<>();optionLabels.add("Quality: Auto (highest available)");
  Spinner qualitySpinner=null;
  ArrayAdapter<String> qualityAdapter=null;
  if(mode.equals("hls")){
   gap(body,8);
   qualitySpinner=new Spinner(this);
   qualityAdapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,optionLabels);
   qualitySpinner.setAdapter(qualityAdapter);
   body.addView(qualitySpinner,-1,-2);
  }
  final Spinner spinnerRef=qualitySpinner;
  final ArrayAdapter<String> adapterRef=qualityAdapter;
  AlertDialog dialog=new AlertDialog.Builder(this).setTitle(existing!=null?"Update video download":"Save video as MP4")
   .setView(body).setNegativeButton("Cancel",null).setPositiveButton(existing!=null?"Update":"Save MP4",(d,i)->{
    if(!pasted&&!YouTubeSources.videoId(pageUrl).isEmpty()&&!YouTubeSources.videoId(pageUrl).equals(YouTubeSources.videoId(current.tabUrl()))){note("Video changed. Choose the quality again.");return;}
    String name=field.getText().toString().trim().replaceFirst("(?i)\\.mp4$","");
    if(name.isEmpty())name="Harbor video";
    final String finalName=name;
    int idx=spinnerRef!=null?spinnerRef.getSelectedItemPosition():0;
    String chosen=idx>=0&&idx<optionUrls.size()?optionUrls.get(idx):url;
    try{
     Transfer target=pasted?null:matchingRefresh(pageUrl);
     if(target!=null){
      boolean keep=canKeep;
      if(target.hasPartialData()&&!keep){
       new AlertDialog.Builder(this).setTitle("Discard saved progress?")
        .setMessage("Updating "+target.name+" will discard "+Formatter.formatFileSize(this,Math.max(target.done,target.part.length()))+" saved and restart from the beginning.")
        .setNegativeButton("Cancel",null)
        .setNeutralButton("Save as new",(x,j)->{
         try{new Transfer(this,chosen,filename(finalName)+".mp4",ua,mode,expected,hints,pageUrl);setCategory(0);show(1);}
         catch(IOException ex){note("Check the HTTPS video link and storage");}
        })
        .setPositiveButton("Discard & update",(x,j)->{
         try{target.refreshWith(chosen,mode,expected,hints,pageUrl,null,ua,null,false);refreshTarget=null;note("Updated "+target.name);setCategory(0);show(1);}
         catch(IOException ex){note("Check the HTTPS video link and storage");}
        }).show();
       return;
      }
      target.refreshWith(chosen,mode,expected,hints,pageUrl,null,ua,null,keep);
      refreshTarget=null;note("Updated "+target.name);
     }else new Transfer(this,chosen,filename(finalName)+".mp4",ua,mode,expected,hints,pageUrl);
     setCategory(0);show(1);
    }catch(IOException e){note("Check the HTTPS video link and storage");}
   }).show();
  if(mode.equals("hls")&&adapterRef!=null){
   new Thread(()->{
    List<Playlist.Quality> foundQualities=Playlist.probeQualities(url,ua,hints);
    if(foundQualities.size()<=1)return;
    timer.post(()->{
     if(isFinishing()||isDestroyed()||!dialog.isShowing())return;
     for(Playlist.Quality q:foundQualities){
      optionUrls.add(q.url);
      optionLabels.add("Quality: "+q.label);
     }
     adapterRef.notifyDataSetChanged();
    });
   }).start();
  }
 }
 void openSourcePage(Transfer t){
  String target=t.pageUrl;
  if(Transfer.safePage(target)){
   boolean isRefresh=t.result==null&&!t.cancel&&(t.state.startsWith("Paused")||t.state.startsWith("Failed"));
   if(isRefresh)refreshTarget=t;
   Tab match=null;
   for(Tab tab:tabs)if(!tab.home&&target.equals(tab.tabUrl())){match=tab;break;}
   if(match!=null){
    boolean wasLazy=match.pendingUrl!=null;
    select(match);show(0);
    if(!wasLazy)match.web.reload();
   }else if(current.home||tabs.size()<12){
    if(!current.home)add();
    show(0);go(target);
   }else{
    show(0);note("Tab limit reached · Close a tab to open source page");return;
   }
   note(t.result!=null?"Source page opened":isRefresh?"Refreshing "+t.name+" · Pick media to update this entry":t.stream()||t.pair()?"Page opened · Play the video and tap Media":"Page opened · Tap the link again to download");
   return;
  }
  if(t.result!=null){note("No source page saved for this download");return;}
  EditText input=new EditText(this);input.setSingleLine();input.setHint("https://...");
  input.setInputType(17);
  AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Refresh download link")
   .setMessage("No source page saved for this download.\n\nPaste the video page URL to save and open it directly, or replace the file link.")
   .setView(input).setNegativeButton("Cancel",null).setNeutralButton("Replace link",(d,i)->replaceLink(t))
   .setPositiveButton("Save & open",null).show();
  dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
   String entered=input.getText().toString().trim();
   if(!Transfer.safePage(entered)){input.setError("Enter a valid HTTPS page URL");return;}
   if(t.cancel||t.result!=null||t.state.equals("Saving")){dialog.dismiss();note("Download state changed");return;}
   try{
    t.setPageUrl(entered);
    dialog.dismiss();openSourcePage(t);
   }catch(IOException ex){input.setError("Could not save page URL right now");}
  });
 }
 void copyLink(Transfer t){
  String u=t.url;
  if(u==null||u.isEmpty()){note("Download link is not stored");return;}
  ClipboardManager cm=getSystemService(ClipboardManager.class);
  if(cm==null)return;
  cm.setPrimaryClip(ClipData.newPlainText("Download link",u));
  note("Link copied");
 }
 void showDetails(Transfer t){
  Uri res=t.result;
  String u=t.url,page=t.pageUrl,st=t.state,m=t.mode;
  long d=t.done,tot=t.total,exp=t.expectedMs,meas=t.measuredMs;
  String type=t.pair()?"Video + audio → MP4":m.equals("hls")?"HLS → MP4":m.equals("ts")?"MPEG-TS → MP4":m.equals("video")?"Video file":m.equals("ytAudio")?"Audio track":m.equals("ytCaption")?"Subtitles (WebVTT)":"File";
  String size=Formatter.formatFileSize(this,d)+(tot>0?" of "+Formatter.formatFileSize(this,tot):"");
  String rawFileHost=host(u);
  String fileHost=res!=null?"Cleared after saving":rawFileHost.isEmpty()?"Unknown":rawFileHost;
  String pageHost=Transfer.safePage(page)?host(page):"Not saved";
  StringBuilder msg=new StringBuilder();
  msg.append("Status: ").append(st)
   .append("\nType: ").append(type)
   .append("\nSize: ").append(size)
   .append("\nDownload host: ").append(fileHost)
   .append("\nSource page: ").append(pageHost);
  if(exp>0)msg.append("\nExpected duration: ").append(lengthText(exp));
  if(meas>0)msg.append("\nMeasured duration: ").append(lengthText(meas));
  long[] hist=t.speedHistory();
  if(hist.length>=2){
   msg.append("\nAvg speed: ").append(Formatter.formatFileSize(this,t.avgSpeedBps())).append("/s")
    .append("\nPeak speed: ").append(Formatter.formatFileSize(this,t.peakSpeedBps)).append("/s");
  }
  LinearLayout body=layout(true);pad(body,20,12);
  body.addView(txt(msg.toString(),14,WHITE),-1,-2);
  if(hist.length>=2){
   gap(body,12);
   DownloadsGraph g=new DownloadsGraph(this);g.setSamples(hist);
   body.addView(g,-1,dp(48));
  }
  new AlertDialog.Builder(this).setTitle(t.name).setView(body).setPositiveButton("Done",null).show();
 }
 void confirmDelete(Transfer t){
  LinearLayout body=layout(true);pad(body,20,12);
  TextView msg=txt("Remove \""+t.name+"\" from Harbor's download list?",15,WHITE);
  body.addView(msg,-1,-2);gap(body,12);
  CheckBox perm=new CheckBox(this);
  perm.setText("Also permanently delete file from device");
  perm.setTextColor(MUTE);perm.setChecked(false);
  body.addView(perm,-1,-2);
  new AlertDialog.Builder(this).setTitle("Delete download?")
   .setView(body)
   .setNegativeButton("Cancel",null)
   .setPositiveButton("Delete",(d,i)->{
    boolean deleteFile=perm.isChecked()&&t.result!=null;
    if(deleteFile){
     boolean started=t.stop(true,true,ok->timer.post(()->{
      if(!isFinishing()&&!isDestroyed())note(ok?"File deleted from device":"Removed from list · File may already be gone");
     }));
     if(started)refresh();
     else note("Cannot delete right now");
    }else{
     if(t.stop(true,false)){if(refreshTarget==t)refreshTarget=null;refresh();note("Removed from download list");}
     else note("Cannot remove right now");
    }
   }).show();
 }
 void populateRowMenu(Menu menu,Transfer t){
  String s=t.state;
  boolean saved=s.equals("Saved"),paused=s.startsWith("Paused"),failed=s.startsWith("Failed"),saving=s.equals("Saving");
  if(!saved){
   if(paused||failed){
    menu.add(0,1,0,"Refresh download link");
    if(!t.pair())menu.add(0,2,1,"Replace link");
    menu.add(0,3,2,paused?"Resume":"Retry");
   }else{
    if(Transfer.safePage(t.pageUrl))menu.add(0,1,0,"Open source page");
    if(!saving&&!t.pause)menu.add(0,4,2,"Pause");
   }
   if(!t.pair()&&!t.url.isEmpty())menu.add(0,5,3,"Copy download link");
  }else if(Transfer.safePage(t.pageUrl)){
   menu.add(0,1,0,"Open source page");
  }
  menu.add(0,6,4,"Details");
  if(saved&&t.result!=null)menu.add(0,8,4,"SHA-256 checksum");
  if(paused||failed){
   menu.add(0,9,3,t.scheduleId>0?"Change schedule":"Schedule download");
   if(t.scheduleId>0)menu.add(0,10,3,"Cancel schedule");
   if(!YouTubeSources.videoId(t.pageUrl).isEmpty()&&(t.pair()||"video".equals(t.mode)||"hls".equals(t.mode)||"ytAudio".equals(t.mode)||"ytCaption".equals(t.mode)))
    menu.add(0,11,0,"Find fresh YouTube link");
  }
  menu.add(0,12,4,"Transfer diagnostics");
  if(HarborPlayer.supports(t))menu.add(0,13,0,"Open with another player");
  if(!saving)menu.add(0,7,5,saved?"Delete":paused||failed?"Remove":"Cancel");
 }
 void showChecksum(Transfer t){
  Uri u=t.result;
  if(u==null){note("File not saved yet");return;}
  note("Calculating SHA-256…");
  Transfer.cleanup.execute(()->{
   String hash=DownloadPrefs.sha256(getApplicationContext(),u);
   timer.post(()->{
    if(isFinishing()||isDestroyed())return;
    if(hash.isEmpty()){note("Could not read file for checksum");return;}
    new AlertDialog.Builder(this).setTitle("SHA-256 · "+t.name)
     .setMessage(hash)
     .setPositiveButton("Copy",(d,i)->{
      ClipboardManager cm=getSystemService(ClipboardManager.class);
      if(cm!=null)cm.setPrimaryClip(ClipData.newPlainText("SHA-256",hash));
      note("SHA-256 copied");
     }).setNegativeButton("Done",null).show();
   });
  });
 }
 void showRowMenu(View anchor,Transfer t){
  PopupMenu popup=new PopupMenu(this,anchor);
  populateRowMenu(popup.getMenu(),t);
  popup.setOnMenuItemClickListener(item->{
   switch(item.getItemId()){
    case 1:openSourcePage(t);return true;
    case 2:replaceLink(t);return true;
    case 3:t.start();refresh();return true;
    case 4:t.stop(false);refresh();return true;
    case 5:copyLink(t);return true;
    case 6:showDetails(t);return true;
    case 8:showChecksum(t);return true;
    case 9:Schedule.choose(this,t);return true;
    case 10:Schedule.clear(t);refresh();return true;
    case 11:
     String partialWarn=t.hasPartialData()?" ("+Formatter.formatFileSize(this,Math.max(t.done,t.part.length()))+" saved will be discarded only after you confirm a replacement)":"";
     new AlertDialog.Builder(this).setTitle("Refresh this video?")
      .setMessage("Look up the same YouTube video. Choosing a new quality replaces the old link and restarts this item from the beginning"+partialWarn+".")
      .setNegativeButton("Cancel",null).setPositiveButton("Find qualities",(d,i)->{
       YouTubePicker picker=new YouTubePicker(this,t.pageUrl);picker.replacement=t;picker.open();
      }).show();return true;
    case 12:
     long ms=SystemClock.elapsedRealtime()-t.startedAt;
     long bps=t.startedAt>0&&ms>0?Math.max(0,t.done-t.initialBytes)*1000/ms:0;
     String method=t.pair()?(YouTubeSources.playlist(t.url)?"HLS video + separate audio":"Separate video and audio"):
      t.stream()?"Stream to MP4":"ytAudio".equals(t.mode)?"Audio track":"ytCaption".equals(t.mode)?"Subtitles (WebVTT)":t.ranges!=null?"Parallel file ranges":"Direct file";
     String rate=bps>0&&!t.pause&&!t.state.startsWith("Failed")&&!t.state.equals("Saved")?Formatter.formatFileSize(this,bps)+"/s":"—";
     long[] dHist=t.speedHistory();
     String histText=dHist.length>=2?"\nAverage (samples): "+Formatter.formatFileSize(this,t.avgSpeedBps())+"/s\nPeak speed: "+Formatter.formatFileSize(this,t.peakSpeedBps)+"/s\nLast sample: "+Formatter.formatFileSize(this,t.lastSpeedBps)+"/s":"";
     LinearLayout dBody=layout(true);pad(dBody,20,12);
     dBody.addView(txt(method+"\n"+t.state+"\n\nAverage this run: "+rate+histText+"\nData counted: "+Formatter.formatFileSize(this,t.done)+
       "\nThread limit: "+(t.threads==0?"Auto":t.threads)+"\nAutomatic retries: "+t.retryCount+
       "\nWi-Fi only: "+(DownloadPrefs.wifiOnly(this)?"On":"Off")+
       "\nResume after restart: "+(ResumeAfterBoot.enabled(this)?"On":"Off")+
       "\n\nThread limits are ceilings. Some sources only allow a single connection.",14,WHITE),-1,-2);
     if(dHist.length>=2){
      gap(dBody,12);
      DownloadsGraph dg=new DownloadsGraph(this);dg.setSamples(dHist);
      dBody.addView(dg,-1,dp(48));
     }
     new AlertDialog.Builder(this).setTitle("Transfer diagnostics").setView(dBody).setPositiveButton("Done",null).show();return true;
    case 13:
     suppressNextLock=true;
     try{startActivity(new Intent(Intent.ACTION_VIEW,t.result).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));}
     catch(RuntimeException e){note("No video player available");}return true;
    case 7:
     if("Delete".equals(item.getTitle())){confirmDelete(t);return true;}
     if(!"Delete".equals(item.getTitle())&&t.result!=null){note("Already saved to Downloads");return true;}
     t.stop(true);refresh();return true;
   }
   return false;
  });
  popup.show();
 }
 void youtubeLink(String previous){
  LinearLayout form=layout(true);pad(form,22,8);
  form.addView(txt("Paste one video or Shorts link. No playback needed.",15,MUTE));
  gap(form,8);
  EditText link=new EditText(this);
  link.setInputType(17);link.setSingleLine();link.setHint("Paste a YouTube link");
  link.setText(previous);link.setSelectAllOnFocus(true);link.setImeOptions(EditorInfo.IME_ACTION_GO);
  link.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(8192)});
  form.addView(link,-1,-2);
  gap(form,12);
  form.addView(bold("Video quality",14,MINT));
  Spinner preset=new Spinner(this);
  preset.setContentDescription("YouTube quality limit");
  int[] limits={Integer.MAX_VALUE,2160,1440,1080,720,480,360,0};
  preset.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,
   new String[]{"Best available","Up to 4K (2160p)","Up to 2K (1440p)","Up to 1080p","Up to 720p","Up to 480p","Up to 360p","Choose after lookup"}));
  form.addView(preset,-1,dp(52));
  form.addView(txt("Highest compatible quality within your limit. MP4 or WebM with audio. Only save videos you have permission to download.",13,MUTE));
  AlertDialog dialog=new AlertDialog.Builder(this).setTitle("YouTube link").setView(scroll(form))
   .setNegativeButton("Cancel",null).setPositiveButton("Download",null).show();
  preset.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
   public void onItemSelected(AdapterView<?> parent,View view,int position,long id){
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText(limits[position]==0?"Find qualities":"Download");
   }
   public void onNothingSelected(AdapterView<?> parent){}
  });
  dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
   String url=YouTubeSources.canonicalPage(link.getText().toString());
   if(url.isEmpty()){link.setError("Enter a single YouTube video or Shorts link");return;}
   dialog.dismiss();
   YouTubePicker picker=new YouTubePicker(this,url);
   picker.limit=limits[Math.max(0,preset.getSelectedItemPosition())];
   picker.open();
  });
  link.setOnEditorActionListener((v,action,event)->{
   if(action!=EditorInfo.IME_ACTION_GO)return false;
   dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();return true;
  });
 }
 void addDownload(){
  LinearLayout content=layout(true);pad(content,20,16);
  TextView title=bold("Add download",23,WHITE);title.setAccessibilityHeading(true);
  content.addView(title);gap(content,12);
  ScrollView sheet=new ScrollView(this);sheet.addView(content);
  android.app.Dialog dialog=new android.app.Dialog(this);
  dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);dialog.setContentView(sheet);
  Window window=dialog.getWindow();window.setBackgroundDrawable(new ColorDrawable(BG));window.setGravity(Gravity.BOTTOM);
  String[] sources={"YouTube link","File or batch","Stream to MP4"};
  String[] details={"Select a quality or use the best available","Preview up to 50 direct HTTPS links","Save an HLS playlist or transport stream"};
  Runnable[] tasks={()->youtubeLink(""),()->pasteLinks(""),this::addStream};
  int[] icons={R.drawable.ic_play,R.drawable.ic_file,R.drawable.ic_download};
  for(int i=0;i<tasks.length;i++){
   LinearLayout row=layout(false);pad(row,14,12);box(row,CARD,16);content.addView(row,-1,-2);
   row.addView(icon(icons[i],MINT),dp(24),dp(24));gap(row,14);
   LinearLayout text=layout(true);flex(row,text);TextView label=bold(sources[i],16,WHITE);
   text.addView(label);gap(text,3);text.addView(txt(details[i],13,MUTE));
   Runnable next=tasks[i];tap(row,()->{dialog.dismiss();next.run();});gap(content,8);
  }
  content.addView(button("Cancel",false,dialog::dismiss),-1,-2);
  dialog.show();window.setLayout(-1,-2);
  sheet.setOnApplyWindowInsetsListener((v,insets)->{
   v.setPadding(insets.getSystemWindowInsetLeft(),0,insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
   return insets;
  });
  sheet.requestApplyInsets();
 }
 void updateFilters(){
  for(int i=0;i<queueTabs.size();i++){
   TextView tab=queueTabs.get(i);boolean chosen=i==queueTab;
   tab.setSelected(chosen);box(tab,chosen?TEAL:0,14);tab.setTextColor(chosen?MINT:MUTE);
  }
  categoryFilter.setText((category==0?"All types":Links.TYPES[category])+"  ▾");
  orderFilter.setText(orderLabels[order]+"  ▾");
  refresh();
 }
 View downloadsPage(){
  LinearLayout page=layout(true);
  LinearLayout body=layout(true);
  body.setPadding(dp(18),dp(18),dp(18),0);
  page.addView(body,-1,-2);
  LinearLayout title=layout(false);body.addView(title,-1,-2);
  TextView heading=bold("Downloads",27,WHITE);heading.setAccessibilityHeading(true);flex(title,heading);
  TextView manage=button("Manage all",false,this::manageQueue);box(manage,0,12);title.addView(manage);
  gap(body,12);
  TextView add=button("Add download",true,this::addDownload);
  Drawable plus=getDrawable(R.drawable.ic_plus).mutate();plus.setTint(INK);plus.setBounds(0,0,dp(22),dp(22));
  add.setCompoundDrawablesRelative(plus,null,null,null);pad(add,18,10);
  body.addView(add,-1,-2);gap(body,12);
  LinearLayout search=layout(false);box(search,CARD,16);body.addView(search,-1,-2);gap(search,14);
  search.addView(icon(R.drawable.ic_search,MUTE),dp(20),dp(20));gap(search,10);
  queueSearch=new EditText(this);queueSearch.setTextColor(WHITE);queueSearch.setHintTextColor(MUTE);
  queueSearch.setBackground(null);queueSearch.setTextSize(15);queueSearch.setHint("Search downloads");
  queueSearch.setSingleLine();queueSearch.setMinHeight(dp(48));
  queueSearch.setImeOptions(EditorInfo.IME_ACTION_DONE);flex(search,queueSearch);
  ImageView clear=tool(search,R.drawable.ic_close,"Clear download search",()->{queueSearch.setText("");blur();});
  clear.setVisibility(View.INVISIBLE);
  queueSearch.addTextChangedListener(new android.text.TextWatcher(){
   public void beforeTextChanged(CharSequence s,int start,int count,int after){}
   public void onTextChanged(CharSequence s,int start,int before,int count){}
   public void afterTextChanged(android.text.Editable value){
    searchText=value.toString().trim().toLowerCase(Locale.ROOT);
    clear.setVisibility(value.length()==0?View.INVISIBLE:View.VISIBLE);
    refresh();
   }
  });
  gap(body,10);
  HorizontalScrollView tabsStrip=new HorizontalScrollView(this);tabsStrip.setHorizontalScrollBarEnabled(false);
  LinearLayout strip=layout(false);tabsStrip.addView(strip);
  for(int i=0;i<queueLabels.length;i++){
   int index=i;TextView tab=button(queueLabels[i],false,()->{queueTab=index;updateFilters();});
   tab.setTextSize(14);pad(tab,11,8);queueTabs.add(tab);strip.addView(tab);
  }
  body.addView(tabsStrip,-1,-2);gap(body,4);
  LinearLayout filters=layout(false);body.addView(filters,-1,-2);
  categoryFilter=button("",false,()->new AlertDialog.Builder(this).setTitle("File type")
   .setSingleChoiceItems(Links.TYPES,category,(d,i)->{category=i;d.dismiss();updateFilters();}).show());
  orderFilter=button("",false,()->new AlertDialog.Builder(this).setTitle("Sort downloads")
   .setSingleChoiceItems(orderLabels,order,(d,i)->{order=i;d.dismiss();updateFilters();}).show());
  for(TextView filter:new TextView[]{categoryFilter,orderFilter}){
   box(filter,0,10);filter.setTextSize(14);filter.setTextColor(MUTE);pad(filter,0,6);flex(filters,filter);
  }
  categoryFilter.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);orderFilter.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
  divider(body);gap(body,10);summary=txt("",13,MUTE);body.addView(summary);gap(body,10);
  emptyQueue=card(body);emptyQueue.setGravity(Gravity.CENTER);pad(emptyQueue,20,26);
  ImageView emblem=icon(R.drawable.ic_download,MINT);box(emblem,TEAL,28);pad(emblem,15,15);
  emptyQueue.addView(emblem,dp(60),dp(60));gap(emptyQueue,14);
  emptyTitle=bold("",20,WHITE);emptyTitle.setGravity(Gravity.CENTER);emptyQueue.addView(emptyTitle);gap(emptyQueue,8);
  emptyHelp=txt("",15,MUTE);emptyHelp.setGravity(Gravity.CENTER);emptyQueue.addView(emptyHelp,-1,-2);gap(emptyQueue,18);
  emptyAction=button("",false,()->{if(Transfer.jobs.isEmpty())show(0);else setCategory(0);});
  emptyQueue.addView(emptyAction,-1,-2);
  list=new ListView(this);
  list.setItemsCanFocus(true);
  list.setDivider(null);list.setSelector(new ColorDrawable(Color.TRANSPARENT));
  list.setPadding(dp(18),0,dp(18),dp(18));list.setClipToPadding(false);
  list.setAdapter(downloads);
  fill(page,list);
  updateFilters();return page;
 }
 static boolean isActiveTransfer(Transfer t){
  String s=t.state;
  return !s.equals("Saved")&&!s.startsWith("Paused")&&!s.startsWith("Failed")&&!s.equals("Saving")&&!t.pause
   &&!s.equals("Queued")&&!s.equals("Connecting")&&!s.equals("Creating MP4")
   &&!s.equals("Checking full video")&&!s.equals("Combining audio and video")&&!s.equals("Checking saved segments");
 }
 static long transferDone(Transfer t){
  long done=t.done;
  Transfer child=t.child;
  if(child!=null)done+=child.done;
  return done;
 }
 class DownloadAdapter extends BaseAdapter {
  private List<Transfer> items=Collections.emptyList();
  public int getCount(){return items.size();}
  public Transfer getItem(int i){return items.get(i);}
  public long getItemId(int i){return getItem(i).rowId;}
  public boolean hasStableIds(){return true;}
  public View getView(int i,View recycled,ViewGroup parent){
   DownloadRow row=recycled==null?new DownloadRow():(DownloadRow)recycled.getTag();
   row.bind(getItem(i));
   return row.container;
  }
  void update(List<Transfer> shown){
   if(!items.equals(shown)){
    items=shown;
    notifyDataSetChanged();
    return;
   }
   // The header and detached scrap views are not download rows.
   for(int i=0;i<list.getChildCount();i++){
    Object tag=list.getChildAt(i).getTag();
    if(tag instanceof DownloadRow)((DownloadRow)tag).render();
   }
  }
 }
 class DownloadRow {
  Transfer t,moreDown,nameDown;
  long bindGen,moreDownGen=-1,nameDownGen=-1;
  final LinearLayout container,actions,panel;
  final TextView state,bytes,name;
  final ImageView more;
  final DownloadsPreview preview;
  final DownloadsGraph graph;
  final ProgressBar bar;
  String previous="";
  boolean savedRendered;
  long savedBytes,savedDuration;
  Uri savedUri;
  void cancelInput(View v){
   v.cancelPendingInputEvents();
   v.setPressed(false);
  }
  TextView rowButton(String label,boolean primary,java.util.function.Consumer<Transfer> action){
   Transfer[] down=new Transfer[1];
   long[] downGen={-1};
   TextView btn=button(label,primary,()->{
    final Transfer job=this.t;
    final Transfer pressed=down[0];
    final long gen=downGen[0];
    down[0]=null;downGen[0]=-1;
    if(job==null)return;
    if(pressed!=null&&(pressed!=job||gen!=bindGen))return;
    action.accept(job);
   });
   btn.setOnTouchListener((v,ev)->{
    int a=ev.getActionMasked();
    if(a==MotionEvent.ACTION_DOWN){down[0]=t;downGen[0]=bindGen;}
    else if(a==MotionEvent.ACTION_CANCEL){down[0]=null;downGen[0]=-1;}
    return false;
   });
   return btn;
  }
  DownloadRow(){
   container=layout(true);container.setTag(this);
   panel=card(container);gap(container,12);
   LinearLayout header=layout(false);panel.addView(header);
   TextView dims=txt("",12,BLUE);dims.setVisibility(View.GONE);
   preview=new DownloadsPreview(Main.this,dims);
   header.addView(preview,dp(46),dp(46));gap(header,10);
   name=bold("",16,WHITE);name.setMaxLines(2);name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
   LinearLayout identity=layout(true);flex(header,identity);
   identity.addView(name,-1,-2);identity.addView(dims);
   name.setOnTouchListener((v,ev)->{
    int a=ev.getActionMasked();
    if(a==MotionEvent.ACTION_DOWN){nameDown=t;nameDownGen=bindGen;}
    else if(a==MotionEvent.ACTION_CANCEL){nameDown=null;nameDownGen=-1;}
    return false;
   });
   name.setOnLongClickListener(v->{
    final Transfer job=this.t;
    final Transfer pressed=nameDown;
    final long gen=nameDownGen;
    nameDown=null;nameDownGen=-1;
    if(job==null)return false;
    if(pressed!=null&&(pressed!=job||gen!=bindGen))return false;
    if(!job.state.equals("Queued")){showDetails(job);return true;}
    if(order!=0){note("Choose Queue order to rearrange waiting files");return true;}
    return v.startDragAndDrop(ClipData.newPlainText("Queue",""),new View.DragShadowBuilder(v),job,0);
   });
   container.setOnDragListener((v,e)->{
    Object drag=e.getLocalState();
    if(!(drag instanceof Transfer))return false;
    switch(e.getAction()){
     case DragEvent.ACTION_DRAG_STARTED:return order==0;
     case DragEvent.ACTION_DRAG_ENTERED:
      if(t!=null&&drag!=t&&t.state.equals("Queued")&&order==0)panel.setAlpha(.62f);
      break;
     case DragEvent.ACTION_DROP:
      panel.setAlpha(1);
      if(t==null||drag==t||!t.state.equals("Queued")||order!=0)return false;
      if(!Transfer.moveBefore((Transfer)drag,t))note("This file is no longer waiting");
      refresh();break;
     case DragEvent.ACTION_DRAG_EXITED:case DragEvent.ACTION_DRAG_ENDED:panel.setAlpha(1);break;
    }
    return true;
   });
   more=icon(R.drawable.ic_more,MUTE);
   pad(more,12,12);box(more,0,16);
   more.setOnTouchListener((v,ev)->{
    int a=ev.getActionMasked();
    if(a==MotionEvent.ACTION_DOWN){moreDown=t;moreDownGen=bindGen;}
    else if(a==MotionEvent.ACTION_CANCEL){moreDown=null;moreDownGen=-1;}
    return false;
   });
   tap(more,()->{
    final Transfer job=this.t;
    final Transfer pressed=moreDown;
    final long gen=moreDownGen;
    moreDown=null;moreDownGen=-1;
    if(job==null)return;
    if(pressed!=null&&(pressed!=job||gen!=bindGen))return;
    showRowMenu(more,job);
   });
   header.addView(more,dp(48),dp(48));
   gap(panel,12);
   LinearLayout status=layout(false);panel.addView(status,-1,-2);
   state=txt("",14,MINT);flex(status,state);
   graph=new DownloadsGraph(Main.this);status.addView(graph,dp(78),dp(26));
   bar=new ProgressBar(Main.this,null,android.R.attr.progressBarStyleHorizontal);
   bar.setProgressTintList(android.content.res.ColorStateList.valueOf(MINT));
   bar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(MINT));
   panel.addView(bar,-1,dp(20));bytes=txt("",13,MUTE);panel.addView(bytes);
   gap(panel,12);actions=layout(false);panel.addView(actions,-1,-2);
  }
  void bind(Transfer job){
   if(t!=job){
    t=job;bindGen++;savedRendered=false;
    cancelInput(more);cancelInput(name);
    for(int i=0;i<actions.getChildCount();i++)cancelInput(actions.getChildAt(i));
    panel.setAlpha(1);name.setText(job.name);
    more.setContentDescription("More options for "+job.name);
    preview.reset(Main.this,Links.category(job.name)==1);
    if(isActiveTransfer(job))graph.setSamples(job.speedHistory());
    else graph.reset();
   }
   render();
  }
  void render(){
   String s=t.state;
   boolean saved=s.equals("Saved"),paused=s.startsWith("Paused"),failed=s.startsWith("Failed"),saving=s.equals("Saving");
   long done=transferDone(t),total=t.total;
   if(savedRendered&&saved&&savedBytes==done&&savedDuration==t.measuredMs&&Objects.equals(savedUri,t.result))return;
   savedRendered=saved;
   if(saved){savedBytes=done;savedDuration=t.measuredMs;savedUri=t.result;}
   int pct=total>0?(int)Math.min(100,100d*done/total):0;
   String display=saved?"Saved":t.pause&&!paused&&!saving?"Pausing…":s;
   if(saved&&(Links.category(t.name)==1||Links.category(t.name)==5))preview.saved(t.result);
   if(paused&&!s.equals("Paused"))display=s;
   else if(paused&&t.recovered)display=t.done>0?"Recovered · Paused":"Recovered · Tap Resume to restart";
   else if(paused&&t.mode.equals("hls"))display=t.segmentCount>0?"Paused · "+t.segmentCount+" segments saved":
     t.segmentDir().isDirectory()?"Paused · Will check saved segments":"Paused · No complete segments yet";
   else if(paused&&t.mode.equals("pair"))display="Paused · Will check saved tracks";
   else if(paused&&done>0&&t.validator==null&&t.ranges==null)display="Paused · Will restart from beginning";
   if(saved&&t.measuredMs>0)display+=" · "+lengthText(t.measuredMs);
   setIfChanged(state,display);state.setTextColor(failed?WARN:MINT);
   bar.setVisibility(saved?View.GONE:View.VISIBLE);
   bar.setIndeterminate(!saved&&!paused&&!failed&&total<=0);
   bar.setProgress(saved?100:pct);
   boolean active=isActiveTransfer(t);
   String speedText="";
   if(active){
    graph.setSamples(t.speedHistory());
    long speedBps=t.lastSpeedBps;
    if(speedBps>0){
     String eta=total>done?DownloadPrefs.etaText(total-done,speedBps):"";
     speedText="  ·  "+Formatter.formatFileSize(Main.this,speedBps)+"/s"+(eta.isEmpty()?"":"  ·  "+eta);
    }
   }else{
    graph.reset();
   }
   setIfChanged(bytes,Formatter.formatFileSize(Main.this,done)+(!saved&&total>0?" of "+Formatter.formatFileSize(Main.this,total)+"  ·  "+pct+"%":"")+speedText);
   String actionKey=saved?"saved":failed?"failed":paused?"paused":saving?"saving":t.pause?"pausing":"running";
   if(previous.equals(actionKey))return;
   // Reuse buttons for equal action sets. Resolve the bound transfer at click
   // time, then keep that identity through any asynchronous confirmation.
   previous=actionKey;actions.removeAllViews();
   if(saved)flex(actions,rowButton("Open",true,t->{
    suppressNextLock=true;
    if(HarborPlayer.supports(t)){HarborPlayer.open(Main.this,t);return;}
    try{startActivity(new Intent(Intent.ACTION_VIEW,t.result).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));}
    catch(Exception e){note("Open in your Files app");}
   }));
   else if(failed||paused)flex(actions,rowButton(paused?"Resume":"Retry",true,t->{
    if(failed&&t.isYouTubeExpired()){
     new AlertDialog.Builder(Main.this).setTitle("Link may be expired")
      .setMessage("This YouTube link looks expired or refused. Find a fresh link for the same video, or retry anyway.")
      .setPositiveButton("Find fresh link",(d,i)->{
       YouTubePicker picker=new YouTubePicker(Main.this,t.pageUrl);picker.replacement=t;picker.open();
      })
      .setNeutralButton("Retry anyway",(d,i)->{t.start();if(queueTab==3)queueTab=1;updateFilters();})
      .setNegativeButton("Cancel",null).show();
     return;
    }
    t.start();if(queueTab==3)queueTab=1;updateFilters();
   }));
   else if(!saving&&!t.pause)flex(actions,rowButton("Pause",true,t->{t.stop(false);refresh();}));
   if(!saving){
    if(actions.getChildCount()>0)gap(actions,10);
    flex(actions,rowButton(saved?"Dismiss":"Cancel",false,t->{t.stop(true);refresh();}));
   }
  }
 }
 void refresh(){
  if(list==null)return;
  List<Transfer> jobs=new ArrayList<>(Transfer.jobs);
  long now=SystemClock.elapsedRealtime();
  int waiting=0;
  List<Transfer> shown=new ArrayList<>();
  for(Transfer t:jobs){
   if(isActiveTransfer(t))t.recordSpeed(transferDone(t),now);
   int status=t.result!=null?2:t.state.startsWith("Failed")?3:1;
   boolean visible=(queueTab==0||queueTab==status)&&(category==0||category==Links.category(t.name))
    &&(searchText.isEmpty()||t.name.toLowerCase(Locale.ROOT).contains(searchText));
   if(visible){
    shown.add(t);if(t.state.equals("Queued"))waiting++;
   }
  }
  if(order==0&&waiting>1){
   // New jobs are inserted at the front of history, but workers run in FIFO order.
   Map<Runnable,Transfer> byTask=new IdentityHashMap<>();
   for(Transfer t:shown)if(t.state.equals("Queued")&&t.queuedTask!=null)byTask.put(t.queuedTask,t);
   List<Transfer> queued=new ArrayList<>();
   for(Runnable worker:Transfer.worker.getQueue().toArray(new Runnable[0])){
    Transfer t=byTask.remove(worker);
    if(t!=null)queued.add(t);
   }
   Set<Transfer> waitingSet=new HashSet<>(queued);
   int next=0;
   for(int i=0;i<shown.size();i++)if(waitingSet.contains(shown.get(i)))shown.set(i,queued.get(next++));
  }
  if(order==1)shown.sort(Comparator.comparing(t->t.name,String.CASE_INSENSITIVE_ORDER));
  if(order==2){
   Map<Transfer,Long> sizes=new HashMap<>();
   for(Transfer t:shown)sizes.put(t,Math.max(t.total,t.done));
   shown.sort((a,b)->Long.compare(sizes.get(b),sizes.get(a)));
  }
  downloads.update(shown);
  boolean first=jobs.isEmpty();
  emptyQueue.setVisibility(shown.isEmpty()?View.VISIBLE:View.GONE);
  summary.setVisibility(first?View.GONE:View.VISIBLE);
  if(!first)setIfChanged(summary,shown.size()+" of "+jobs.size()+(jobs.size()==1?" file":" files")+
    (order==0&&waiting>1?"   ·   Hold a queued name and drag to move it up":""));
  if(shown.isEmpty()){
   setIfChanged(emptyTitle,first?"No downloads yet":"No matching downloads");
   setIfChanged(emptyHelp,first?"Add a link above, or open a page and tap Media to save a file.":"Try another search or show all files.");
   setIfChanged(emptyAction,first?"Go to browser":"Show all downloads");
  }
 }
 final Runnable tick=new Runnable(){
  public void run(){
   if(screen==1)refresh();
   else if(screen==2)renderStatus();
   else if(!current.home)current.scan(null);
   timer.postDelayed(this,screen==0?2200:500);
  }
 };
 protected void onResume(){
  super.onResume();
  suppressNextLock=false;
  if(locked){
   if(!AppLock.canAuthenticate(this))onUnlockSuccess();
   else if(!authInFlight&&!unlockCancelled)triggerUnlock();
   return;
  }
  if(screen==0&&!current.home)current.web.onResume();
  timer.post(tick);
 }
 protected void onPause(){persistTabs();timer.removeCallbacks(tick);current.web.onPause();super.onPause();}
 protected void onStop(){
  if(!isChangingConfigurations()&&!authInFlight&&!suppressNextLock){
   sensitiveUnlocked=false;
   unlockCancelled=false;
   if(AppLock.lockOnResume(this)&&AppLock.canAuthenticate(this)){
    locked=true;applyLockUi();
   }
  }
  super.onStop();
 }
 protected void onDestroy(){
  if(isFinishing()&&PrivacyTools.clearOnExit(getApplicationContext())){
   History.clear(getApplicationContext());
   SavedTabs.clear(getApplicationContext());
   CookieManager.getInstance().removeAllCookies(null);
   WebStorage.getInstance().deleteAllData();
  }
  timer.removeCallbacksAndMessages(null);stage.removeAllViews();for(Tab t:tabs)t.dispose();super.onDestroy();
 }
}
