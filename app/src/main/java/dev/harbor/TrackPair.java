package dev.harbor;

import android.media.*;
import android.util.AtomicFile;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.Properties;
import static dev.harbor.Playlist.Problem;

/** One queue item, two private resumable HTTP files, one published MP4. */
final class TrackPair {
 private static File index(Transfer parent,String kind){
  return new File(parent.part.getPath()+"."+kind);
 }
 static void clear(Transfer t){
  StreamSave.deleteDir(YouTubeTransfer.dir(t));
  for(String kind:new String[]{"picture","sound"}){
   File record=index(t,kind);
   new AtomicFile(record).delete();
   new File(record.getPath()+".part").delete();
  }
 }
 private static void check(Transfer t)throws InterruptedIOException{
  if(t.pause||t.cancel)throw new InterruptedIOException();
 }
 private static File download(Transfer t,String url,String kind)throws IOException{
  if(!Transfer.safePage(url))throw new Problem("Missing track · select the quality again");
  String trackAgent="sound".equals(kind)&&t.audioAgent!=null?t.audioAgent:t.agent;
  Transfer sub=new Transfer(t.app,url,kind,trackAgent,index(t,kind));
  sub.internal=true;sub.playback=t.playback;sub.threads=t.threads;
  if(sub.record.getBaseFile().isFile()){
   Properties p=new Properties();
   try(InputStream in=sub.record.openRead()){
    p.load(in);
    if(url.equals(p.getProperty("url"))){
     sub.loadProgress(p);
     if("true".equals(p.getProperty("ready"))&&sub.total>0&&sub.part.length()==sub.total){t.done+=sub.total;return sub.part;}
    }
   }catch(IllegalArgumentException e){throw new Problem("Damaged track record · select video again");}
  }
  synchronized(t){check(t);t.child=sub;}
  try{
   sub.run();check(t);
   if(!"Ready".equals(sub.state)||sub.part.length()==0)
    throw new Problem(kind+" track · "+sub.state);
   return sub.part;
  }finally{
   synchronized(t){t.done+=sub.done;t.child=null;}
  }
 }
 private static int select(MediaExtractor ex,File file,String mime)throws IOException{
  ex.setDataSource(file.getPath());
  if(ex.getDrmInitData()!=null)throw new Problem("Protected track");
  for(int i=0;i<ex.getTrackCount();i++){
   if(mime.equals(ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME))){
    ex.selectTrack(i);
    if(ex.getSampleTrackIndex()!=i)throw new Problem("Missing track data");
    return i;
   }
  }
  throw new Problem("Unsupported video or audio codec");
 }
 static void save(Transfer t)throws IOException{
  t.done=0;t.total=-1;
  File picture,sound;
  if(YouTubeTransfer.supports(t)&&!index(t,"picture").exists()){
   File[] tracks=YouTubeTransfer.fetch(t);
   picture=tracks[0];sound=tracks[1];
  }else{
  t.state="Downloading video · 1 of 2";
  picture=download(t,t.url,"picture");
  t.state="Downloading audio · 2 of 2";
  sound=download(t,t.audioUrl,"sound");
  }
  mux(t,picture,sound);
 }
 static void mux(Transfer t,File picture,File sound)throws IOException{
  boolean web=YouTubeSources.webm(t.audioUrl,true);
  check(t);t.state="Combining audio and video";
  MediaExtractor v=new MediaExtractor(),a=new MediaExtractor();
  MediaMuxer out=null;
  try{
   int vi=select(v,picture,web?"video/x-vnd.on2.vp9":"video/avc"),ai=select(a,sound,web?"audio/opus":"audio/mp4a-latm");
   out=new MediaMuxer(t.part.getPath(),web?MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM:MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
   int vo=out.addTrack(v.getTrackFormat(vi)),ao=out.addTrack(a.getTrackFormat(ai));
   long firstVideo=v.getSampleTime(),firstAudio=a.getSampleTime();
   if(firstVideo<0||firstAudio<0)throw new Problem("Missing track timestamps");
   if(Math.abs(firstVideo-firstAudio)>1000000L)throw new Problem("Audio and video start times differ");
   long start=Math.min(firstVideo,firstAudio);
   out.start();
   ByteBuffer data=ByteBuffer.allocateDirect(256*1024);
   MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
   while(v.getSampleTrackIndex()>=0||a.getSampleTrackIndex()>=0){
    check(t);
    boolean video=a.getSampleTrackIndex()<0||(v.getSampleTrackIndex()>=0&&v.getSampleTime()<=a.getSampleTime());
    MediaExtractor ex=video?v:a;
    long size=ex.getSampleSize();int flags=ex.getSampleFlags();
    if((flags&MediaExtractor.SAMPLE_FLAG_ENCRYPTED)!=0)throw new Problem("Protected track");
    if(size<1||size>32L*1024*1024)throw new Problem("Invalid track data");
    if(size>data.capacity())data=ByteBuffer.allocateDirect((int)size);
    data.clear();
    if(ex.readSampleData(data,0)!=size)throw new Problem("Incomplete track");
    info.set(0,(int)size,Math.max(0,ex.getSampleTime()-start),
      (flags&MediaExtractor.SAMPLE_FLAG_SYNC)!=0?MediaCodec.BUFFER_FLAG_KEY_FRAME:0);
    out.writeSampleData(video?vo:ao,data,info);ex.advance();
   }
   out.stop();t.done=t.total=t.part.length();
  }catch(RuntimeException e){throw new Problem("Device could not combine tracks");}
  finally{
   v.release();a.release();
   if(out!=null)try{out.release();}catch(Exception ignored){}
  }
 }
}
