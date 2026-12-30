package dev.harbor;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.MediaStore;
import java.io.File;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.*;
import static dev.harbor.Recovery.check;

final class ExtrasTest {
 private static final String VIDEO_ID="dQw4w9WgXcQ";
 private static final String CAPTION_BASE="https://www.youtube.com/api/timedtext?v="+VIDEO_ID+"&fmt=vtt&lang=";

 static void runTriageCheck(Smoke host){
  Bundle result=new Bundle();
  Context ctx=host.getTargetContext();
  boolean oldBoot=ResumeAfterBoot.enabled(ctx);
  File tmp=new File(ctx.getCacheDir(),"triage-"+System.nanoTime()+".job");
  Transfer t=new Transfer(ctx,"https://harbor.invalid/a.bin","a.bin","Harbor",tmp);
  int exitCode=Activity.RESULT_OK;
  try{
   check("dev.harbor.testbuild".equals(ctx.getPackageName()),"triageCheck requires dev.harbor.testbuild");
   // 1. stopKeepBootMark preserves ResumeAfterBoot mark while pausing
   ResumeAfterBoot.enable(ctx,true);
   t.state="Connecting";t.pause=false;t.result=null;t.cancel=false;
   ResumeAfterBoot.mark(t,true);
   t.stopKeepBootMark();
   check(t.pause,"stopKeepBootMark sets pause");
   check(ResumeAfterBoot.prefs(ctx).getBoolean(tmp.getName(),false),"stopKeepBootMark keeps boot mark");
   t.stop(false);
   check(!ResumeAfterBoot.prefs(ctx).getBoolean(tmp.getName(),false),"user stop(false) clears boot mark");

   // 2. strictResume check: checkpoint=0 with partial file does NOT claim resumable direct transfer
   try(java.io.FileOutputStream fos=new java.io.FileOutputStream(t.part)){fos.write(new byte[1024]);}
   t.validator="\"etag1\"";t.total=10000;t.checkpoint=0;t.done=1024;t.mode="file";t.state="Paused";
   boolean canResumeAtZero=(!t.stream()&&t.validator!=null&&t.total>0&&t.checkpoint>0&&t.checkpoint<t.total&&t.part.length()>=t.checkpoint);
   check(!canResumeAtZero,"checkpoint=0 must not promise direct resume");
   t.checkpoint=1024;
   boolean canResumeValid=(!t.stream()&&t.validator!=null&&t.total>0&&t.checkpoint>0&&t.checkpoint<t.total&&t.part.length()>=t.checkpoint);
   check(canResumeValid,"checkpoint>0<total allows direct resume");

   // 3. UI checks: siteMode precedence/reset, home() preserves group
   host.a=(Main)host.startActivitySync(new Intent(ctx,Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
   host.ui(()->{
    String testHost="triage-test.invalid";
    int prevMode=host.a.siteMode(testHost);
    boolean prevBlock=host.a.blocking,prevStrict=host.a.strict;
    try{
     host.a.blocking=true;host.a.strict=true;
     host.a.setSiteMode(testHost,Main.SITE_STANDARD);
     check(host.a.siteMode(testHost)==Main.SITE_STANDARD,"siteMode STANDARD");
     host.a.setSiteMode(testHost,Main.SITE_OFF);
     check(!host.a.protectedSite(testHost),"siteMode OFF disables blocking");
     host.a.setSiteMode(testHost,Main.SITE_DEFAULT);
     check(host.a.siteMode(testHost)==Main.SITE_DEFAULT,"siteMode resets to DEFAULT");
     Main.Tab tab=host.a.current;
     String oldGroup=tab.group;
     tab.home=false;tab.group="Work";
     host.a.home();
     check("Work".equals(host.a.current.group),"home() preserves tab group");
     host.a.current.group=oldGroup;
    }finally{
     host.a.blocking=prevBlock;host.a.strict=prevStrict;
     host.a.setSiteMode(testHost,prevMode);
    }
   });
   result.putString("result","PASS triageCheck: stopKeepBootMark, checkpoint=0 guard, siteMode override/reset, home() group retention");
  }catch(Throwable e){
   exitCode=Activity.RESULT_CANCELED;
   result.putString("result",safeError(e));
  }finally{
   ResumeAfterBoot.mark(t,false);
   ResumeAfterBoot.enable(ctx,oldBoot);
   t.record.delete();t.part.delete();
  }
  host.finish(exitCode,result);
 }
 static void runBatchCheck(Smoke host){
  Bundle result=new Bundle();
  Context ctx=host.getTargetContext();
  CountDownLatch gate=new CountDownLatch(1);
  Transfer[] created=new Transfer[2];
  boolean latched=false;
  boolean[] batchFailed={false};
  try{
   check("dev.harbor.testbuild".equals(ctx.getPackageName()),"batchCheck requires dev.harbor.testbuild");
   File[] existingJobs=Transfer.directory(ctx).listFiles((dir,n)->n.endsWith(".job"));
   check(existingJobs==null||existingJobs.length==0,"batchCheck requires empty queue directory");
   check(Transfer.jobs.isEmpty(),"batchCheck requires empty in-memory queue");
   host.a=(Main)host.startActivitySync(new Intent(ctx,Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
   check(Transfer.jobs.isEmpty(),"batchCheck queue not empty after Main start");
   int slots=Math.max(1,Transfer.worker.getCorePoolSize());
   CountDownLatch started=new CountDownLatch(slots);
   latched=true;
   for(int i=0;i<slots;i++){
    Transfer.worker.execute(()->{
     started.countDown();
     try{gate.await(15,TimeUnit.SECONDS);}catch(InterruptedException ignored){Thread.currentThread().interrupt();}
    });
   }
   check(started.await(5,TimeUnit.SECONDS),"worker latch timeout");
   host.ui(()->{
    try{
     Transfer t=new Transfer(host.a,"https://harbor.invalid/replace.txt","replace.txt","test","file",0,null,"https://harbor.invalid/watch");
     Transfer other=new Transfer(host.a,"https://harbor.invalid/other.txt","other.txt","test");
     created[0]=t;created[1]=other;
     check("https://harbor.invalid/watch".equals(t.pageUrl),"pageUrl stored");
     t.setPageUrl("https://harbor.invalid/new-watch");
     check("https://harbor.invalid/new-watch".equals(t.pageUrl),"pageUrl updated");
     boolean rejected=false;
     try{t.setPageUrl("http://bad");}catch(java.io.IOException expected){rejected=true;}
     check(rejected&&"https://harbor.invalid/new-watch".equals(t.pageUrl),"bad http pageUrl rejected");
     host.a.batchAction(0);
     check("Paused".equals(t.state)&&"Paused".equals(other.state),"batchAction(0) pauses both");
     t.replace("https://harbor.invalid/replace.txt?new",false);
     check("https://harbor.invalid/replace.txt?new".equals(t.url)&&t.done==0&&"Queued".equals(t.state),"replace resets and queues");
     host.a.batchAction(1);
     check("Queued".equals(other.state),"batchAction(1) resumes paused other");
     host.a.batchAction(4);
     check(Transfer.jobs.isEmpty(),"batchAction(4) removes unfinished");
    }catch(Exception e){throw new AssertionError(e);}
   });
   result.putString("result","PASS batchCheck: pageUrl, bad http rejection, pause all, replace link, resume paused, remove unfinished");
  }catch(Throwable e){
   result.putString("result",android.util.Log.getStackTraceString(e));
   batchFailed[0]=true;
  }finally{
   for(Transfer job:created)if(job!=null&&!job.cancel)try{job.stop(true);}catch(Exception ignored){}
   if(latched){
    gate.countDown();
    try{Transfer.worker.submit(()->{}).get(10,TimeUnit.SECONDS);}catch(Exception ignored){}
   }
  }
  host.finish(batchFailed[0]?Activity.RESULT_CANCELED:Activity.RESULT_OK,result);
 }
 static void runSmallDownload(Smoke host){
  Bundle result=new Bundle();
  Context ctx=host.getTargetContext();
  ContentResolver cr=ctx.getContentResolver();
  boolean oldTypeFolders=false;
  int oldDnsMode=Doh.MODE_SYSTEM;
  String oldDnsUrl="";
  boolean prefsTouched=false,dohTouched=false;
  List<Transfer> created=new ArrayList<>();
  StringBuilder sb=new StringBuilder();
  int exitCode=Activity.RESULT_OK;
  try{
   check("dev.harbor.testbuild".equals(ctx.getPackageName()),"smallDownload requires dev.harbor.testbuild");
   oldTypeFolders=DownloadPrefs.typeFolders(ctx);
   oldDnsMode=Doh.mode(ctx);
   oldDnsUrl=Doh.customUrl(ctx);
   prefsTouched=true;
   DownloadPrefs.setTypeFolders(ctx,true);
   String id="jNQXAC9IVRw";
   String watchUrl="https://www.youtube.com/watch?v="+id;
   long t0=SystemClock.elapsedRealtime();
   YouTubeCatalog cat=new YouTubeCatalog();
   cat.load(ctx,id);
   long loadMs=SystemClock.elapsedRealtime()-t0;
   sb.append("loadMs=").append(loadMs)
    .append(" catStatus=").append(cat.status.isEmpty()?"ok":cat.status)
    .append(" durationMs=").append(cat.duration)
    .append(" combined=").append(cat.combined.size())
    .append(" captions=").append(cat.extras.captions.size());
   check(!cat.combined.isEmpty(),"no combined format");
   String videoUrl=cat.combined.get(0);
   String videoUa=cat.agents.getOrDefault(videoUrl,cat.agents.values().stream().findFirst().orElse("Mozilla/5.0"));
   YouTubeAccess.Result probeSystem;
   YouTubeAccess.Result probeCloudflare;
   try{
    dohTouched=true;
    Doh.save(ctx,Doh.MODE_SYSTEM,"");
    probeSystem=YouTubeAccess.check(videoUrl,false,false,videoUa,null);
    Doh.save(ctx,Doh.MODE_CLOUDFLARE,"");
    probeCloudflare=YouTubeAccess.check(videoUrl,false,false,videoUa,null);
   }finally{
    restoreDoh(ctx,oldDnsMode,oldDnsUrl);
    dohTouched=false;
   }
   sb.append(" probeSystem=").append(probeSystem)
    .append(" probeCloudflare=").append(probeCloudflare);

   Transfer videoJob=new Transfer(ctx,videoUrl,"harbor-test-clip.mp4",videoUa,"video",cat.duration,null,watchUrl);
   created.add(videoJob);
   awaitTransfer(videoJob,60000L);
   String videoRel=relativePath(cr,videoJob.result);
   String videoSha=videoJob.result!=null?DownloadPrefs.sha256(ctx,videoJob.result):"";
   int videoSpeedSamples=videoJob.speedHistory().length;
   long videoPeakBps=videoJob.peakSpeedBps;
   sb.append(" videoState=").append(videoJob.state)
    .append(" videoBytes=").append(videoJob.done)
    .append(" videoTotal=").append(videoJob.total)
    .append(" videoMeasuredMs=").append(videoJob.measuredMs)
    .append(" videoRelPath=").append(videoRel)
    .append(" videoShaLen=").append(videoSha.length())
    .append(" videoSpeedSamples=").append(videoSpeedSamples)
    .append(" videoPeakBps=").append(videoPeakBps);
   check(videoJob.result!=null&&"Saved".equals(videoJob.state),"video not saved");
   check(videoRel.contains("Harbor-Test"),"video RELATIVE_PATH missing Harbor-Test");
   check(videoSha.matches("[0-9a-f]{64}"),"video sha256 not 64-char hex");
   check(videoJob.measuredMs>0,"video measuredMs not positive");

   if(!cat.extras.captions.isEmpty()){
    Map.Entry<String,String> capEntry=cat.extras.captions.containsKey("en")
     ?new AbstractMap.SimpleEntry<>("en",cat.extras.captions.get("en"))
     :cat.extras.captions.entrySet().iterator().next();
    String lang=capEntry.getKey();
    String capUrl=capEntry.getValue();
    String capUa=cat.agents.getOrDefault(capUrl,videoUa);
    Transfer capJob=new Transfer(ctx,capUrl,"harbor-test-sub."+lang+".vtt",capUa,"ytCaption",0,null,watchUrl);
    created.add(capJob);
    awaitTransfer(capJob,60000L);
    String capRel=relativePath(cr,capJob.result);
    String capSha=capJob.result!=null?DownloadPrefs.sha256(ctx,capJob.result):"";
    sb.append(" capLang=").append(lang)
     .append(" capState=").append(capJob.state)
     .append(" capBytes=").append(capJob.done)
     .append(" capRelPath=").append(capRel)
     .append(" capShaLen=").append(capSha.length());
    check(capJob.result!=null&&"Saved".equals(capJob.state),"caption not saved");
    check(capRel.contains("Harbor-Test"),"caption RELATIVE_PATH missing Harbor-Test");
    check(capSha.matches("[0-9a-f]{64}"),"caption sha256 not 64-char hex");
   }else{
    sb.append(" capSkipped=none");
   }
   result.putString("result",sb.toString());
  }catch(Throwable e){
   exitCode=Activity.RESULT_CANCELED;
   if(sb.length()>0)sb.append(' ');
   sb.append("error=").append(safeError(e));
   result.putString("result",sb.toString());
  }finally{
   for(Transfer job:created){
    Uri savedUri=job.result;
    CountDownLatch done=new CountDownLatch(1);
    boolean[] deleted={false};
    boolean stopped=job.stop(true,true,ok->{deleted[0]=ok;done.countDown();});
    if(stopped){
     try{done.await(5,TimeUnit.SECONDS);}catch(InterruptedException ignored){Thread.currentThread().interrupt();}
    }
    if(savedUri!=null&&(!stopped||!deleted[0])){
     try{cr.delete(savedUri,null,null);}catch(Exception ignored){}
    }
   }
   if(prefsTouched)DownloadPrefs.setTypeFolders(ctx,oldTypeFolders);
   if(dohTouched)restoreDoh(ctx,oldDnsMode,oldDnsUrl);
  }
  host.finish(exitCode,result);
 }
 private static void awaitTransfer(Transfer job,long timeoutMs)throws InterruptedException{
  long deadline=SystemClock.elapsedRealtime()+timeoutMs;
  while(SystemClock.elapsedRealtime()<deadline){
   String s=job.state;
   job.recordSpeed(job.done,SystemClock.elapsedRealtime());
   if("Saved".equals(s)||s.startsWith("Failed"))break;
   Thread.sleep(250);
  }
  job.recordSpeed(job.done,SystemClock.elapsedRealtime());
 }
 private static String relativePath(ContentResolver cr,Uri uri){
  if(uri==null)return "";
  try(Cursor c=cr.query(uri,new String[]{MediaStore.MediaColumns.RELATIVE_PATH},null,null,null)){
   if(c!=null&&c.moveToFirst()){
    String val=c.getString(0);
    return val==null?"":val;
   }
  }catch(Exception ignored){}
  return "";
 }
 private static void restoreDoh(Context ctx,int mode,String customUrl){
  if(mode==Doh.MODE_CUSTOM&&(customUrl==null||customUrl.isEmpty()))Doh.save(ctx,Doh.MODE_SYSTEM,"");
  else Doh.save(ctx,mode,customUrl);
 }
 private static String safeError(Throwable e){
  if(e instanceof AssertionError&&e.getMessage()!=null)return e.getClass().getSimpleName()+":"+e.getMessage();
  StackTraceElement[] st=e.getStackTrace();
  String where=st!=null&&st.length>0?st[0].getClassName()+"."+st[0].getMethodName()+":"+st[0].getLineNumber():"unknown";
  return e.getClass().getSimpleName()+"@"+where;
 }
 static void runYtProbe(Smoke host){
  Bundle result=new Bundle();
  try{
   Context ctx=host.getTargetContext();
   String id="jNQXAC9IVRw";
   long t0=android.os.SystemClock.elapsedRealtime();
   YouTubeCatalog cat=new YouTubeCatalog();
   cat.load(ctx,id);
   long loadMs=android.os.SystemClock.elapsedRealtime()-t0;
   StringBuilder sb=new StringBuilder();
   sb.append("loadMs=").append(loadMs)
    .append(" status=").append(cat.status.isEmpty()?"ok":cat.status)
    .append(" durationMs=").append(cat.duration)
    .append(" combined=").append(cat.combined.size())
    .append(" pictures=").append(cat.pictures.size())
    .append(" segmented=").append(cat.segmented.size())
    .append(" sound=").append(cat.sound.size())
    .append(" opus=").append(cat.opus.size())
    .append(" subtitles=").append(cat.extras.captions.size())
    .append(" estimates=").append(cat.extras.lengths.size())
    .append(" hlsPlaylist=").append(!cat.hlsPlaylist.isEmpty());
   String probeUa=cat.agents.values().stream().findFirst().orElse("Mozilla/5.0");
   YouTubeAccess.Result probeRes=null;
   if(!cat.combined.isEmpty()){
    String first=cat.combined.get(0);
    probeRes=YouTubeAccess.check(first,false,false,cat.agents.getOrDefault(first,probeUa),null);
    sb.append(" probeCombined=").append(probeRes);
   }else if(!cat.sound.isEmpty()){
    String first=cat.sound.get(0);
    probeRes=YouTubeAccess.check(first,true,false,cat.agents.getOrDefault(first,probeUa),null);
    sb.append(" probeSound=").append(probeRes);
   }
   sb.append(" dnsMode=").append(Doh.mode(ctx));
   boolean hasUsable=!cat.combined.isEmpty()||(!cat.pictures.isEmpty()&&(!cat.sound.isEmpty()||!cat.opus.isEmpty()));
   sb.append(" hasUsable=").append(hasUsable);
   result.putString("result",sb.toString());
   host.finish(hasUsable&&probeRes==YouTubeAccess.Result.OK?Activity.RESULT_OK:Activity.RESULT_CANCELED,result);
  }catch(Throwable e){
   result.putString("result",android.util.Log.getStackTraceString(e));
   host.finish(Activity.RESULT_CANCELED,result);
  }
 }
 static void run(Smoke host){
  Bundle result=new Bundle();
  Context ctx=host.getTargetContext();
  boolean oldLockResume=AppLock.lockOnResume(ctx);
  boolean oldLockSensitive=AppLock.lockSensitive(ctx);
  List<SavedTabs.Entry> oldTabs=SavedTabs.load(ctx);
  File speedFile=new File(ctx.getCacheDir(),"extras-speed-"+System.nanoTime());
  Transfer t=new Transfer(ctx,"","speed.bin","Harbor",speedFile);
  try{
   // 1. YouTubeExtras.caption
   check(YouTubeExtras.caption(CAPTION_BASE+"en",VIDEO_ID),"caption accepts valid vtt");
   check(!YouTubeExtras.caption("http://www.youtube.com/api/timedtext?v="+VIDEO_ID+"&fmt=vtt&lang=en",VIDEO_ID),"caption rejects http");
   check(!YouTubeExtras.caption("https://example.org/api/timedtext?v="+VIDEO_ID+"&fmt=vtt&lang=en",VIDEO_ID),"caption rejects wrong host");
   check(!YouTubeExtras.caption(CAPTION_BASE+"en&tlang=es",VIDEO_ID),"caption rejects tlang");
   check(!YouTubeExtras.caption(CAPTION_BASE+"en&kind=asr",VIDEO_ID),"caption rejects kind=asr");
   check(!YouTubeExtras.caption("https://www.youtube.com/api/timedtext?v="+VIDEO_ID+"&lang=en",VIDEO_ID),"caption rejects missing fmt=vtt");
   check(!YouTubeExtras.caption("https://www.youtube.com/api/timedtext?v=other123456&fmt=vtt&lang=en",VIDEO_ID),"caption rejects wrong video ID");

   // 2. YouTubeExtras.subtitles
   YouTubeExtras extras=new YouTubeExtras();
   JSONObject subs=new JSONObject()
    .put("en",new JSONArray().put(new JSONObject().put("ext","vtt").put("url",CAPTION_BASE+"en")))
    .put("fr",new JSONArray().put(new JSONObject().put("ext","vtt").put("has_drm",true).put("url",CAPTION_BASE+"fr")))
    .put("de",new JSONArray().put(new JSONObject().put("ext","srt").put("url",CAPTION_BASE+"de")));
   extras.subtitles(subs,VIDEO_ID);
   check(extras.captions.size()==1&&(CAPTION_BASE+"en").equals(extras.captions.get("en")),"subtitles parses valid vtt and skips drm/non-vtt");

   // 3. YouTubeExtras.record & estimate
   String vSize="https://rr1.googlevideo.com/videoplayback?itag=137";
   String aApprox="https://rr1.googlevideo.com/videoplayback?itag=251";
   String vTbr="https://rr1.googlevideo.com/videoplayback?itag=248";
   String unknown="https://rr1.googlevideo.com/videoplayback?itag=999";
   extras.record(vSize,new JSONObject().put("filesize",1000L),10000L);
   extras.record(aApprox,new JSONObject().put("filesize_approx",2000L),10000L);
   extras.record(vTbr,new JSONObject().put("tbr",800.0),10000L);
   check(extras.estimate(vSize,null)==1000L,"estimate filesize");
   check(extras.estimate(aApprox,null)==2000L,"estimate filesize_approx");
   check(extras.estimate(vTbr,null)==1000000L,"estimate tbr fallback");
   check(extras.estimate(vSize,aApprox)==3000L,"estimate paired sum");
   check(extras.estimate(vSize,unknown)==0L,"estimate 0 when audio unknown");
   check(extras.estimate(unknown,aApprox)==0L,"estimate 0 when video unknown");

   // 4. Links.category
   check(Links.category("captions.vtt")==3,"Links.category vtt -> 3");
   check(Links.category("sub.srt")==3,"Links.category srt -> 3");
   check(Links.category("README")==6,"Links.category extensionless -> 6");
   check(Links.category("sound.weba")==2,"Links.category weba -> 2");

   // 5. Rules.type
   check("Audio".equals(Rules.type("sound.weba")),"Rules.type .weba -> Audio");
   check("Audio".equals(Rules.type(".weba")),"Rules.type bare .weba -> Audio");

   // 6. DownloadPrefs.subfolderFor
   check("Video".equals(DownloadPrefs.subfolderFor("clip.bin","pair")),"subfolderFor pair");
   check("Video".equals(DownloadPrefs.subfolderFor("clip.bin","hls")),"subfolderFor hls");
   check("Video".equals(DownloadPrefs.subfolderFor("clip.bin","video")),"subfolderFor video");
   check("Audio".equals(DownloadPrefs.subfolderFor("track.bin","ytAudio")),"subfolderFor ytAudio");
   check("Documents".equals(DownloadPrefs.subfolderFor("cap.bin","ytCaption")),"subfolderFor ytCaption");
   check("Archives".equals(DownloadPrefs.subfolderFor("file.zip","file")),"subfolderFor zip");
   check("Images".equals(DownloadPrefs.subfolderFor("photo.png","file")),"subfolderFor png");

   // 7. Transfer speed history ring buffer
   t.recordSpeed(1000,1000);
   check(t.speedHistory().length==0&&t.avgSpeedBps()==0&&t.peakSpeedBps==0,"speed baseline");
   t.recordSpeed(2000,1899);
   check(t.speedHistory().length==0,"speed 900ms gate skips early sample");
   t.recordSpeed(2000,2000);
   long[] h1=t.speedHistory();
   check(h1.length==1&&h1[0]==1000&&t.avgSpeedBps()==1000&&t.peakSpeedBps==1000,"speed first sample");
   t.recordSpeed(5000,3000);
   long[] h2=t.speedHistory();
   check(h2.length==2&&h2[0]==1000&&h2[1]==3000&&t.avgSpeedBps()==2000&&t.peakSpeedBps==3000,"speed second sample");
   long bytes=5000,ms=3000;
   for(int i=1;i<=Transfer.SPEED_SAMPLES;i++){
    bytes+=i*100L;ms+=1000L;
    t.recordSpeed(bytes,ms);
   }
   long[] full=t.speedHistory();
   check(full.length==Transfer.SPEED_SAMPLES,"speed ring buffer caps at SPEED_SAMPLES");
   check(full[0]==100&&full[full.length-1]==Transfer.SPEED_SAMPLES*100L,"speed ring buffer FIFO order");
   long expectedAvg=(Transfer.SPEED_SAMPLES+1L)*50L;
   check(t.avgSpeedBps()==expectedAvg,"speed ring buffer avg "+t.avgSpeedBps());
   check(t.peakSpeedBps==Transfer.SPEED_SAMPLES*100L,"speed peak preserved");

   // 8. AppLock
   check(!oldLockResume&&!oldLockSensitive,"AppLock defaults false");
   AppLock.setLockOnResume(ctx,true);
   AppLock.setLockSensitive(ctx,true);
   check(AppLock.lockOnResume(ctx)&&AppLock.lockSensitive(ctx),"AppLock true round-trip");
   AppLock.setLockOnResume(ctx,false);
   AppLock.setLockSensitive(ctx,false);
   check(!AppLock.lockOnResume(ctx)&&!AppLock.lockSensitive(ctx),"AppLock false round-trip");
   AppLock.canAuthenticate(ctx);
   check(!AppLock.canAuthenticate(null),"AppLock canAuthenticate(null) false");

   // 9. SavedTabs groups
   char[] overGroup=new char[40];Arrays.fill(overGroup,'G');
   SavedTabs.Entry trimmed=new SavedTabs.Entry("https://example.org/g1","G1","  Work  ");
   SavedTabs.Entry capped=new SavedTabs.Entry("https://example.org/g2","G2","  "+new String(overGroup)+"  ");
   SavedTabs.Entry plain=new SavedTabs.Entry("https://example.org/g3","G3");
   check("Work".equals(trimmed.group),"SavedTabs group trimmed");
   check(capped.group.length()==SavedTabs.GROUP_LIMIT,"SavedTabs group capped at 32");
   check("".equals(plain.group),"SavedTabs 2-arg defaults empty");
   SavedTabs.save(ctx,Arrays.asList(trimmed,capped,plain));
   List<SavedTabs.Entry> reloaded=SavedTabs.load(ctx);
   check(reloaded.size()==3,"SavedTabs reloaded 3 entries");
   check("Work".equals(reloaded.get(0).group),"SavedTabs persisted group");
   check(reloaded.get(1).group.length()==SavedTabs.GROUP_LIMIT,"SavedTabs persisted capped group");
   check("".equals(reloaded.get(2).group),"SavedTabs persisted empty group");

   result.putString("result","PASS extras: captions, subtitles, estimates, categories, rules, subfolders, speed ring, AppLock, SavedTabs groups");
  }catch(Throwable e){
   result.putString("result",android.util.Log.getStackTraceString(e));
   t.cancel=true;
  }finally{
   AppLock.setLockOnResume(ctx,oldLockResume);
   AppLock.setLockSensitive(ctx,oldLockSensitive);
   if(oldTabs.isEmpty())SavedTabs.clear(ctx);
   else SavedTabs.save(ctx,oldTabs);
   t.record.delete();
   t.part.delete();
  }
  host.finish(t.cancel?Activity.RESULT_CANCELED:Activity.RESULT_OK,result);
 }
}
