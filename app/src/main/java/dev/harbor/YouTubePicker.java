package dev.harbor;

import android.app.AlertDialog;
import android.widget.*;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** Explicit confirmation for a single foreground video. No background scraping. */
final class YouTubePicker {
 final Main app;
 final Main.Tab tab;
 final boolean pasted;
 final int page;
 final String pageUrl,id;
 long duration;
 String title;
 final Map<Integer,Option> options=new TreeMap<>(Collections.reverseOrder());
 final Map<Integer,List<Option>> candidates=new TreeMap<>(Collections.reverseOrder());
 final List<Option> audioCandidates=new ArrayList<>(),audioOptions=new ArrayList<>(),captionOptions=new ArrayList<>();
 final List<String> observed=new ArrayList<>();
 final Map<String,YouTubeAccess.Result> checked=new HashMap<>();
 volatile boolean cancelled;
 final YouTubeCatalog catalog;
 boolean lookup;
 int limit;
 Transfer replacement;
 void cancel(){cancelled=true;catalog.stop();}
 long until;
 String agent;
 Playback playback;
 void offer(int height,Option option){
  candidates.computeIfAbsent(height,k->new ArrayList<>()).add(option);
 }
 void offerFirst(int height,List<Option> fresh){
  if(!fresh.isEmpty())candidates.computeIfAbsent(height,k->new ArrayList<>()).addAll(0,fresh);
 }
 static String detailWithSize(String base,long bytes,android.content.Context ctx){
  String clean=base==null?"":base;
  if(bytes<=0)return clean;
  String size="~"+android.text.format.Formatter.formatFileSize(ctx,bytes);
  return clean.isEmpty()?size:clean+" \u00B7 "+size;
 }
 private boolean checkCaption(String url,String videoId,String ua){
  String current=url;
  for(int hop=0;hop<4;hop++){
   if(cancelled||Thread.currentThread().isInterrupted()||android.os.SystemClock.elapsedRealtime()>until)return false;
   if(!YouTubeExtras.caption(current,videoId))return false;
   HttpURLConnection h=null;
   try{
    h=Doh.open(new URL(current));
    h.setConnectTimeout(4000);h.setReadTimeout(4000);h.setUseCaches(false);
    h.setInstanceFollowRedirects(false);
    h.setRequestProperty("User-Agent",ua);
    h.setRequestProperty("Accept-Encoding","identity");
    int code=h.getResponseCode();
    if(code>=300&&code<400&&h.getHeaderField("Location")!=null){
     URL nextUrl=new URL(new URL(current),h.getHeaderField("Location"));
     if(!"https".equalsIgnoreCase(nextUrl.getProtocol())||!"www.youtube.com".equalsIgnoreCase(nextUrl.getHost()))return false;
     current=nextUrl.toString();
     continue;
    }
    if(code!=200)return false;
    String enc=h.getContentEncoding();
    if(enc!=null&&!"identity".equalsIgnoreCase(enc))return false;
    try(InputStream in=h.getInputStream()){
     byte[] buf=new byte[32768];
     int n=0,read;
     while(n<buf.length&&(read=in.read(buf,n,buf.length-n))>0){
      if(cancelled||Thread.currentThread().isInterrupted()||android.os.SystemClock.elapsedRealtime()>until)return false;
      n+=read;
     }
     String text=new String(buf,0,n,StandardCharsets.UTF_8).replaceFirst("^\uFEFF","");
     return text.startsWith("WEBVTT")&&java.util.regex.Pattern.compile("(?m)^(?:\\d{2,}:)?\\d\\d:\\d\\d[.]\\d{3}[ \\t]+-->[ \\t]+(?:\\d{2,}:)?\\d\\d:\\d\\d[.]\\d{3}").matcher(text).find();
    }
   }catch(Exception ignored){
    return false;
   }finally{
    if(h!=null)h.disconnect();
   }
  }
  return false;
 }
 String accessible(String original,boolean audio,boolean hls,String ua,int maxProbes,long deadline){
  LinkedHashSet<String> attempts=new LinkedHashSet<>();
  if(!hls)for(String u:observed)if(YouTubeSources.sameTrack(original,u,audio))attempts.add(u);
  attempts.add(original);
  for(String link:attempts){
   if(cancelled||Thread.currentThread().isInterrupted())return null;
   String key=link+"\n"+ua;
   YouTubeAccess.Result status=checked.get(key);
   if(status==null){
    if(checked.size()>=maxProbes||checked.containsValue(YouTubeAccess.Result.BUSY)||
       android.os.SystemClock.elapsedRealtime()>deadline)return null;
    if(catalog.segmented.containsKey(link)){
     try{YouTubeHls.load(link,ua);status=YouTubeAccess.Result.OK;}
     catch(Playlist.Problem invalid){status=YouTubeAccess.Result.INVALID;}
     catch(IOException failure){status=YouTubeAccess.Result.NETWORK;}
    }else status=YouTubeAccess.check(link,audio,hls,ua,playback);
    checked.put(key,status);
   }
   if(status==YouTubeAccess.Result.OK)return link;
  }
  return null;
 }
 void verify(String reason){
  agent=pasted?android.webkit.WebSettings.getDefaultUserAgent(app):tab.web.getSettings().getUserAgentString();
  playback=pasted?new Playback():tab.playback;
  lookup=pasted||!tab.web.getSettings().getBlockNetworkLoads();
  AlertDialog busy=new AlertDialog.Builder(app).setTitle("YouTube download")
   .setMessage(lookup?"Finding qualities with yt-dlp on this device…":"Checking available video and audio…")
   .setNegativeButton("Cancel",(d,i)->cancel())
   .setOnCancelListener(d->cancel()).show();
  Runnable timeout=()->{if(!cancelled&&busy.isShowing()){
   cancel();if(!app.isDestroyed()&&!app.isFinishing())busy.dismiss();if(valid())unavailable("network");
  }};
  app.timer.postDelayed(timeout,55000);
  busy.setOnDismissListener(d->app.timer.removeCallbacks(timeout));
  new Thread(()->{
   if(lookup){
    catalog.load(app,id);
    if(cancelled)return;
    if("ok".equals(catalog.status)){
     if(catalog.duration>0)duration=catalog.duration;
     if(!catalog.title.isEmpty())title=Main.cleanTitle(catalog.title);
     Map<Integer,List<Option>> fresh=new TreeMap<>(Collections.reverseOrder());
     for(String link:catalog.combined){
      int h=YouTubeSources.height(link);
      YouTubeCatalog.FormatInfo meta=catalog.info.get(link);
      String[] fmt=YouTubeSources.formatQuality(meta!=null?meta.label:"",meta!=null?meta.width:0,meta!=null&&meta.height>0?meta.height:h,"MP4");
      long bytes=catalog.extras.estimate(link,null);
      String det=detailWithSize(fmt[1],bytes,app);
      String lbl=detailWithSize(fmt[2],bytes,app);
      fresh.computeIfAbsent(h,k->new ArrayList<>()).add(new Option(link,null,lbl,catalog.agents.get(link),null,fmt[0],det,bytes,"video"));
     }
     for(Map.Entry<Integer,List<String>> row:catalog.pictures.entrySet()){
      for(String video:row.getValue())for(String audio:catalog.sound)
       if(catalog.segmented.getOrDefault(video,YouTubeSources.webm(video,false))==YouTubeSources.webm(audio,true)){
        YouTubeCatalog.FormatInfo meta=catalog.info.get(video);
        String container=YouTubeSources.webm(audio,true)?"WebM + audio":"MP4 + audio";
        String[] fmt=YouTubeSources.formatQuality(meta!=null?meta.label:"",meta!=null?meta.width:0,meta!=null&&meta.height>0?meta.height:row.getKey(),container);
        long bytes=catalog.extras.estimate(video,audio);
        String det=detailWithSize(fmt[1],bytes,app);
        String lbl=detailWithSize(fmt[2],bytes,app);
        fresh.computeIfAbsent(row.getKey(),k->new ArrayList<>()).add(new Option(video,audio,lbl,catalog.agents.get(video),catalog.agents.get(audio),fmt[0],det,bytes,"video"));
       }
     }
     if(replacement==null&&!catalog.hlsPlaylist.isEmpty()&&YouTubeSources.playlist(catalog.hlsPlaylist))
      fresh.computeIfAbsent(0,k->new ArrayList<>()).add(new Option(catalog.hlsPlaylist,null,"HLS · Check qualities",catalog.agents.get(catalog.hlsPlaylist),null,"HLS","Check qualities",0,"hls"));
     for(Map.Entry<Integer,List<Option>> row:fresh.entrySet()){
      row.getValue().sort(Comparator.comparingInt(o->catalog.segmented.containsKey(o.url)?0:1));
      offerFirst(row.getKey(),row.getValue());
     }
     if(limit==0){
      List<Option> freshAudio=new ArrayList<>();
      LinkedHashSet<String> audioUrls=new LinkedHashSet<>();
      audioUrls.addAll(catalog.opus);
      audioUrls.addAll(catalog.sound);
      for(String link:audioUrls){
       if(!YouTubeSources.adaptive(link,true))continue;
       boolean web=YouTubeSources.webm(link,true);
       long bytes=catalog.extras.estimate(link,null);
       String prim="Audio only \u00B7 "+(web?"WebM":"M4A");
       String det=detailWithSize(web?"Opus":"AAC",bytes,app);
       freshAudio.add(new Option(link,null,prim+(det.isEmpty()?"":" \u00B7 "+det),catalog.agents.get(link),null,prim,det,bytes,"audio"));
      }
      if(!freshAudio.isEmpty())audioCandidates.addAll(0,freshAudio);
     }
    }else if(Arrays.asList("protected","live","busy","login","unsupported").contains(catalog.status)||
       ("network".equals(catalog.status)&&candidates.isEmpty())){
     app.timer.post(()->{if(!app.isDestroyed()&&!app.isFinishing())busy.dismiss();if(!cancelled&&valid())unavailable(catalog.status);});return;
    }
    app.timer.post(()->{if(!cancelled&&busy.isShowing())busy.setMessage("Checking available video and audio…");});
   }
   long started=android.os.SystemClock.elapsedRealtime();
   until=started+20000;
   int adaptiveProbes=0;
   for(Map.Entry<Integer,List<Option>> row:candidates.entrySet()){
    if(limit>0&&!options.isEmpty())break;
    if(limit>0&&row.getKey()>limit)continue;
    for(Option option:row.getValue()){
     if(cancelled)return;
     String ua=option.agent!=null?option.agent:agent;
     boolean isAdaptive=option.audio!=null;
     if(isAdaptive&&(adaptiveProbes>=8||android.os.SystemClock.elapsedRealtime()-started>10000))continue;
     int cap=isAdaptive?Math.min(14,checked.size()+(8-adaptiveProbes)):14;
     long deadline=isAdaptive?Math.min(until,started+10000):until;
     int beforeAudio=checked.size();
     String audio=null;
     if(isAdaptive){
      String audioUa=option.audioAgent!=null?option.audioAgent:catalog.agents.get(option.audio);
      if(audioUa==null)audioUa=ua;
      audio=accessible(option.audio,true,false,audioUa,cap,deadline);
      adaptiveProbes+=checked.size()-beforeAudio;
      if(audio==null)continue;
     }
     if(isAdaptive&&(adaptiveProbes>=8||android.os.SystemClock.elapsedRealtime()-started>10000))continue;
     cap=isAdaptive?Math.min(14,checked.size()+(8-adaptiveProbes)):14;
     int beforeVideo=checked.size();
     String link=accessible(option.url,false,row.getKey()==0||catalog.segmented.containsKey(option.url),ua,cap,deadline);
     if(isAdaptive)adaptiveProbes+=checked.size()-beforeVideo;
     if(link==null)continue;
     long est=option.bytes>0?option.bytes:catalog.extras.estimate(link,audio);
     String det=option.bytes==0&&est>0?detailWithSize(option.detail,est,app):option.detail;
     String lbl=option.bytes==0&&est>0?detailWithSize(option.label,est,app):option.label;
     options.put(row.getKey(),new Option(link,audio,lbl,option.agent,option.audioAgent,option.primary,det,est,option.kind));break;
    }
   }
   if(limit==0&&!cancelled){
    boolean gotWebm=false,gotM4a=false;
    for(Option option:audioCandidates){
     if(cancelled||(gotWebm&&gotM4a))break;
     boolean web=YouTubeSources.webm(option.url,true);
     if(web&&gotWebm||!web&&gotM4a)continue;
     if(!allowed(option.url))continue;
     String ua=option.agent!=null?option.agent:agent;
     String link=accessible(option.url,true,false,ua,Math.max(checked.size()+1,18),until);
     if(link==null)continue;
     boolean actualWeb=YouTubeSources.webm(link,true);
     if(actualWeb&&gotWebm||!actualWeb&&gotM4a)continue;
     long est=option.bytes>0?option.bytes:catalog.extras.estimate(link,null);
     String prim="Audio only \u00B7 "+(actualWeb?"WebM":"M4A");
     String det=detailWithSize(actualWeb?"Opus":"AAC",est,app);
     audioOptions.add(new Option(link,null,prim+(det.isEmpty()?"":" \u00B7 "+det),option.agent,null,prim,det,est,"audio"));
     if(actualWeb)gotWebm=true;else gotM4a=true;
    }
    int captionProbes=0;
    for(Map.Entry<String,String> entry:catalog.extras.captions.entrySet()){
     if(cancelled||captionProbes>=8||android.os.SystemClock.elapsedRealtime()>until)break;
     String lang=entry.getKey(),capUrl=entry.getValue();
     captionProbes++;
     if(!checkCaption(capUrl,id,agent))continue;
     String display=Locale.forLanguageTag(lang).getDisplayLanguage();
     if(display.isEmpty())display=lang;
     String prim="Subtitles \u00B7 "+display+" ("+lang+")";
     captionOptions.add(new Option(capUrl,null,prim+" \u00B7 WebVTT",agent,null,prim,"WebVTT",0,"caption"));
    }
   }
   app.timer.post(()->{
    if(app.isDestroyed()||app.isFinishing())return;
    busy.dismiss();
    if(cancelled||!valid())return;
    options.values().removeIf(o->!allowed(o.url)||(o.audio!=null&&!allowed(o.audio)));
    audioOptions.removeIf(o->!allowed(o.url));
    captionOptions.removeIf(o->!allowed(o.url));
    if(!options.isEmpty()&&limit>0){
     Option chosen=options.values().iterator().next();
     if(chosen.audio!=null||!YouTubeSources.playlist(chosen.url))app.note("Selected "+chosen.label);
     queue(chosen);
    }else if(!options.isEmpty()||(limit==0&&(!audioOptions.isEmpty()||!captionOptions.isEmpty())))show();
    else if(checked.containsValue(YouTubeAccess.Result.BUSY))unavailable("busy");
    else if(checked.containsValue(YouTubeAccess.Result.DENIED))unavailable("denied");
    else if(checked.containsValue(YouTubeAccess.Result.NETWORK))unavailable("network");
    else if(checked.isEmpty())unavailable(reason);
    else unavailable("invalid");
   });
  },"Harbor quality check").start();
 }
 static final class Option{
  final String url,audio,label,agent,audioAgent,primary,detail,kind;
  final long bytes;
  Option(String url,String audio,String label){this(url,audio,label,null,null,label,"");}
  Option(String url,String audio,String label,String agent){this(url,audio,label,agent,null,label,"");}
  Option(String url,String audio,String label,String agent,String audioAgent){this(url,audio,label,agent,audioAgent,label,"");}
  Option(String url,String audio,String label,String agent,String audioAgent,String primary,String detail){
   this(url,audio,label,agent,audioAgent,primary,detail,0,(audio==null&&YouTubeSources.playlist(url))?"hls":"video");
  }
  Option(String url,String audio,String label,String agent,String audioAgent,String primary,String detail,long bytes,String kind){
   this.url=url;this.audio=audio;this.label=label;this.agent=agent;this.audioAgent=audioAgent;
   this.primary=primary==null||primary.isEmpty()?label:primary;this.detail=detail==null?"":detail;
   this.bytes=bytes>0?bytes:0;
   this.kind=kind==null||kind.isEmpty()?((audio==null&&YouTubeSources.playlist(url))?"hls":"video"):kind;
  }
 }
 YouTubePicker(Main a){
  catalog=new YouTubeCatalog();
  pasted=false;
  app=a;tab=a.current;page=tab.page;pageUrl=tab.tabUrl();id=YouTubeSources.videoId(pageUrl);
 }
 YouTubePicker(Main a,String url){
  this(a,url,new YouTubeCatalog());
 }
 YouTubePicker(Main a,String url,YouTubeCatalog source){
  catalog=source;
  pasted=true;app=a;tab=null;page=-1;pageUrl=url;id=YouTubeSources.videoId(url);title="YouTube video";
 }
 boolean valid(){
  if(pasted)return !app.isDestroyed()&&!app.isFinishing()&&app.screen==1&&!id.isEmpty();
  return !app.isDestroyed()&&!app.isFinishing()&&app.screen==0&&app.current==tab&&
    !tab.home&&tab.page==page&&!id.isEmpty()&&id.equals(YouTubeSources.videoId(tab.tabUrl()));
 }
 boolean allowed(String u){return pasted||!"Protected".equals(tab.found.get(u));}
 void open(){
  if(!valid())return;
  if(pasted){verify("unavailable");return;}
  tab.web.evaluateJavascript(YouTubeSources.SCAN,raw->{
   if(!valid())return;
   try{
    if(raw==null||raw.length()>600000)throw new JSONException("Invalid response");
    JSONObject info=new JSONObject(raw);
    if(!id.equals(info.optString("id"))){app.note("Video changed. Tap YouTube again.");return;}
    duration=info.optLong("ms");
    if(duration<0||duration>604800000L)duration=0;
    title=Main.cleanTitle(info.optString("title"));
    if(title.isEmpty())title=Main.cleanTitle(tab.tabTitle().replaceFirst("(?i) - YouTube$",""));
    if(title.isEmpty())title="YouTube video";
    List<String> media=tab.playback.currentMedia();
    Collections.reverse(media);
    for(String link:media)if(allowed(link))observed.add(link);
    JSONArray recent=info.optJSONArray("recent");
    if(recent!=null)for(int i=0;i<Math.min(12,recent.length());i++){
     String link=recent.optString(i);
     if(allowed(link))observed.add(link);
    }
    JSONArray full=info.optJSONArray("choices"),choiceInfo=info.optJSONArray("choiceInfo");
    if(full!=null)for(int i=0;i<Math.min(25,full.length());i++){
     String u=full.optString(i);
     int height=YouTubeSources.height(u);
     if(height>0&&allowed(u)){
      JSONArray meta=choiceInfo!=null?choiceInfo.optJSONArray(i):null;
      int w=meta!=null?meta.optInt(0,0):0,h=meta!=null?meta.optInt(1,0):0;
      String ql=meta!=null?meta.optString(2,""):"";
      String[] fmt=YouTubeSources.formatQuality(ql,w,h>0?h:height,"MP4");
      long bytes=catalog.extras.estimate(u,null);
      String det=detailWithSize(fmt[1],bytes,app);
      String lbl=detailWithSize(fmt[2],bytes,app);
      offer(height,new Option(u,null,lbl,null,null,fmt[0],det,bytes,"video"));
     }
    }
    JSONArray audio=info.optJSONArray("audio"),video=info.optJSONArray("video"),videoInfo=info.optJSONArray("videoInfo");
    if(limit==0&&audio!=null)for(int i=0;i<Math.min(5,audio.length());i++){
     String a=audio.optString(i);
     if(!allowed(a)||!YouTubeSources.adaptive(a,true))continue;
     boolean web=YouTubeSources.webm(a,true);
     long bytes=catalog.extras.estimate(a,null);
     String prim="Audio only \u00B7 "+(web?"WebM":"M4A");
     String det=detailWithSize(web?"Opus":"AAC",bytes,app);
     audioCandidates.add(new Option(a,null,prim+(det.isEmpty()?"":" \u00B7 "+det),null,null,prim,det,bytes,"audio"));
    }
    if(audio!=null&&video!=null)for(int i=0;i<Math.min(5,audio.length());i++){
     String a=audio.optString(i);
     if(YouTubeSources.webm(a,true)||!allowed(a)||!YouTubeSources.adaptive(a,true))continue;
     for(int j=0;j<Math.min(20,video.length());j++){
      JSONArray row=video.optJSONArray(j);
      if(row==null)continue;
      int height=row.optInt(1);String u=row.optString(0);
      if(!YouTubeSources.webm(u,false)&&height>0&&height<=4320&&allowed(u)&&YouTubeSources.adaptive(u,false)){
       JSONArray meta=videoInfo!=null?videoInfo.optJSONArray(j):null;
       int w=meta!=null?meta.optInt(0,0):0,h=meta!=null?meta.optInt(1,0):0;
       String ql=meta!=null?meta.optString(2,""):"";
       String[] fmt=YouTubeSources.formatQuality(ql,w,h>0?h:height,"MP4 + audio");
       long bytes=catalog.extras.estimate(u,a);
       String det=detailWithSize(fmt[1],bytes,app);
       String lbl=detailWithSize(fmt[2],bytes,app);
       offer(height,new Option(u,a,lbl,null,null,fmt[0],det,bytes,"video"));
      }
     }
    }
    String playlist=info.optString("playlist");
    if(YouTubeSources.playlist(playlist)&&allowed(playlist))offer(0,new Option(playlist,null,"HLS · Check qualities",null,null,"HLS","Check qualities",0,"hls"));
    String reason=info.optString("reason");
    if(Arrays.asList("ad","protected","live").contains(reason))unavailable(reason);else verify(reason);
   }catch(JSONException malformed){unavailable("");}
  });
 }
 void unavailable(String reason){
  String text;
  switch(reason){
   case "login":text="YouTube asked for sign-in or verification. Harbor checks public formats without using your account.";break;
   case "denied":text="YouTube refused the available file links. No download was queued. For your own uploads, use YouTube Studio. For offline viewing, check YouTube’s Download option.";break;
   case "busy":text="YouTube asked Harbor to slow down. Please try again later.";break;
   case "network":
    text=Doh.mode(app)!=Doh.MODE_SYSTEM?
     "The video server couldn’t be reached via Custom DNS ("+Doh.summary(app)+"). Check your connection or switch Settings → Network → Custom DNS to System default and try again.":
     "The video server couldn’t be reached. Check your connection and try again.";
    break;
   case "invalid":text="None of the available links returned a usable video. Start playback and check again.";break;
   case "ad":text="Wait for the main video to begin, then check again.";break;
   case "live":text="This player shows a live stream. Try again once the recording is available.";break;
   case "protected":text="The player reports protected media. Harbor cannot save it.";break;
   case "unsupported":text="On-device video lookup is unavailable on this build. Try Page media for direct or HLS videos.";break;
   case "restricted":text="The player requires protected or encoded links. No compatible direct quality is available.";break;
   case "split":text="The player did not provide compatible direct MP4 video and AAC audio together.";break;
   default:text="No downloadable quality was found. Start this video and check again.";
  }
  AlertDialog.Builder b=new AlertDialog.Builder(app).setTitle("YouTube download").setMessage(text)
   .setNegativeButton("Close",null).setPositiveButton("Check again",(d,i)->{
    if(pasted){YouTubePicker again=new YouTubePicker(app,pageUrl);again.replacement=replacement;again.open();}else app.picker();
   });
  if(pasted){
   if("unavailable".equals(reason)||"split".equals(reason)||"invalid".equals(reason))
    b.setMessage("No compatible MP4 or playlist was found. Check the link and make sure the video is public.");
   b.setNeutralButton("Edit link",(d,i)->app.youtubeLink(pageUrl)).show();return;
  }
  if("unavailable".equals(reason)||"split".equals(reason)||reason.isEmpty())
   b.setNeutralButton("Page media",(d,i)->{if(valid())app.pageMedia();});
  else if("denied".equals(reason)||"restricted".equals(reason))
   b.setNeutralButton("My uploads",(d,i)->{if(valid())app.go("https://support.google.com/youtube/answer/56100?co=GENIE.Platform%3DAndroid");});
  b.show();
 }
 private String actionLabel(Option o,Transfer existing){
  if("hls".equals(o.kind)||(o.audio==null&&YouTubeSources.playlist(o.url)))return "Check HLS";
  if(existing!=null)return "Update";
  if("audio".equals(o.kind))return "Download audio";
  if("caption".equals(o.kind))return "Download subtitles";
  return "Download";
 }
 void show(){
  ArrayList<Option> list=new ArrayList<>(options.values());
  list.addAll(audioOptions);
  list.addAll(captionOptions);
  LinearLayout body=app.layout(true);
  body.addView(app.txt(title+(duration>0?" · "+Main.lengthText(duration):""),16,app.WHITE));
  app.gap(body,12);
  body.addView(app.bold("Video quality",14,app.MINT));
  Spinner quality=new Spinner(app);
  quality.setContentDescription("Video quality");
  quality.setMinimumHeight(app.dp(52));
  ArrayAdapter<Option> adapter=new ArrayAdapter<Option>(app,0,list){
   android.view.View row(int pos,android.view.ViewGroup parent,boolean dropdown){
    Option o=list.get(pos);
    LinearLayout box=app.layout(true);
    box.setMinimumHeight(app.dp(dropdown?56:52));
    app.pad(box,dropdown?16:12,10);
    TextView top=app.bold(o.primary,15,app.WHITE);
    top.setSingleLine(false);
    top.setMaxLines(2);
    box.addView(top,-1,-2);
    if(!o.detail.isEmpty()){
     app.gap(box,2);
     TextView sub=app.txt(o.detail,13,app.MUTE);
     sub.setSingleLine(false);
     sub.setMaxLines(2);
     box.addView(sub,-1,-2);
    }
    return box;
   }
   public android.view.View getView(int pos,android.view.View old,android.view.ViewGroup parent){return row(pos,parent,false);}
   public android.view.View getDropDownView(int pos,android.view.View old,android.view.ViewGroup parent){return row(pos,parent,true);}
  };
  quality.setAdapter(adapter);
  body.addView(quality,-1,-2);
  app.gap(body,8);
  Transfer existing=replacement!=null?replacement:pasted?null:app.matchingRefresh(pageUrl);
  if(existing!=null){
   body.addView(app.txt("Updates existing download: "+existing.name,13,app.MINT));
   if(existing.hasPartialData()){
    app.gap(body,4);
    body.addView(app.txt("Saved progress: "+android.text.format.Formatter.formatFileSize(app,existing.done)+". Changing quality or source discards partial bytes.",13,app.MUTE));
   }
   app.gap(body,8);
  }
  body.addView(app.txt("Only save videos you have permission to download.",14,app.MUTE));
  AlertDialog dialog=new AlertDialog.Builder(app).setTitle("Download YouTube video")
   .setView(app.scroll(body)).setNegativeButton("Cancel",null)
   .setPositiveButton(actionLabel(list.get(0),existing),(d,i)->{
    queue(list.get(Math.max(0,quality.getSelectedItemPosition())));
   }).show();
  quality.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
   public void onItemSelected(AdapterView<?> parent,android.view.View view,int pos,long row){
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText(actionLabel(list.get(pos),existing));
   }
   public void onNothingSelected(AdapterView<?> parent){}
  });
 }
 private void applyRefresh(Transfer target,String url,String nextMode,String nextAudio,String ua,String audioUa){
  if(!valid()){app.note("Video changed. Tap YouTube again.");return;}
  if(replacement!=null&&!id.equals(YouTubeSources.videoId(target.pageUrl))){app.note("Video changed");return;}
  try{
   target.refreshWith(url,nextMode,duration,playback,pageUrl,nextAudio,ua,audioUa,false);
   app.refreshTarget=null;
   app.note("Updated "+target.name);
   app.setCategory(0);app.show(1);
  }catch(IOException e){app.note("Could not queue video. Check the link and storage.");}
 }
 private void enqueueNew(String url,String name,String ua,String nextMode,String nextAudio,String audioUa){
  if(!valid()){app.note("Video changed. Tap YouTube again.");return;}
  try{
   if(nextAudio==null)new Transfer(app,url,name,ua,nextMode,duration,playback,pageUrl);
   else new Transfer(app,url,name,ua,nextMode,duration,playback,pageUrl,nextAudio,audioUa);
   app.setCategory(0);app.show(1);
  }catch(IOException e){app.note("Could not queue video. Check the link and storage.");}
 }
 void queue(Option option){
    if(!valid()){app.note("Video changed. Tap YouTube again.");return;}

    if(!allowed(option.url)||(option.audio!=null&&!allowed(option.audio))){app.note("Protected source");return;}
    if("hls".equals(option.kind)||(option.audio==null&&YouTubeSources.playlist(option.url))){
     if(replacement!=null)app.refreshTarget=replacement;
     app.confirmStream(option.url,"hls",pageUrl,duration,playback,option.agent!=null?option.agent:agent,title,replacement==null&&pasted);
     return;
    }
    String ua=option.agent!=null?option.agent:agent;
    String audioUa=option.audioAgent!=null?option.audioAgent:ua;
    String nextMode,ext,nextAudio=null;
    if("audio".equals(option.kind)){
     nextMode="ytAudio";
     ext=YouTubeSources.webm(option.url,true)?".weba":".m4a";
    }else if("caption".equals(option.kind)){
     String lang=android.net.Uri.parse(option.url).getQueryParameter("lang");
     if(lang==null||!lang.matches("[A-Za-z]{2,8}(?:-[A-Za-z0-9]{1,8}){0,4}")){app.note("Unsupported subtitle language");return;}
     nextMode="ytCaption";
     ext="."+lang+".vtt";
    }else{
     nextMode=option.audio==null?"video":"pair";
     nextAudio=option.audio;
     ext=YouTubeSources.webm(option.audio,true)?".webm":".mp4";
    }
    String name=Main.filename(title+ext);
    Transfer target=replacement!=null?replacement:pasted?null:app.matchingRefresh(pageUrl);
    if(target!=null){
     if(replacement!=null&&!id.equals(YouTubeSources.videoId(target.pageUrl))){app.note("Video changed");return;}
     if(target.hasPartialData()){
      String saved=android.text.format.Formatter.formatFileSize(app,Math.max(target.done,target.part.length()));
      final String fNextAudio=nextAudio;
      new AlertDialog.Builder(app)
       .setTitle("Discard partial data?")
       .setMessage("\u201C"+target.name+"\u201D has "+saved+" of saved progress. Updating to this source discards those partial bytes.")
       .setNegativeButton("Cancel",null)
       .setNeutralButton("Save as new",(d,i)->enqueueNew(option.url,name,ua,nextMode,fNextAudio,audioUa))
       .setPositiveButton("Discard partial & update",(d,i)->applyRefresh(target,option.url,nextMode,fNextAudio,ua,audioUa))
       .show();
      return;
     }
     applyRefresh(target,option.url,nextMode,nextAudio,ua,audioUa);
    }else{
     enqueueNew(option.url,name,ua,nextMode,nextAudio,audioUa);
    }
 }
}
