package dev.harbor;

import android.media.*;
import java.io.*;
import java.net.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import static dev.harbor.Playlist.Problem;

/** Finite clear or standard HLS AES-128 (no DRM) TS or fragmented MP4 presentations. Never passes WebView credentials. */
final class StreamSave {
 static final int PARALLEL_SEGMENTS=6;
 static final int MAX_KEYS=64;
 static final int IO_BUFFER=262144;
 static final int TS_PROBE_BYTES=4096;
 enum Kind { PLAYLIST, KEY, TS, INIT, FRAGMENT }
 static class Missing extends Problem {
  Missing(String description){super(description);}
 }
 static int findTsOffset(byte[] buf,int len){
  if(len>=188&&buf[0]==0x47&&(len<376||buf[188]==0x47))return 0;
  int limit=Math.min(len-1,TS_PROBE_BYTES);
  for(int off=0;off<=limit;off++){
   if(off+376<len){
    if(buf[off]==0x47&&buf[off+188]==0x47&&buf[off+376]==0x47)return off;
   }else if(len>=188&&len<=376&&off+188<len){
    if(buf[off]==0x47&&buf[off+188]==0x47)return off;
   }
  }
  return -1;
 }
 static String classifyNonTs(byte[] buf,int len){
  int i=0;
  if(len>=3&&(buf[0]&0xff)==0xef&&(buf[1]&0xff)==0xbb&&(buf[2]&0xff)==0xbf)i=3;
  while(i<len){
   byte c=buf[i];
   if(c==' '||c=='\t'||c=='\r'||c=='\n')i++;
   else break;
  }
  if(i<len){
   byte first=buf[i];
   if(first=='<')return "Segment returned HTML instead of video";
   if(first=='{'||first=='[')return "Segment returned JSON instead of video";
  }
  if(len>=8){
   int b4=buf[4]&0xff,b5=buf[5]&0xff,b6=buf[6]&0xff,b7=buf[7]&0xff;
   if((b4=='f'&&b5=='t'&&b6=='y'&&b7=='p')||
      (b4=='m'&&b5=='o'&&b6=='o'&&b7=='f')||
      (b4=='s'&&b5=='t'&&b6=='y'&&b7=='p'))
    return "Segment is MP4 without init file";
  }
  return "Unsupported or encrypted segment format";
 }
 final Transfer job;
 int manifestRequests;
 String stage="Playlist";
 final File ts;
 final AtomicLong totalBytes=new AtomicLong();
 final ConcurrentHashMap<String,CompletableFuture<byte[]>> keys=new ConcurrentHashMap<>();
 MessageDigest identity;
 StreamSave(Transfer t){job=t;ts=new File(t.part.getPath()+".ts");}
 final class PlainSink {
  final OutputStream out;
  final Kind kind;
  final boolean counted;
  boolean tsAligned;
  byte[] head;
  int headLen;
  long tsWritten;
  long accounted;
  long plainCount;
  PlainSink(OutputStream out,Kind kind){
   this.out=out;
   this.kind=kind;
   this.counted=kind!=Kind.PLAYLIST&&kind!=Kind.KEY;
   this.tsAligned=kind!=Kind.TS;
  }
  void write(byte[] b,int off,int len)throws IOException{
   if(len<=0)return;
   plainCount+=len;
   byte[] outBuf=b;
   int outOff=off,outLen=len;
   if(!tsAligned){
    if(headLen==0&&len>=376&&b[off]==0x47&&b[off+188]==0x47){
     tsAligned=true;
    }else if(headLen==0&&len>=TS_PROBE_BYTES){
     byte[] probe=off==0?b:Arrays.copyOfRange(b,off,off+len);
     int skip=findTsOffset(probe,len);
     if(skip<0)throw new Problem(classifyNonTs(probe,len));
     tsAligned=true;
     outOff=off+skip;outLen=len-skip;
    }else{
     if(head==null||head.length<headLen+len){
      int next=Math.max(TS_PROBE_BYTES+IO_BUFFER,headLen+len);
      byte[] grown=new byte[next];
      if(head!=null&&headLen>0)System.arraycopy(head,0,grown,0,headLen);
      head=grown;
     }
     int copy=Math.min(len,Math.max(0,TS_PROBE_BYTES-headLen));
     if(copy>0){System.arraycopy(b,off,head,headLen,copy);headLen+=copy;}
     if(headLen<TS_PROBE_BYTES)return;
     int rem=len-copy;
     if(rem>0){System.arraycopy(b,off+copy,head,headLen,rem);headLen+=rem;}
     int skip=findTsOffset(head,headLen);
     if(skip<0)throw new Problem(classifyNonTs(head,headLen));
     tsAligned=true;
     outBuf=head;outOff=skip;outLen=headLen-skip;head=null;headLen=0;
    }
   }
   emit(outBuf,outOff,outLen);
  }
  void finish()throws IOException{
   if(!tsAligned&&headLen>0){
    int skip=findTsOffset(head,headLen);
    if(skip<0)throw new Problem(classifyNonTs(head,headLen));
    int len=headLen-skip;
    byte[] buf=head;
    head=null;headLen=0;
    tsAligned=true;
    emit(buf,skip,len);
   }
  }
  private void emit(byte[] buf,int off,int len)throws IOException{
   if(kind==Kind.TS)for(int i=(int)((188-tsWritten%188)%188);i<len;i+=188){
    if(buf[off+i]!=0x47)throw new Problem("Unsupported or encrypted segment format");
   }
   out.write(buf,off,len);
   if(kind==Kind.TS)tsWritten+=len;
   if(counted){
    accounted+=len;
    long now=totalBytes.addAndGet(len);
    if(kind!=Kind.INIT)job.done=now;
   }
  }
  void rollback(){
   if(counted&&accounted>0){
    final long drop=accounted;
    accounted=0;
    job.done=totalBytes.updateAndGet(v->Math.max(0,v-drop));
   }
  }
 }
 static byte[] segmentIv(Playlist.Key key)throws Problem{
  if(key.iv!=null){
   if(key.iv.length!=16)throw new Problem("Invalid encryption IV");
   return key.iv.clone();
  }
  byte[] iv=new byte[16];
  long seq=key.sequence;
  for(int i=15;i>=8;i--){
   iv[i]=(byte)(seq&0xff);
   seq>>>=8;
  }
  return iv;
 }
 byte[] fetchKey(String uri,AtomicBoolean abort)throws IOException{
  check();
  if(abort!=null&&abort.get())throw new InterruptedIOException();
  if(uri==null||uri.isEmpty())throw new Problem("Invalid encryption key");
  final String resolved=Playlist.resolve(uri,uri);
  CompletableFuture<byte[]> existing;
  boolean owner=false;
  synchronized(keys){
   existing=keys.get(resolved);
   if(existing==null){
    if(keys.size()>=MAX_KEYS)throw new Problem("Too many encryption keys");
    existing=new CompletableFuture<>();
    keys.put(resolved,existing);
    owner=true;
   }
  }
  if(owner){
   try{
    ByteArrayOutputStream raw=new ByteArrayOutputStream(16);
    fetch(resolved,raw,Kind.KEY,"Encryption key",abort,null,null);
    byte[] bytes=raw.toByteArray();
    if(bytes.length!=16)throw new Problem("Invalid encryption key size");
    existing.complete(bytes);
    return bytes.clone();
   }catch(Throwable err){
    synchronized(keys){keys.remove(resolved,existing);}
    existing.completeExceptionally(err);
    if(err instanceof IOException)throw (IOException)err;
    if(err instanceof RuntimeException)throw (RuntimeException)err;
    if(err instanceof Error)throw (Error)err;
    throw new IOException(err);
   }
  }
  while(true){
   check();
   if(abort!=null&&abort.get())throw new InterruptedIOException();
   try{
    byte[] bytes=existing.get(200,TimeUnit.MILLISECONDS);
    return bytes.clone();
   }catch(TimeoutException waiting){
    // Re-check pause/cancel/abort while the in-flight key request completes.
   }catch(InterruptedException ie){
    Thread.currentThread().interrupt();
    throw new InterruptedIOException();
   }catch(ExecutionException ee){
    Throwable cause=ee.getCause();
    if(cause instanceof InterruptedIOException)throw (InterruptedIOException)cause;
    if(cause instanceof IOException)throw (IOException)cause;
    if(cause instanceof RuntimeException)throw (RuntimeException)cause;
    if(cause instanceof Error)throw (Error)cause;
    throw new IOException(cause);
   }
  }
 }
 void check()throws InterruptedIOException{
  if(job.pause||job.cancel)throw new InterruptedIOException();
 }
 String fetch(String url,OutputStream out,Kind kind)throws IOException{
  return fetch(url,out,kind,stage,null,null,null);
 }
 String fetch(String url,OutputStream out,Kind kind,String label,AtomicBoolean abort,File targetFile,Cipher cipher)throws IOException{
  boolean manifest=kind==Kind.PLAYLIST;
  boolean isKey=kind==Kind.KEY;
  long start=targetFile!=null?0:totalBytes.get();
  url=Playlist.resolve(url,url);
  boolean retried=false;
  for(int hop=0;hop<=5;hop++){
   check();
   if(abort!=null&&abort.get())throw new InterruptedIOException();
   URL target=new URL(url);
   HttpURLConnection h=Doh.open(target);
   boolean clean=false;
   try{
    h.setConnectTimeout(12000);h.setReadTimeout(20000);h.setInstanceFollowRedirects(false);
    h.setRequestProperty("User-Agent",job.agent);
    h.setRequestProperty("Accept-Encoding","identity");
    if(job.playback!=null)job.playback.apply(h,url);
    h.setUseCaches(false);
    int status=h.getResponseCode();
    if(status>=300&&status<400&&h.getHeaderField("Location")!=null){
     url=Playlist.resolve(url,h.getHeaderField("Location"));continue;
    }
    if(isKey){
     if(status==401||status==403)throw new Problem("Encryption key denied · HTTP "+status);
     if(status==404||status==410)throw new Problem("Encryption key unavailable · HTTP "+status);
     if(status!=200)throw new Problem("Encryption key · HTTP "+status);
    }
    if(status==404||status==410){
     if(!retried&&job.playback!=null){
      String actual=job.playback.exact(url);
      if(!url.equals(actual)){url=actual;retried=true;continue;}
     }
     throw new Missing(label+" · HTTP "+status+" · Open ⋮ → Refresh download link");
    }
    if(status!=200)throw new Problem(label+" · HTTP "+status);
    String enc=h.getContentEncoding();
    if(enc!=null&&!enc.equalsIgnoreCase("identity"))throw new Problem(label+" · Unsupported encoding");
    long length=h.getContentLengthLong(),count=0;
    PlainSink sink=new PlainSink(out,kind);
    try(InputStream in=h.getInputStream()){
     byte[] b=new byte[isKey?32:IO_BUFFER];int n;
     while((n=in.read(b))!=-1){
      check();
      if(abort!=null&&abort.get())throw new InterruptedIOException();
      count+=n;
      if(isKey&&count>16)throw new Problem("Invalid encryption key size");
      if(manifest&&count>2097152)throw new Problem("Playlist too large");
      if(kind==Kind.INIT&&count>16777216)throw new Problem("Initialization file too large");
      if(cipher!=null){
       byte[] plain=cipher.update(b,0,n);
       if(plain!=null&&plain.length>0)sink.write(plain,0,plain.length);
      }else{
       sink.write(b,0,n);
      }
     }
     if(isKey){
      if(count!=16||(length>=0&&length!=count))throw new Problem("Invalid encryption key size");
      clean=true;
      return url;
     }
     if(count==0||(length>=0&&length!=count)){
      sink.rollback();
      throw new Problem("Incomplete segment or playlist");
     }
     if(cipher!=null){
      if(count<=0||count%16!=0){
       sink.rollback();
       throw new Problem("Segment decryption failed");
      }
      byte[] tail;
      try{tail=cipher.doFinal();}
      catch(GeneralSecurityException bad){
       sink.rollback();
       throw new Problem("Segment decryption failed");
      }
      if(tail!=null&&tail.length>0)sink.write(tail,0,tail.length);
      if(sink.plainCount==0){
       sink.rollback();
       throw new Problem("Segment decryption failed");
      }
     }
     sink.finish();
    }catch(IOException ioe){
     sink.rollback();
     throw ioe;
    }
    if(kind==Kind.TS&&(sink.tsWritten==0||sink.tsWritten%188!=0)){
     sink.rollback();
     throw new Problem("Incomplete segment or playlist");
    }
    if(kind==Kind.INIT||kind==Kind.FRAGMENT){
     try{
      out.flush();
      validateBoxes(targetFile!=null?targetFile:ts,start,start+sink.plainCount,kind);
     }
     catch(IOException bad){
      sink.rollback();
      throw bad;
     }
    }
    clean=true;
    return url;
   }finally{
    if(!clean)h.disconnect();
   }
  }
  throw new Problem("Too many stream redirects");
 }
 // Check each response boundary independently so a truncated box cannot consume the next segment.
 void validateBoxes(File source,long pos,long end,Kind kind)throws IOException{
  boolean movie=false,fragment=false,data=false;
  int boxes=0;
  try(RandomAccessFile in=new RandomAccessFile(source,"r")){
   while(pos<end){
    check();
    if(end-pos<8||++boxes>65536)throw new Problem("Invalid MP4 structure");
    in.seek(pos);
    long size=in.readInt()&0xffffffffL;
    int type=in.readInt();
    int header=8;
    if(size==1){
     if(end-pos<16)throw new Problem("Truncated MP4 header");
     size=in.readLong();header=16;
    }
    if(size<header||size>end-pos)throw new Problem("Invalid MP4 box length");
    if(type==0x70737368)throw new Problem("Protected track"); // pssh
    if(type==0x6d6f6f76)movie=true; // moov
    if(type==0x6d6f6f66)fragment=true; // moof
    if(type==0x6d646174&&size>header)data=true; // mdat
    pos+=size;
   }
  }
  if(kind==Kind.INIT?(!movie||fragment||data):(movie||!fragment||!data))
   throw new Problem("Invalid MP4 initialization or fragment");
 }
 Playlist read(String u,int depth)throws IOException{
  if(depth>2||++manifestRequests>10)throw new Problem("Playlist limit reached");
  stage=depth==0?"Playlist":"Quality playlist";
  ByteArrayOutputStream data=new ByteArrayOutputStream();
  String base=fetch(u,data,Kind.PLAYLIST);
  Playlist p=Playlist.parse(base,new String(data.toByteArray(),StandardCharsets.UTF_8));
  if(p.variant==null){identity=SegmentCache.identity(base,data.toByteArray());return p;}
  Missing last=null;
  for(String link:p.renditions){
   try{return read(link,depth+1);}
   catch(Missing e){last=e;if(manifestRequests>=10)break;}
  }
  if(last!=null)throw last;
  throw new Problem("No compatible quality found");
 }
 void downloadSegment(SegmentCache cache,int index,String link,Playlist.Key key,Kind kind,String label,AtomicBoolean abort)throws IOException{
  Cipher cipher=null;
  if(key!=null){
   byte[] keyBytes=fetchKey(key.uri,abort);
   byte[] iv=segmentIv(key);
   try{
    cipher=Cipher.getInstance("AES/CBC/PKCS5Padding");
    cipher.init(Cipher.DECRYPT_MODE,new SecretKeySpec(keyBytes,"AES"),new IvParameterSpec(iv));
   }catch(GeneralSecurityException bad){
    throw new Problem("Segment decryption failed");
   }
  }
  File temp=cache.temp(index);
  MessageDigest digest=SegmentCache.digest();
  try{
   try(FileOutputStream raw=new FileOutputStream(temp);
       DigestOutputStream out=new DigestOutputStream(raw,digest)){
    fetch(link,out,kind,label,abort,temp,cipher);
    raw.getFD().sync();
   }
   cache.commit(index,temp,digest);
  }finally{temp.delete();}
 }
 void save()throws IOException{
  job.total=-1;totalBytes.set(0);job.state="Reading video";
  SegmentCache activeCache=null;
  try{
   Playlist p;
   if(job.mode.equals("ts")){
    p=new Playlist();p.segments.add(job.url);
   }else p=read(job.url,0);
   int count=p.segments.size();
   Kind segKind=p.init==null?Kind.TS:Kind.FRAGMENT;
   try(FileOutputStream out=new FileOutputStream(ts)){
    if(p.init!=null){
     stage="MP4 initialization";job.state="Reading MP4 initialization";
     fetch(p.init,out,Kind.INIT);
    }
    if(job.mode.equals("ts")){
     check();job.state="Segment 1 of 1";
     stage=job.state;
     fetch(p.segments.get(0),out,segKind);
    }else{
     job.state="Checking saved segments";
     SegmentCache cache=new SegmentCache(job,count,identity,p.init==null?null:ts);
     activeCache=cache;
     job.segmentCount=cache.ready;
     job.done=totalBytes.addAndGet(cache.bytes);
     int workers=Math.min(RangeProgress.workers(job.threads,PARALLEL_SEGMENTS),count);
     File[] files=cache.files;
     AtomicInteger finished=new AtomicInteger(cache.ready);
     AtomicBoolean abort=new AtomicBoolean();
     AtomicBoolean fallbackSequential=new AtomicBoolean();
     AtomicReference<IOException> failure=new AtomicReference<>();
     ExecutorService pool=Executors.newFixedThreadPool(workers);
     job.state=cache.ready+" of "+count+" segments ("+workers+"×)";
     try{
      List<Future<?>> futures=new ArrayList<>(count);
      for(int i=0;i<count;i++){
       if(files[i]!=null)continue;
       final int idx=i;
       final String link=p.segments.get(idx);
       final Playlist.Key key=p.segmentKeys.get(idx);
       final String label="Segment "+(idx+1)+" of "+count;
       futures.add(pool.submit(()->{
        for(int attempt=0;attempt<3;attempt++){
         if(job.pause||job.cancel||abort.get())return;
         try{
          downloadSegment(cache,idx,link,key,segKind,label,abort);
          int doneCount=finished.incrementAndGet();
          job.state=doneCount+" of "+count+" segments ("+workers+"×)";
          return;
         }catch(Missing fatal){
          failure.compareAndSet(null,fatal);abort.set(true);
          return;
         }catch(IOException err){
          if(job.pause||job.cancel||abort.get())return;
          String msg=err.getMessage()==null?"":err.getMessage();
          if(err instanceof Problem&&msg.startsWith("Encryption key")){
           failure.compareAndSet(null,err);abort.set(true);return;
          }
          // Rate limits, forbidden, or concurrency drops fall back to sequential downloading.
          if(msg.contains("HTTP 429")||msg.contains("HTTP 403")||msg.contains("HTTP 503")){
           fallbackSequential.set(true);abort.set(true);return;
          }
          if(err instanceof Problem&&!msg.startsWith("Incomplete")&&!msg.contains("HTTP 5")){
           failure.compareAndSet(null,err);abort.set(true);return;
          }
          if(attempt==2||job.pause||job.cancel||abort.get()){
           fallbackSequential.set(true);abort.set(true);return;
          }
          try{Thread.sleep(250L*(attempt+1));}catch(InterruptedException ie){return;}
         }
        }
       }));
      }
      for(Future<?> f:futures){
       try{f.get();}
       catch(InterruptedException ie){Thread.currentThread().interrupt();abort.set(true);}
       catch(ExecutionException ee){fallbackSequential.set(true);abort.set(true);}
      }
      pool.shutdownNow();
      check();
      if(failure.get()!=null)throw failure.get();
      if(fallbackSequential.get()){
       for(int i=0;i<count;i++){
        check();
        if(files[i]!=null)continue;
        String link=p.segments.get(i);
        Playlist.Key key=p.segmentKeys.get(i);
        String label="Segment "+(i+1)+" of "+count;
        job.state=label;
        IOException last=null;
        for(int attempt=0;attempt<3;attempt++){
         check();
         try{
          downloadSegment(cache,i,link,key,segKind,label,null);
          last=null;break;
         }catch(Missing fatal){
          throw fatal;
         }catch(IOException err){
          check();last=err;
          String msg=err.getMessage()==null?"":err.getMessage();
          if(err instanceof Problem&&msg.startsWith("Encryption key"))
           throw err;
          if(err instanceof Problem&&!msg.startsWith("Incomplete")&&!msg.contains("HTTP 5")&&!msg.contains("HTTP 429")&&!msg.contains("HTTP 403"))
           throw err;
          if(attempt<2)try{Thread.sleep(400L*(attempt+1));}catch(InterruptedException ie){throw new InterruptedIOException();}
         }
        }
        if(last!=null)throw last;
       }
      }
      byte[] buf=new byte[IO_BUFFER];
      for(int i=0;i<count;i++){
       check();
       File seg=files[i];
       if(seg==null||!seg.isFile()||seg.length()==0)throw new Problem("Missing segment "+(i+1));
       try(FileInputStream in=new FileInputStream(seg)){
        int n;while((n=in.read(buf))!=-1){check();out.write(buf,0,n);}
       }
      }
     }finally{
      pool.shutdownNow();
     }
    }
   }
   check();job.state="Creating MP4";
   remux(p.duration,p.init!=null);
   check();
   job.total=job.done=job.part.length();
  }finally{
   keys.clear();
   ts.delete();
   if(activeCache!=null)activeCache.recordPause(job);
   if(job.total>=0)job.done=job.total;
  }
 }
 static void deleteDir(File dir){
  if(dir==null||!dir.exists())return;
  File[] list=dir.listFiles();
  if(list!=null)for(File f:list)f.delete();
  dir.delete();
 }
 void remux(double duration,boolean fragmented)throws IOException{
  MediaExtractor ex=new MediaExtractor();
  MediaMuxer mux=null;
  try{
   ex.setDataSource(ts.getAbsolutePath());
   if(fragmented&&ex.getDrmInitData()!=null)throw new Problem("Protected track");
   mux=new MediaMuxer(job.part.getAbsolutePath(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
   int n=ex.getTrackCount(),video=-1,audio=-1;
   int[] dest=new int[n];
   for(int i=0;i<n;i++){
    MediaFormat f=ex.getTrackFormat(i);
    String mime=f.getString(MediaFormat.KEY_MIME);
    if("video/avc".equals(mime)&&video<0)video=i;
    else if("audio/mp4a-latm".equals(mime)&&audio<0)audio=i;
    else if(fragmented&&mime!=null&&mime.startsWith("video/"))throw new Problem("Unsupported video track");
    else if(mime!=null&&mime.startsWith("audio/"))throw new Problem("Unsupported audio track");
    else continue;
    dest[i]=mux.addTrack(f);ex.selectTrack(i);
   }
   if(video<0)throw new Problem("No compatible H.264 video");
   mux.start();
   ByteBuffer bytes=ByteBuffer.allocateDirect(8388608);
   MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
   long base=-1,last=0;
   int frames=0,sounds=0;
   int rate=audio>=0?ex.getTrackFormat(audio).getInteger(MediaFormat.KEY_SAMPLE_RATE):0;
   long audioTime=-1,audioOrigin=-1;
   while(ex.getSampleTrackIndex()>=0){
    check();
    int track=ex.getSampleTrackIndex();
    int flags=ex.getSampleFlags();
    if((flags&MediaExtractor.SAMPLE_FLAG_ENCRYPTED)!=0)throw new Problem("Protected track");
    if(ex.getSampleSize()>bytes.capacity())throw new Problem("Video frame too large");
    bytes.clear();int count=ex.readSampleData(bytes,0);
    if(count<0)break;
    long time=ex.getSampleTime();
    if(base<0)base=time;
    long stamp=Math.max(0,time-base);
    if(track==video){
     frames++;last=Math.max(last,stamp);
     info.set(0,count,stamp,(flags&MediaExtractor.SAMPLE_FLAG_SYNC)!=0?MediaCodec.BUFFER_FLAG_KEY_FRAME:0);
     mux.writeSampleData(dest[track],bytes,info);
    }else if(fragmented){
     // MP4 stores raw AAC access units with their own presentation timestamps.
     if(stamp<audioTime)throw new Problem("Discontinuous MP4 audio");
     info.set(0,count,stamp,MediaCodec.BUFFER_FLAG_KEY_FRAME);
     mux.writeSampleData(dest[track],bytes,info);
     audioTime=stamp;sounds++;
    }else{
     // Android TS extraction can deliver several ADTS frames in one sample.
     int pos=0,group=0;
     boolean adts=count>=7&&(bytes.get(0)&255)==255&&(bytes.get(1)&246)==240;
     while(pos<count){
      int header=0,size=count;
      if(adts){
       if(pos+7>count||(bytes.get(pos)&255)!=255||(bytes.get(pos+1)&246)!=240||
          (bytes.get(pos+6)&3)!=0)throw new Problem("Invalid AAC transport frame");
       header=(bytes.get(pos+1)&1)==1?7:9;
       size=((bytes.get(pos+3)&3)<<11)|((bytes.get(pos+4)&255)<<3)|((bytes.get(pos+5)&224)>>5);
       if(size<=header||size>count-pos)throw new Problem("Incomplete AAC frame");
      }
      if(audioOrigin<0)audioOrigin=stamp;
      long frameTime=audioOrigin+(long)sounds*1024000000L/rate;
      if(group==0&&Math.abs(stamp-frameTime)>125000)throw new Problem("Discontinuous AAC timeline");
      info.set(pos+header,size-header,frameTime,MediaCodec.BUFFER_FLAG_KEY_FRAME);
      mux.writeSampleData(dest[track],bytes,info);
      audioTime=frameTime;sounds++;group++;pos+=size;
     }
    }
    if(!ex.advance())break;
   }
   if(frames<2||(audio>=0&&(sounds==0||Math.abs(last-audioTime)>1000000))||
      (duration>0&&Math.abs(last/1e6-duration)>Math.max(1,duration*0.02)))
    throw new Problem("Video ended early or track missing");
   mux.stop();
  }catch(RuntimeException bad){throw new Problem("Device cannot convert this stream");}
  finally{
   ex.release();
   if(mux!=null)try{mux.release();}catch(Exception ignored){}
  }
 }
}
