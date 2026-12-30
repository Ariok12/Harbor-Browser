package dev.harbor;

import android.content.*;
import com.yausername.youtubedl_android.YoutubeDL;
import java.io.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.json.*;

/** On-device discovery via bundled Python + yt-dlp. No cookies, credentials, or bogus ffmpeg flags. */
class YouTubeCatalog {
 static final String VERSION="2026.12.12";
 static final int MAX_STDOUT_BYTES=12*1024*1024;
 static final int MAX_STDERR_BYTES=16*1024;
 static final long TIMEOUT_MS=45000L;
 private static final Object SYNC_LOCK=new Object();
 private static volatile boolean runtimeReady;
 private static final ScheduledExecutorService watchdog=Executors.newSingleThreadScheduledExecutor(r->{
  Thread t=new Thread(r,"Harbor ytdlp watchdog");t.setDaemon(true);return t;
 });
 volatile boolean cancelled;
 final AtomicBoolean stopping=new AtomicBoolean();
 final AtomicReference<Process> activeProcess=new AtomicReference<>();
 static final class FormatInfo{
  final String label;
  final int width,height;
  FormatInfo(String label,int width,int height){this.label=label;this.width=width;this.height=height;}
 }
 final Map<Integer,List<String>> pictures=new TreeMap<>(Collections.reverseOrder());
 final Map<String,Boolean> segmented=new LinkedHashMap<>();
 final Map<String,FormatInfo> info=new HashMap<>();
 final List<String> opus=new ArrayList<>(),sound=new ArrayList<>(),combined=new ArrayList<>();
 final Map<String,String> agents=new HashMap<>();
 final YouTubeExtras extras=new YouTubeExtras();
 volatile String hlsPlaylist="";
 volatile String status="unavailable";
 volatile long duration;
 volatile String title="";

 void stop(){
  cancelled=true;
  if(!stopping.compareAndSet(false,true))return;
  Process p=activeProcess.getAndSet(null);
  if(p!=null)try{p.destroyForcibly();}catch(Exception ignored){}
 }

 static String safeAgent(String raw){
  if(raw==null)return null;
  String clean=raw.trim();
  if(clean.isEmpty()||clean.length()>512||clean.indexOf('\r')>=0||clean.indexOf('\n')>=0)return null;
  for(int i=0;i<clean.length();i++){
   char c=clean.charAt(i);
   if(c<0x20||c==0x7f)return null;
  }
  return clean;
 }

