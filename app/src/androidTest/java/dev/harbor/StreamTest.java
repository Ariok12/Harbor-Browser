package dev.harbor;

import android.app.Activity;
import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Bundle;
import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.*;
import static dev.harbor.Recovery.check;

/** Synthetic HLS VOD and silent AAC, delivered entirely by this instrumentation process. */
final class StreamTest {
 static final String ROOT="https://media.invalid/vod/";
 static class Response extends HttpURLConnection {
  final byte[] data;
  Response(URL url,byte[] data){super(url);this.data=data;}
  public void connect(){}
  public void disconnect(){}
  public boolean usingProxy(){return false;}
  public int getResponseCode(){return 200;}
  public long getContentLengthLong(){return data.length;}
  public InputStream getInputStream(){return new ByteArrayInputStream(data);}
 }
 static byte[] asset(Smoke test,String file)throws IOException{
  try(InputStream in=test.getContext().getAssets().open(file)){
   ByteArrayOutputStream out=new ByteArrayOutputStream();
   byte[] buffer=new byte[8192];int n;
   while((n=in.read(buffer))!=-1)out.write(buffer,0,n);
   return out.toByteArray();
  }
 }
 static boolean orderedPrefixWithSegments(List<String> actual,List<String> expected,int prefix){
  return actual.size()==expected.size()&&
    actual.subList(0,prefix).equals(expected.subList(0,prefix))&&
    new HashSet<>(actual.subList(prefix,actual.size())).equals(new HashSet<>(expected.subList(prefix,expected.size())));
 }
 static void run(Smoke test){
  Bundle result=new Bundle();
  try{
   check(Build.HARDWARE.contains("ranchu")||Build.MODEL.contains("sdk"),"emulator only");
   Context app=test.getTargetContext();
   Map<String,byte[]> fixture=new HashMap<>();
   String master="#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=500000,CODECS=\"avc1.42C00C,mp4a.40.2\"\nvideo/index.m3u8\n";
   fixture.put("/vod/master.m3u8",master.getBytes(StandardCharsets.UTF_8));
   StringBuilder variant=new StringBuilder("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:2\n");
   StringBuilder fragmented=new StringBuilder("#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-TARGETDURATION:6\n"+
     "#EXT-X-MEDIA-SEQUENCE:0\n#EXT-X-MAP:URI=\"../segments/fixture-init.mp4\"\n");
   fixture.put("/vod/segments/fixture-init.mp4",asset(test,"fixture-init.mp4"));
   for(int i=0;i<3;i++){
    String file="clip"+i+".ts";
    variant.append("#EXTINF:2.0,\n../segments/").append(file).append('\n');
    fixture.put("/vod/segments/"+file,asset(test,file));
   }
   List<String> expected=new ArrayList<>(Arrays.asList("/vod/video/fragmented.m3u8","/vod/segments/fixture-init.mp4"));
   for(int i=0;i<12;i++){
    String part="fixture-"+i+".m4s";
    fragmented.append("#EXTINF:6.0,\n../segments/").append(part).append('\n');
    expected.add("/vod/segments/"+part);
    fixture.put("/vod/segments/"+part,asset(test,part));
   }
   variant.append("#EXT-X-ENDLIST\n");
   fragmented.append("#EXT-X-ENDLIST\n");
   fixture.put("/vod/video/fragmented.m3u8",fragmented.toString().getBytes(StandardCharsets.UTF_8));
   fixture.put("/vod/video/index.m3u8",variant.toString().getBytes(StandardCharsets.UTF_8));
   fixture.put("/vod/video/short.m3u8",(fragmented.substring(0,fragmented.indexOf("#EXTINF:6.0,\n../segments/fixture-5.m4s"))+"#EXT-X-ENDLIST\n").getBytes(StandardCharsets.UTF_8));
   fixture.put("/vod/fallback.m3u8",("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=900000\nmissing.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=600000\nvideo/context.m3u8\n").getBytes(StandardCharsets.UTF_8));
   fixture.put("/vod/video/context.m3u8",variant.toString().getBytes(StandardCharsets.UTF_8));
   StringBuilder rlVariant=new StringBuilder("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:2\n");
   for(int i=0;i<3;i++){
    String file="clip"+i+".ts";
    rlVariant.append("#EXTINF:2.0,\n").append(file).append('\n');
    fixture.put("/vod/ratelimit/"+file,fixture.get("/vod/segments/"+file));
   }
   rlVariant.append("#EXT-X-ENDLIST\n");
   fixture.put("/vod/ratelimit/index.m3u8",rlVariant.toString().getBytes(StandardCharsets.UTF_8));
   List<String> requested=Collections.synchronizedList(new ArrayList<>());
   AtomicInteger inFlight=new AtomicInteger(),rateLimited=new AtomicInteger();
   URL.setURLStreamHandlerFactory(protocol->!"https".equals(protocol)?null:new URLStreamHandler(){
    public URLConnection openConnection(URL url)throws IOException{
     if(url.getPath().endsWith("/missing.m3u8"))return new Response(url,new byte[0]){public int getResponseCode(){return 404;}};
     if(url.getPath().endsWith("/context.m3u8"))return new Response(url,fixture.get(url.getPath())){
      public int getResponseCode(){return "https://player.invalid/".equals(getRequestProperty("Referer"))&&"ok".equals(url.getQuery())?200:404;}
     };
     byte[] data=fixture.get(url.getPath());
     if(!"media.invalid".equals(url.getHost())||data==null)throw new IOException("Unknown fixture URL");
     requested.add(url.getPath());
     if(url.getPath().startsWith("/vod/ratelimit/")&&url.getPath().endsWith(".ts"))return new Response(url,data){
      final AtomicBoolean active=new AtomicBoolean();
      void release(){if(active.compareAndSet(true,false))inFlight.decrementAndGet();}
      public int getResponseCode(){
       int concurrent=inFlight.incrementAndGet();
       active.set(true);
       if(concurrent>1){rateLimited.incrementAndGet();release();return 429;}
       if(rateLimited.get()==0)try{Thread.sleep(150);}catch(InterruptedException ie){Thread.currentThread().interrupt();}
       return 200;
      }
      public InputStream getInputStream(){
       return new FilterInputStream(super.getInputStream()){
        public void close()throws IOException{try{super.close();}finally{release();}}
       };
      }
      public void disconnect(){release();}
     };
     if(url.getPath().equals("/vod/ranged.mp4"))return new Response(url,data){
      int begin,end;
      public int getResponseCode(){
       String range=getRequestProperty("Range");
       begin=range==null?0:Integer.parseInt(range.substring(6,range.length()-1));
       end=Math.min(begin+90000,data.length);return 206;
      }
      public long getContentLengthLong(){return end-begin;}
      public String getHeaderField(String name){
       if(name.equals("Content-Range"))return "bytes "+begin+"-"+(end-1)+"/"+data.length;
       if(name.equals("ETag"))return "\"rangedFixture\"";
       return null;
      }
      public String getContentType(){return "video/mp4";}
      public InputStream getInputStream(){return new ByteArrayInputStream(data,begin,end-begin);}
     };
     return new Response(url,data);
    }
   });
   Transfer.restore(app,"Test");
   Transfer t=new Transfer(app,ROOT+"master.m3u8","HarborTest.mp4","Test","hls");
   Transfer.worker.submit(()->{}).get(25,TimeUnit.SECONDS);
   check(t.result!=null&&"Saved".equals(t.state),"Queue failed: "+t.state+" requests="+requested);
   List<String> tsExpected=Arrays.asList("/vod/master.m3u8","/vod/video/index.m3u8",
     "/vod/segments/clip0.ts","/vod/segments/clip1.ts","/vod/segments/clip2.ts");
   check(orderedPrefixWithSegments(new ArrayList<>(requested),tsExpected,2),"Segment requests "+requested);
   String report="PASS: master, relative variant, three TS segments, published MP4, "+verify(app,t,6,25)+"\n";
   result.putString("stream",report);
   requested.clear();
   Transfer preview=new Transfer(app,ROOT+"master.m3u8","HarborShortPreview.mp4","Test","hls",72000L);
   Transfer.worker.submit(()->{}).get(25,TimeUnit.SECONDS);
   check(preview.result==null&&preview.state.startsWith("Failed"),"Short preview accepted: "+preview.state);
   report+="PASS: six-second preview rejected without publication for a 72-second video\n";
   result.putString("stream",report);
   requested.clear();
   Transfer f=new Transfer(app,ROOT+"video/fragmented.m3u8","HarborFragmentedTest.mp4","Test","hls",72000L);
   Transfer.worker.submit(()->{}).get(25,TimeUnit.SECONDS);
   check(f.result!=null&&"Saved".equals(f.state),"Fragmented queue failed: "+f.state+" requests="+requested);
   check(orderedPrefixWithSegments(new ArrayList<>(requested),expected,2),"Initialization and fragment requests "+requested);
   result.putString("stream",report+"PASS: 72 seconds, relative EXT-X-MAP + twelve .m4s fragments, published MP4, "+verify(app,f,72,10)+"\n");
   Transfer shortClip=new Transfer(app,ROOT+"video/short.m3u8","Short30.mp4","Test","hls",72000L);
   Transfer.worker.submit(()->{}).get(25,TimeUnit.SECONDS);
   check(shortClip.result==null&&shortClip.state.contains("Incomplete video"),"30s preview: "+shortClip.state);
   ByteArrayOutputStream copy=new ByteArrayOutputStream();
   try(InputStream in=app.getContentResolver().openInputStream(f.result)){
    byte[] buf=new byte[8192];int n;while((n=in.read(buf))!=-1)copy.write(buf,0,n);
   }
   fixture.put("/vod/ranged.mp4",copy.toByteArray());
   Transfer rangeJob=new Transfer(app,ROOT+"ranged.mp4","Ranged72.mp4","Test","video",72000L);
   Transfer.worker.submit(()->{}).get(25,TimeUnit.SECONDS);
   check(rangeJob.result!=null&&rangeJob.done==copy.size(),"Ranges: "+rangeJob.state);
   result.putString("stream",result.getString("stream")+"PASS: "+shortClip.state+" and ranged download "+verify(app,rangeJob,72,10)+"\n");
   Playback hints=new Playback();
   hints.remember(ROOT+"video/context.m3u8?ok",Collections.singletonMap("Referer","https://player.invalid/watch?private"));
   Transfer fallback=new Transfer(app,ROOT+"fallback.m3u8","Fallback.mp4","Test","hls",6000,hints);
   Transfer.worker.submit(()->{}).get(20,TimeUnit.SECONDS);
   check(fallback.result!=null,"Fallback failed "+fallback.state);
   Transfer missing=new Transfer(app,ROOT+"missing.m3u8","Missing.mp4","Test","hls");
   Transfer.worker.submit(()->{}).get(20,TimeUnit.SECONDS);
   check(missing.state.contains("Playlist · HTTP 404")&&missing.result==null,"Missing resource feedback "+missing.state);
   result.putString("stream",result.getString("stream")+"PASS: 404 variant fallback, exact player URL, origin-only referrer, missing-root diagnosis\n");
   Transfer rateLimit=new Transfer(app,ROOT+"ratelimit/index.m3u8","RateLimit.mp4","Test","hls",6000);
   Transfer.worker.submit(()->{}).get(25,TimeUnit.SECONDS);
   check(rateLimit.result!=null&&"Saved".equals(rateLimit.state),"Rate limit fallback failed: "+rateLimit.state);
   check(rateLimited.get()>0&&inFlight.get()==0,"Concurrent 429 not triggered or leaked: 429="+rateLimited.get()+" inFlight="+inFlight.get());
   result.putString("stream",result.getString("stream")+"PASS: HTTP 429 concurrent rate-limit sequential fallback ("+rateLimited.get()+"x 429), "+verify(app,rateLimit,6,25)+"\n");
   fixture.put("/vod/picture.mp4",asset(test,"pair-video.mp4"));
   fixture.put("/vod/audio.m4a",asset(test,"pair-audio.m4a"));
   Transfer pair=new Transfer(app,ROOT+"picture.mp4","Pair72.mp4","Test","pair",72000,null,ROOT+"watch",ROOT+"audio.m4a");
   Transfer.worker.submit(()->{}).get(25,TimeUnit.SECONDS);
   check(pair.result!=null&&"Saved".equals(pair.state),"Track mux failed: "+pair.state);
   check(!new File(pair.part+".picture.part").exists()&&!new File(pair.part+".sound.part").exists(),"Private track files retained");
   result.putString("stream",result.getString("stream")+"PASS: separate direct picture and sound, "+verify(app,pair,72,10)+"\n");
   test.finish(Activity.RESULT_OK,result);
  }catch(Throwable failure){
   result.putString("stream",result.getString("stream","")+android.util.Log.getStackTraceString(failure));
   test.finish(Activity.RESULT_CANCELED,result);
  }
 }
 static String verify(Context app,Transfer t,int seconds,int fps)throws IOException{
   check("video/mp4".equals(app.getContentResolver().getType(t.result)),"Wrong published MIME type");
   MediaExtractor ex=new MediaExtractor();
   int frames=0,sounds=0;
   long lastVideo=-1,lastAudio=-1;
   try{
    ex.setDataSource(app,t.result,null);
    int video=-1,audio=-1;
    for(int i=0;i<ex.getTrackCount();i++){
     MediaFormat f=ex.getTrackFormat(i);
     String mime=f.getString(MediaFormat.KEY_MIME);
     if("video/avc".equals(mime))video=i;
     if("audio/mp4a-latm".equals(mime))audio=i;
    }
    check(video>=0&&audio>=0,"Missing H.264 or AAC track");
    ex.selectTrack(video);ex.selectTrack(audio);
    ByteBuffer packet=ByteBuffer.allocateDirect(1024*1024);
    while(ex.getSampleTrackIndex()>=0){
     int track=ex.getSampleTrackIndex();
     long stamp=ex.getSampleTime();
     packet.clear();
     check(ex.readSampleData(packet,0)>0,"Empty sample");
     if(track==video){check(stamp>lastVideo,"Video timestamp regression");lastVideo=stamp;frames++;}
     if(track==audio){check(stamp>lastAudio,"Audio timestamp regression");lastAudio=stamp;sounds++;}
     if(!ex.advance())break;
    }
   }finally{ex.release();}
   String counts=frames+" H.264 frames, "+sounds+" AAC samples, final timestamps "+lastVideo+"/"+lastAudio+" us";
   check(frames>=seconds*fps-2&&frames<=seconds*fps&&Math.abs(sounds-seconds*48000.0/1024)<4,counts);
   check(Math.abs(lastVideo-seconds*1000000L)<180000&&Math.abs(lastAudio-seconds*1000000L)<150000,counts);
   return counts;
 }
}
