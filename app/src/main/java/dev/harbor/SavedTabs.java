package dev.harbor;

import android.content.Context;
import android.util.AtomicFile;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** App-private saved open tabs in noBackupFilesDir (max 12 HTTPS entries). */
final class SavedTabs {
 static final int LIMIT=12,GROUP_LIMIT=32;
 static final class Entry {
  final String url,title,group;
  Entry(String url,String title){
   this(url,title,"");
  }
  Entry(String url,String title,String group){
   this.url=url;this.title=title==null?"":title;this.group=cleanGroup(group);
  }
 }
 private static String cleanGroup(String group){
  if(group==null)return "";
  String g=group.trim();
  return g.length()>GROUP_LIMIT?g.substring(0,GROUP_LIMIT).trim():g;
 }
 private static AtomicFile store(Context c){
  return new AtomicFile(new File(c.getNoBackupFilesDir(),"tabs.json"));
 }
 static List<Entry> load(Context c){
  List<Entry> out=new ArrayList<>();
  AtomicFile file=store(c);
  if(!file.getBaseFile().isFile())return out;
  try(InputStream in=file.openRead()){
   ByteArrayOutputStream buf=new ByteArrayOutputStream();
   byte[] b=new byte[8192];int n;
   while((n=in.read(b))!=-1)buf.write(b,0,n);
   JSONArray arr=new JSONArray(new String(buf.toByteArray(),StandardCharsets.UTF_8));
   for(int i=0;i<arr.length()&&out.size()<LIMIT;i++){
    JSONObject o=arr.optJSONObject(i);
    if(o==null)continue;
    String url=o.optString("url","");
    if(!Transfer.safePage(url))continue;
    out.add(new Entry(url,o.optString("title",""),o.optString("group","")));
   }
  }catch(Exception ignored){/* Corrupt saved tabs must not prevent startup. */}
  return out;
 }
 static void save(Context c,List<Entry> entries){
  JSONArray arr=new JSONArray();
  int count=0;
  try{
   for(Entry e:entries){
    if(count>=LIMIT)break;
    if(!Transfer.safePage(e.url))continue;
    JSONObject o=new JSONObject();
    o.put("url",e.url);
    o.put("title",e.title.length()>140?e.title.substring(0,140):e.title);
    if(!e.group.isEmpty()){
     String cleanGroup=cleanGroup(e.group);
     if(!cleanGroup.isEmpty())o.put("group",cleanGroup);
    }
    arr.put(o);
    count++;
   }
  }catch(JSONException ignored){return;}
  if(count==0){clear(c);return;}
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
 static void clear(Context c){
  store(c).delete();
 }
}
