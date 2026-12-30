package dev.harbor;

import java.io.*;
import java.security.*;
import java.nio.charset.StandardCharsets;

/** Only closed, checked, atomically renamed fragments are candidates for reuse.
 * The key binds all fragments to one exact playlist, rendition and initialization. */
final class SegmentCache {
 final File dir;
 final File[] files;
 final String key;
 int ready;
 long bytes;

 static MessageDigest digest(){
  try{return MessageDigest.getInstance("SHA-256");}
  catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
 }
 static String hex(byte[] data){
  StringBuilder s=new StringBuilder(data.length*2);
  for(byte b:data)s.append(Integer.toHexString((b&255)+256).substring(1));
  return s.toString();
 }
 static void update(MessageDigest d,File file,Transfer t)throws IOException{
  try(InputStream in=new FileInputStream(file)){
   byte[] buf=new byte[65536];int n;
   while((n=in.read(buf))!=-1){
    if(t.pause||t.cancel)throw new InterruptedIOException();
    d.update(buf,0,n);
   }
  }
 }
 static MessageDigest identity(String base,byte[] playlist){
  MessageDigest d=digest();
  d.update(base.getBytes(StandardCharsets.UTF_8));d.update((byte)0);
  d.update(playlist);d.update((byte)0);
  return d;
 }
 SegmentCache(Transfer t,int count,MessageDigest identity,File init)throws IOException{
  dir=t.segmentDir();
  if(init!=null)update(identity,init,t);
  key=hex(identity.digest());
  files=new File[count];
  if(!dir.isDirectory()&&!dir.mkdirs())throw new Playlist.Problem("Storage unavailable");
  File[] old=dir.listFiles();
  if(old==null)throw new IOException();
  for(File f:old){
   if(t.pause||t.cancel)throw new InterruptedIOException();
   String[] fields=f.getName().split("_");
   if(fields.length==3&&key.equals(fields[0])&&f.length()>0){
    int index=-1;
    try{index=Integer.parseInt(fields[1]);}catch(NumberFormatException ignored){}
    if(index>=0&&index<count&&files[index]==null){
     MessageDigest d=digest();update(d,f,t);
     if(hex(d.digest()).equals(fields[2])){
      files[index]=f;ready++;bytes+=f.length();continue;
     }
    }
   }
   if(!f.delete())throw new IOException("Cannot clear stale segment");
  }
 }
 File temp(int index){return new File(dir,index+".tmp");}
 void commit(int index,File temp,MessageDigest d)throws IOException{
  File f=new File(dir,key+"_"+index+"_"+hex(d.digest()));
  if(!temp.renameTo(f))throw new IOException("Cannot commit segment");
  files[index]=f;
 }
 void recordPause(Transfer t){
  long saved=0;int count=0;
  for(File f:files)if(f!=null&&f.isFile()){saved+=f.length();count++;}
  t.done=saved;t.segmentCount=count;
 }
}