 private static void unzipSafe(File zip,File dest)throws IOException{
  String base=dest.getCanonicalPath()+File.separator;
  try(java.util.zip.ZipInputStream zin=new java.util.zip.ZipInputStream(new BufferedInputStream(new FileInputStream(zip)))){
   java.util.zip.ZipEntry entry;
   byte[] buf=new byte[32768];
   while((entry=zin.getNextEntry())!=null){
    File out=new File(dest,entry.getName());
    String canon=out.getCanonicalPath();
    if(!canon.startsWith(base)&&!canon.equals(dest.getCanonicalPath()))throw new IOException("Unsafe archive entry");
    if(entry.isDirectory()){if(!out.isDirectory()&&!out.mkdirs())throw new IOException("Cannot create runtime dir");}
    else{
     File parent=out.getParentFile();
     if(parent!=null&&!parent.isDirectory()&&!parent.mkdirs())throw new IOException("Cannot create runtime parent");
     try(FileOutputStream fos=new FileOutputStream(out)){
      int n;while((n=zin.read(buf))!=-1)fos.write(buf,0,n);
     }
    }
    zin.closeEntry();
   }
  }
 }
 private static boolean pythonHealthy(File python){
  return new File(python,"usr/lib/libandroid-support.so").length()>0
   &&new File(python,"usr/lib/libpython3.12.so.1.0").length()>0
   &&new File(python,"usr/lib/libssl.so.3").length()>0
   &&new File(python,"usr/lib/libcrypto.so.3").length()>0
   &&new File(python,"usr/etc/tls/cert.pem").length()>0
   &&new File(python,"usr/lib/python3.12/encodings/__init__.py").length()>0;
 }
 private static File ensureRuntime(Context app)throws Exception{
  synchronized(SYNC_LOCK){
   File baseDir=new File(app.getNoBackupFilesDir(),"youtubedl-android");
   File ytdlpDir=new File(baseDir,"yt-dlp");
   File ytdlp=new File(ytdlpDir,"yt-dlp");
   File python=new File(baseDir,"packages/python");
   if(!runtimeReady||!pythonHealthy(python)){
    // An interrupted extraction can leave empty libraries even though the version matches.
    File broken=null;
    if(python.isDirectory()&&!pythonHealthy(python)){
     broken=new File(baseDir,"incomplete-python-"+UUID.randomUUID());
     if(!python.renameTo(broken))throw new IOException("Cannot repair runtime");
    }
    YoutubeDL.getInstance().init(app);
    if(!pythonHealthy(python)){
     File zip=new File(app.getApplicationInfo().nativeLibraryDir,"libpython.zip.so");
     if(zip.isFile())unzipSafe(zip,python);
    }
    if(!pythonHealthy(python))throw new IOException("Incomplete Python runtime");
    if(broken!=null)try(java.util.stream.Stream<java.nio.file.Path> paths=java.nio.file.Files.walk(broken.toPath())){
     paths.sorted(Comparator.reverseOrder()).forEach(p->p.toFile().delete());
    }catch(IOException ignored){}
    runtimeReady=true;
   }
   SharedPreferences prefs=app.getSharedPreferences("ytdlp",0);
   String cachedHash=prefs.getString("sha256","");
   long cachedLen=prefs.getLong("len",-1);
   MessageDigest md=MessageDigest.getInstance("SHA-256");
   long rawLen=0;
   try(InputStream in=app.getResources().openRawResource(R.raw.ytdlp)){
    byte[] b=new byte[32768];int n;
    while((n=in.read(b))!=-1){md.update(b,0,n);rawLen+=n;}
   }
   String currentHash=hex(md.digest());
   if(!ytdlp.isFile()||ytdlp.length()!=rawLen||cachedLen!=rawLen||!currentHash.equals(cachedHash)){
    if(!ytdlpDir.isDirectory()&&!ytdlpDir.mkdirs())throw new IOException("Cannot prepare yt-dlp dir");
    File tmp=new File(ytdlpDir,"yt-dlp.tmp");
    try(InputStream in=app.getResources().openRawResource(R.raw.ytdlp);
        FileOutputStream out=new FileOutputStream(tmp)){
     byte[] b=new byte[32768];int n;
     while((n=in.read(b))!=-1)out.write(b,0,n);
     out.getFD().sync();
    }catch(IOException e){tmp.delete();throw e;}
    if(!tmp.renameTo(ytdlp)){tmp.delete();throw new IOException("Cannot finalize yt-dlp");}
    prefs.edit().putString("sha256",currentHash).putLong("len",rawLen).putString("version",VERSION).commit();
   }
   return ytdlp;
  }
 }

 private static String hex(byte[] digest){
  char[] h="0123456789abcdef".toCharArray();
  char[] out=new char[digest.length*2];
  for(int i=0;i<digest.length;i++){
   int v=digest[i]&0xff;
   out[i*2]=h[v>>>4];
   out[i*2+1]=h[v&0x0f];
  }
  return new String(out);
 }

