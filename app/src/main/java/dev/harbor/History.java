package dev.harbor;

import android.content.Context;
import android.util.AtomicFile;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** App-private browsing history stored in noBackupFilesDir (max 200 HTTPS entries). */
final class History {
 static final int LIMIT=200;
 static final class Entry {
  final String url,title;
  final long time;
  Entry(String url,String title,long time){
   this.url=url;this.title=title==null?"":title;this.time=time;
  }
 }
 private static boolean loaded;
 private static final List<Entry> items=new ArrayList<>();
 private static AtomicFile store(Context c){
  return new AtomicFile(new File(c.getNoBackupFilesDir(),"history.json"));
 }
 static synchronized void load(Context c){
  if(loaded)return;
  loaded=true;
  AtomicFile file=store(c);
  if(!file.getBaseFile().isFile())return;
  try(InputStream in=file.openRead()){
   ByteArrayOutputStream buf=new ByteArrayOutputStream();
   byte[] b=new byte[8192];int n;
   while((n=in.read(b))!=-1)buf.write(b,0,n);
   JSONArray arr=new JSONArray(new String(buf.toByteArray(),StandardCharsets.UTF_8));
   for(int i=0;i<arr.length()&&items.size()<LIMIT;i++){
    JSONObject o=arr.getJSONObject(i);
    String url=o.optString("url","");
    if(!Transfer.safePage(url))continue;
    items.add(new Entry(url,o.optString("title",""),o.optLong("time",0)));
   }
  }catch(Exception ignored){/* Corrupt history must never crash startup. */}
 }
 private static void save(Context c){
  JSONArray arr=new JSONArray();
  try{
   for(Entry e:items){
    JSONObject o=new JSONObject();
    o.put("url",e.url);o.put("title",e.title);o.put("time",e.time);
    arr.put(o);
   }
  }catch(JSONException ignored){return;}
  AtomicFile file=store(c);
  FileOutputStream out=null;
  try{
   out=file.startWrite();
   out.write(arr.toString().getBytes(StandardCharsets.UTF_8));
   file.finishWrite(out);
  }catch(IOException e){
   if(out!=null)file.failWrite(out);
  }
 }
 static synchronized void record(Context c,String url,String title){
  if(!Transfer.safePage(url))return;
  load(c);
  String cleanTitle=title==null?"":title.trim();
  if(cleanTitle.length()>140)cleanTitle=cleanTitle.substring(0,140);
  long now=System.currentTimeMillis();
  for(int i=0;i<items.size();i++){
   if(items.get(i).url.equals(url)){
    Entry prev=items.remove(i);
    if(cleanTitle.isEmpty())cleanTitle=prev.title;
    break;
   }
  }
  items.add(0,new Entry(url,cleanTitle,now));
  while(items.size()>LIMIT)items.remove(items.size()-1);
  save(c);
 }
 static synchronized void updateTitle(Context c,String url,String title){
  if(!Transfer.safePage(url)||title==null||title.trim().isEmpty())return;
  load(c);
  String clean=title.trim();
  if(clean.length()>140)clean=clean.substring(0,140);
  for(int i=0;i<items.size();i++){
   Entry e=items.get(i);
   if(e.url.equals(url)){
    if(!clean.equals(e.title)){
     items.set(i,new Entry(e.url,clean,e.time));
     save(c);
    }
    return;
   }
  }
 }
 static synchronized List<Entry> list(Context c){
  load(c);
  return new ArrayList<>(items);
 }
 static synchronized void remove(Context c,String url){
  load(c);
  if(items.removeIf(e->e.url.equals(url)))save(c);
 }
 static synchronized void clear(Context c){
  load(c);
  items.clear();
  store(c).delete();
 }
}
