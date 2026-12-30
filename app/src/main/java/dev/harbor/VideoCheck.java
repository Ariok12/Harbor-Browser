package dev.harbor;

import android.media.MediaExtractor;
import android.media.MediaFormat;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Locale;
import static dev.harbor.Playlist.Problem;

/** Checks readable encoded samples before publication, without decoding the video. */
final class VideoCheck {
 private VideoCheck(){}

 private static final class Span {
  long firstUs,lastUs;
  long millis(){return (lastUs-firstUs)/1000;}
 }
 private static String seconds(long ms){
  return String.format(Locale.ROOT,"%.2f s",ms/1000d);
 }
 private static void requireLength(long actual,long expected)throws Problem{
  // The final sample's start time can be one frame short of the container duration.
  long tolerance=Math.min(1500,Math.max(250,expected/100));
  if(expected>0&&actual<expected-tolerance)
   throw new Problem("Incomplete video · "+seconds(actual)+" of "+seconds(expected));
 }
 static long verify(File file,long expectedMs)throws IOException{
  return verify(file,expectedMs,false);
 }
 static long verify(File file,long expectedMs,boolean requireAudio)throws IOException{
  if(!file.isFile()||file.length()==0)throw new Problem("Empty video file");
  MediaExtractor ex=new MediaExtractor();
  try{
   ex.setDataSource(file.getAbsolutePath());
   if(ex.getDrmInitData()!=null)throw new Problem("Protected video");
   int video=-1,audio=-1;
   for(int i=0;i<ex.getTrackCount();i++){
    String mime=ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
    if(mime==null)continue;
    if(video<0&&mime.startsWith("video/"))video=i;
    if(audio<0&&mime.startsWith("audio/"))audio=i;
   }
   if(video<0)throw new Problem(audio<0?"No playable video":"Audio only · no video track");
   if(requireAudio&&audio<0)throw new Problem("Missing audio track");
   Span picture=measure(ex,video,expectedMs);
   long observed=picture.millis();
   requireLength(observed,expectedMs);
   if(observed<=0)throw new Problem("Video has no readable duration");
   if(audio>=0){
    Span sound=measure(ex,audio,observed);
    if(sound.millis()<=0||Math.abs(sound.firstUs-picture.firstUs)>1000000L||
       Math.abs(sound.lastUs-picture.lastUs)>1000000L)
     throw new Problem("Audio and video differ · "+seconds(sound.millis())+" vs "+seconds(observed));
   }
   return observed;
  }catch(Problem e){throw e;}
  catch(IOException|RuntimeException e){throw new Problem("Unsupported or incomplete video file");}
  finally{ex.release();}
 }

 private static Span measure(MediaExtractor ex,int track,long expectedMs)throws IOException{
  MediaFormat format=ex.getTrackFormat(track);
  long declared=format.containsKey(MediaFormat.KEY_DURATION)?format.getLong(MediaFormat.KEY_DURATION)/1000:0;
  ex.selectTrack(track);
  try{
   ex.seekTo(0,MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
   if(ex.getSampleTrackIndex()!=track)throw new Problem("Missing media samples");
   Span span=new Span();
   span.firstUs=span.lastUs=ex.getSampleTime();
   ByteBuffer buffer=read(ex,null);
   // The index is only a hint. Walk to actual EOF, including reordered video frames.
   long hint=declared>0?declared:expectedMs;
   if(hint>3000&&hint<Long.MAX_VALUE/1000){
    ex.seekTo((hint-2500)*1000L,MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
    if(ex.getSampleTrackIndex()!=track)ex.seekTo(0,MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
   }
   long previous=-1;
   while(ex.getSampleTrackIndex()==track){
    buffer=read(ex,buffer);
    long pts=ex.getSampleTime();
    if(format.getString(MediaFormat.KEY_MIME).startsWith("audio/")&&previous>=0&&pts-previous>1000000L)
     throw new Problem("Gap in audio track");
    previous=pts;
    span.lastUs=Math.max(span.lastUs,pts);
    if(!ex.advance())break;
   }
   if(declared>0)requireLength(span.millis(),declared);
   return span;
  }finally{ex.unselectTrack(track);}
 }
 private static ByteBuffer read(MediaExtractor ex,ByteBuffer buffer)throws IOException{
  if((ex.getSampleFlags()&MediaExtractor.SAMPLE_FLAG_ENCRYPTED)!=0)throw new Problem("Protected video");
  long size=ex.getSampleSize();
  if(size<=0||size>32L*1024*1024)throw new Problem("Invalid media sample size");
  if(buffer==null||buffer.capacity()<size)buffer=ByteBuffer.allocateDirect((int)Math.max(65536,size));
  buffer.clear();
  if(ex.readSampleData(buffer,0)!=size)throw new Problem("Incomplete media sample");
  return buffer;
 }
}
