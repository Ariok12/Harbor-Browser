package dev.harbor;

import android.content.*;
import android.net.*;
import android.provider.DocumentsContract;
import java.io.*;
import java.security.MessageDigest;
import java.util.List;

/** Download preferences, bandwidth throttling, integrity, duplicate, ETA, and SAF helpers. */
final class DownloadPrefs {
 static final String PREFS="download_prefs";
 static final int[] SPEED_LIMITS={0,512,1024,2048,5120};
 private static final String KEY_WIFI_ONLY="wifi_only";
 private static final String KEY_SPEED_KBPS="speed_limit_kbps";
 private static final String KEY_FOLDER_URI="folder_uri";
 private static final String KEY_TYPE_FOLDERS="type_folders";
 private static final int STREAM_BUFFER=65536;
 private static final char[] HEX="0123456789abcdef".toCharArray();

 private static SharedPreferences prefs(Context c){
  return c.getSharedPreferences(PREFS,Context.MODE_PRIVATE);
 }
 static boolean wifiOnly(Context c){
  return c!=null&&prefs(c).getBoolean(KEY_WIFI_ONLY,false);
 }
 static void setWifiOnly(Context c,boolean on){
  if(c!=null)prefs(c).edit().putBoolean(KEY_WIFI_ONLY,on).apply();
 }
 static int speedLimitKbps(Context c){
  if(c==null)return 0;
  return validLimit(prefs(c).getInt(KEY_SPEED_KBPS,0));
 }
 static void setSpeedLimitKbps(Context c,int kbps){
  if(c!=null)prefs(c).edit().putInt(KEY_SPEED_KBPS,validLimit(kbps)).apply();
 }
 private static int validLimit(int kbps){
  for(int preset:SPEED_LIMITS)if(preset==kbps)return kbps;
  return 0;
 }
 static String folderUri(Context c){
  if(c==null)return "";
  return validTreeUri(prefs(c).getString(KEY_FOLDER_URI,""));
 }
 static void setFolderUri(Context c,String uri){
  if(c!=null)prefs(c).edit().putString(KEY_FOLDER_URI,validTreeUri(uri)).apply();
 }
 static boolean typeFolders(Context c){
  return c!=null&&prefs(c).getBoolean(KEY_TYPE_FOLDERS,false);
 }
 static void setTypeFolders(Context c,boolean on){
  if(c!=null)prefs(c).edit().putBoolean(KEY_TYPE_FOLDERS,on).apply();
 }
 static String subfolderFor(String name,String mode){
  if("pair".equals(mode)||"hls".equals(mode)||"ts".equals(mode)||"video".equals(mode))return "Video";
  if("ytAudio".equals(mode))return "Audio";
  if("ytCaption".equals(mode))return "Documents";
  return Links.TYPES[Links.category(name)];
 }
 private static String validTreeUri(String raw){
  if(raw==null)return "";
  String s=raw.trim();
  if(!s.startsWith("content://"))return "";
  try{
   Uri u=Uri.parse(s);
   return "content".equalsIgnoreCase(u.getScheme())&&u.getAuthority()!=null&&!u.getAuthority().isEmpty()?s:"";
  }catch(Exception e){
   return "";
  }
 }
 static boolean isMeteredBlocked(Context c){
  if(!wifiOnly(c))return false;
  try{
   ConnectivityManager cm=c.getSystemService(ConnectivityManager.class);
   if(cm==null)return false;
   Network active=cm.getActiveNetwork();
   if(active==null)return true;
   NetworkCapabilities caps=cm.getNetworkCapabilities(active);
   if(caps==null)return true;
   return cm.isActiveNetworkMetered()||!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
  }catch(RuntimeException ignored){
   return false;
  }
 }

 /** Lightweight debt-based token bucket; zero overhead when limitBytesPerSec <= 0. */
 static final class Throttle {
  final long limitBytesPerSec;
  private double tokens;
  private long lastNs;
  Throttle(long limitBytesPerSec){
   this.limitBytesPerSec=Math.max(0L,limitBytesPerSec);
   this.tokens=this.limitBytesPerSec;
   this.lastNs=this.limitBytesPerSec>0L?System.nanoTime():0L;
  }
  void consume(int bytes){
   long limit=limitBytesPerSec;
   if(limit<=0L||bytes<=0)return;
   long waitMs;
   synchronized(this){
    long now=System.nanoTime();
    double elapsed=(now-lastNs)/1_000_000_000.0;
    if(elapsed>0){
     tokens=Math.min(limit,tokens+elapsed*limit);
     lastNs=now;
    }
    tokens-=bytes;
    if(tokens>=0)return;
    waitMs=(long)Math.ceil((-tokens*1000.0)/limit);
   }
   long deadline=System.nanoTime()+waitMs*1_000_000L;
   while(true){
    long leftMs=(deadline-System.nanoTime()+999_999L)/1_000_000L;
    if(leftMs<=0)return;
    try{
     Thread.sleep(Math.min(250L,leftMs));
    }catch(InterruptedException e){
     Thread.currentThread().interrupt();
     return;
    }
   }
  }
 }

