package dev.harbor;

import java.net.URI;
import java.net.URLDecoder;
import java.util.*;

/** Read only the current video's exposed streams. No player URLs are transformed. */
final class YouTubeSources {
 private YouTubeSources(){}
 // Only the validated video ID survives a paste. Never forward share tokens or playlist context.
 static String canonicalPage(String raw){
  if(raw==null||raw.length()>8192)return "";
  String text=raw.trim();
  if(text.isEmpty())return "";
  try{
   URI u=URI.create(text.regionMatches(true,0,"https://",0,8)?text:"https://"+text);
   if(u.getHost()==null||u.getRawUserInfo()!=null)return "";
   String host=u.getHost().toLowerCase(Locale.ROOT);
   String authority=u.getRawAuthority();
   if(!host.equalsIgnoreCase(authority)&&!(host+":443").equalsIgnoreCase(authority))return "";
   String path=u.getRawPath();
   Map<String,String> args=query(u);
   String id;
   switch(host){
    case "youtu.be":case "www.youtu.be":
     if(!path.matches("/[A-Za-z0-9_-]{11}/?")||args.containsKey("v"))return "";
     id=path.substring(1,12);
     break;
    case "youtube-nocookie.com":case "www.youtube-nocookie.com":
     if(!path.startsWith("/embed/"))return "";
     // Fall through to the single-video route check.
    case "youtube.com":case "www.youtube.com":case "m.youtube.com":case "music.youtube.com":
     if(path.equals("/watch")||path.equals("/watch/"))id=args.get("v");
     else{
      if(!path.matches("/(shorts|embed|live)/[A-Za-z0-9_-]{11}/?")||args.containsKey("v"))return "";
      id=path.split("/")[2];
     }
     break;
    default:return "";
   }
   return id!=null&&id.matches("[A-Za-z0-9_-]{11}")?"https://www.youtube.com/watch?v="+id:"";
  }catch(Exception invalid){return "";}
 }
 static String videoId(String page){
  try{
   URI u=URI.create(page);
   String host=u.getHost().toLowerCase(Locale.ROOT);
   if(!"https".equals(u.getScheme())||u.getRawUserInfo()!=null||
     !(host.equals("youtube.com")||host.endsWith(".youtube.com")||
       host.equals("youtube-nocookie.com")||host.endsWith(".youtube-nocookie.com")))return "";
   String path=u.getRawPath();
   String id="/watch".equals(path)?query(u).get("v"):
    path.matches("/(shorts|embed|live)/[A-Za-z0-9_-]{11}/?")?path.split("/")[2]:"";
   return id!=null&&id.matches("[A-Za-z0-9_-]{11}")?id:"";
  }catch(Exception invalid){return "";}
 }
 private static Map<String,String> query(URI u)throws Exception{
  Map<String,String> params=new HashMap<>();
  if(u.getRawQuery()==null)return params;
  for(String token:u.getRawQuery().split("&")){
   String[] pair=token.split("=",2);
   String key=URLDecoder.decode(pair[0],"UTF-8").toLowerCase(Locale.ROOT);
   String value=pair.length==1?"":URLDecoder.decode(pair[1],"UTF-8");
   if(params.put(key,value)!=null&&("itag".equals(key)||"mime".equals(key)||"v".equals(key)))throw new IllegalArgumentException();
  }
  return params;
 }
 private static URI check(String url)throws Exception{
  if(url.length()>8192||!url.startsWith("https://"))return null;
  URI uri=new URI(url);
  if(uri.getHost()==null||uri.getRawUserInfo()!=null||uri.getRawFragment()!=null||
    (uri.getPort()!=-1&&uri.getPort()!=443))return null;
  return uri;
 }
 private static String tag(String url,boolean audio){
  try{
   URI u=check(url);
   if(u==null||!u.getHost().endsWith(".googlevideo.com")||!"/videoplayback".equals(u.getRawPath()))return "";
   Map<String,String> p=query(u);
   for(String field:Arrays.asList("range","sq","s","source_buffer","drm","oad","adformat","ad_type","begin","end","live"))
    if(p.containsKey(field))return "";
   String mime=(audio?"audio/":"video/")+(webTag(p.get("itag"),audio)?"webm":"mp4");
   if(!mime.equals(p.getOrDefault("mime",mime))||"yt_live_broadcast".equals(p.get("source")))return "";
   if(p.containsKey("expire")&&Long.parseLong(p.get("expire"))<=System.currentTimeMillis()/1000)return "";
   return p.getOrDefault("itag","");
  }catch(Exception invalid){return "";}
 }
 static boolean webTag(String id,boolean audio){
  return id!=null&&id.matches(audio?"249|250|251":"242|243|244|247|248|271|278|302|303|308|313|315");
 }
 static boolean webm(String url,boolean audio){
  try{return webTag(query(check(url)).get("itag"),audio);}catch(Exception invalid){return false;}
 }
 static boolean expired(String url){
  if(url==null||url.isEmpty())return false;
  try{
   URI u=check(url);
   if(u==null)return false;
   String raw=query(u).get("expire");
   return raw!=null&&!raw.isEmpty()&&Long.parseLong(raw)<=System.currentTimeMillis()/1000;
  }catch(Exception invalid){return false;}
 }
 static boolean adaptive(String url,boolean audio){
  String id=tag(url,audio);
  if(webTag(id,audio))return true;
  return audio?id.matches("139|140|141"):id.matches("133|134|135|136|137|138|160|212|264|266|298|299");
 }
 static boolean sameTrack(String a,String b,boolean audio){
  try{
   String first=tag(a,audio);
   if(first.isEmpty()||!first.equals(tag(b,audio)))return false;
   Map<String,String> x=query(check(a)),y=query(check(b));
   String id=x.get("id");
   return id!=null&&!id.isEmpty()&&id.equals(y.get("id"))&&
    Objects.equals(x.get("lmt"),y.get("lmt"))&&Objects.equals(x.get("clen"),y.get("clen"));
  }catch(Exception invalid){return false;}
 }
 static int height(String url){
   // Only known combined MP4 IDs, never a lone adaptive video or audio track.
   switch(tag(url,false)){
    case "18":return 360;
    case "22":return 720;
    case "37":return 1080;
    case "59":case "78":return 480;
    default:return 0;
   }
 }
 static boolean playlist(String url){
  try{
   URI u=check(url);
   if(u==null)return false;
   String h=u.getHost(),path=u.getRawPath();
   return (h.endsWith(".googlevideo.com")||h.equals("www.youtube.com")||h.equals("manifest.google.com"))&&
    (path.startsWith("/api/manifest/hls_playlist/")||path.endsWith(".m3u8"));
  }catch(Exception invalid){return false;}
 }
 private static final java.util.regex.Pattern QUALITY_LABEL=java.util.regex.Pattern.compile("^([1-9]\\d{2,3})p(\\d{2,3})?(?:\\s+(HDR|HDR10|HLG))?$");
 static String cleanLabel(String raw){
  if(raw==null||raw.length()>64)return "";
  for(int i=0;i<raw.length();i++){char c=raw.charAt(i);if(c<0x20||c==0x7f)return "";}
  String clean=raw.trim();
  if(clean.isEmpty()||clean.length()>32)return "";
  java.util.regex.Matcher m=QUALITY_LABEL.matcher(clean);
  if(!m.matches())return "";
  int p=Integer.parseInt(m.group(1));
  if(p<144||p>4320)return "";
  String fps=m.group(2);
  if(fps!=null){int rate=Integer.parseInt(fps);if(rate<1||rate>240)return "";}
  return clean;
 }
 /** Returns {primary, detail, singleLine} without inferring a higher resolution from width or height. */
 static String[] formatQuality(String rawLabel,int width,int height,String container){
  String label=cleanLabel(rawLabel);
  int w=width>0&&width<=8192?width:0;
  int h=height>0&&height<=4320?height:0;
  String primary;
  if(w>0&&h>0){
   String dims=w+" \u00D7 "+h;
   primary=!label.isEmpty()?label+" \u00B7 "+dims:dims;
  }else if(w==0&&h>0){
   if(!label.isEmpty()){
    String prefix=h+"p";
    boolean same=label.startsWith(prefix)&&(label.length()==prefix.length()||Character.isDigit(label.charAt(prefix.length()))||label.charAt(prefix.length())==' ');
    primary=same?label:label+" \u00B7 "+h+" px";
   }else primary=h+"p";
  }else{
   primary=!label.isEmpty()?label:"Unknown";
  }
  String detail=container==null?"":container.trim();
  String full=detail.isEmpty()?primary:primary+" \u00B7 "+detail;
  return new String[]{primary,detail,full};
 }
 // Run on demand in the foreground tab only. Bind player metadata to the current SPA route.
 static final String SCAN=
  "(()=>{"+
  " const url=new URL(location.href),id=url.pathname==='/watch'?url.searchParams.get('v'):url.pathname.split('/')[2];"+
  " const player=document.querySelector('#movie_player'),video=player?.querySelector('video')||document.querySelector('video.html5-main-video');"+
  " const out={id,choices:[],choiceInfo:[]};"+
  " const meta=f=>[Number.isInteger(f.width)&&f.width>0&&f.width<=8192?f.width:0,Number.isInteger(f.height)&&f.height>0&&f.height<=4320?f.height:0,typeof f.qualityLabel==='string'?f.qualityLabel.slice(0,32):''];"+
  " if(video?.mediaKeys){out.reason='protected';return out;}"+
  " if(player?.classList.contains('ad-showing')){out.reason='ad';return out;}"+
  " const responses=[];"+
  " try{responses.push(player?.getPlayerResponse?.());}catch(_){}"+
  " try{responses.push(document.querySelector('ytd-watch-flexy')?.playerData);}catch(_){}"+
  " responses.push(window.ytInitialPlayerResponse);"+
  " const matching=responses.filter(p=>p?.videoDetails?.videoId===id&&p.streamingData);"+
  " const active=matching[0];"+
  " const details=active?.videoDetails,stream=active?.streamingData;"+
  " if(details?.isLive||video?.duration===Infinity){out.reason='live';return out;}"+
  " if(matching.some(p=>p.streamingData.drmFamilies?.length||p.streamingData.licenseInfos?.length)){out.reason='protected';return out;}"+
  " const length=Number(details?.lengthSeconds);"+
  " out.ms=Math.round(1000*(length>0?length:Number.isFinite(video?.duration)?video.duration:0));"+
  " out.title=typeof details?.title==='string'?details.title.slice(0,160):'';"+
  " let restricted=false;"+
  " const formats=key=>matching.flatMap(p=>Array.isArray(p.streamingData[key])?p.streamingData[key]:[]);"+
  " for(const f of formats('formats').slice(0,24)){"+
  "  if(f?.signatureCipher||f?.cipher||f?.drmFamilies?.length||f?.drmTrackType||f?.licenseInfos?.length){restricted=true;continue;}"+
  "  if(typeof f?.url!=='string'||f.url.length>8192||!/^video\\/mp4\\b/i.test(f.mimeType||''))continue;"+
  "  if(f.approxDurationMs>0&&out.ms>0&&Number(f.approxDurationMs)+1500<out.ms)continue;"+
  "  if(!out.choices.includes(f.url)){out.choices.push(f.url);out.choiceInfo.push(meta(f));}"+
  " }"+
  " const audios=[],videos=[],videoInfo=[];"+
  " for(const f of formats('adaptiveFormats').slice(0,160)){"+
  "  if(f?.signatureCipher||f?.cipher||f?.drmFamilies?.length||f?.drmTrackType||f?.licenseInfos?.length){restricted=true;continue;}"+
  "  if(typeof f?.url!=='string'||f.url.length>8192||f.targetDurationSec||f.type==='FORMAT_STREAM_TYPE_OTF')continue;"+
  "  if(f.approxDurationMs>0&&out.ms>0&&Math.abs(Number(f.approxDurationMs)-out.ms)>1500)continue;"+
  "  if(/^audio\\/mp4\\b.*mp4a\\.40\\.2/i.test(f.mimeType||''))audios.push(f);"+
  "  if(/^video\\/mp4\\b.*avc1\\./i.test(f.mimeType||'')&&f.height>0&&f.height<=4320){videos.push([f.url,f.height]);videoInfo.push(meta(f));}"+
  " }"+
  " audios.sort((a,b)=>(+!!b.audioTrack?.audioIsDefault)-(+!!a.audioTrack?.audioIsDefault)||b.bitrate-a.bitrate);"+
  " if(audios.length&&videos.length){out.audio=audios.slice(0,5).map(a=>a.url);out.video=videos.slice(0,20);out.videoInfo=videoInfo.slice(0,20);}"+
  " if(typeof stream?.hlsManifestUrl==='string'&&stream.hlsManifestUrl.length<=8192)out.playlist=stream.hlsManifestUrl;"+
  " try{"+
  "  if(player?.getVideoData?.()?.video_id===id&&video?.currentSrc?.startsWith('https://')&&video.currentSrc.length<=8192){const ci=out.choices.indexOf(video.currentSrc);out.choices.unshift(video.currentSrc);out.choiceInfo.unshift(ci>=0?out.choiceInfo[ci]:null);}"+
  "  out.recent=performance.getEntriesByType('resource').slice(-180).reverse().map(e=>e.name).filter(u=>u.length<=8192&&u.includes('.googlevideo.com/videoplayback?')).slice(0,12);"+
  " }catch(_){}"+
  " out.reason=restricted?'restricted':stream?.adaptiveFormats?.length?'split':'unavailable';"+
  " return out;"+
  "})()";
}
