package dev.harbor;
import java.io.*;
import java.net.*;
import android.os.Bundle;
import java.util.concurrent.*;
import java.util.Arrays;
final class NativeTest {
 static void run(Smoke s){
  Bundle b=new Bundle();
  ExecutorService pool=Executors.newFixedThreadPool(3);
  Transfer t=new Transfer(s.getTargetContext(),"","","",new File(s.getTargetContext().getCacheDir(),"native-test"));
  try(ServerSocket server=new ServerSocket(0,4,InetAddress.getByName("127.0.0.1"))){
   byte[][] data={StreamTest.asset(s,"pair-video.mp4"),StreamTest.asset(s,"pair-audio.m4a")};
   CountDownLatch both=new CountDownLatch(2);
   pool.submit(()->{
    for(int i=0;i<2;i++){
     Socket sock=server.accept();
     pool.submit(()->{
      try(Socket c=sock){
       BufferedReader r=new BufferedReader(new InputStreamReader(c.getInputStream()));
       byte[] d=data[r.readLine().contains("/audio")?1:0];
       while(!r.readLine().isEmpty()){}
       both.countDown();
       if(!both.await(15,TimeUnit.SECONDS))throw new IOException();
       OutputStream out=c.getOutputStream();
       out.write(("HTTP/1.1 200 OK\r\nContent-Length: "+d.length+"\r\nConnection: close\r\n\r\n").getBytes());
       out.write(d);
      }
      return null;
     });
    }
    return null;
   });
   TrackPair.clear(t);
   String base="http://127.0.0.1:"+server.getLocalPort();
   t.url=base+"/video?clen="+data[0].length;
   t.audioUrl=base+"/audio?clen="+data[1].length;
   t.pageUrl=PlayerQualityTest.PAGE;
   File[] files=YouTubeTransfer.fetch(t);
   for(int i=0;i<2;i++)Recovery.check(Arrays.equals(data[i],java.nio.file.Files.readAllBytes(files[i].toPath())),"track bytes");
   t.url=PlayerQualityTest.ROOT+"313&mime=video%2Fwebm";
   t.audioUrl=PlayerQualityTest.ROOT+"251&mime=audio%2Fwebm";
   Recovery.check(YouTubeSources.adaptive(t.url,false)&&YouTubeSources.adaptive(t.audioUrl,true),"WebM pair");
   YouTubeCatalog catalog=new YouTubeCatalog();
   org.json.JSONArray formats=new org.json.JSONArray();
   formats.put(new org.json.JSONObject().put("url",t.url).put("protocol","https").put("height",2160).put("vcodec","vp9").put("acodec","none"));
   formats.put(new org.json.JSONObject().put("url",t.audioUrl).put("protocol","https").put("vcodec","none").put("acodec","opus"));
   catalog.parse(new org.json.JSONObject().put("formats",formats).put("id","TEST-a_Bc12").put("extractor_key","Youtube"),"TEST-a_Bc12");
   Recovery.check(catalog.pictures.containsKey(2160)&&catalog.sound.contains(t.audioUrl)&&catalog.status.equals("ok"),"4K catalog");
   java.nio.file.Files.write(files[0].toPath(),StreamTest.asset(s,"vp9.webm"));
   java.nio.file.Files.write(files[1].toPath(),StreamTest.asset(s,"opus.webm"));
   TrackPair.mux(t,files[0],files[1]);
   VideoCheck.verify(t.part,6000,true);
   t.part.delete();
   b.putString("result","PASS concurrent yt-dlp, byte matches and VP9 + Opus WebM export");
   s.finish(-1,b);
  }catch(Throwable e){b.putString("result",android.util.Log.getStackTraceString(e));s.finish(0,b);}
  finally{pool.shutdownNow();TrackPair.clear(t);}
 }
}