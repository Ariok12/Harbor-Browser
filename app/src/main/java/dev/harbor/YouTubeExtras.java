package dev.harbor;

import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;
import org.json.*;
import static dev.harbor.Playlist.Problem;

/** Metadata supplied by the current public lookup. Never manufacture a subtitle URL. */
final class YouTubeExtras {
 private static final long MAX_BYTES=1L<<50;
 final Map<String,Long> lengths=new HashMap<>();
 final Map<String,String> captions=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
 private static final Pattern LANGUAGE=Pattern.compile("[A-Za-z]{2,8}(?:-[A-Za-z0-9]{1,8}){0,4}");
 private static final Pattern CUE=Pattern.compile("(?m)^(?:\\d{2,}:)?\\d\\d:\\d\\d[.]\\d{3}[ \\t]+-->[ \\t]+(?:\\d{2,}:)?\\d\\d:\\d\\d[.]\\d{3}");

 static boolean caption(String url,String id){
  try{
   if(!Transfer.safePage(url)||id==null||!id.matches("[A-Za-z0-9_-]{11}"))return false;
   URI parsed=URI.create(url);
   if(!"www.youtube.com".equals(parsed.getHost())||!"/api/timedtext".equals(parsed.getRawPath())
      ||parsed.getRawFragment()!=null||(parsed.getPort()!=-1&&parsed.getPort()!=443))return false;
   Uri u=Uri.parse(url);
   return u.getQueryParameters("v").equals(Collections.singletonList(id))
    &&u.getQueryParameters("fmt").equals(Collections.singletonList("vtt"))
    &&u.getQueryParameters("lang").size()==1&&LANGUAGE.matcher(u.getQueryParameter("lang")).matches()
    &&u.getQueryParameter("tlang")==null&&u.getQueryParameter("kind")==null;
  }catch(RuntimeException invalid){return false;}
 }
 void subtitles(JSONObject data,String id){
  if(data==null)return;
  Iterator<String> languages=data.keys();
  while(languages.hasNext()&&captions.size()<100){
   String lang=languages.next();
   if(!LANGUAGE.matcher(lang).matches())continue;
   JSONArray versions=data.optJSONArray(lang);
   if(versions==null)continue;
   for(int i=0;i<Math.min(32,versions.length());i++){
    JSONObject row=versions.optJSONObject(i);
    if(row==null||!"vtt".equals(row.optString("ext"))||row.optBoolean("has_drm"))continue;
    String url=row.optString("url");
    if(caption(url,id)&&lang.equalsIgnoreCase(Uri.parse(url).getQueryParameter("lang"))){
     captions.put(lang,url);break;
    }
   }
  }
 }
 void record(String url,JSONObject format,long durationMs){
  if(url.isEmpty()||url.length()>8192||lengths.size()>=1024)return;
  long bytes=format.optLong("filesize");
  if(bytes<=0)bytes=YouTubeTransfer.size(url);
  if(bytes<=0)bytes=format.optLong("filesize_approx");
  if(bytes<=0&&durationMs>0){
   double kbps=format.optDouble("tbr",0);
   if(kbps<=0&&"none".equals(format.optString("vcodec")))kbps=format.optDouble("abr",0);
   if(kbps<=0&&"none".equals(format.optString("acodec")))kbps=format.optDouble("vbr",0);
   if(Double.isFinite(kbps)&&kbps>0)bytes=Math.round(kbps*durationMs/8d);
  }
  if(bytes>0&&bytes<=MAX_BYTES)lengths.putIfAbsent(url,bytes);
 }
 private long size(String url){
  Long stored=lengths.get(url);
  long bytes=stored!=null?stored:YouTubeTransfer.size(url);
  return bytes>0&&bytes<=MAX_BYTES?bytes:0;
 }
 long estimate(String url,String audio){
  long video=size(url);
  if(video==0||audio==null)return video;
  long sound=size(audio);
  return sound==0?0:video+sound;
 }
 static void verify(Transfer t)throws IOException{
  if("ytCaption".equals(t.mode)){
   if(!caption(t.url,YouTubeSources.videoId(t.pageUrl))||t.part.length()>16*1024*1024)
    throw new Problem("Unsupported subtitle file");
   try(InputStream in=new FileInputStream(t.part)){
    byte[] buf=new byte[32768];
    int n=0,read;
    while(n<buf.length&&(read=in.read(buf,n,buf.length-n))>0)n+=read;
    String text=new String(buf,0,n,StandardCharsets.UTF_8).replaceFirst("^\uFEFF","");
    if(!text.startsWith("WEBVTT")||!CUE.matcher(text).find())throw new Problem("No usable WebVTT captions");
   }
   return;
  }
  if(!"ytAudio".equals(t.mode))return;
  long size=YouTubeTransfer.size(t.url);
  if(size>0&&t.part.length()!=size)throw new Problem("Incomplete audio track");
  MediaExtractor ex=new MediaExtractor();
  try{
   ex.setDataSource(t.part.getAbsolutePath());
   if(ex.getDrmInitData()!=null||ex.getTrackCount()!=1)throw new Problem("Expected a single unprotected audio track");
   String mime=ex.getTrackFormat(0).getString(MediaFormat.KEY_MIME);
   if(!(YouTubeSources.webm(t.url,true)?"audio/opus":"audio/mp4a-latm").equals(mime))
    throw new Problem("Unsupported audio format");
   ex.selectTrack(0);
   long first=ex.getSampleTime(),last=first;
   while(ex.getSampleTrackIndex()==0){
    if(t.pause||t.cancel)throw new InterruptedIOException();
    if((ex.getSampleFlags()&MediaExtractor.SAMPLE_FLAG_ENCRYPTED)!=0||ex.getSampleSize()<=0)
     throw new Problem("Protected or invalid audio");
    last=ex.getSampleTime();ex.advance();
   }
   long ms=(last-first)/1000;
   if(first<0||ms<=0||ms+Math.min(1500,Math.max(250,t.expectedMs/100))<t.expectedMs)
    throw new Problem("Incomplete audio track");
   t.measuredMs=ms;
  }catch(RuntimeException bad){throw new Problem("Invalid audio track");}
  finally{ex.release();}
 }
}