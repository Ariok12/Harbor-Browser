package dev.harbor;

import android.app.*;
import android.content.Intent;
import android.os.*;
import android.view.accessibility.AccessibilityNodeInfo;
import java.net.*;
import java.io.*;
import java.util.concurrent.TimeUnit;
import static dev.harbor.Recovery.check;

/** Offline WebView → Android quality dialog → private track downloads → public MP4. */
final class PlayerQualityTest {
 static final String PAGE="https://m.youtube.com/watch?v=TEST-a_Bc12";
 static final String ROOT="https://mock.googlevideo.com/videoplayback?itag=";
 static final String HTML="<title>Harbor test</title><script>window.ytInitialPlayerResponse={"+
   "videoDetails:{videoId:'TEST-a_Bc12',lengthSeconds:'72',title:'Harbor quality test'},"+
   "streamingData:{formats:[{url:'"+ROOT+"18',width:640,height:272,qualityLabel:'360p',mimeType:'video/mp4'}],adaptiveFormats:["+
   "{url:'"+ROOT+"137&stale=yes',width:1920,height:1080,qualityLabel:'1080p60',mimeType:'video/mp4; codecs=avc1.640028'},"+
   "{url:'"+ROOT+"137',width:1920,height:1080,qualityLabel:'1080p',mimeType:'video/mp4; codecs=avc1.640028'},"+
   "{url:'"+ROOT+"140',mimeType:'audio/mp4; codecs=mp4a.40.2'}]}};</script>";
 static AccessibilityNodeInfo find(UiAutomation ui,String label)throws Exception{
  for(int i=0;i<45;i++){
   AccessibilityNodeInfo root=ui.getRootInActiveWindow();
   if(root!=null&&"dev.harbor".contentEquals(String.valueOf(root.getPackageName()))){
    for(AccessibilityNodeInfo n:root.findAccessibilityNodeInfosByText(label))
     if(label.equalsIgnoreCase(String.valueOf(n.getText())))return n;
   }
   Thread.sleep(125);
  }
  throw new AssertionError("No "+label+" in Harbor");
 }
 static void run(Smoke test){
  Bundle result=new Bundle();
  try{
   check(Build.HARDWARE.contains("ranchu")||Build.MODEL.contains("sdk"),"emulator only");
   byte[] video=StreamTest.asset(test,"pair-video.mp4"),audio=StreamTest.asset(test,"pair-audio.m4a");
   java.util.concurrent.atomic.AtomicInteger denied=new java.util.concurrent.atomic.AtomicInteger();
   URL.setURLStreamHandlerFactory(protocol->!"https".equals(protocol)?null:new URLStreamHandler(){
    protected URLConnection openConnection(URL url)throws IOException{
     if((ROOT+"137&stale=yes").equals(url.toString())||(ROOT+"18").equals(url.toString()))
      return new StreamTest.Response(url,new byte[0]){
       public int getResponseCode(){denied.incrementAndGet();return 403;}
      };
     if((ROOT+"137").equals(url.toString()))return new StreamTest.Response(url,video);
     if((ROOT+"140").equals(url.toString()))return new StreamTest.Response(url,audio);
     throw new IOException("Only paired fixture URLs are expected");
    }
   });
   Main a=(Main)test.startActivitySync(new Intent(test.getTargetContext(),Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
   // The offline URL handler must not route mock hosts to a configured DNS provider.
   java.lang.reflect.Method dns=Doh.class.getDeclaredMethod("applyActive",int.class,String.class);
   dns.setAccessible(true);dns.invoke(null,Doh.MODE_SYSTEM,"");
   test.a=a;
   test.ui(()->{
    a.current.home=false;a.select(a.current);a.current.web.getSettings().setBlockNetworkLoads(true);
    a.current.web.loadDataWithBaseURL(PAGE,HTML,"text/html","UTF-8",PAGE);
   });
   for(int i=0;i<40&&!"true".equals(test.js("!!window.ytInitialPlayerResponse"));i++)Thread.sleep(150);
   int before=Transfer.jobs.size();
   test.ui(()->{a.sync();check("YouTube".contentEquals(a.media.getText()),"Video button");a.media.performClick();});
   UiAutomation ui=test.getUiAutomation();
   find(ui,"1080p \u00B7 1920 \u00D7 1080");
   find(ui,"MP4 + audio");
   boolean sawStale=false;
   for(AccessibilityNodeInfo n:ui.getRootInActiveWindow().findAccessibilityNodeInfosByText("1080p60"))
    if(String.valueOf(n.getText()).contains("1080p60"))sawStale=true;
   check(!sawStale,"Stale candidate label leaked");
   check(denied.get()==2,"Expected denial of the stale and combined URLs");
   check(find(ui,"Download").performAction(AccessibilityNodeInfo.ACTION_CLICK),"confirm download");
   for(int i=0;i<40&&Transfer.jobs.size()==before;i++)Thread.sleep(100);
   check(Transfer.jobs.size()==before+1,"queue");
   Transfer.worker.submit(()->{}).get(25,TimeUnit.SECONDS);
   Transfer t=Transfer.jobs.get(0);
   check(t.pair()&&PAGE.equals(t.pageUrl)&&t.result!=null,"Paired download "+t.state);
   String details=StreamTest.verify(a,t,72,10);
   test.ui(()->{check(a.screen==1,"Downloads navigation");a.show(0);});
   test.js("window.ytInitialPlayerResponse.streamingData.adaptiveFormats=[];true");
   test.ui(()->a.media.performClick());
   check(find(ui,"Check again")!=null&&Transfer.jobs.size()==before+1,"Denied video queued");
   find(ui,"Close").performAction(AccessibilityNodeInfo.ACTION_CLICK);
   test.ui(()->a.home());
   t.stop(true,true);
   String pasted=YouTubeSources.canonicalPage("https://youtu.be/TEST-a_Bc12?si=discard");
   YouTubeCatalog fixture=new YouTubeCatalog(){
    @Override void load(android.content.Context context,String id){
     if(!"TEST-a_Bc12".equals(id))return;
     try{
      org.json.JSONArray fmts=new org.json.JSONArray()
       .put(new org.json.JSONObject().put("url",ROOT+"140").put("protocol","https").put("vcodec","none").put("acodec","mp4a.40.2"))
       .put(new org.json.JSONObject().put("url",ROOT+"137").put("protocol","https").put("vcodec","avc1.640028").put("acodec","none").put("width",1920).put("height",816).put("format_note","1080p"))
       .put(new org.json.JSONObject().put("url",ROOT+"137&stale=yes").put("protocol","https").put("vcodec","avc1.640028").put("acodec","none").put("width",1920).put("height",1080).put("format_note","1080p60"));
      parse(new org.json.JSONObject().put("id",id).put("extractor_key","Youtube").put("title","Pasted test").put("duration",72).put("formats",fmts),id);
     }catch(org.json.JSONException e){throw new RuntimeException(e);}
    }
   };
   java.util.concurrent.atomic.AtomicReference<YouTubePicker> autoRef=new java.util.concurrent.atomic.AtomicReference<>();
   test.ui(()->{a.show(1);YouTubePicker picker=new YouTubePicker(a,pasted,fixture);picker.limit=1080;autoRef.set(picker);picker.open();});
   // Preset should fall back past stale 1080p60 to 1080p · 1920 × 816 without a second picker.
   for(int i=0;i<40&&Transfer.jobs.size()==before;i++)Thread.sleep(100);
   Transfer.worker.submit(()->{}).get(25,TimeUnit.SECONDS);
   YouTubePicker.Option autoChosen=autoRef.get().options.values().iterator().next();
   check("1080p \u00B7 1920 \u00D7 816".equals(autoChosen.primary),"Auto fallback label: "+autoChosen.primary);
   Transfer second=Transfer.jobs.get(0);
   check(second.pair()&&pasted.equals(second.pageUrl)&&second.result!=null,"Pasted download");
   StreamTest.verify(a,second,72,10);
   test.ui(()->check(a.current.home&&a.screen==1,"Pasted lookup used browser"));
   second.stop(true,true);
   // Manual pasted flow (limit == 0) + label matrix (1920x816 labeled 1080p, unlabeled 816, portrait, missing width, 60 fps).
   YouTubeCatalog matrix=new YouTubeCatalog();
   org.json.JSONArray mFmts=new org.json.JSONArray()
    .put(new org.json.JSONObject().put("url",ROOT+"140").put("protocol","https").put("vcodec","none").put("acodec","mp4a.40.2"))
    .put(new org.json.JSONObject().put("url",ROOT+"137&case=unlabeled").put("protocol","https").put("vcodec","avc1.640028").put("acodec","none").put("width",1920).put("height",816).put("format_note","DASH video"))
    .put(new org.json.JSONObject().put("url",ROOT+"137&case=label816").put("protocol","https").put("vcodec","avc1.640028").put("acodec","none").put("width",1920).put("height",816).put("format_note","1080p"))
    .put(new org.json.JSONObject().put("url",ROOT+"137&case=portrait").put("protocol","https").put("vcodec","avc1.640028").put("acodec","none").put("width",1080).put("height",1920).put("format_note","1080p"))
    .put(new org.json.JSONObject().put("url",ROOT+"137&case=nowidth").put("protocol","https").put("vcodec","avc1.640028").put("acodec","none").put("height",720))
    .put(new org.json.JSONObject().put("url",ROOT+"137&case=fps60").put("protocol","https").put("vcodec","avc1.64002a").put("acodec","none").put("width",1920).put("height",1080).put("format_note","1080p60"));
   matrix.parse(new org.json.JSONObject().put("id","TEST-a_Bc12").put("extractor_key","Youtube").put("title","Label matrix").put("duration",72).put("formats",mFmts),"TEST-a_Bc12");
   check("1080p \u00B7 1920 \u00D7 816".equals(YouTubeSources.formatQuality(matrix.info.get(ROOT+"137&case=label816").label,matrix.info.get(ROOT+"137&case=label816").width,matrix.info.get(ROOT+"137&case=label816").height,"MP4 + audio")[0]),"1080p 1920x816");
   check("1920 \u00D7 816".equals(YouTubeSources.formatQuality(matrix.info.get(ROOT+"137&case=unlabeled").label,matrix.info.get(ROOT+"137&case=unlabeled").width,matrix.info.get(ROOT+"137&case=unlabeled").height,"MP4 + audio")[0]),"unlabeled 816");
   check("1080p \u00B7 1080 \u00D7 1920".equals(YouTubeSources.formatQuality(matrix.info.get(ROOT+"137&case=portrait").label,matrix.info.get(ROOT+"137&case=portrait").width,matrix.info.get(ROOT+"137&case=portrait").height,"MP4 + audio")[0]),"portrait");
   check("720p".equals(YouTubeSources.formatQuality(matrix.info.get(ROOT+"137&case=nowidth").label,matrix.info.get(ROOT+"137&case=nowidth").width,matrix.info.get(ROOT+"137&case=nowidth").height,"MP4 + audio")[0]),"missing width");
   check("1080p60 \u00B7 1920 \u00D7 1080".equals(YouTubeSources.formatQuality(matrix.info.get(ROOT+"137&case=fps60").label,matrix.info.get(ROOT+"137&case=fps60").width,matrix.info.get(ROOT+"137&case=fps60").height,"MP4 + audio")[0]),"60fps");
   YouTubeCatalog manualDialog=new YouTubeCatalog(){
    @Override void load(android.content.Context context,String id){
     if(!"TEST-a_Bc12".equals(id))return;
     try{
      org.json.JSONArray fmts=new org.json.JSONArray()
       .put(new org.json.JSONObject().put("url",ROOT+"140").put("protocol","https").put("vcodec","none").put("acodec","mp4a.40.2"))
       .put(new org.json.JSONObject().put("url",ROOT+"137").put("protocol","https").put("vcodec","avc1.640028").put("acodec","none").put("width",1920).put("height",816).put("format_note","1080p"));
      parse(new org.json.JSONObject().put("id",id).put("extractor_key","Youtube").put("title","Manual label test").put("duration",72).put("formats",fmts),id);
     }catch(org.json.JSONException e){throw new RuntimeException(e);}
    }
   };
   test.ui(()->{a.show(1);YouTubePicker picker=new YouTubePicker(a,pasted,manualDialog);picker.limit=0;picker.open();});
   find(ui,"1080p \u00B7 1920 \u00D7 816");
   find(ui,"MP4 + audio");
   check(find(ui,"Download").performAction(AccessibilityNodeInfo.ACTION_CLICK),"manual download");
   for(int i=0;i<40&&Transfer.jobs.size()==before;i++)Thread.sleep(100);
   Transfer.worker.submit(()->{}).get(25,TimeUnit.SECONDS);
   Transfer third=Transfer.jobs.get(0);
   check(third.pair()&&pasted.equals(third.pageUrl)&&third.result!=null,"Manual pasted download");
   StreamTest.verify(a,third,72,10);
   test.ui(()->check(a.current.home&&a.screen==1,"Manual pasted lookup used browser"));
   third.stop(true,true);
   details+=". Auto fallback and manual label matrix verified (72s MP4, browser untouched).";
   result.putString("stream","PASS: denied first link, same-quality recovery, 403-only source did not queue, 72s MP4, "+details+"\n");
   test.finish(Activity.RESULT_OK,result);
  }catch(Throwable e){
   result.putString("stream",android.util.Log.getStackTraceString(e));
   test.finish(Activity.RESULT_CANCELED,result);
  }
 }
}
