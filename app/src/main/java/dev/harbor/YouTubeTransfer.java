package dev.harbor;

import java.io.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.json.JSONObject;
import android.net.Uri;
import static dev.harbor.Playlist.Problem;

/** Transfer only the exact pair chosen in the picker. No second page lookup. */
final class YouTubeTransfer {
 static File dir(Transfer t){return new File(t.part+".yt");}
 static long size(String url){
  try{
   long n=Long.parseLong(Uri.parse(url).getQueryParameter("clen"));
   return n>0&&n<Long.MAX_VALUE/2?n:0;
  }catch(Exception e){return 0;}
 }
 static boolean supports(Transfer t){
  return !YouTubeSources.videoId(t.pageUrl).isEmpty()&&YouTubeSources.adaptive(t.audioUrl,true)
   &&(YouTubeSources.playlist(t.url)||(YouTubeSources.adaptive(t.url,false)&&size(t.url)>0&&size(t.audioUrl)>0));
 }
 static File[] fetch(Transfer t)throws IOException{
  if(t.pause||t.cancel)throw new InterruptedIOException();
  return fetch(t,YouTubeSources.playlist(t.url)?YouTubeHls.load(t.url,t.agent):null);
 }
 // Never log stderr: extractor messages can contain short-lived media URLs.
 private static String classifyError(String raw){
  String msg=raw==null?"":raw.toLowerCase(Locale.ROOT);
  if(msg.contains("403")||msg.contains("forbidden"))return "YouTube refused transfer (HTTP 403) · refresh link";
  if(msg.contains("429")||msg.contains("too many requests"))return "YouTube rate-limited transfer (HTTP 429) · retry later";
  if(msg.contains("no space left"))return "Storage full · free space and retry";
  if(msg.contains("timed out")||msg.contains("resolve")||msg.contains("no address")||msg.contains("connection"))return "Network interrupted · check connection and retry";
  return "YouTube transfer failed · check connection or refresh link";
 }
 static File[] fetch(Transfer t,String manifest)throws IOException{
  Process[] workers=new Process[2];
  ByteArrayOutputStream[] errors=new ByteArrayOutputStream[]{new ByteArrayOutputStream(1024),new ByteArrayOutputStream(1024)};
  try{
   File root=dir(t);
   if(!root.isDirectory()&&!root.mkdirs())throw new IOException();
   String[] urls={t.url,t.audioUrl};
   long[] sizes={size(t.url),size(t.audioUrl)};
   if(manifest!=null)sizes[0]=0;
   t.total=sizes[0]==0||sizes[1]==0?-1:sizes[0]+sizes[1];
   File[] files=new File[2],parts=new File[2];
   ProcessBuilder runtime=YouTubeCatalog.runtime(t.app);
   for(int i=0;i<2;i++){
    byte[] hash=MessageDigest.getInstance("SHA-256").digest((urls[i]+(i==0&&manifest!=null?manifest:"")).getBytes(StandardCharsets.UTF_8));
    String name=android.util.Base64.encodeToString(hash,11)+(YouTubeSources.webm(urls[i],i==1)?".webm":i==0?".mp4":".m4a");
    files[i]=new File(root,name);
    parts[i]=new File(root,name+".part");
   }
   boolean[] ready=new boolean[2];
   while(true){
    if(t.pause||t.cancel)throw new InterruptedIOException();
    long bytes=0;
    for(int i=0;i<2;i++){
     File file=files[i];
     bytes+=Math.max(file.length(),parts[i].length());
     if(ready[i])continue;
     if(workers[i]!=null){
      if(workers[i].isAlive())continue;
      if(workers[i].exitValue()!=0)throw new Problem(classifyError(errors[i].toString("UTF-8")));
      if(file.length()==0||sizes[i]>0&&file.length()!=sizes[i]){file.delete();throw new Problem("Incomplete YouTube track · refresh link");}
      ready[i]=true;
     }else if(file.length()>0&&(sizes[i]==0||file.length()==sizes[i]))ready[i]=true;
     else if(i==0||ready[0]||t.threads!=1){
      if(file.exists()&&!file.delete())throw new IOException();
      if(sizes[i]>0&&parts[i].length()>=sizes[i]&&!parts[i].delete())throw new IOException();
      boolean audio=i==1,web=YouTubeSources.webm(t.audioUrl,true);
      JSONObject info=new JSONObject().put("id",YouTubeSources.videoId(t.pageUrl)).put("title","Harbor")
       .put("url",urls[i]).put("ext",web&&(audio||manifest==null)?"webm":audio?"m4a":"mp4")
       .put("vcodec",audio?"none":web?"vp9":"avc1").put("acodec",audio?(web?"opus":"mp4a.40.2"):"none");
      if(sizes[i]>0)info.put("filesize",sizes[i]);
      if(!audio&&manifest!=null)info.put("protocol","m3u8_native").put("hls_media_playlist_data",manifest);
      String ua=YouTubeCatalog.safeAgent(audio&&t.audioAgent!=null?t.audioAgent:t.agent);
      if(ua!=null)info.put("http_headers",new JSONObject().put("User-Agent",ua));
      ProcessBuilder pb=new ProcessBuilder(new ArrayList<>(runtime.command()));
      pb.environment().putAll(runtime.environment());
      Collections.addAll(pb.command(),"--no-js-runtimes","--quiet","--no-warnings","--no-progress",
       "--fixup","never","--no-mtime","--socket-timeout","15","--retries","5",
       "--retry-sleep","http:exp=1:4","--no-simulate","-o",file.getAbsolutePath(),"--load-info-json","-");
      if(!audio&&manifest!=null){
       int slots=t.threads==0?4:t.threads;
       Collections.addAll(pb.command(),"--abort-on-unavailable-fragments","--fragment-retries","5",
        "--retry-sleep","fragment:exp=1:4","--concurrent-fragments",Integer.toString(Math.max(1,slots-1)));
      }else{
       Collections.addAll(pb.command(),"--http-chunk-size","10M");
      }
      final int idx=i;
      final byte[] payload=info.toString().getBytes(StandardCharsets.UTF_8);
      final Process proc=pb.redirectErrorStream(true).start();
      workers[i]=proc;
      Thread errDrain=new Thread(()->{
       byte[] buf=new byte[4096];
       try(InputStream in=proc.getInputStream()){
        int n;
        while((n=in.read(buf))!=-1){
         int keep=Math.min(n,YouTubeCatalog.MAX_STDERR_BYTES-errors[idx].size());
         if(keep>0)errors[idx].write(buf,0,keep);
        }
       }catch(IOException ignored){}
      },"Harbor ytdlp err");
      errDrain.setDaemon(true);
      errDrain.start();
      Thread feeder=new Thread(()->{
       try(OutputStream stdin=proc.getOutputStream()){stdin.write(payload);}catch(IOException ignored){}
      },"Harbor ytdlp stdin");
      feeder.setDaemon(true);
      feeder.start();
     }
    }
    t.done=bytes;
    if(ready[0]&&ready[1])return files;
    t.state=manifest!=null&&!ready[0]?"Downloading HLS video"+(ready[1]||t.threads==1?"":" and audio"):ready[0]?"Downloading audio":ready[1]||t.threads==1?"Downloading video":"Downloading video and audio";
    Thread.sleep(200);
   }
  }catch(Problem|InterruptedIOException e){throw e;}
  catch(InterruptedException e){Thread.currentThread().interrupt();throw new InterruptedIOException();}
  catch(IOException e){
   String m=e.getMessage();
   throw new Problem(m!=null&&!m.isEmpty()&&!m.contains("://")&&m.length()<100?m:"YouTube transfer interrupted · retry download");
  }
  catch(Exception e){throw new Problem("YouTube transfer interrupted · retry download");}
  finally{
   for(Process p:workers)if(p!=null&&p.isAlive()){
    p.destroyForcibly();
    try{p.waitFor(3,java.util.concurrent.TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}
   }
  }
 }
}