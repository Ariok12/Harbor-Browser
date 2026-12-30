package dev.harbor;

import java.net.URI;
import java.util.*;

/** Memory-only hints from the current WebView page. No cookies, auth or guessed query parameters. */
final class Playback {
 private final Map<String,String[]> headers=new HashMap<>();
 private final Map<String,String> observed=new HashMap<>();
 private final LinkedHashSet<String> completeMedia=new LinkedHashSet<>();
 synchronized List<String> currentMedia(){return new ArrayList<>(completeMedia);}
 private static String origin(String raw){
  if(raw==null||raw.length()>8192)return null;
  try{
   URI u=URI.create(raw);
   if(!"https".equalsIgnoreCase(u.getScheme())||u.getHost()==null||u.getRawUserInfo()!=null)return null;
   return "https://"+u.getRawAuthority();
  }catch(IllegalArgumentException e){return null;}
 }
 synchronized void remember(String url,Map<String,String> request){
  if(request==null)return;
  String host=origin(url);
  if(host==null)return;
  String ref=null,from=null;
  for(Map.Entry<String,String> e:request.entrySet()){
   if("Referer".equalsIgnoreCase(e.getKey()))ref=origin(e.getValue());
   if("Origin".equalsIgnoreCase(e.getKey()))from=origin(e.getValue());
  }
  if((headers.size()<128||headers.containsKey(host))&&(ref!=null||from!=null))headers.put(host,new String[]{ref,from});
  if(url.contains(".googlevideo.com/videoplayback?")){
   if(YouTubeSources.height(url)>0||YouTubeSources.adaptive(url,false)||YouTubeSources.adaptive(url,true)){
    completeMedia.remove(url);
    if(completeMedia.size()>=16)completeMedia.remove(completeMedia.iterator().next());
    completeMedia.add(url);
   }
   return;
  }
  if(observed.size()<2048){
   int q=url.indexOf('?');
   if(q>0){
    String path=url.substring(0,q);
    String prev=observed.get(path);
    observed.put(path,prev==null||url.equals(prev)?url:"");
   }
  }
 }
 synchronized String exact(String url){
  if(url==null)return "";
  int q=url.indexOf('?');
  String key=q>0?url.substring(0,q):url;
  String known=observed.get(key);
  return known==null||known.isEmpty()?url:known;
 }
 synchronized void apply(java.net.HttpURLConnection h,String url){
  String[] hint=headers.get(origin(url));
  if(hint==null)return;
  if(hint[0]!=null)h.setRequestProperty("Referer",hint[0]+"/");
  if(hint[1]!=null)h.setRequestProperty("Origin",hint[1]);
 }
}