 static ProcessBuilder runtime(Context app)throws Exception{
   File ytdlp=ensureRuntime(app);
   File baseDir=new File(app.getNoBackupFilesDir(),"youtubedl-android");
   File pythonDir=new File(new File(baseDir,"packages"),"python");
   File pythonHomeDir=new File(pythonDir,"usr");
   File binDir=new File(app.getApplicationInfo().nativeLibraryDir);
   File pythonBin=new File(binDir,"libpython.so");
   File certFile=new File(pythonHomeDir,"etc/tls/cert.pem");
   if(!pythonBin.isFile()||!ytdlp.isFile())throw new IOException("no such file");
   if(!certFile.isFile()||certFile.length()==0)throw new IOException("Missing SSL cert bundle");

   List<String> cmd=new ArrayList<>(Arrays.asList(
    pythonBin.getAbsolutePath(),
    ytdlp.getAbsolutePath(),
    "--ignore-config",
    "--no-plugin-dirs",
    "--no-cache-dir",
    "--no-playlist",
    "--no-remote-components"
   ));
   ProcessBuilder pb=new ProcessBuilder(cmd).redirectErrorStream(false);
   Map<String,String> env=pb.environment();
   String pyHome=pythonHomeDir.getAbsolutePath();
   String oldLd=System.getenv("LD_LIBRARY_PATH");
   env.put("LD_LIBRARY_PATH",(oldLd==null||oldLd.isEmpty())?pyHome+"/lib":pyHome+"/lib:"+oldLd);
   if(certFile.isFile())env.put("SSL_CERT_FILE",certFile.getAbsolutePath());
   env.put("PYTHONHOME",pyHome);
   env.put("HOME",pyHome);
   env.put("TMPDIR",app.getCacheDir().getAbsolutePath());
   String existingPath=System.getenv("PATH");
   env.put("PATH",(existingPath==null||existingPath.isEmpty())?binDir.getAbsolutePath():existingPath+":"+binDir.getAbsolutePath());

   return pb;
 }
 void load(Context context,String id){
  if(id==null||!id.matches("[A-Za-z0-9_-]{11}")||cancelled)return;
  Context app=context.getApplicationContext();
  Process proc=null;
  ScheduledFuture<?> timerTask=null;
  AtomicBoolean timedOut=new AtomicBoolean();
  AtomicBoolean overflow=new AtomicBoolean();
  try{
   ProcessBuilder pb=runtime(app);
   if(cancelled)return;
   List<String> cmd=pb.command();
   File binDir=new File(app.getApplicationInfo().nativeLibraryDir);
   File qjsBin=new File(binDir,"libqjs.so");
   if(qjsBin.isFile()){cmd.add("--js-runtimes");cmd.add("quickjs:"+qjsBin.getAbsolutePath());}
   else cmd.add("--no-js-runtimes");
   cmd.addAll(Arrays.asList(
    "--simulate",
    "--dump-single-json",
    "--no-warnings",
    "--socket-timeout","8",
    "--retries","1",
    "--extractor-retries","1",
    "--",
    "https://www.youtube.com/watch?v="+id
   ));
   proc=pb.start();
   activeProcess.set(proc);
   if(cancelled){
    if(activeProcess.compareAndSet(proc,null))proc.destroyForcibly();
    return;
   }
   final Process running=proc;
   timerTask=watchdog.schedule(()->{
    timedOut.set(true);
    try{running.destroyForcibly();}catch(Exception ignored){}
   },TIMEOUT_MS,TimeUnit.MILLISECONDS);

   ByteArrayOutputStream stdout=new ByteArrayOutputStream(65536);
   ByteArrayOutputStream stderr=new ByteArrayOutputStream(2048);
   Thread errReader=new Thread(()->{
    byte[] buf=new byte[4096];
    try(InputStream in=running.getErrorStream()){
     int n;
     while((n=in.read(buf))!=-1){
      int keep=Math.min(n,MAX_STDERR_BYTES-stderr.size());
      if(keep>0)stderr.write(buf,0,keep);
     }
    }catch(IOException ignored){}
   },"Harbor ytdlp stderr");
   errReader.setDaemon(true);
   errReader.start();

   byte[] buf=new byte[16384];
   try(InputStream in=running.getInputStream()){
    int n;
    while((n=in.read(buf))!=-1){
     if(cancelled||timedOut.get()){running.destroyForcibly();break;}
     if(stdout.size()+n>MAX_STDOUT_BYTES){
      overflow.set(true);running.destroyForcibly();break;
     }
     stdout.write(buf,0,n);
    }
   }
   if(!running.waitFor(3,TimeUnit.SECONDS)&&running.isAlive()){
    running.destroyForcibly();
    running.waitFor(2,TimeUnit.SECONDS);
   }
   int code=running.isAlive()?-1:running.exitValue();
   try{errReader.join(1000);}catch(InterruptedException ie){Thread.currentThread().interrupt();}
   if(cancelled)return;
   if(timedOut.get()){status="network";return;}
   if(overflow.get()){status="unavailable";return;}
   if(code!=0){
    classifyError(stderr.toString("UTF-8"));
    return;
   }
   String body=stdout.toString("UTF-8");
   if(body.isEmpty()){classifyError(stderr.toString("UTF-8"));return;}
   parse(new JSONObject(body),id);
  }catch(Exception e){
   if(e instanceof InterruptedException)Thread.currentThread().interrupt();
   if(cancelled)return;
   if(timedOut.get()){status="network";return;}
   classifyError(String.valueOf(e.getMessage()));
  }catch(LinkageError unsupported){
   status="unsupported";
  }finally{
   if(timerTask!=null)timerTask.cancel(false);
   if(proc!=null){
    activeProcess.compareAndSet(proc,null);
    if(proc.isAlive())try{proc.destroyForcibly();}catch(Exception ignored){}
   }
  }
 }

