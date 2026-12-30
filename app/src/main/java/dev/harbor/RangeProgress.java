package dev.harbor;

import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLongArray;

/** Next unwritten byte for each disjoint interval. Only synced offsets go in the job record. */
final class RangeProgress {
 final String endpoint,tag;
 final long size,chunk;
 final int count;
 final AtomicLongArray next;
 private volatile long[] synced;
 private long lastSync;

 RangeProgress(String endpoint,String tag,long size){
  this(endpoint,tag,size,0);
 }
 static int workers(int requested,int automatic){
  return requested>=1&&requested<=8?requested:automatic;
 }
 RangeProgress(String endpoint,String tag,long size,int threads){
  this.endpoint=endpoint;this.tag=tag;this.size=size;
  count=(int)Math.max(1,Math.min(workers(threads,Transfer.PARALLEL_PARTS),size/(1024L*1024)));
  chunk=(size-1)/count+1;
  next=new AtomicLongArray(count);
  for(int i=0;i<count;i++)next.set(i,i*chunk);
  synced=snapshot();
 }
 long limit(int i){return i==count-1?size:(i+1)*chunk;}
 boolean matches(String target,String etag,long length){
  return size==length&&endpoint.equals(target)&&tag.equals(etag);
 }
 long[] snapshot(){
  long[] offsets=new long[count];
  for(int i=0;i<count;i++)offsets[i]=next.get(i);
  return offsets;
 }
 long committed(){
  long[] data=synced;long n=0;
  for(int i=0;i<count;i++)n+=data[i]-i*chunk;
  return n;
 }
 synchronized void sync(Transfer job,RandomAccessFile file,long progress,boolean force)throws IOException{
  if(!force&&progress-lastSync<4194304)return;
  long[] completed=snapshot();
  file.getFD().sync();
  synced=completed;
  lastSync=committed();
  job.persist(null);
 }
 void write(Properties p){
  p.setProperty("rangeEndpoint",endpoint);
  p.setProperty("rangeTag",tag);
  p.setProperty("rangeSize",Long.toString(size));
  p.setProperty("rangeCount",Integer.toString(count));
  long[] state=synced;
  for(int i=0;i<count;i++)p.setProperty("range"+i,Long.toString(state[i]));
 }
 static RangeProgress read(Properties p,File part,long size){
  String tag=p.getProperty("rangeTag"),url=p.getProperty("rangeEndpoint");
  if(url==null||tag==null||!tag.matches("\"[^\"]*\"")||size<Transfer.MULTI_THRESHOLD||
     size!=part.length()||!Long.toString(size).equals(p.getProperty("rangeSize")))return null;
  RangeProgress r;
  try{
   // Older records always used the automatic four-way split, capped by whole MiB.
   String encoded=p.getProperty("rangeCount");
   int partitions=encoded==null?0:Integer.parseInt(encoded);
   if(encoded!=null&&(partitions<1||partitions>8))return null;
   r=new RangeProgress(url,tag,size,partitions);
   if((encoded!=null&&partitions!=r.count)||p.containsKey("range"+r.count))return null;
   for(int i=0;i<r.count;i++){
    long offset=Long.parseLong(p.getProperty("range"+i,"-1"));
    if(offset<i*r.chunk||offset>r.limit(i))return null;
    r.next.set(i,offset);
   }
  }catch(NumberFormatException invalid){return null;}
  r.synced=r.snapshot();r.lastSync=r.committed();
  return r;
 }
}
