package dev.harbor;

import java.net.URI;
import java.util.*;

final class Links {
 static final String[] TYPES={"All","Video","Audio","Documents","Archives","Images","Other"};
 static int category(String name){
  String t=name==null?"":Rules.type(name);
  if(t.equals("Video"))return 1;
  if(t.equals("Audio"))return 2;
  int dot=name==null?-1:name.lastIndexOf('.');
  String ext=dot>=0?name.substring(dot+1).toLowerCase(Locale.ROOT):"";
  if(ext.matches("pdf|txt|vtt|srt|docx?|xlsx?|pptx?|epub|csv|md|rtf|odt"))return 3;
  if(ext.matches("zip|rar|7z|gz|tar|bz2|xz"))return 4;
  if(ext.matches("jpg|jpeg|png|gif|webp|avif|bmp|svg"))return 5;
  return 6;
 }
 final List<String> urls=new ArrayList<>();
 final Set<String> keys=new HashSet<>();
 int invalid,duplicate,overflow;
 static String key(String input){
  if(input.length()>8192||!input.startsWith("https://"))return null;
  try{
   URI u=new URI(input);
   if(u.getHost()==null||u.getUserInfo()!=null||u.getPort()>65535||u.getPort()==0||
      Rules.type(u.getPath()).equals("Stream")||Rules.type(u.getPath()).equals("HLS"))return null;
   String path=u.getRawPath();
   return u.getHost().toLowerCase(Locale.ROOT)+
    (u.getPort()<0||u.getPort()==443?"":":"+u.getPort())+
    (path.isEmpty()?"/":path)+(u.getRawQuery()==null?"":"?"+u.getRawQuery());
  }catch(Exception ignored){return null;}
 }
 Links(String input,Collection<String> queued){
  for(String url:queued)keys.add(key(url));
  for(String item:input.trim().split("\\s+")){
   if(item.isEmpty())continue;
   String key=key(item);
   if(key==null){invalid++;continue;}
   if(!keys.add(key)){duplicate++;continue;}
   if(urls.size()>=50){overflow++;continue;}
   urls.add(item.split("#",2)[0]);
  }
 }
 String summary(){
  return urls.size()+" ready · "+duplicate+" duplicates · "+invalid+" unsupported"+
   (overflow>0?" · "+overflow+" over limit":"");
 }
}
