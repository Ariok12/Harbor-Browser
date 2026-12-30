package dev.harbor;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import android.util.AtomicFile;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

final class Transfer {
 static final ThreadPoolExecutor worker=new ThreadPoolExecutor(1,4,30,TimeUnit.SECONDS,new LinkedBlockingQueue<>());
 static volatile int threadLimit;
 static synchronized void configure(int simultaneous,int threads){
  threadLimit=threads>=1&&threads<=8?threads:0;
  worker.setCorePoolSize(Math.max(1,Math.min(4,simultaneous)));
 }
 final Object execution=new Object();
 volatile int threads;
 boolean discardSegments,discardPair;
 static final ExecutorService cleanup=Executors.newSingleThreadExecutor();
 static final int SPEED_SAMPLES=30;
 static final int PARALLEL_PARTS=4;
 static final long MULTI_THRESHOLD=2L*1024*1024;
 static final int IO_BUFFER=262144;
 static final List<Transfer> jobs=new CopyOnWriteArrayList<>();
 private static final java.util.concurrent.atomic.AtomicLong nextRowId = new java.util.concurrent.atomic.AtomicLong();
 final long rowId = nextRowId.incrementAndGet();
 static boolean loaded;
 final Context app;
 volatile Playback playback;
 volatile Transfer child;
 volatile String audioUrl,audioAgent;
 boolean internal;
 final String name;
 volatile String agent;
 final File part;
 final AtomicFile record;
 volatile String url,pageUrl="",state="Queued";
 volatile long done,total=-1;
 volatile Uri result;
 volatile boolean pause,cancel;
 volatile String mode="file";
 long expectedMs;
 volatile long measuredMs;
 boolean stream(){return mode.equals("hls")||mode.equals("ts");}
 volatile String validator,endpoint;
 volatile boolean strictResume;
 long checkpoint;
 private final long[] speedRing=new long[SPEED_SAMPLES];
 private int speedHead,speedCount;
 private long speedLastBytes,speedLastAt,speedTotal;
 volatile long lastSpeedBps,peakSpeedBps;
 synchronized void recordSpeed(long bytes,long nowMs){
  if(speedLastAt==0||bytes<speedLastBytes||nowMs<speedLastAt){
   speedLastBytes=bytes;speedLastAt=nowMs;return;
  }
  long dt=nowMs-speedLastAt;
  if(dt<900)return;
  long bps=(long)((bytes-speedLastBytes)*1000.0/dt);
  speedLastBytes=bytes;speedLastAt=nowMs;
  if(bps<0)bps=0;
  lastSpeedBps=bps;
  if(bps>peakSpeedBps)peakSpeedBps=bps;
  if(speedCount==SPEED_SAMPLES)speedTotal-=speedRing[speedHead];
  else speedCount++;
  speedRing[speedHead]=bps;
  speedTotal+=bps;
  speedHead=(speedHead+1)%SPEED_SAMPLES;
 }
 synchronized long[] speedHistory(){
  long[] out=new long[speedCount];
  int start=speedCount==SPEED_SAMPLES?speedHead:0;
  for(int i=0;i<speedCount;i++)out[i]=speedRing[(start+i)%SPEED_SAMPLES];
  return out;
 }
 synchronized long avgSpeedBps(){
  return speedCount==0?0:speedTotal/speedCount;
 }
 boolean hasPartialData(){return done>0||part.length()>0||segmentCount>0;}
 private static boolean urlExpired(String link,long nowSec){
  if(link==null||link.isEmpty())return false;
  try{
   String raw=Uri.parse(link).getQueryParameter("expire");
   if(raw==null||raw.isEmpty())return false;
   return Long.parseLong(raw)<=nowSec;
  }catch(RuntimeException ignored){return false;}
 }
 boolean isYouTubeExpired(){
  if(YouTubeSources.videoId(pageUrl).isEmpty())return false;
  String s=state==null?"":state;
  if(s.contains("HTTP 403")||s.contains("HTTP 410")||s.contains("refresh link"))return true;
  long nowSec=System.currentTimeMillis()/1000L;
  return urlExpired(url,nowSec)||urlExpired(audioUrl,nowSec);
 }
 volatile RangeProgress ranges;
 volatile int segmentCount;
 File segmentDir(){return new File(part.getPath()+".segs");}
 void clearSegments(){
  StreamSave.deleteDir(segmentDir());segmentCount=0;
 }
 volatile boolean recovered;
 int ticket;
 volatile int scheduleId,retryCount;
 volatile long scheduledAt,startedAt,initialBytes;
 volatile boolean retryable;
 volatile Runnable queuedTask;
 static synchronized boolean moveBefore(Transfer item,Transfer before){
  if(item==before||!item.state.equals("Queued")||!before.state.equals("Queued"))return false;
  // Detach only still-waiting workers. Never interrupt an active connection.
  List<Transfer> order=new ArrayList<>();
  Map<Runnable,Transfer> owners=new IdentityHashMap<>();
  for(Transfer j:jobs)if(j.queuedTask!=null)owners.put(j.queuedTask,j);
  for(Runnable r:worker.getQueue().toArray(new Runnable[0])){
   Transfer j=owners.get(r);
   if(j!=null&&worker.remove(r))order.add(j);
  }
  boolean moved=order.contains(item)&&order.contains(before);
  if(moved){
   order.remove(item);order.add(order.indexOf(before),item);
   jobs.sort((a,b)->Integer.compare(order.contains(a)?order.indexOf(a):Integer.MAX_VALUE,order.contains(b)?order.indexOf(b):Integer.MAX_VALUE));
  }
  for(Transfer j:order)for(Map.Entry<Runnable,Transfer> e:owners.entrySet())if(e.getValue()==j)worker.execute(e.getKey());
  return moved;
 }
 static File directory(Context c){return new File(c.getNoBackupFilesDir(),"queue");}
 static synchronized void restore(Context c,String agent){
  if(loaded)return;
  loaded=true;
  File[] files=directory(c).listFiles((dir,n)->n.endsWith(".job"));
  if(files==null)return;
  Arrays.sort(files,Comparator.comparingLong(File::lastModified).reversed());
  for(File f:files){
   try{
    Properties p=new Properties();
    try(InputStream in=new AtomicFile(f).openRead()){p.load(in);}
    Transfer t=new Transfer(c,p.getProperty("url",""),p.getProperty("name"),agent,f);
    t.mode=p.getProperty("mode","file");
    t.audioUrl=p.getProperty("audio");
    t.audioAgent=YouTubeCatalog.safeAgent(p.getProperty("audioAgent"));
    String savedUa=YouTubeCatalog.safeAgent(p.getProperty("agent"));
    if(savedUa!=null)t.agent=savedUa;
    String savedPage=p.getProperty("page","");
    t.pageUrl=safePage(savedPage)?savedPage:"";
    t.expectedMs=Long.parseLong(p.getProperty("expectedMs","0"));
    t.measuredMs=Long.parseLong(p.getProperty("measuredMs","0"));
    if(t.stream()||t.pair()){
     new File(t.part.getPath()+".ts").delete();
     t.part.delete();
    }
    t.loadProgress(p);
    if(t.mode.equals("hls")&&t.segmentDir().isDirectory()){
     t.segmentCount=Integer.parseInt(p.getProperty("segments","0"));
     t.done=Long.parseLong(p.getProperty("segmentBytes","0"));
    }
    t.pause=true;t.state="Paused";t.recovered=true;
    t.scheduleId=Integer.parseInt(p.getProperty("scheduleId","0"));
    t.scheduledAt=Long.parseLong(p.getProperty("scheduledAt","0"));
    if(t.scheduleId>0){
     android.app.job.JobInfo scheduled=c.getSystemService(android.app.job.JobScheduler.class).getPendingJob(t.scheduleId);
     if(scheduled!=null&&f.getName().equals(scheduled.getExtras().getString("record")))t.state=Schedule.label(t.scheduledAt);
     else{t.scheduleId=0;t.scheduledAt=0;}
    }
    String published=p.getProperty("saved"),pending=p.getProperty("pending");
    if(published!=null){t.state="Saved";t.saved(Uri.parse(published));}
    else if(pending!=null){
     t.state="Saving";t.pause=false;
     worker.execute(()->t.reconcile(Uri.parse(pending)));
    }
    jobs.add(t);
   }catch(Exception ignored){/* A damaged record must not prevent startup. */}
  }
 }
 boolean pair(){return "pair".equals(mode);}
 void loadProgress(Properties p){
  total=Long.parseLong(p.getProperty("total","-1"));
  checkpoint=Long.parseLong(p.getProperty("bytes","0"));
  validator=p.getProperty("tag");endpoint=p.getProperty("endpoint");
  strictResume="true".equals(p.getProperty("strictResume"));
  if(checkpoint<0||part.length()<checkpoint||validator==null||endpoint==null){checkpoint=0;strictResume=false;}
  ranges=RangeProgress.read(p,part,total);
  done=ranges==null?checkpoint:ranges.committed();
 }
 Transfer(Context c,String url,String name,String agent,File f){
  app=c.getApplicationContext();this.url=url;this.name=name;this.agent=agent;
  record=new AtomicFile(f);
  part=new File(f.getPath()+".part");
 }
 Transfer(Context c,String url,String name,String agent)throws IOException{
  this(c,url,name,agent,"file");
 }
 Transfer(Context c,String url,String name,String agent,String mode)throws IOException{
  this(c,url,name,agent,mode,0);
 }
 Transfer(Context c,String url,String name,String agent,String mode,long expectedMs)throws IOException{
  this(c,url,name,agent,mode,expectedMs,null);
 }
 Transfer(Context c,String url,String name,String agent,String mode,long expectedMs,Playback playback)throws IOException{
  this(c,url,name,agent,mode,expectedMs,playback,"");
 }
 Transfer(Context c,String url,String name,String agent,String mode,long expectedMs,Playback playback,String pageUrl)throws IOException{
  this(c,url,name,agent,mode,expectedMs,playback,pageUrl,null);
 }
 Transfer(Context c,String url,String name,String agent,String mode,long expectedMs,Playback playback,String pageUrl,String audioUrl)throws IOException{
  this(c,url,name,agent,mode,expectedMs,playback,pageUrl,audioUrl,null);
 }
 Transfer(Context c,String url,String name,String agent,String mode,long expectedMs,Playback playback,String pageUrl,String audioUrl,String audioAgent)throws IOException{
  this(c,url,name,agent,new File(directory(c),UUID.randomUUID()+".job"));
  this.audioUrl=audioUrl;
  this.audioAgent=YouTubeCatalog.safeAgent(audioAgent);
  if("pair".equals(mode)&&(!safePage(audioUrl)||!safePage(url)))throw new IOException("Invalid track URLs");
  this.playback=playback;
  this.expectedMs=expectedMs;
  this.mode=mode;
  this.pageUrl=safePage(pageUrl)?pageUrl:"";
  if(!accepts(url))throw new IOException("Unsupported URL");
  persist(null);
  jobs.add(0,this);start();
 }
 static boolean safePage(String link){
  if(link==null||link.length()>8192||!link.startsWith("https://"))return false;
  try{
   URI u=new URI(link);
   return "https".equalsIgnoreCase(u.getScheme())&&u.getHost()!=null&&u.getUserInfo()==null&&u.getPort()<=65535&&u.getPort()!=0;
  }catch(Exception e){return false;}
 }
 synchronized void setPageUrl(String next)throws IOException{
  if(cancel||result!=null||state.equals("Saving"))throw new IOException();
  String clean=next==null?"":next.trim();
  if(!safePage(clean))throw new IOException("HTTPS page URL required");
  String previous=pageUrl;
  pageUrl=clean;
  try{persist(null);}catch(IOException e){pageUrl=previous;throw e;}
 }
 boolean accepts(String link){
  if("ytAudio".equals(mode))return YouTubeSources.adaptive(link,true);
  if("ytCaption".equals(mode))return YouTubeExtras.caption(link,YouTubeSources.videoId(pageUrl));
  if(pair()&&YouTubeSources.playlist(link))return true;
  if(!stream())return Links.key(link)!=null;
  try{
   if(!link.startsWith("https://")||link.length()>8192)return false;
   Playlist.resolve(link,link);
   return mode.equals("ts")||mode.equals("hls");
  }catch(IOException e){return false;}
 }
 // Only synced bytes are eligible for reuse. Publication removes both URL and ETag.
 synchronized void persist(Uri pending)throws IOException{
  if(cancel)return;
  Properties p=new Properties();
  p.setProperty("mode",mode);
  if(scheduleId>0){p.setProperty("scheduleId",Integer.toString(scheduleId));p.setProperty("scheduledAt",Long.toString(scheduledAt));}
  p.setProperty("expectedMs",Long.toString(expectedMs));
  p.setProperty("measuredMs",Long.toString(measuredMs));
  p.setProperty("name",name);p.setProperty("total",Long.toString(total));
  if(result!=null)p.setProperty("saved",result.toString());
  else{
   p.setProperty("url",url);
   if(audioUrl!=null)p.setProperty("audio",audioUrl);
   String safeUa=YouTubeCatalog.safeAgent(agent);
   if(safeUa!=null&&(pair()||"video".equals(mode)||"ytAudio".equals(mode)||"ytCaption".equals(mode)))p.setProperty("agent",safeUa);
   String safeAudioUa=YouTubeCatalog.safeAgent(audioAgent);
   if(safeAudioUa!=null&&pair())p.setProperty("audioAgent",safeAudioUa);
   if(strictResume)p.setProperty("strictResume","true");
   if(internal&&state.equals("Ready"))p.setProperty("ready","true");
   if(pending!=null)p.setProperty("pending",pending.toString());
   if(ranges!=null)ranges.write(p);
   if(segmentCount>0){
    p.setProperty("segments",Integer.toString(segmentCount));
    p.setProperty("segmentBytes",Long.toString(done));
   }
   if(validator!=null&&endpoint!=null){
    p.setProperty("tag",validator);p.setProperty("endpoint",endpoint);
    p.setProperty("bytes",Long.toString(checkpoint));
   }
  }
  if(safePage(pageUrl))p.setProperty("page",pageUrl);
  FileOutputStream out=record.startWrite();
  try{p.store(out,null);record.finishWrite(out);}
  catch(IOException e){record.failWrite(out);throw e;}
 }
 void reconcile(Uri uri){
  ContentResolver resolver=app.getContentResolver();
  try(Cursor c=resolver.query(uri,new String[]{"is_pending"},null,null,null)){
   if(c==null)throw new IOException();
   if(c.moveToFirst()){
    if(c.getInt(0)==0){saved(uri);return;}
    resolver.delete(uri,null,null);
   }
   persist(null);pause=true;state="Paused";
  }catch(Exception e){state="Failed · Check Downloads before retrying";}
 }
 void saved(Uri uri){
  ResumeAfterBoot.mark(this,false);
  playback=null;result=uri;url="";audioUrl=null;audioAgent=null;endpoint=null;validator=null;strictResume=false;pause=false;
  if(total>=0)done=total;
  if(!state.equals("Saved"))try{persist(null);}catch(IOException ignored){}
  ranges=null;
  if(stream())clearSegments();
  if(pair())TrackPair.clear(this);
  part.delete();state="Saved";
 }
 synchronized void start(){
  if(cancel||result!=null||!(state.equals("Queued")||state.startsWith("Paused")||state.startsWith("Failed")))return;
  if(scheduleId>0)Schedule.clear(this);
  wifiHold=false;pause=false;recovered=false;state="Queued";retryCount=0;startedAt=0;speedLastBytes=0;speedLastAt=0;
  ResumeAfterBoot.mark(this,true);
  int current=++ticket;
  DownloadService.sync(app);
  queuedTask=()->{
   synchronized(execution){
   boolean dropSegments,dropPair;
   synchronized(this){
    if(current!=ticket||pause||cancel||result!=null)return;
    queuedTask=null;
    threads=threadLimit;
    startedAt=android.os.SystemClock.elapsedRealtime();initialBytes=done;
    dropSegments=discardSegments;dropPair=discardPair;
    discardSegments=discardPair=false;
    state="Connecting";
   }
   if(dropSegments)clearSegments();
   if(dropPair)TrackPair.clear(this);
   for(int attempt=0;;attempt++){
    retryable=false;
    run();
    if(!retryable||attempt>=2||pause||cancel||result!=null||!state.startsWith("Failed"))break;
    retryCount=attempt+1;
    state="Retrying · "+retryCount+" of 2";
    try{for(int k=0;k<(attempt==0?20:60)&&!pause&&!cancel;k++)Thread.sleep(100);}
    catch(InterruptedException e){Thread.currentThread().interrupt();pause=true;}
    if(pause||cancel){state=wifiHold?"Paused · Waiting for Wi-Fi":"Paused";break;}
    state="Connecting";
   }
   if(!pause&&!cancel&&result==null&&state.startsWith("Failed"))ResumeAfterBoot.mark(this,false);
   }
  };
  worker.execute(queuedTask);
 }
 synchronized void replace(String next)throws IOException{
  replace(next,false);
 }
 synchronized void replace(String next,boolean keepPartial)throws IOException{
  if(pair())throw new IOException("Choose both tracks again");
  if(cancel||result!=null||!accepts(next)||!(state.startsWith("Paused")||state.startsWith("Failed")))throw new IOException();
  String previous=url,prevEp=endpoint,prevTag=validator,prevAudioAgent=audioAgent;
  long prevCp=checkpoint,prevDone=done,prevTotal=total;
  RangeProgress prevRanges=ranges;
  int prevSegs=segmentCount;
  boolean prevStrict=strictResume;
  boolean keepDirect=keepPartial&&!stream()&&validator!=null&&total>0&&part.length()>=checkpoint&&checkpoint>0&&checkpoint<total;
  boolean keepHls=keepPartial&&mode.equals("hls");
  url=next;audioAgent=null;
  if(keepDirect){
   endpoint=next;strictResume=true;
  }else if(keepHls){
   strictResume=false;
  }else{
   checkpoint=done=0;total=-1;validator=endpoint=null;ranges=null;segmentCount=0;strictResume=false;
  }
  try{persist(null);}catch(IOException e){
   url=previous;endpoint=prevEp;validator=prevTag;audioAgent=prevAudioAgent;
   checkpoint=prevCp;done=prevDone;total=prevTotal;ranges=prevRanges;segmentCount=prevSegs;strictResume=prevStrict;
   throw e;
  }
  playback=null;
  if(!keepDirect&&!keepHls){
   part.delete();
   discardSegments|=stream();
  }
  start();
 }
 synchronized void refreshWith(String nextUrl,String nextMode,long nextExpectedMs,Playback nextPlayback,String nextPageUrl,String nextAudioUrl)throws IOException{
  refreshWith(nextUrl,nextMode,nextExpectedMs,nextPlayback,nextPageUrl,nextAudioUrl,null,null,false);
 }
 synchronized void refreshWith(String nextUrl,String nextMode,long nextExpectedMs,Playback nextPlayback,String nextPageUrl,String nextAudioUrl,String nextAgent,String nextAudioAgent)throws IOException{
  refreshWith(nextUrl,nextMode,nextExpectedMs,nextPlayback,nextPageUrl,nextAudioUrl,nextAgent,nextAudioAgent,false);
 }
 synchronized void refreshWith(String nextUrl,String nextMode,long nextExpectedMs,Playback nextPlayback,String nextPageUrl,String nextAudioUrl,String nextAgent,String nextAudioAgent,boolean keepPartial)throws IOException{
  if(cancel||result!=null||state.equals("Saving")||!(state.startsWith("Paused")||state.startsWith("Failed")))
   throw new IOException("Download state changed");
  boolean nextPair="pair".equals(nextMode);
  if(nextPair&&(!safePage(nextAudioUrl)||!safePage(nextUrl)))throw new IOException("Invalid track URLs");
  String prevUrl=url,prevMode=mode,prevPage=pageUrl,prevAudio=audioUrl,prevAgent=agent,prevAudioAgent=audioAgent;
  long prevExp=expectedMs,prevMs=measuredMs,prevDone=done,prevTotal=total,prevCp=checkpoint;
  String prevTag=validator,prevEp=endpoint;
  RangeProgress prevRanges=ranges;
  int prevSegs=segmentCount;
  boolean prevStrict=strictResume;
  Playback prevPlayback=playback;
  boolean prevStream=stream(),prevPair=pair();
  mode=nextMode;
  if(safePage(nextPageUrl))pageUrl=nextPageUrl;
  if(!accepts(nextUrl)){mode=prevMode;pageUrl=prevPage;throw new IOException("Unsupported URL");}
  boolean keepHls=keepPartial&&"hls".equals(nextMode)&&prevStream;
  boolean keepDirect=keepPartial&&!nextPair&&!stream()&&nextMode.equals(prevMode)&&validator!=null&&checkpoint>0&&total>0&&part.length()>=checkpoint&&checkpoint<total;
  url=nextUrl;
  audioUrl=nextPair?nextAudioUrl:null;
  String cleanAgent=YouTubeCatalog.safeAgent(nextAgent);
  if(cleanAgent!=null)agent=cleanAgent;
  audioAgent=nextPair?YouTubeCatalog.safeAgent(nextAudioAgent):null;
  expectedMs=nextExpectedMs;
  measuredMs=0;
  playback=nextPlayback;
  if(keepDirect){
   endpoint=nextUrl;strictResume=true;
  }else if(keepHls){
   strictResume=false;
  }else{
   checkpoint=done=0;total=-1;validator=endpoint=null;ranges=null;segmentCount=0;strictResume=false;
  }
  try{persist(null);}catch(IOException e){
   url=prevUrl;mode=prevMode;pageUrl=prevPage;audioUrl=prevAudio;agent=prevAgent;audioAgent=prevAudioAgent;
   expectedMs=prevExp;measuredMs=prevMs;done=prevDone;total=prevTotal;checkpoint=prevCp;
   validator=prevTag;endpoint=prevEp;ranges=prevRanges;segmentCount=prevSegs;strictResume=prevStrict;playback=prevPlayback;
   throw e;
  }
  if(!keepDirect)part.delete();
  if(!keepHls)discardSegments|=prevStream;
  discardPair|=prevPair;
  start();
 }
 volatile boolean wifiHold;
 synchronized void waitForWifi(){
  if(pause||result!=null||cancel||state.equals("Saving"))return;
  wifiHold=true;stop(false);
  if(state.equals("Paused"))state="Paused · Waiting for Wi-Fi";
 }
 synchronized void stopKeepBootMark(){
  if(state.equals("Saving")||cancel||result!=null)return;
  pause=true;
  if(child!=null)child.pause=true;
  if(state.equals("Queued")){ticket++;state="Paused";if(queuedTask!=null)worker.remove(queuedTask);queuedTask=null;}
 }
 synchronized void stop(boolean remove){
  stop(remove,false,null);
 }
 synchronized boolean stop(boolean remove,boolean deleteFile){
  return stop(remove,deleteFile,null);
 }
 synchronized boolean stop(boolean remove,boolean deleteFile,java.util.function.Consumer<Boolean> onDeleted){
  if(state.equals("Saving")||cancel)return false;
  if(!remove&&result!=null)return false;
  if(remove||!wifiHold)ResumeAfterBoot.mark(this,false);
  pause=true;
  if(child!=null){child.pause=true;if(remove)child.cancel=true;}
  if(state.equals("Queued")){ticket++;state="Paused";if(queuedTask!=null)worker.remove(queuedTask);queuedTask=null;}
  if(remove){
   if(scheduleId>0)Schedule.clear(this);
   HarborPlayer.forget(this);
   final Uri savedUri=deleteFile?result:null;
   cancel=true;jobs.remove(this);record.delete();
   ExecutorService exec=savedUri!=null?cleanup:worker;
   exec.execute(()->{
    synchronized(execution){
    part.delete();
    clearSegments();
    TrackPair.clear(this);
    }
    if(savedUri!=null){
     int removed=0;
     try{removed=app.getContentResolver().delete(savedUri,null,null);}catch(Exception ignored){}
     if(removed==0){
      try{if(android.provider.DocumentsContract.isDocumentUri(app,savedUri)&&android.provider.DocumentsContract.deleteDocument(app.getContentResolver(),savedUri))removed=1;}catch(Exception ignored){}
     }
     if(onDeleted!=null)onDeleted.accept(removed>0);
    }else if(onDeleted!=null)onDeleted.accept(true);
   });
   return true;
  }
  return false;
 }
 void sync(FileOutputStream out)throws IOException{
  out.getFD().sync();checkpoint=done;persist(null);
 }
 static boolean validRange(long offset,long total,long length,String range,String expected,String tag,String before,String now){
  return offset>0&&total>offset&&expected!=null&&expected.equals(tag)&&now.equals(before)
   &&("bytes "+offset+"-"+(total-1)+"/"+total).equals(range)&&(length<0||length==total-offset);
 }
 void run(){
  HttpURLConnection h=null;
  Uri pending=null;
  boolean wifiPaused=false;
  ContentResolver cr=app.getContentResolver();
  try{
   if(pause||cancel||result!=null)return;
   if(DownloadPrefs.isMeteredBlocked(app)){
    wifiHold=true;wifiPaused=true;pause=true;state="Paused · Waiting for Wi-Fi";return;
   }
   String mime;
   if(pair()){
    TrackPair.save(this);mime=YouTubeSources.webm(audioUrl,true)?"video/webm":"video/mp4";
   }else if(stream()){
    new StreamSave(this).save();mime="video/mp4";
   }else{
   int requests=0;
   boolean triedParallel=false;
   while(true){
   if(++requests>4096)throw new Playlist.Problem("Too many partial responses");
   long offset=validator==null||checkpoint>part.length()||checkpoint==total?0:checkpoint;
   URL target=new URL(url);
   for(int i=0;i<=6;i++){
    if(!target.getProtocol().equals("https")||target.getUserInfo()!=null)throw new IOException("HTTPS required");
    h=Doh.open(target);
    h.setConnectTimeout(12000);
    h.setReadTimeout(15000);
    h.setInstanceFollowRedirects(false);
    h.setRequestProperty("User-Agent",agent);
    if(playback!=null)playback.apply(h,target.toString());
    h.setRequestProperty("Accept-Encoding","identity");
    if(offset>0&&target.toString().equals(endpoint)){
     h.setRequestProperty("Range","bytes="+offset+"-");
     h.setRequestProperty("If-Range",validator);
    }
    int code=h.getResponseCode();
    if(code>=300&&code<400&&h.getHeaderField("Location")!=null){
     target=new URL(target,h.getHeaderField("Location"));
     h.disconnect();
     continue;
    }
    break;
   }
   int code=h.getResponseCode();
   String tag=h.getHeaderField("ETag");
   String encoding=h.getContentEncoding();
   if(encoding!=null&&!encoding.equalsIgnoreCase("identity"))throw new IOException();
   long responseEnd=-1;
   if(code==200){
    if(offset>0&&(strictResume||!YouTubeSources.videoId(pageUrl).isEmpty()))
     throw new Playlist.Problem("New link cannot resume saved partial data · Choose Replace link to restart");
    offset=0;
    // Invalidate metadata before truncating a previous representation.
    checkpoint=0;validator=null;endpoint=null;strictResume=false;
    total=h.getContentLengthLong();
    if(ranges!=null&&!ranges.matches(target.toString(),tag,total))ranges=null;
    persist(null);
   }else if(code==206){
    ranges=null;
    String range=h.getHeaderField("Content-Range");
    java.util.regex.Matcher m=java.util.regex.Pattern.compile("bytes ([0-9]+)-([0-9]+)/([0-9]+)").matcher(String.valueOf(range));
    if(!m.matches())throw new Playlist.Problem("Server returned an invalid range");
    long begin,end,size;
    try{begin=Long.parseLong(m.group(1));end=Long.parseLong(m.group(2));size=Long.parseLong(m.group(3));}
    catch(NumberFormatException nfe){throw new Playlist.Problem("Server returned an invalid range");}
    long length=h.getContentLengthLong();
    boolean mismatch=begin!=offset||end<begin||end>=size||(length>=0&&length!=end-begin+1)||
       (offset>0&&(size!=total||(!strictResume&&!target.toString().equals(endpoint))||!Objects.equals(validator,tag)));
    if(mismatch){
     if(strictResume&&offset>0)
      throw new Playlist.Problem("New link cannot resume saved partial data · Choose Replace link to restart");
     validator=null;checkpoint=0;persist(null);
     throw new Playlist.Problem("File or range changed. Retry from start");
    }
    if(end+1<size&&(tag==null||!tag.matches("\\\"[^\\\"]*\\\"")))
     throw new Playlist.Problem("Partial response without a stable file identifier");
    total=size;responseEnd=end+1;
    if(strictResume&&offset>0){strictResume=false;endpoint=target.toString();persist(null);}
    if(offset==0){checkpoint=0;validator=null;endpoint=null;strictResume=false;persist(null);}
   }else{
    if(code==416&&!(strictResume&&offset>0)){checkpoint=0;validator=null;persist(null);}
    retryable=(code==408||code==500||code==502||code==503||code==504)&&h.getHeaderField("Retry-After")==null;
    state="Failed · HTTP "+code;return;
   }
   mime=h.getContentType();
   if(mime==null)mime="application/octet-stream";
   mime=mime.split(";")[0].trim().toLowerCase(Locale.ROOT);
   if(mode.equals("video")&&mime.contains("mpegurl")){
    h.disconnect();h=null;mode="hls";checkpoint=0;endpoint=null;validator=null;strictResume=false;ranges=null;persist(null);
    new StreamSave(this).save();mime="video/mp4";break;
   }
   if((mode.equals("video")||mode.equals("ytAudio")||mode.equals("ytCaption"))&&(mime.contains("html")||mime.contains("json")))
    throw new Playlist.Problem("Site returned a page instead of "+(mode.equals("ytCaption")?"captions":mode.equals("ytAudio")?"audio":"video"));
   if(mime.contains("mpegurl")||mime.contains("dash+xml"))throw new IOException("Streaming playlist");
   if(offset>0)try(RandomAccessFile file=new RandomAccessFile(part,"rw")){
    if(file.length()<offset)throw new IOException();
    file.setLength(offset);
   }
   String acceptRanges=h.getHeaderField("Accept-Ranges");
   String strongTag=tag!=null&&tag.matches("\"[^\"]*\"")&&total>0?tag:null;
   if(!triedParallel&&(threads!=1||ranges!=null)&&code==200&&offset==0&&strongTag!=null&&total>=MULTI_THRESHOLD&&
      acceptRanges!=null&&acceptRanges.toLowerCase(Locale.ROOT).contains("bytes")){
    triedParallel=true;
    h.disconnect();h=null;
    if(downloadParallel(target.toString(),strongTag,total)){
     if(pause||cancel)return;
     done=total;break;
    }
    if(pause||cancel)return;
    // Fallback to clean single-stream download if server rejected parallel ranges.
    done=0;checkpoint=0;validator=null;endpoint=null;ranges=null;persist(null);
    continue;
   }
   if(ranges!=null){ranges=null;persist(null);}
   boolean finishedNormally=false;
   try(InputStream in=h.getInputStream();FileOutputStream out=new FileOutputStream(part,offset>0)){
    validator=strongTag;
    endpoint=target.toString();
    done=offset;
    state=triedParallel?"Downloading · Single connection":"Downloading";
    DownloadPrefs.Throttle throttle=new DownloadPrefs.Throttle(DownloadPrefs.speedLimitKbps(app)*1024L);
    byte[] b=new byte[IO_BUFFER];
    long lastFlush=android.os.SystemClock.elapsedRealtime();
    int n=0;
    while(!pause&&(n=in.read(b))!=-1){
     if(total>=0&&n>total-done)throw new IOException();
     out.write(b,0,n);done+=n;
     throttle.consume(n);
     if(validator!=null&&done-checkpoint>=524288){
      // Preserve the first checkpoint. Batch subsequent syncs on fast connections.
      long now=android.os.SystemClock.elapsedRealtime();
      if(checkpoint==0||done-checkpoint>=4194304||now-lastFlush>=2000){
       sync(out);lastFlush=now;
      }
     }
    }
    sync(out);
    finishedNormally=n==-1;
   }
   if(pause)return;
   if(responseEnd>=0&&done!=responseEnd)throw new Playlist.Problem("Incomplete byte range");
   if(responseEnd>0&&responseEnd<total){
    if(finishedNormally){h=null;}else{h.disconnect();h=null;}
    continue;
   }
   if(total>=0&&done!=total)throw new IOException("Incomplete response");
   if(total<0)total=done;
   if(finishedNormally)h=null;
   break;
   }
   }
   if(pause||cancel)return;
   if(internal){state="Ready";persist(null);return;}
   if(stream()||pair()||mode.equals("video")){
    state="Checking full video";
    measuredMs=VideoCheck.verify(part,expectedMs,pair());
   }else if("ytAudio".equals(mode)||"ytCaption".equals(mode)){
    state="ytCaption".equals(mode)?"Checking captions":"Checking audio";
    YouTubeExtras.verify(this);
   }
   if("ytCaption".equals(mode))mime="text/vtt";
   else if("ytAudio".equals(mode))mime=YouTubeSources.webm(url,true)?"audio/webm":"audio/mp4";
   synchronized(this){if(pause||cancel)return;state="Saving";}
   String outName=pair()?name.replaceFirst("(?i)[.](webm|mp4)$","")+("video/webm".equals(mime)?".webm":".mp4"):name;
   String baseDir=app.getPackageName().endsWith(".testbuild")?"Harbor-Test":"";
   String subfolder=DownloadPrefs.typeFolders(app)?DownloadPrefs.subfolderFor(outName,mode):"";
   String relSub=baseDir.isEmpty()?subfolder:subfolder.isEmpty()?baseDir:baseDir+"/"+subfolder;
   String customFolder=DownloadPrefs.folderUri(app);
   if(!customFolder.isEmpty()){
    Uri safSaved=DownloadPrefs.publishToTree(app,Uri.parse(customFolder),part,outName,mime,subfolder);
    if(safSaved!=null){saved(safSaved);return;}
   }
   ContentValues v=new ContentValues();
   v.put("_display_name",outName);
   v.put("mime_type",mime);
   if(!relSub.isEmpty())v.put(MediaStore.MediaColumns.RELATIVE_PATH,android.os.Environment.DIRECTORY_DOWNLOADS+"/"+relSub);
   v.put("is_pending",1);
   pending=cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,v);
   if(pending==null)throw new IOException("Storage unavailable");
   persist(pending);
   try(InputStream in=new FileInputStream(part);OutputStream out=cr.openOutputStream(pending)){
    byte[] b=new byte[IO_BUFFER];
    int n;
    while((n=in.read(b))!=-1)out.write(b,0,n);
   }
   if(cancel)return;
   v.clear();
   v.put("is_pending",0);
   if(cr.update(pending,v,null,null)!=1)throw new IOException("Cannot publish");
   Uri published=pending;pending=null;saved(published);
  }catch(Exception e){
   retryable=!"Saving".equals(state)&&(e instanceof SocketTimeoutException||e instanceof SocketException||e instanceof UnknownHostException);
   state="Failed · "+(e instanceof Playlist.Problem?e.getMessage():"Check the link, connection or storage");
  }finally{
   if((stream()||pair())&&result==null)part.delete();
   if(h!=null)h.disconnect();
   if(pending!=null)try{cr.delete(pending,null,null);}catch(Exception ignored){}
   if(pause&&result==null){
    if(stream()&&!cancel)try{persist(null);}catch(IOException ignored){}
    state=wifiPaused||wifiHold?"Paused · Waiting for Wi-Fi":"Paused";
   }
  }
 }
 boolean downloadParallel(String endpointUrl,String tag,long size)throws IOException{
  if(size<MULTI_THRESHOLD)return false;
  if(ranges==null||part.length()!=size||!ranges.matches(endpointUrl,tag,size))
   ranges=new RangeProgress(endpointUrl,tag,size,threads);
  final RangeProgress saved=ranges;
  int parts=saved.count;
  int workers=Math.min(parts,RangeProgress.workers(threads,PARALLEL_PARTS));
  try(RandomAccessFile raf=new RandomAccessFile(part,"rw")){raf.setLength(size);}
  validator=null;checkpoint=0;endpoint=null;done=saved.committed();persist(null);
  state="Downloading ("+workers+"×)";
  java.util.concurrent.atomic.AtomicLong progress=new java.util.concurrent.atomic.AtomicLong(done);
  java.util.concurrent.atomic.AtomicBoolean abort=new java.util.concurrent.atomic.AtomicBoolean();
  java.util.concurrent.atomic.AtomicBoolean unsupported=new java.util.concurrent.atomic.AtomicBoolean();
  java.util.concurrent.atomic.AtomicReference<IOException> failure=new java.util.concurrent.atomic.AtomicReference<>();
  ExecutorService pool=Executors.newFixedThreadPool(workers);
  final DownloadPrefs.Throttle throttle=new DownloadPrefs.Throttle(DownloadPrefs.speedLimitKbps(app)*1024L);
  try(RandomAccessFile raf=new RandomAccessFile(part,"rw")){
   java.nio.channels.FileChannel channel=raf.getChannel();
   List<Future<?>> futures=new ArrayList<>();
   for(int i=0;i<parts;i++){
    final int index=i;
    final long startPos=saved.next.get(i);
    final long endPos=saved.limit(i)-1;
    if(startPos>endPos)continue;
    futures.add(pool.submit(()->{
     long pos=startPos;
     int tries=0,reqs=0;
     byte[] buf=new byte[IO_BUFFER];
     java.nio.ByteBuffer bb=java.nio.ByteBuffer.wrap(buf);
     while(pos<=endPos&&!pause&&!cancel&&!abort.get()){
      if(++reqs>256){unsupported.set(true);abort.set(true);return;}
      HttpURLConnection conn=null;
      boolean clean=false;
      try{
       conn=Doh.open(new URL(endpointUrl));
       conn.setConnectTimeout(12000);conn.setReadTimeout(20000);
       conn.setInstanceFollowRedirects(false);
       conn.setRequestProperty("User-Agent",agent);
       if(playback!=null)playback.apply(conn,endpointUrl);
       conn.setRequestProperty("Accept-Encoding","identity");
       conn.setRequestProperty("Range","bytes="+pos+"-"+endPos);
       conn.setRequestProperty("If-Range",tag);
       int code=conn.getResponseCode();
       if(code!=206){
        unsupported.set(true);abort.set(true);return;
       }
       String enc=conn.getContentEncoding();
       if(enc!=null&&!enc.equalsIgnoreCase("identity")){unsupported.set(true);abort.set(true);return;}
       String cTag=conn.getHeaderField("ETag");
       String range=conn.getHeaderField("Content-Range");
       java.util.regex.Matcher m=java.util.regex.Pattern.compile("bytes ([0-9]+)-([0-9]+)/([0-9]+)").matcher(String.valueOf(range));
       if(!m.matches()||!tag.equals(cTag)){unsupported.set(true);abort.set(true);return;}
       long b0,b1,tot;
       try{b0=Long.parseLong(m.group(1));b1=Long.parseLong(m.group(2));tot=Long.parseLong(m.group(3));}
       catch(NumberFormatException nfe){unsupported.set(true);abort.set(true);return;}
       long cLen=conn.getContentLengthLong();
       if(b0!=pos||b1<b0||b1>endPos||tot!=size||(cLen>=0&&cLen!=b1-b0+1)){unsupported.set(true);abort.set(true);return;}
       try(InputStream in=conn.getInputStream()){
        int n;
        while(pos<=b1&&!pause&&!cancel&&!abort.get()&&(n=in.read(buf,0,(int)Math.min(buf.length,b1-pos+1)))!=-1){
         int written=0;
         while(written<n){
          bb.position(written).limit(n);
          written+=channel.write(bb,pos+written);
         }
         pos+=n;
         saved.next.set(index,pos);
         long nowDone=progress.addAndGet(n);
         if(nowDone>done)done=nowDone;
         throttle.consume(n);
         saved.sync(this,raf,nowDone,false);
        }
        clean=pos>b1;
       }
       if(!clean&&!pause&&!cancel&&!abort.get())throw new IOException("Truncated chunk");
       tries=0;
      }catch(IOException ex){
       if(pause||cancel||abort.get())return;
       if(++tries>2){failure.compareAndSet(null,ex);abort.set(true);return;}
       try{Thread.sleep(250L*tries);}catch(InterruptedException ie){return;}
      }finally{
       if(!clean&&conn!=null)conn.disconnect();
      }
     }
    }));
   }
   for(Future<?> f:futures){
    try{f.get();}catch(InterruptedException ie){Thread.currentThread().interrupt();abort.set(true);}
    catch(ExecutionException ee){abort.set(true);}
   }
   if(cancel)return false;
   saved.sync(this,raf,progress.get(),true);
   done=saved.committed();
   if(pause)return false;
   if(unsupported.get())return false;
   if(failure.get()!=null)return false; // Safely fall back to sequential download on chunk failure.
   if(progress.get()!=size)return false;
   return true;
  }finally{
   pool.shutdownNow();
  }
 }
}
