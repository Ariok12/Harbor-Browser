package dev.harbor;

import android.app.*;
import android.content.*;
import android.os.*;
import android.view.View;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/** For a disposable emulator only. Uses a synthetic document, never a user's page. */
public class Smoke extends Recovery {
 Main a;
 static boolean harborPackage(CharSequence name){
  return "dev.harbor".equals(String.valueOf(name))||"dev.harbor.testbuild".equals(String.valueOf(name));
 }

 void ui(Runnable task){
  AtomicReference<Throwable> failure=new AtomicReference<>();
  runOnMainSync(()->{try{task.run();}catch(Throwable t){failure.set(t);}});
  if(failure.get()!=null)throw new AssertionError(failure.get());
 }
 String js(String code)throws Exception{
  CountDownLatch latch=new CountDownLatch(1);
  AtomicReference<String> result=new AtomicReference<>();
  ui(()->a.current.web.evaluateJavascript(code,s->{result.set(s);latch.countDown();}));
  check(latch.await(6,TimeUnit.SECONDS),"JavaScript timeout");
  return result.get();
 }
 public void onStart(){
  if("reuse".equals(phase)){ReuseTest.run(this);return;}
  if("extras".equals(phase)){ExtrasTest.run(this);return;}
  if("ytProbe".equals(phase)){ExtrasTest.runYtProbe(this);return;}
  if("batchCheck".equals(phase)){ExtrasTest.runBatchCheck(this);return;}
  if("smallDownload".equals(phase)){ExtrasTest.runSmallDownload(this);return;}
  if("triageCheck".equals(phase)){ExtrasTest.runTriageCheck(this);return;}
  if("queue9".equals(phase)){QueueTest.run(this);return;}
  if("redesign".equals(phase)){RedesignTest.run(this);return;}
  if("hlsPair".equals(phase)){HlsPairTest.run(this);return;}
  if("native".equals(phase)){NativeTest.run(this);return;}
  if("stream".equals(phase)){StreamTest.run(this);return;}
  if("segments".equals(phase)){SegmentResumeTest.run(this);return;}
  if("ranges".equals(phase)){RangeResumeTest.run(this);return;}
  if("player".equals(phase)){PlayerQualityTest.run(this);return;}
  if("paste".equals(phase)){PasteTest.run(this);return;}
  if("concurrency".equals(phase)){ConcurrencyTest.run(this);return;}
  if(phase!=null){super.onStart();return;}
  Bundle result=new Bundle();
  try{
   a=(Main)startActivitySync(new Intent(getTargetContext(),Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
   ui(()->{
    a.strict=true;a.blocking=true;
    a.current.home=false;a.select(a.current);
    a.current.web.loadDataWithBaseURL("https://harbor.invalid/","<title>Local</title><p class='ad-slot'>ad</p><p>Content</p><video preload='none' src='https://harbor.invalid/movie.mp4'></video>","text/html","UTF-8","https://harbor.invalid/");
   });
   for(int i=0;i<30&&!"true".equals(js("!!document.querySelector('.ad-slot')"));i++)Thread.sleep(150);
   String hidden="getComputedStyle(document.querySelector('.ad-slot')).display==='none'";
   ui(()->{a.applyProtection();});
   check("true".equals(js(hidden)),"Strict CSS");
   js("document.getElementById('harbor-filter-style').remove();let box=document.createElement('aside');box.className='popup-ad';document.body.appendChild(box);");
   Thread.sleep(600);
   check("true".equals(js("getComputedStyle(document.querySelector('.popup-ad')).display==='none'")),"Late ad after style removal");
   check(Protection.matches(Protection.parse("ADS.example.org, tracker.example.org"),"child.ads.example.org"),"custom subdomains");
   check(!Protection.matches(Protection.parse("ads.example.org"),"notads.example.org"),"domain boundary");
   try{Protection.parse("https://example.org/path");throw new AssertionError("bad domain accepted");}catch(IllegalArgumentException expected){}
   check(Transfer.safePage("https://example.org/watch?v=1"),"safePage valid");
   check(!Transfer.safePage("http://example.org/watch"),"safePage http");
   check(!Transfer.safePage(null),"safePage null");
   check(!Transfer.safePage(""),"safePage empty");
   check(!Transfer.safePage("https://user@example.org/"),"safePage userinfo");
   char[] longPath=new char[8200];java.util.Arrays.fill(longPath,'a');
   check(!Transfer.safePage("https://example.org/"+new String(longPath)),"safePage length");
   check("true".equals(js("window.open('about:blank')===null")),"Popup");
   check(Rules.intrusive("/vast.xml")&&Rules.intrusive("/vast/123")&&Rules.intrusive("/preroll/ad")&&Rules.intrusive("/ima3.js")&&Rules.intrusive("/_xa/ads_batch")&&Rules.jsonAd("/_xa/ads_batch"),"Preroll rules");
   check(!Rules.intrusive("/vmap-player.js")&&Rules.intrusive("/vmap/ad")&&!Rules.intrusive("/ptracking_init.js")&&Rules.videoAd("www.youtube.com","/ptracking",""),"Anchored ad rules");
   check(!Rules.intrusive("/videos/movie.mp4")&&!Rules.intrusive("/hls/master.m3u8"),"Preroll rules allow media");
   byte[] blank=Main.getBlankAd(a);
   check(blank.length==1486&&new String(blank,4,4,java.nio.charset.StandardCharsets.ISO_8859_1).equals("ftyp"),"Blank ad MP4 asset");
   android.webkit.WebResourceResponse r206=Main.blankVideoResponse(new java.util.HashMap<>(),"bytes=0-15",blank);
   check(r206.getStatusCode()==206&&"bytes 0-15/1486".equals(r206.getResponseHeaders().get("Content-Range"))&&"16".equals(r206.getResponseHeaders().get("Content-Length")),"Blank MP4 206 range");
   android.webkit.WebResourceResponse r200=Main.blankVideoResponse(new java.util.HashMap<>(),null,blank);
   check(r200.getStatusCode()==200&&"1486".equals(r200.getResponseHeaders().get("Content-Length")),"Blank MP4 200 full");
   java.util.function.BiFunction<String,String[],android.webkit.WebResourceRequest> req=(m,kv)->new android.webkit.WebResourceRequest(){
    public android.net.Uri getUrl(){return android.net.Uri.parse("https://ads.example.org"+kv[0]);}
    public boolean isForMainFrame(){return false;}
    public boolean isRedirect(){return false;}
    public boolean hasGesture(){return false;}
    public String getMethod(){return m;}
    public java.util.Map<String,String> getRequestHeaders(){
     java.util.Map<String,String> h=new java.util.HashMap<>();
     for(int i=1;i+1<kv.length;i+=2)h.put(kv[i],kv[i+1]);
     return h;
    }
   };
   android.webkit.WebResourceResponse bJsFetch=Main.blockedResponse(req.apply("GET",new String[]{"/pagead/js/adsbygoogle.js","Sec-Fetch-Dest","empty","Accept","*/*"}),"/pagead/js/adsbygoogle.js",blank);
   check(bJsFetch.getStatusCode()==200&&"application/javascript".equals(bJsFetch.getMimeType()),"Blocked adsbygoogle fetch 200 JS");
   android.webkit.WebResourceResponse bScript=Main.blockedResponse(req.apply("GET",new String[]{"/ad.js","Sec-Fetch-Dest","script","Accept","*/*"}),"/ad.js",blank);
   check(bScript.getStatusCode()==200&&"application/javascript".equals(bScript.getMimeType()),"Blocked script 200 JS");
   android.webkit.WebResourceResponse bEvents=Main.blockedResponse(req.apply("POST",new String[]{"/events","Sec-Fetch-Dest","empty","Accept","*/*"}),"/events",blank);
   check(bEvents.getStatusCode()==200&&"application/json".equals(bEvents.getMimeType()),"Blocked fetch /events 200 JSON");
   android.webkit.WebResourceResponse bOpt=Main.blockedResponse(req.apply("OPTIONS",new String[]{"/events"}),"/events",blank);
   check(bOpt.getStatusCode()==204&&"0".equals(bOpt.getResponseHeaders().get("Content-Length")),"Blocked OPTIONS 204");
   android.webkit.WebResourceResponse bMp4=Main.blockedResponse(req.apply("GET",new String[]{"/ad.mp4","Sec-Fetch-Dest","video"}),"/ad.mp4",blank);
   check(bMp4.getStatusCode()==200&&"video/mp4".equals(bMp4.getMimeType())&&"1486".equals(bMp4.getResponseHeaders().get("Content-Length")),"Blocked mp4 200 blank_ad");
   android.webkit.WebResourceResponse bHls=Main.blockedResponse(req.apply("GET",new String[]{"/ad.m3u8","Sec-Fetch-Dest","empty"}),"/ad.m3u8",blank);
   check(bHls.getStatusCode()==404,"Blocked m3u8 404");
   android.webkit.WebResourceResponse bImg=Main.blockedResponse(req.apply("GET",new String[]{"/pixel.gif","Sec-Fetch-Dest","image","Accept","image/*"}),"/pixel.gif",blank);
   check(bImg.getStatusCode()==200&&"image/gif".equals(bImg.getMimeType())&&"43".equals(bImg.getResponseHeaders().get("Content-Length")),"Blocked image 200 GIF");
   js("window.__adSkipped=false;window.__mgpSkipped=false;window.__introSkipped=false;let sa=document.createElement('button');sa.className='vast-skip-button';sa.textContent='Skip Ad';sa.onclick=()=>window.__adSkipped=true;document.body.appendChild(sa);let ma=document.createElement('button');ma.className='mgp_adRollSkipButton';ma.textContent='Skip';ma.onclick=()=>window.__mgpSkipped=true;document.body.appendChild(ma);let si=document.createElement('button');si.textContent='Skip intro';si.onclick=()=>window.__introSkipped=true;document.body.appendChild(si);");
   Thread.sleep(650);
   check("true".equals(js("window.__adSkipped===true&&window.__mgpSkipped===true&&window.__introSkipped===false")),"Generic pre-roll skip without touching Skip intro");
   ui(()->{a.strict=false;a.applyProtection();});
   check("false".equals(js(hidden)),"Standard CSS removal");
   check("true".equals(js("typeof window.__harborUndo==='undefined'")),"Undo hook removed");
   ui(()->{a.strict=true;a.setException("harbor.invalid",true);});
   check(!a.current.filtering(),"Exception mismatch for "+a.current.site);
   check("false".equals(js(hidden)),"Exception CSS");
   js("let v=document.createElement('video');v.preload='none';v.innerHTML='<source src=\"https://harbor.invalid/list\" type=\"application/vnd.apple.mpegurl\">';document.body.appendChild(v);");
   ui(()->{a.setException("harbor.invalid",false);a.current.scan(null);});
   check("true".equals(js(hidden)),"Restored protection");
   Thread.sleep(350);
   ui(()->{
    Main.Tab first=a.current;
    check(first.found.containsKey("https://harbor.invalid/movie.mp4"),"Media detection");
    check("HLS".equals(first.found.get("https://harbor.invalid/list")),"Dynamic HLS source");
    first.detect("https://harbor.invalid/chunk.ts","Video");
    check(!first.found.containsKey("https://harbor.invalid/chunk.ts"),"Fragment suppression");
    int previousTabs=a.tabs.size();
    a.add();a.show(1);a.show(2);a.back();a.select(first);
    check(a.tabs.size()==previousTabs+1&&a.current==first&&a.screen==0,"Tab retention");
    check(a.current.web.getSettings().supportMultipleWindows(),"Strict popup control");
    a.blocking=false;a.applyProtection();
    check(!a.current.strong(),"Disabled protection");
    a.blocking=true;a.applyProtection();
   });
   check("true".equals(js("document.title==='Local'")),"Page survived navigation");
   ui(()->{
    a.show(1);
    check(a.current.web.createPrintDocumentAdapter("Document")!=null,"PDF adapter");
   });
   try{
    History.clear(a);
    check(History.list(a).isEmpty(),"history clear");
    History.record(a,"https://example.org/a","Page A");
    History.record(a,"http://bad.example/b","Bad");
    java.util.List<History.Entry> hist=History.list(a);
    check(hist.size()==1&&"https://example.org/a".equals(hist.get(0).url)&&"Page A".equals(hist.get(0).title),"history ignores non-HTTPS");
    History.record(a,"https://example.org/c","Page C");
    hist=History.list(a);
    check(hist.size()==2&&"https://example.org/c".equals(hist.get(0).url)&&"https://example.org/a".equals(hist.get(1).url),"history newest first");
    History.updateTitle(a,"https://example.org/a","Updated A");
    hist=History.list(a);
    check("https://example.org/c".equals(hist.get(0).url)&&"Updated A".equals(hist.get(1).title),"history updateTitle in place");
    History.record(a,"https://example.org/a","");
    hist=History.list(a);
    check(hist.size()==2&&"https://example.org/a".equals(hist.get(0).url)&&"Updated A".equals(hist.get(0).title),"history move to top preserves title");
    History.remove(a,"https://example.org/c");
    hist=History.list(a);
    check(hist.size()==1&&"https://example.org/a".equals(hist.get(0).url),"history remove");
   }finally{
    History.clear(a);
   }
   try{
    SavedTabs.clear(a);
    check(SavedTabs.load(a).isEmpty(),"saved tabs clear");
    java.util.List<SavedTabs.Entry> tabsToSave=new java.util.ArrayList<>();
    tabsToSave.add(new SavedTabs.Entry("http://insecure.example/skip","Skip HTTP"));
    char[] longTitle=new char[200];java.util.Arrays.fill(longTitle,'T');
    String overlong=new String(longTitle);
    for(int i=0;i<14;i++)tabsToSave.add(new SavedTabs.Entry("https://example.org/tab/"+i,i==0?overlong:"Tab "+i));
    SavedTabs.save(a,tabsToSave);
    java.util.List<SavedTabs.Entry> loaded=SavedTabs.load(a);
    check(loaded.size()==SavedTabs.LIMIT,"saved tabs limit 12");
    check("https://example.org/tab/0".equals(loaded.get(0).url),"saved tabs skips http");
    check(loaded.get(0).title.length()==140,"saved tabs title truncated to 140");
    check("https://example.org/tab/11".equals(loaded.get(11).url),"saved tabs keeps first 12 valid");
    SavedTabs.save(a,java.util.Collections.emptyList());
    check(SavedTabs.load(a).isEmpty(),"saved tabs empty list auto-clears");
    SavedTabs.save(a,java.util.Collections.singletonList(new SavedTabs.Entry("https://example.org/keep","Keep")));
    check(SavedTabs.load(a).size()==1&&"".equals(SavedTabs.load(a).get(0).group),"saved tabs repopulate & 2-arg default group");
    char[] g40=new char[40];java.util.Arrays.fill(g40,'G');
    SavedTabs.save(a,java.util.Arrays.asList(
     new SavedTabs.Entry("https://example.org/grp","Grp","  Work  "),
     new SavedTabs.Entry("https://example.org/cap","Cap",new String(g40))));
    java.util.List<SavedTabs.Entry> grouped=SavedTabs.load(a);
    check(grouped.size()==2&&"Work".equals(grouped.get(0).group)&&grouped.get(1).group.length()==SavedTabs.GROUP_LIMIT,"saved tabs group trim/cap/persist");
    SavedTabs.clear(a);
    check(SavedTabs.load(a).isEmpty(),"saved tabs final clear");
   }finally{
    SavedTabs.clear(a);
   }
   // Harbor 0.8.0 checks (Custom DNS, DownloadPrefs, PrivacyTools, BrowserTools)
   int oldDnsMode=Doh.mode(a);
   String oldDnsUrl=Doh.customUrl(a);
   boolean oldWifi=DownloadPrefs.wifiOnly(a);
   boolean oldTypeFolders=DownloadPrefs.typeFolders(a);
   int oldSpeed=DownloadPrefs.speedLimitKbps(a);
   String oldFolder=DownloadPrefs.folderUri(a);
   boolean oldLockResume=AppLock.lockOnResume(a),oldLockSens=AppLock.lockSensitive(a);
   boolean oldClear=PrivacyTools.clearOnExit(a),oldHttps=PrivacyTools.httpsOnly(a),oldConsent=PrivacyTools.hideConsent(a);
   String oldCss=PrivacyTools.customCss(a);
   try{
    check("https://dns.example.org/dns-query".equals(Doh.validateUrl("https://DNS.example.org/dns-query")),"DoH validateUrl valid");
    check("".equals(Doh.validateUrl("http://dns.example.org/dns-query")),"DoH rejects HTTP");
    check("".equals(Doh.validateUrl("https://user@dns.example.org/dns-query")),"DoH rejects userinfo");
    check("".equals(Doh.validateUrl("https://dns.example.org/dns-query#frag")),"DoH rejects fragment");
    check(Doh.CLOUDFLARE_URL.equals(Doh.endpoint(Doh.MODE_CLOUDFLARE,"")),"DoH Cloudflare endpoint");
    check(Doh.GOOGLE_URL.equals(Doh.endpoint(Doh.MODE_GOOGLE,"")),"DoH Google endpoint");
    check(Doh.QUAD9_URL.equals(Doh.endpoint(Doh.MODE_QUAD9,"")),"DoH Quad9 endpoint");
    check(!Doh.isPublicAddress(java.net.InetAddress.getByName("127.0.0.1")),"DoH blocks loopback");
    check(!Doh.isPublicAddress(java.net.InetAddress.getByName("10.0.0.1")),"DoH blocks RFC1918");
    check(!Doh.isPublicAddress(java.net.InetAddress.getByName("100.64.0.1")),"DoH blocks CGNAT");
    check(Doh.isPublicAddress(java.net.InetAddress.getByName("1.1.1.1")),"DoH allows public IPv4");
    Doh.save(a,Doh.MODE_CLOUDFLARE,"");
    check("Cloudflare".equals(Doh.summary(a)),"DoH summary Cloudflare");
    Doh.save(a,Doh.MODE_SYSTEM,"");
    check("System default".equals(Doh.summary(a)),"DoH summary System");
    DownloadPrefs.setWifiOnly(a,true);
    check(DownloadPrefs.wifiOnly(a),"DownloadPrefs wifiOnly");
    DownloadPrefs.setTypeFolders(a,true);
    check(DownloadPrefs.typeFolders(a),"DownloadPrefs typeFolders true");
    DownloadPrefs.setTypeFolders(a,false);
    check(!DownloadPrefs.typeFolders(a),"DownloadPrefs typeFolders false");
    check("Video".equals(DownloadPrefs.subfolderFor("c.bin","pair"))&&"Audio".equals(DownloadPrefs.subfolderFor("t.bin","ytAudio"))
     &&"Documents".equals(DownloadPrefs.subfolderFor("s.bin","ytCaption"))&&"Archives".equals(DownloadPrefs.subfolderFor("a.zip","file"))
     &&"Images".equals(DownloadPrefs.subfolderFor("p.png","file")),"DownloadPrefs subfolderFor");
    check(!oldLockResume&&!oldLockSens,"AppLock defaults false");
    AppLock.setLockOnResume(a,true);AppLock.setLockSensitive(a,true);
    check(AppLock.lockOnResume(a)&&AppLock.lockSensitive(a),"AppLock round-trip");
    AppLock.canAuthenticate(a);
    Transfer st=new Transfer(a,"https://rr1.googlevideo.com/videoplayback?expire=1","t.mp4","UA",new java.io.File(a.getCacheDir(),"smoke-t-"+System.nanoTime()));
    try{
     check(!st.hasPartialData()&&!st.strictResume&&!st.isYouTubeExpired(),"Transfer defaults");
     st.done=16;check(st.hasPartialData(),"Transfer hasPartialData");
     st.strictResume=true;check(st.strictResume,"Transfer strictResume");
     st.pageUrl="https://www.youtube.com/watch?v=dQw4w9WgXcQ";
     check(st.isYouTubeExpired(),"Transfer expired query");
     st.url="https://rr1.googlevideo.com/videoplayback?expire=4102444800";
     check(!st.isYouTubeExpired(),"Transfer future expire");
     st.state="Failed · HTTP 403";
     check(st.isYouTubeExpired(),"Transfer HTTP 403 expired");
     st.recordSpeed(0,1000);st.recordSpeed(500,1800);
     check(st.speedHistory().length==0,"Transfer speed 900ms gate");
     st.recordSpeed(1000,2000);
     check(st.speedHistory().length==1&&st.avgSpeedBps()==1000&&st.peakSpeedBps==1000,"Transfer speed ring buffer");
    }finally{st.record.delete();st.part.delete();}
    DownloadPrefs.setSpeedLimitKbps(a,1024);
    check(DownloadPrefs.speedLimitKbps(a)==1024,"DownloadPrefs speedLimit");
    DownloadPrefs.setSpeedLimitKbps(a,999);
    check(DownloadPrefs.speedLimitKbps(a)==0,"DownloadPrefs invalid speedLimit resets");
    check("1m 10s left".equals(DownloadPrefs.etaText(7000,100)),"DownloadPrefs etaText");
    new DownloadPrefs.Throttle(1024*1024).consume(1024);
    java.util.List<String> validCss=PrivacyTools.validateSelectors(".ad-box\n#promo");
    check(validCss.size()==2&&PrivacyTools.customCssScript(validCss).contains("harbor-user-css"),"PrivacyTools CSS valid");
    boolean cssRejected=false;
    try{PrivacyTools.validateSelectors("body{background:url(x)}");}catch(IllegalArgumentException e){cssRejected=true;}
    check(cssRejected,"PrivacyTools rejects bad CSS");
    PrivacyTools.BlockedLog blog=new PrivacyTools.BlockedLog();
    for(int i=0;i<60;i++)blog.record("https://ad"+i+".example.org/path?x=1");
    check(blog.snapshot().size()==PrivacyTools.MAX_BLOCKED_HOSTS,"BlockedLog capped at 50");
    String backup=BrowserTools.exportBackupJson(a,java.util.Collections.singletonList(new String[]{"Docs","https://example.org/docs"}),a.settings,Doh.prefs(a),a.getSharedPreferences(DownloadPrefs.PREFS,0));
    BrowserTools.ImportResult ir=BrowserTools.importBackupJson(backup,a,a.settings,Doh.prefs(a),a.getSharedPreferences(DownloadPrefs.PREFS,0));
    check(ir.bookmarks.size()==1&&"https://example.org/docs".equals(ir.bookmarks.get(0)[1]),"BrowserTools backup round-trip");
    boolean badSchema=false;
    try{BrowserTools.importBackupJson("{\"schema\":99}",a,a.settings,Doh.prefs(a),a.getSharedPreferences(DownloadPrefs.PREFS,0));}catch(IllegalArgumentException e){badSchema=true;}
    check(badSchema,"BrowserTools rejects schema!=1");
    boolean badDnsMode=false;
    try{BrowserTools.importBackupJson("{\"schema\":1,\"dns_mode\":\"cloudflare\"}",a,a.settings,Doh.prefs(a),a.getSharedPreferences(DownloadPrefs.PREFS,0));}catch(IllegalArgumentException e){badDnsMode=true;}
    check(badDnsMode,"BrowserTools rejects string dns_mode");
    boolean ipBlocked=false;
    try{Doh.save(a,Doh.MODE_CLOUDFLARE,"");Doh.open(new java.net.URL("https://127.0.0.1/test"));}catch(java.io.IOException e){ipBlocked=true;}
    check(ipBlocked,"DoH blocks loopback IP literal");
    ui(()->{
     a.strict=true;a.blocking=true;
     a.setException("tracker-allow.example.org",true);
     check(!a.current.blockedUrl(android.net.Uri.parse("https://tracker-allow.example.org/a.js")),"Per-host exception allows third-party host");
     a.setException("tracker-allow.example.org",false);
     android.widget.ImageView op=a.prev,on=a.next,om=a.mediaTool;
     try{check(new BrowserBar(a).getChildCount()==6,"BrowserBar present with 6 targets");}
     finally{a.prev=op;a.next=on;a.mediaTool=om;}
    });
   }finally{
    Doh.save(a,oldDnsMode,oldDnsUrl);
    DownloadPrefs.setWifiOnly(a,oldWifi);
    DownloadPrefs.setTypeFolders(a,oldTypeFolders);
    DownloadPrefs.setSpeedLimitKbps(a,oldSpeed);
    DownloadPrefs.setFolderUri(a,oldFolder);
    AppLock.setLockOnResume(a,oldLockResume);
    AppLock.setLockSensitive(a,oldLockSens);
    PrivacyTools.setClearOnExit(a,oldClear);
    PrivacyTools.setHttpsOnly(a,oldHttps);
    PrivacyTools.setHideConsent(a,oldConsent);
    PrivacyTools.setCustomCss(a,oldCss);
   }
   if(Transfer.jobs.isEmpty()&&Build.HARDWARE.contains("ranchu")){
    CountDownLatch gate=new CountDownLatch(1);
    Transfer.worker.execute(()->{try{gate.await(10,TimeUnit.SECONDS);}catch(InterruptedException ignored){}});
    try{
     ui(()->{
      try{
       Transfer t=new Transfer(a,LINK,"replace.txt","test","file",0,null,"https://harbor.invalid/watch");
       Transfer other=new Transfer(a,LINK+"?2","other.txt","test");
       check("https://harbor.invalid/watch".equals(t.pageUrl),"pageUrl stored");
       t.setPageUrl("https://harbor.invalid/new-watch");
       check("https://harbor.invalid/new-watch".equals(t.pageUrl),"pageUrl updated");
       boolean rejected=false;
       try{t.setPageUrl("http://bad");}catch(java.io.IOException expected){rejected=true;}
       check(rejected&&"https://harbor.invalid/new-watch".equals(t.pageUrl),"bad pageUrl rejected");
       a.batchAction(0);
       check(t.state.equals("Paused")&&other.state.equals("Paused"),"pause all");
       int index=0;
       while(index<a.downloads.getCount()&&a.downloads.getItem(index)!=t)index++;
       check(index<a.downloads.getCount(),"download row");
       Main.DownloadRow row=(Main.DownloadRow)a.downloads.getView(index,null,a.list).getTag();
       android.widget.PopupMenu menu=new android.widget.PopupMenu(a,row.more);
       a.populateRowMenu(menu.getMenu(),t);
       java.util.Set<String> titles=new java.util.HashSet<>();
       for(int i=0;i<menu.getMenu().size();i++)titles.add(menu.getMenu().getItem(i).getTitle().toString());
       check(titles.contains("Refresh download link")&&titles.contains("Details"),"row menu items");
       t.replace(LINK+"?new");
       check(t.url.endsWith("?new")&&t.done==0&&t.state.equals("Queued"),"replacement");
       a.batchAction(1);check(other.state.equals("Queued"),"resume all");
       a.batchAction(4);check(Transfer.jobs.isEmpty(),"remove unfinished");
      }catch(Exception e){throw new AssertionError(e);}
     });
    }finally{gate.countDown();}
    Transfer.worker.submit(()->{}).get();
    result.putString("actions","PASS: pause, replace link, resume and remove queued jobs");
   }
   result.putString("stream",result.getString("actions","Skipped batch check")+"\nPASS: dynamic ad repair, custom domains, print adapter, history, saved tabs, strict, popup, standard, site exceptions, disabled protection, media, tabs and navigation\n");
   finish(Activity.RESULT_OK,result);
  }catch(Throwable e){
   result.putString("stream",android.util.Log.getStackTraceString(e));
   finish(Activity.RESULT_CANCELED,result);
  }
 }
}
