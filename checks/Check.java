package dev.harbor;
import java.io.*;
import java.nio.file.*;
public class Check {
 static void check(boolean b){if(!b)throw new AssertionError();}
 public static void main(String[] args)throws Exception{
  String data=Files.readString(Path.of(args[0]));
  Feed.active=Feed.parse(new ByteArrayInputStream(data.getBytes("UTF-8")));
  String sample=Feed.active.iterator().next();
  check(Rules.block("child."+sample));
  check(Rules.block("A.DoubleClick.NET."));
  check(!Rules.block("notdoubleclick.net.invalid"));
  check(Rules.type("https://site/video.MP4?x=2").equals("Video"));
  check(Rules.type("https://site/x.M3U8?token=test").equals("HLS"));
  check(Rules.type("https://site/x.mpd").equals("Stream"));
  check(Rules.type("https://site/x.ts").equals("Stream"));
  check(Rules.type("https://site/x?x=.mp3").isEmpty());
  for(String row:new String[]{"HLS m3u8","Video mp4 m4v mov webm mkv ogv","Stream m3u mpd ism m4s ts","Audio mp3 weba wav aac ogg oga m4a opus flac"}){
   String[] parts=row.split(" ");
   for(int i=1;i<parts.length;i++){
    String url="https://site.invalid/file."+parts[i].toUpperCase(java.util.Locale.ROOT);
    for(String suffix:new String[]{"","?q=.mp4#end","#x=.ts?x=.mp3"})check(Rules.type(url+suffix).equals(parts[0]));
   }
  }
  for(String path:new String[]{"","abc",".ts/part","video.mp4x","abc#m.MP4","a.ts.zip","?demo.MP4"})check(Rules.type(path).isEmpty());
  check(Rules.type(null).isEmpty());
  check(Rules.type("").isEmpty());
  check(Rules.type("blob:https://example.org/clip.mp4").isEmpty());
  check(Rules.type("data:text/plain,hello.mp4").isEmpty());
  check(Rules.type("https://example.mov").isEmpty());
  check(Rules.type("https://example.mov?a=1").isEmpty());
  check(Rules.type("https://example.mov/clip.mov").equals("Video"));
  check(Rules.type("clip.mp4").equals("Video"));
  check(Rules.type("https://cdn.example.org/a.M3U8?sig=abc#top").equals("HLS"));
  try(InputStream in=Files.newInputStream(Path.of(args[1]))){Feed.pro=Feed.parse(in);}
  String extra=Feed.pro.stream().filter(h->!Rules.block(h)).findFirst().orElseThrow();
  check(Rules.block("sub."+extra,true)&&!Rules.block("sub."+extra,false));
  check(Rules.intrusive("/assets/prebid.js")&&!Rules.intrusive("/downloads/index.html"));
  check(Rules.videoAd("youtube.com","/api/stats/ads",""));
  check(Rules.videoAd("www.youtube.com","/youtubei/v1/player/ad_break",""));
  check(Rules.videoAd("youtube.com","/watch","v=abc&adformat=2"));
  check(!Rules.videoAd("rr1.googlevideo.com","/videoplayback","oad=1"));
  check(!Rules.videoAd("rr1.googlevideo.com","/videoplayback","itag=22&ctier=L"));
  check(Rules.jsonAd("/youtubei/v1/player/ad_break"));
  check(!Rules.jsonAd("/youtubei/v1/player"));
  check(!Rules.videoAd("youtube.com","/watch","v=abc"));
  check(!Rules.videoAd("rr1.googlevideo.com","/videoplayback","itag=22&mime=video/mp4&download=1"));
  Links links=new Links("https://site.test/a.mp4#x https://SITE.test:443/a.mp4 https://site.test/file.txt http://site.test/no https://user@site.test/a https://site.test/x.m3u8 https://site.test/queued", java.util.List.of("https://site.test/queued"));
  check(links.urls.size()==2&&links.invalid==3&&links.duplicate==2);
  check(Links.category("a.mp4")==1&&Links.category("TEST.PDF")==3&&Links.category("a.zip")==4);
  StringBuilder batch=new StringBuilder();
  for(int i=0;i<52;i++)batch.append("https://site.test/"+i+" ");
  check(new Links(batch.toString(),java.util.List.of()).overflow==2);
  System.out.println("Strict supplemental list: "+Feed.pro.size()+" domains. Batch validation, deduplication, limit and file categories passed.");
  for(String bad:new String[]{"<html>",data.substring(0,data.length()/2),data+"\n||invalid^"}){
   try{Feed.active=Feed.parse(new ByteArrayInputStream(bad.getBytes("UTF-8")));throw new AssertionError();}
   catch(IOException expected){check(Rules.block(sample));}
  }
  System.out.println("Passed: "+Feed.active.size()+" rules, suffix matching, media classification and invalid update rejection");
 }
}
