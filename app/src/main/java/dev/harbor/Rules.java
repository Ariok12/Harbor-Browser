package dev.harbor;
import java.util.Locale;

final class Rules {
 static final String[] denied=("doubleclick.net googlesyndication.com googleadservices.com google-analytics.com googletagmanager.com connect.facebook.net ads.twitter.com ads.linkedin.com scorecardresearch.com hotjar.com clarity.ms adservice.google.com adnxs.com taboola.com outbrain.com criteo.com criteo.net pubmatic.com rubiconproject.com amazon-adsystem.com adsrvr.org quantserve.com mixpanel.com segment.io").split(" ");
 static boolean block(String host){
  return block(host,false);
 }
 static boolean block(String host,boolean strict){
  if(host==null)return false;
  host=host.toLowerCase(Locale.ROOT).replaceFirst("\\.$","");
  for(String domain:denied)if(host.equals(domain)||host.endsWith("."+domain))return true;
  return Feed.matches(host,strict);
 }
 static boolean intrusive(String path){
  if(path==null)return false;
  String p=path.toLowerCase(Locale.ROOT);
  return p.startsWith("/ads/")||p.contains("/adserver/")||p.contains("/pagead/")||
   p.endsWith("/popunder.js")||p.endsWith("/prebid.js")||p.endsWith("/adsbygoogle.js")||
   p.endsWith("/ima3.js")||p.endsWith("/vast.xml")||p.contains("/vast/")||
   p.contains("/vmap/")||p.endsWith("/vmap.xml")||p.endsWith("/vmap")||
   p.contains("/preroll/")||p.contains("/ad-tags/")||
   p.contains("/_xa/ads_batch")||
   p.contains("/api/stats/ads")||
   p.contains("/youtubei/v1/player/ad_break")||p.contains("/get_midroll_info")||
   p.contains("/api/stats/atr");
 }
 private static boolean hasParam(String q,String key){
  return q.startsWith(key)||q.contains("&"+key);
 }
 static boolean jsonAd(String path){
  if(path==null)return false;
  String p=path.toLowerCase(Locale.ROOT);
  return p.contains("/youtubei/v1/player/ad_break")||p.contains("/_xa/ads_batch");
 }
 static boolean videoAd(String host,String path,String query){
  if(host==null)return false;
  String h=host.toLowerCase(Locale.ROOT).replaceFirst("\\.$","");
  String p=path==null?"":path.toLowerCase(Locale.ROOT);
  String q=query==null?"":query.toLowerCase(Locale.ROOT);
  if(q.startsWith("?"))q=q.substring(1);
  if(h.equals("youtube.com")||h.endsWith(".youtube.com")||
     h.equals("youtube-nocookie.com")||h.endsWith(".youtube-nocookie.com")){
   return intrusive(p)||p.endsWith("/ptracking")||p.contains("/ptracking/")||hasParam(q,"adformat=")||hasParam(q,"ad_type=");
  }
  return false;
 }
 static String type(String url){
  String path=url.split("[?#]",2)[0].toLowerCase(Locale.ROOT);
  if(path.endsWith(".m3u8"))return "HLS";
  if(path.matches(".*\\.(m3u|mpd|ism|m4s|ts)"))return "Stream";
  if(path.matches(".*\\.(mp4|m4v|mov|webm|mkv|ogv)"))return "Video";
  if(path.matches(".*\\.(mp3|weba|wav|aac|ogg|oga|m4a|opus|flac)"))return "Audio";
  return "";
 }
}
