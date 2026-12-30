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
  if(url==null||url.isEmpty())return "";
  if(url.regionMatches(true,0,"blob:",0,5)||url.regionMatches(true,0,"data:",0,5))return "";
  int schemeEnd=-1;
  int end=url.length();
  for(int i=0;i<end;i++){
   char c=url.charAt(i);
   if(c=='?'||c=='#'){end=i;break;}
   if(schemeEnd<0&&c==':'&&i+2<end&&url.charAt(i+1)=='/'&&url.charAt(i+2)=='/')schemeEnd=i;
  }
  int dot=url.lastIndexOf('.',end-1);
  if(dot<0||dot>=end-1)return "";
  if(schemeEnd>=0){
   int pathStart=url.indexOf('/',schemeEnd+3);
   if(pathStart<0||pathStart>=end||dot<pathStart)return "";
  }
  int start=dot+1,len=end-start;
  if(len==4){
   if(url.regionMatches(true,start,"m3u8",0,4))return "HLS";
   if(url.regionMatches(true,start,"webm",0,4))return "Video";
   if(url.regionMatches(true,start,"weba",0,4)||url.regionMatches(true,start,"opus",0,4)||url.regionMatches(true,start,"flac",0,4))return "Audio";
  }else if(len==3){
   if(url.regionMatches(true,start,"m3u",0,3)||url.regionMatches(true,start,"mpd",0,3)||url.regionMatches(true,start,"ism",0,3)||url.regionMatches(true,start,"m4s",0,3))return "Stream";
   if(url.regionMatches(true,start,"mp4",0,3)||url.regionMatches(true,start,"m4v",0,3)||url.regionMatches(true,start,"mov",0,3)||url.regionMatches(true,start,"mkv",0,3)||url.regionMatches(true,start,"ogv",0,3))return "Video";
   if(url.regionMatches(true,start,"mp3",0,3)||url.regionMatches(true,start,"wav",0,3)||url.regionMatches(true,start,"aac",0,3)||url.regionMatches(true,start,"ogg",0,3)||url.regionMatches(true,start,"oga",0,3)||url.regionMatches(true,start,"m4a",0,3))return "Audio";
  }else if(len==2){
   if(url.regionMatches(true,start,"ts",0,2))return "Stream";
  }
  return "";
 }
}