 // Never log extractor messages: they can contain short-lived media URLs.
 private void classifyError(String raw){
  String msg=raw==null?"":raw.toLowerCase(Locale.ROOT);
  if(msg.contains("429")||msg.contains("too many requests"))status="busy";
  else if(msg.contains("403")||msg.contains("forbidden"))status="denied";
  else if(msg.contains("private video")||msg.contains("sign in")||msg.contains("not a bot")||msg.contains("members-only"))status="login";
  else if(msg.contains("failed to initialize")||msg.contains("no such file")||msg.contains("cannot link")||msg.contains("exec format")||msg.contains("incomplete python")||msg.contains("missing ssl"))status="unsupported";
  else if(msg.contains("timed out")||msg.contains("resolve")||msg.contains("no address")||msg.contains("network")||msg.contains("certificate")||msg.contains("ssl"))status="network";
  else status="unavailable";
 }

 void parse(JSONObject result,String id)throws JSONException{
  if(!id.equals(result.optString("id"))||!"Youtube".equalsIgnoreCase(result.optString("extractor_key")))return;
  if(result.optBoolean("is_live")||"is_upcoming".equals(result.optString("live_status"))){status="live";return;}
  if(result.optBoolean("has_drm")){status="protected";return;}
  String access=result.optString("availability");
  if(!access.isEmpty()&&!access.equals("public")&&!access.equals("unlisted")&&!access.equals("null")){status="login";return;}
  long parsedMs=Math.round(result.optDouble("duration",0)*1000);
  if(parsedMs<0||parsedMs>604800000L)parsedMs=0;
  duration=parsedMs;
  extras.subtitles(result.optJSONObject("subtitles"),id);
  title=result.optString("title","");
  JSONObject topHeaders=result.optJSONObject("http_headers");
  String topAgent=topHeaders!=null?safeAgent(topHeaders.optString("User-Agent",null)):null;
  String topManifest=result.optString("manifest_url","");
  if(YouTubeSources.playlist(topManifest))hlsPlaylist=topManifest;
  JSONArray formats=result.optJSONArray("formats");
  if(formats==null){if(!hlsPlaylist.isEmpty())status="ok";return;}
  List<String> lcAudio=new ArrayList<>(),heAudio=new ArrayList<>();
  for(int i=formats.length()-1;i>=0;i--){
   JSONObject f=formats.optJSONObject(i);
   if(f==null||f.optBoolean("has_drm"))continue;
   String proto=f.optString("protocol");
   String u=f.optString("url"),v=f.optString("vcodec"),a=f.optString("acodec");
   String vLow=v.toLowerCase(Locale.ROOT),aLow=a.toLowerCase(Locale.ROOT);
   if(hlsPlaylist.isEmpty()&&(proto.equals("m3u8")||proto.equals("m3u8_native"))&&
      vLow.startsWith("avc1.")&&aLow.startsWith("mp4a.")&&YouTubeSources.playlist(u)){
    hlsPlaylist=u;
    continue;
   }

   JSONObject fh=f.optJSONObject("http_headers");
   String fmtAgent=fh!=null?safeAgent(fh.optString("User-Agent",null)):null;
   if(fmtAgent==null)fmtAgent=topAgent;
   int width=f.isNull("width")?0:f.optInt("width",0);
   String note=f.isNull("format_note")?"":f.optString("format_note","");
   String ql=YouTubeSources.cleanLabel(note);
   if(("m3u8_native".equals(proto)||"m3u8".equals(proto))&&"none".equals(aLow)&&YouTubeSources.playlist(u)){
    int h=f.optInt("height");
    boolean vp9="vp9".equals(vLow)||vLow.startsWith("vp09.00.");
    if(h>0&&h<=4320&&(vp9||vLow.startsWith("avc1."))&&segmented.size()<48){
     segmented.put(u,vp9);
     pictures.computeIfAbsent(h,k->new ArrayList<>()).add(u);
     info.putIfAbsent(u,new FormatInfo(ql,width,h));
     extras.record(u,f,parsedMs);
     if(fmtAgent!=null)agents.put(u,fmtAgent);
    }
    continue;
   }
   if(!"https".equals(proto)||(f.has("fragments")&&!f.isNull("fragments")))continue;
   if("none".equals(vLow)&&YouTubeSources.adaptive(u,true)){
    if(YouTubeSources.webm(u,true)){
     if("opus".equals(aLow)&&opus.size()<3){
      if("251".equals(android.net.Uri.parse(u).getQueryParameter("itag")))opus.add(0,u);else opus.add(u);
      extras.record(u,f,parsedMs);
      if(fmtAgent!=null)agents.put(u,fmtAgent);
     }
    }else if(aLow.startsWith("mp4a.40.2")){
     if(lcAudio.size()<3&&!lcAudio.contains(u)){lcAudio.add(u);extras.record(u,f,parsedMs);if(fmtAgent!=null)agents.put(u,fmtAgent);}
    }else if(aLow.startsWith("mp4a.40.5")){
     if(heAudio.size()<2&&!heAudio.contains(u)){heAudio.add(u);extras.record(u,f,parsedMs);if(fmtAgent!=null)agents.put(u,fmtAgent);}
    }
    continue;
   }
   int height=f.optInt("height");
   boolean web=YouTubeSources.webm(u,false);
   if(height<1||height>4320||(web?!("vp9".equals(vLow)||vLow.startsWith("vp09.00.")):!vLow.startsWith("avc1.")))continue;
   if("none".equals(aLow)&&YouTubeSources.adaptive(u,false)){
    List<String> tracks=pictures.computeIfAbsent(height,k->new ArrayList<>());
    if(tracks.size()<6&&!tracks.contains(u)){
     if(web)tracks.add(u);else tracks.add(0,u);
     info.put(u,new FormatInfo(ql,width,height));
     extras.record(u,f,parsedMs);
     if(fmtAgent!=null)agents.put(u,fmtAgent);
    }
   }else if(aLow.startsWith("mp4a.")&&YouTubeSources.height(u)>0){
    if(combined.size()<10&&!combined.contains(u)){
     combined.add(u);
     info.put(u,new FormatInfo(ql,width,height));
     extras.record(u,f,parsedMs);
     if(fmtAgent!=null)agents.put(u,fmtAgent);
    }
   }
  }
  sound.addAll(lcAudio);
  for(String h:heAudio)if(sound.size()<3&&!sound.contains(h))sound.add(h);
  sound.addAll(opus);
  if(!combined.isEmpty()||(!sound.isEmpty()&&!pictures.isEmpty())||!hlsPlaylist.isEmpty())status="ok";
 }
}
