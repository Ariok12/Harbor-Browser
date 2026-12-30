package dev.harbor;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import android.os.Bundle;
import org.json.*;
import static dev.harbor.Recovery.check;

final class HlsPairTest {
 static void run(Smoke s){
  Bundle b=new Bundle();
  Transfer t=new Transfer(s.getTargetContext(),"","","",new File(s.getTargetContext().getCacheDir(),"hls-test"));
  ExecutorService pool=Executors.newFixedThreadPool(6);
  try(ServerSocket server=new ServerSocket(0,8,InetAddress.getByName("127.0.0.1"))){
   TrackPair.clear(t);
   String url="https://mock.googlevideo.com/api/manifest/hls_playlist/test.m3u8";
   String audio=PlayerQualityTest.ROOT+"251&mime=audio%2Fwebm";
   JSONArray formats=new JSONArray();
   formats.put(new JSONObject().put("url",url).put("height",1080).put("protocol","m3u8_native").put("vcodec","vp09.00.40.08").put("acodec","none"));
   formats.put(new JSONObject().put("url",audio).put("protocol","https").put("vcodec","none").put("acodec","opus"));
   YouTubeCatalog catalog=new YouTubeCatalog();
   catalog.parse(new JSONObject().put("formats",formats).put("id","TEST-a_Bc12").put("extractor_key","Youtube"),"TEST-a_Bc12");
   check(Boolean.TRUE.equals(catalog.segmented.get(url))&&catalog.sound.contains(audio),"catalog");
   byte[] v=StreamTest.asset(s,"fragmented-vp9.mp4"),a=StreamTest.asset(s,"opus.webm");
   List<Integer> cuts=new ArrayList<>();
   cuts.add(0);
   for(int i=4;i<v.length-4;i++)if(v[i]=='m'&&v[i+1]=='o'&&v[i+2]=='o'&&v[i+3]=='f')cuts.add(i-4);
   cuts.add(v.length);
   check(cuts.size()==5,"3 fragments");
   Map<String,byte[]> data=new HashMap<>();
   data.put("/audio",a);
   for(int i=0;i<4;i++)data.put("/"+i,Arrays.copyOfRange(v,cuts.get(i),cuts.get(i+1)));
   String raw="#EXTM3U\n#EXT-X-MAP:URI=\"/0\"\n#EXTINF:2,\n/1\n#EXTINF:2,\n/2\n#EXTINF:2,\n/3\n#EXT-X-ENDLIST\n";
   for(String bad:new String[]{raw.replace("#EXT-X-ENDLIST",""),raw.replace("/2","https://example.org/file"),raw.replace("#EXT-X-MAP","#EXT-X-KEY:METHOD=AES-128\n#EXT-X-MAP")}){
    try{YouTubeHls.checked(url,bad);throw new AssertionError("bad manifest");}catch(Playlist.Problem ok){}
   }
   String base="http://127.0.0.1:"+server.getLocalPort();
   String manifest=YouTubeHls.checked(url,raw).replace("https://mock.googlevideo.com",base);
   pool.submit(()->{
    while(!server.isClosed()){
     Socket sock=server.accept();
     pool.submit(()->{
      try(Socket c=sock){
       BufferedReader in=new BufferedReader(new InputStreamReader(c.getInputStream()));
       byte[] bytes=data.get(in.readLine().split(" ")[1].split("[?]")[0]);
       while(!in.readLine().isEmpty()){}
       OutputStream out=c.getOutputStream();
       out.write(("HTTP/1.1 200 OK\r\nContent-Length: "+bytes.length+"\r\nConnection: close\r\n\r\n").getBytes());
       out.write(bytes);
      }
      return null;
     });
    }
    return null;
   });
   t.url=base+"/manifest.m3u8";t.audioUrl=base+"/audio?clen="+a.length;t.pageUrl=PlayerQualityTest.PAGE;
   File[] files=YouTubeTransfer.fetch(t,manifest);
   check(Arrays.equals(v,java.nio.file.Files.readAllBytes(files[0].toPath())),"HLS bytes");
   t.url=url;t.audioUrl=audio;
   t.mode="pair";
   check(t.accepts(url),"pair must accept YouTube HLS .m3u8");
   check(!t.accepts("https://example.org/test.m3u8"),"pair must reject off-provider .m3u8");
   t.mode="file";
   check(!t.accepts(url),"file mode must still reject .m3u8");
   t.mode="pair";
   TrackPair.mux(t,files[0],files[1]);
   VideoCheck.verify(t.part,6000,true);
   b.putString("result","PASS native HLS VP9 fMP4 + direct Opus, three fragments, verified WebM, 3 unsafe playlists rejected");
   s.finish(-1,b);
  }catch(Throwable e){b.putString("result",android.util.Log.getStackTraceString(e));s.finish(0,b);}
  finally{pool.shutdownNow();TrackPair.clear(t);t.part.delete();}
 }
}