 static String sha256(Context ctx,Uri uri){
  if(ctx==null||uri==null)return "";
  try(InputStream in=ctx.getContentResolver().openInputStream(uri)){
   if(in==null)return "";
   MessageDigest md=MessageDigest.getInstance("SHA-256");
   byte[] buf=new byte[STREAM_BUFFER];
   int n;
   while((n=in.read(buf))!=-1)md.update(buf,0,n);
   byte[] digest=md.digest();
   char[] hex=new char[digest.length*2];
   for(int i=0;i<digest.length;i++){
    int v=digest[i]&0xff;
    hex[i*2]=HEX[v>>>4];
    hex[i*2+1]=HEX[v&0x0f];
   }
   return new String(hex);
  }catch(Exception ignored){
   return "";
  }
 }

 static String findDuplicateName(List<Transfer> jobs,String candidateName,long size){
  if(jobs==null)return null;
  String clean=candidateName==null?"":candidateName.trim();
  for(Transfer t:jobs){
   if(t==null||!"Saved".equals(t.state)||t.name==null)continue;
   boolean sameName=!clean.isEmpty()&&t.name.trim().equalsIgnoreCase(clean);
   boolean sameSize=size>0&&t.total==size;
   if(sameName||sameSize)return t.name;
  }
  return null;
 }

 static String etaText(long remainingBytes,long bytesPerSec){
  if(remainingBytes<=0||bytesPerSec<=0)return "";
  double exact=(double)remainingBytes/bytesPerSec;
  if(exact<1.0)return "<1s";
  long secs=(long)Math.ceil(exact);
  if(secs>=3600){
   long h=secs/3600,m=(secs%3600)/60;
   return m>0?h+"h "+m+"m left":h+"h left";
  }
  if(secs>=60){
   long m=secs/60,s=secs%60;
   return s>0?m+"m "+s+"s left":m+"m left";
  }
  return secs+"s left";
 }

 private static Uri childDirectory(ContentResolver cr,Uri treeUri,Uri parent,String folderName){
  if(folderName==null||folderName.isEmpty())return parent;
  try{
   String parentId=DocumentsContract.getDocumentId(parent);
   Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(treeUri,parentId);
   String[] cols={DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_DISPLAY_NAME,DocumentsContract.Document.COLUMN_MIME_TYPE};
   try(android.database.Cursor c=cr.query(children,cols,null,null,null)){
    if(c!=null){
     while(c.moveToNext()){
      String docId=c.getString(0);
      if(docId!=null&&DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(2))&&folderName.equalsIgnoreCase(c.getString(1))){
       return DocumentsContract.buildDocumentUriUsingTree(treeUri,docId);
      }
     }
    }
   }
  }catch(Exception ignored){}
  try{
   Uri dir=DocumentsContract.createDocument(cr,parent,DocumentsContract.Document.MIME_TYPE_DIR,folderName);
   if(dir!=null)return dir;
  }catch(Exception ignored){}
  return parent;
 }

 static Uri publishToTree(Context ctx,Uri treeUri,File src,String name,String mime){
  return publishToTree(ctx,treeUri,src,name,mime,"");
 }

 static Uri publishToTree(Context ctx,Uri treeUri,File src,String name,String mime,String subfolder){
  if(ctx==null||treeUri==null||src==null||!src.isFile())return null;
  if(!"content".equalsIgnoreCase(treeUri.getScheme()))return null;
  ContentResolver cr=ctx.getContentResolver();
  String safeName=name==null||name.trim().isEmpty()?"download":name.trim();
  String safeMime=mime==null||mime.trim().isEmpty()?"application/octet-stream":mime.trim();
  Uri created=null;
  try{
   String docId=DocumentsContract.getTreeDocumentId(treeUri);
   Uri parent=DocumentsContract.buildDocumentUriUsingTree(treeUri,docId);
   String folder=subfolder==null?"":subfolder.trim();
   if(!folder.isEmpty()&&folder.indexOf('/')<0&&folder.indexOf('\\')<0&&!".".equals(folder)&&!"..".equals(folder)){
    parent=childDirectory(cr,treeUri,parent,folder);
   }
   created=DocumentsContract.createDocument(cr,parent,safeMime,safeName);
   if(created==null)return null;
   try(InputStream in=new FileInputStream(src);OutputStream out=cr.openOutputStream(created,"w")){
    if(out==null)throw new IOException();
    byte[] buf=new byte[STREAM_BUFFER];
    int n;
    while((n=in.read(buf))!=-1)out.write(buf,0,n);
    out.flush();
   }
   return created;
  }catch(Exception ignored){
   if(created!=null)try{DocumentsContract.deleteDocument(cr,created);}catch(Exception ignored2){}
   return null;
  }
 }
}
